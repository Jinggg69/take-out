package com.junzhou.payment;

import com.alibaba.fastjson.JSONObject;
import com.junzhou.context.RequestScope;
import com.junzhou.entity.Orders;
import com.junzhou.entity.User;
import com.junzhou.exception.OrderBusinessException;
import com.junzhou.exception.WechatApiException;
import com.junzhou.mapper.OrderMapper;
import com.junzhou.mapper.UserMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.sql.Timestamp;
import java.util.*;

import static com.junzhou.payment.MockPaymentGateway.identity;

/** Persistent simulator. Every access first resolves an order through the scoped business mapper. */
@Service("mockPaymentGateway")
public class MockPaymentGatewayImpl implements MockPaymentGateway {
    private final PaymentChannelSettings settings;
    private final OrderMapper orders;
    private final UserMapper users;
    private final JdbcTemplate jdbc;
    /** 初始化服务及其依赖。 */
    public MockPaymentGatewayImpl(PaymentChannelSettings settings, OrderMapper orders, UserMapper users, DataSource source) {
        this.settings=settings; this.orders=orders; this.users=users; this.jdbc=new JdbcTemplate(source);
    }
    /** 判断当前运行环境是否允许模拟支付。 */
    @Override
    public boolean enabled() { return settings.mockEnabled(); }
    /** 取得当前配置下新订单使用的支付渠道。 */
    @Override
    public String newOrderChannel() { return settings.newOrderChannel(); }
    /** 读取已授权的模拟订单并按需加锁。 */
    @Override
    public Orders requireOrder(Long id,boolean lock) {
        settings.requireMock();
        Orders order=lock ? orders.getByIdForUpdate(id) : orders.getById(id);
        if(order==null || !"MOCK".equals(order.getPaymentChannel())) throw new SecurityException("Not an authorized mock order");
        return order;
    }
    /** 读取指定订单对应的模拟支付记录。 */
    private Map<String,Object> record(Long id) {
        List<Map<String,Object>> rows=jdbc.queryForList("select * from mock_payment where order_id=?",id);
        return rows.isEmpty() ? null : rows.get(0);
    }
    /** 初始化模拟预支付并返回收银台数据。 */
    @Override
    @Transactional
    public JSONObject prepare(Long id) {
        Orders order=requireOrder(id,true);
        if(!Orders.PENDING_PAYMENT.equals(order.getStatus()) || !Orders.UN_PAID.equals(order.getPayStatus()))
            throw new OrderBusinessException("订单当前不能发起模拟支付");
        ensureRecord(order);
        JSONObject response=new JSONObject(); response.put("channel","MOCK"); response.put("orderId",id);
        return response;
    }
    /** 为当前模拟订单创建缺失的支付记录。 */
    private void ensureRecord(Orders order) {
        if(record(order.getId())!=null) return;
        User user=users.getPaymentUserByOrderId(order.getId());
        if(user==null || user.getOpenid()==null || user.getOpenid().trim().isEmpty()) throw new OrderBusinessException("请先登录后模拟支付");
        jdbc.update("insert into mock_payment(order_id,state,amount_fen,payer_openid) values(?,'NOTPAY',?,?)",
                order.getId(),OrderPaymentAmounts.external(order).movePointRight(2).longValueExact(),user.getOpenid());
    }
    /**
     * 登记模拟收银台选择的支付结果。
     *
     * Commit the simulated channel result before invoking the normal business callback.
     */
    @Override
    @Transactional
    public void choose(Long id,String outcome) {
        RequestScope.requireUserId();
        if(!Arrays.asList("SUCCESS","FAILED","CANCELLED","LOST_NOTIFY").contains(outcome)) throw new OrderBusinessException("未知模拟支付结果");
        Orders order=requireOrder(id,true);
        Map<String,Object> row=record(id);
        if(row!=null && "SUCCESS".equals(row.get("state"))) return;
        if(!Orders.PENDING_PAYMENT.equals(order.getStatus()) || !Orders.UN_PAID.equals(order.getPayStatus()))
            throw new OrderBusinessException("订单已取消或已支付，请查看订单");
        ensureRecord(order); row=record(id);
        if(!"NOTPAY".equals(row.get("state"))) throw new OrderBusinessException("模拟交易已关闭");
        if("SUCCESS".equals(outcome) || "LOST_NOTIFY".equals(outcome)) {
            jdbc.update("update mock_payment set state='SUCCESS',paid_at=? where order_id=? and state='NOTPAY'",
                    Timestamp.from(java.time.Instant.now()),id);
        }
    }
    /** 读取模拟订单交易结果并转换为支付查询响应。 */
    @Override
    @Transactional(readOnly=true)
    public JSONObject query(Long id) {
        Orders order=requireOrder(id,false); Map<String,Object> row=record(id);
        JSONObject result=new JSONObject(); result.put("out_trade_no",order.getNumber());
        String state=row==null ? "NOTPAY" : (String)row.get("state");
        result.put("trade_state",state);
        if("SUCCESS".equals(state) || "REFUND".equals(state)) {
            result.put("appid",identity().getAppid()); result.put("mchid",identity().getMchid());
            result.put("trade_type","JSAPI"); result.put("transaction_id","MOCK_"+order.getNumber());
            JSONObject amount=new JSONObject(); amount.put("total",row.get("amount_fen")); amount.put("currency","CNY"); result.put("amount",amount);
            JSONObject payer=new JSONObject(); payer.put("openid",row.get("payer_openid")); result.put("payer",payer);
            result.put("success_time",formatSuccessTime(row.get("paid_at")));
        }
        return result;
    }
    /**
     * 将模拟交易完成时间转换为回调使用的时间格式。
     *
     * MySQL DATETIME is returned as LocalDateTime; H2 may return Timestamp.
     */
    static String formatSuccessTime(Object value) {
        java.time.ZoneId zone=java.time.ZoneId.of("Asia/Shanghai");
        java.time.OffsetDateTime paidAt;
        if(value instanceof java.time.LocalDateTime) paidAt=((java.time.LocalDateTime)value).atZone(zone).toOffsetDateTime();
        else if(value instanceof Timestamp) paidAt=((Timestamp)value).toInstant().atZone(zone).toOffsetDateTime();
        else throw new IllegalStateException("Unsupported mock payment timestamp");
        return paidAt.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
    /** 将尚未支付的模拟交易关闭。 */
    @Override
    @Transactional public void close(Long id) {
        Orders order=requireOrder(id,true);
        if(!Orders.CANCELLED.equals(order.getStatus())) throw new OrderBusinessException("只能关闭已取消订单的模拟交易");
        if(record(id)==null) ensureRecord(order);
        jdbc.update("update mock_payment set state='CLOSED' where order_id=? and state='NOTPAY'",id);
    }
    /** 校验金额与订单状态后提交模拟退款。 */
    @Override
    @Transactional public JSONObject refundPayment(Long id,String refundNo,BigDecimal amount,BigDecimal total) {
        Orders order=requireOrder(id,true); Map<String,Object> row=record(id);
        if(row==null || !Arrays.asList("SUCCESS","REFUND").contains(row.get("state"))) throw new OrderBusinessException("模拟交易尚未付款");
        if((!Orders.CANCELLED.equals(order.getStatus()) && !Orders.COMPLETED.equals(order.getStatus())) || OrderPaymentAmounts.external(order).compareTo(amount)!=0 || amount.compareTo(total)!=0
                || !order.getNumber().equals(refundNo)) throw new OrderBusinessException("模拟退款金额或身份不匹配");
        jdbc.update("update mock_payment set state='REFUND',out_refund_no=? where order_id=?",refundNo,id);
        return refundResult(order,refundNo,row);
    }
    /** 查询指定退款编号的模拟结果。 */
    @Override
    @Transactional(readOnly=true) public JSONObject queryRefundPayment(Long id,String refundNo) {
        Orders order=requireOrder(id,false); Map<String,Object> row=record(id);
        if(row==null || !refundNo.equals(row.get("out_refund_no"))) throw new WechatApiException(404,"RESOURCE_NOT_EXISTS");
        return refundResult(order,refundNo,row);
    }
    /** 根据模拟退款记录组装回调响应字段。 */
    private JSONObject refundResult(Orders order,String number,Map<String,Object> row) {
        JSONObject result=new JSONObject(); result.put("out_trade_no",order.getNumber()); result.put("out_refund_no",number);
        result.put("transaction_id","MOCK_"+order.getNumber()); result.put("refund_id","MOCK_REFUND_"+number); result.put("status","SUCCESS");
        JSONObject amount=new JSONObject(); amount.put("total",row.get("amount_fen")); amount.put("refund",row.get("amount_fen")); amount.put("currency","CNY"); result.put("amount",amount);
        return result;
    }
}
