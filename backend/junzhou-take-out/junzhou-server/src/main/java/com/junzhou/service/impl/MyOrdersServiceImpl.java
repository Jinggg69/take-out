package com.junzhou.service.impl;

import com.junzhou.service.MyOrdersService;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.junzhou.context.RequestScope;
import com.junzhou.entity.OrderDetail;
import com.junzhou.exception.MiniappApiException;
import com.junzhou.mapper.MyOrdersMapper;
import com.junzhou.result.PageResult;
import com.junzhou.vo.*;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/** Customer history is scoped to the signed-in user and the required selected merchant. */
@Service("myOrdersService")
public class MyOrdersServiceImpl implements MyOrdersService {
    private final MyOrdersMapper mapper;
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 初始化服务及其依赖。 */
    public MyOrdersServiceImpl(MyOrdersMapper mapper) { this.mapper=mapper; }

    /** 按商家和筛选条件分页查询当前用户的订单。 */
    @Override
    public PageResult list(Long merchantId, Long storeId, Integer status, Boolean refundOnly, Integer page, Integer pageSize) {
        requireMerchant(merchantId);
        int p=page==null?1:page, size=pageSize==null?10:pageSize;
        if(p<1 || size<1 || size>50 || (status!=null && (status<1 || status>6))) bad("分页或订单状态参数错误");
        if(storeId!=null && (storeId<=0 || mapper.ownedStore(merchantId,storeId)==0)) bad("门店不属于当前商家");
        long total = mapper.count(merchantId, storeId, status, refundOnly);
        if (total == 0) return new PageResult(0, List.of());
        List<MyOrdersMapper.Row> rows = mapper.list(merchantId, storeId, status, refundOnly, (p - 1L) * size, size);
        if (rows.isEmpty()) return new PageResult(total, List.of());
        List<Long> ids = rows.stream().map(MyOrdersMapper.Row::getId).toList();
        Map<Long, List<OrderDetail>> details = mapper.pageDetails(merchantId, storeId, ids).stream()
                .collect(Collectors.groupingBy(OrderDetail::getOrderId));
        List<MyOrderSummary> records = new ArrayList<>(rows.size());
        for (MyOrdersMapper.Row row : rows) {
            MyOrderSummary result = new MyOrderSummary();
            fill(result, row, details.getOrDefault(row.getId(), List.of()));
            records.add(result);
        }
        return new PageResult(total, records);
    }

    /** 读取当前用户可访问的指定订单详情。 */
    @Override
    public MyOrderDetail detail(Long merchantId, Long orderId) {
        requireMerchant(merchantId);
        if(orderId==null || orderId<=0) bad("订单参数错误");
        MyOrdersMapper.Row row=mapper.detail(merchantId,orderId);
        if(row==null) throw new MiniappApiException(404,"订单不存在");
        List<OrderDetail> details=mapper.details(merchantId,orderId);
        MyOrderDetail result=new MyOrderDetail();fill(result,row,details);
        List<MyOrderDetail.DetailItem> items=new ArrayList<>();BigDecimal goods=BigDecimal.ZERO;
        for(OrderDetail d:details) {
            MyOrderDetail.DetailItem item=new MyOrderDetail.DetailItem();item.setName(d.getName());item.setImage(d.getImage());
            item.setNumber(d.getNumber());item.setUnitPrice(money(d.getAmount()));item.setDishFlavor(d.getDishFlavor());items.add(item);
            if(d.getAmount()!=null && d.getNumber()!=null) goods=goods.add(d.getAmount().multiply(BigDecimal.valueOf(d.getNumber())));
        }
        result.setOrderDetails(items);
        JSONObject pricing=snapshot(row.getPricingSnapshot()), store=snapshot(row.getStoreSnapshot());
        com.junzhou.entity.Orders paymentSnapshot=com.junzhou.entity.Orders.builder().amount(row.getAmount()).pricingSnapshot(pricing==null?null:pricing.toJSONString()).build();
        result.setExternalPayAmount(money(com.junzhou.payment.OrderPaymentAmounts.external(paymentSnapshot)));
        result.setMembership(pricing==null?null:pricing.getJSONObject("member"));
        result.setGoodsAmount(money(first(decimal(pricing,"goodsAmount"),goods)));
        BigDecimal historicalPackFee=row.getHistoricalPackAmount()==null?null:BigDecimal.valueOf(row.getHistoricalPackAmount());
        result.setPackFee(money(first(decimal(pricing,"packFee"),historicalPackFee)));
        String type=row.getFulfillmentType();boolean delivery=type==null || "DELIVERY".equals(type);
        BigDecimal fallbackFee = delivery ? decimal(store, "deliveryFee") : BigDecimal.ZERO;
        result.setDeliveryFee(money(first(decimal(pricing, "deliveryFee"), fallbackFee)));
        result.setContactName(delivery?text(row.getContactName(),row.getConsignee()):row.getContactName());
        result.setContactPhone(delivery?text(row.getContactPhone(),row.getPhone()):row.getContactPhone());
        result.setDeliveryAddress(delivery?row.getAddress():null);result.setRemark(row.getRemark());
        result.setPickupNumber("PICKUP".equals(type)?row.getPickupNumber():null);
        result.setTableName("DINE_IN".equals(type)?row.getTableSnapshot():null);
        result.setCancelReason(row.getCancelReason());result.setRejectionReason(row.getRejectionReason());
        result.setEstimatedDeliveryTime(delivery?time(row.getEstimatedDeliveryTime()):null);
        return result;
    }

    /** 查询当前用户在指定商家下可选的历史门店筛选项。 */
    @Override
    public MyOrderFilters filters(Long merchantId) {
        MyOrdersMapper.Merchant merchant=requireMerchant(merchantId);
        List<MyOrdersMapper.Row> rows=mapper.filterStores(merchantId);
        MyOrderFilters result=new MyOrderFilters();result.setMerchantId(merchantId.toString());
        result.setMerchantName(text(merchant.getName(),"历史商家"));
        List<MyOrderFilters.StoreOption> stores=new ArrayList<>();MyOrdersMapper.Row latest=null;
        for(MyOrdersMapper.Row row:rows) {
            MyOrderFilters.StoreOption store=new MyOrderFilters.StoreOption();store.setStoreId(row.getStoreId().toString());
            store.setStoreName(storeName(row));stores.add(store);
            if(latest==null || compare(row,latest)>0) latest=row;
        }
        if(latest!=null) result.setMerchantName(merchantName(latest));
        result.setStores(stores);return result;
    }

    /** 检查指定商家是否存在并读取其资料。 */
    private MyOrdersMapper.Merchant requireMerchant(Long merchantId) {
        RequestScope.requireAuthenticatedUserId();
        if(merchantId==null || merchantId<=0) bad("请选择商家");
        MyOrdersMapper.Merchant merchant=mapper.merchant(merchantId);
        if(merchant==null) throw new MiniappApiException(404,"商家不可用");
        return merchant;
    }
    /** 填充订单列表项及其明细和快照。 */
    private void fill(MyOrderSummary result,MyOrdersMapper.Row row,List<OrderDetail> details) {
        result.setOrderId(row.getId().toString());result.setOrderNumber(row.getNumber());
        result.setMerchantId(row.getTenantId().toString());result.setMerchantName(merchantName(row));
        result.setStoreId(row.getStoreId().toString());result.setStoreName(storeName(row));
        result.setStoreAvailable(Integer.valueOf(1).equals(row.getCurrentMerchantStatus()) && Integer.valueOf(1).equals(row.getCurrentStoreStatus()));
        result.setOrderTime(time(row.getOrderTime()));result.setStatus(row.getStatus());result.setPayStatus(row.getPayStatus());
        result.setRefundStatus(row.getRefundStatus());result.setFulfillmentType(row.getFulfillmentType());result.setFulfillmentStatus(row.getFulfillmentStatus());
        result.setAmount(money(row.getAmount()));result.setClientRequestId(row.getClientRequestId());
        List<MyOrderSummary.Item> items=new ArrayList<>();int total=0;
        for(OrderDetail detail:details) {
            MyOrderSummary.Item item=new MyOrderSummary.Item();item.setName(detail.getName());item.setImage(detail.getImage());item.setNumber(detail.getNumber());
            if(detail.getNumber()!=null)total+=detail.getNumber();items.add(item);
        }
        result.setTotalQuantity(total);result.setItems(items);
    }
    /** 优先从订单快照读取商家名称。 */
    private String merchantName(MyOrdersMapper.Row row) {return text(snapshot(row.getStoreSnapshot()).getString("merchantName"),row.getCurrentMerchantName(),"历史商家");}
    /** 优先从订单快照读取门店名称。 */
    private String storeName(MyOrdersMapper.Row row) {
        JSONObject s=snapshot(row.getStoreSnapshot());return text(s.getString("storeName"),s.getString("name"),row.getCurrentStoreName(),"历史门店");
    }
    /** 按下单时间和订单编号排列记录。 */
    private static int compare(MyOrdersMapper.Row a,MyOrdersMapper.Row b) {
        int time=Comparator.nullsFirst(Comparator.<LocalDateTime>naturalOrder()).compare(a.getOrderTime(),b.getOrderTime());
        return time!=0?time:a.getId().compareTo(b.getId());
    }
    /** 安全解析历史订单快照。 */
    private static JSONObject snapshot(String raw) {
        if(raw==null || raw.trim().isEmpty())return new JSONObject();
        try {Object value=JSON.parse(raw);return value instanceof JSONObject?(JSONObject)value:new JSONObject();}
        catch(com.alibaba.fastjson.JSONException ex){return new JSONObject();}
    }
    /** 从订单快照提取金额字段。 */
    private static BigDecimal decimal(JSONObject value,String key) {
        Object raw=value.get(key);
        if(!(raw instanceof Number) && !(raw instanceof String))return null;
        try{return new BigDecimal(raw.toString());}catch(NumberFormatException ex){return null;}
    }
    /** 优先使用首个存在的金额。 */
    private static BigDecimal first(BigDecimal a,BigDecimal b){return a==null?b:a;}
    /** 返回第一个非空白的文本。 */
    private static String text(String... values){for(String value:values)if(value!=null && !value.trim().isEmpty())return value;return null;}
    /** 将订单金额格式化为两位小数字符串。 */
    private static String money(BigDecimal value){return value==null?null:value.setScale(2,RoundingMode.HALF_UP).toPlainString();}
    /** 按订单接口的日期格式输出时间。 */
    private static String time(LocalDateTime value){return value==null?null:TIME.format(value);}
    /** 抛出请求参数校验失败异常。 */
    private static void bad(String message){throw new MiniappApiException(400,message);}
}
