package com.junzhou.payment;

import com.alibaba.fastjson.JSONObject;
import com.junzhou.entity.Orders;
import com.junzhou.properties.WeChatProperties;
import com.junzhou.utils.WeChatPayUtil;
import java.math.BigDecimal;
import java.util.*;

public interface MockPaymentGateway {
    /** 判断当前运行环境是否允许模拟支付。 */
    boolean enabled();

    /** 取得当前配置下新订单使用的支付渠道。 */
    String newOrderChannel();

    /** 构造模拟支付专用的商户和应用标识。 */
    public static WeChatProperties identity() {
        WeChatProperties p=new WeChatProperties(); p.setAppid("MOCK_APP"); p.setMchid("MOCK_MERCHANT"); return p;
    }

    /** 为指定订单创建模拟支付客户端适配器。 */
    public static WeChatPayUtil provider(MockPaymentGateway gateway,Long id) {
        return new WeChatPayUtil() {
            /** 核对订单编号与金额后创建模拟预支付记录。 */
            @Override public JSONObject pay(String number,BigDecimal amount,String description,String openid) {
                Orders order=gateway.requireOrder(id,false);
                if(!order.getNumber().equals(number) || OrderPaymentAmounts.external(order).compareTo(amount)!=0) throw new SecurityException("Mock order mismatch");
                return gateway.prepare(id);
            }
            /** 根据订单编号查询模拟支付状态。 */
            @Override public JSONObject queryOrder(String number) { requireNumber(gateway,id,number); return gateway.query(id); }
            /** 核对订单编号并关闭模拟订单支付。 */
            @Override public void closeOrder(String number) { requireNumber(gateway,id,number); gateway.close(id); }
            /** 核对订单编号后发起模拟退款。 */
            @Override public String refund(String number,String refundNo,BigDecimal amount,BigDecimal total) {
                requireNumber(gateway,id,number); return gateway.refundPayment(id,refundNo,amount,total).toJSONString();
            }
            /** 读取模拟退款的处理结果。 */
            @Override public String queryRefund(String refundNo) { return gateway.queryRefundPayment(id,refundNo).toJSONString(); }
        };
    }

    /** 确认请求中的订单号与已授权订单一致。 */
    private static void requireNumber(MockPaymentGateway gateway,Long id,String number) {
        if(!gateway.requireOrder(id,false).getNumber().equals(number)) throw new SecurityException("Mock order mismatch");
    }

    /** 读取已授权的模拟订单并按需加锁。 */
    Orders requireOrder(Long id,boolean lock);

    /** 初始化模拟预支付并返回收银台数据。 */
    JSONObject prepare(Long id);

    /** 登记模拟收银台选择的支付结果。 */
    void choose(Long id,String outcome);

    /** 读取模拟订单交易结果并转换为支付查询响应。 */
    JSONObject query(Long id);

    /** 将尚未支付的模拟交易关闭。 */
    void close(Long id);

    /** 校验金额与订单状态后提交模拟退款。 */
    JSONObject refundPayment(Long id,String refundNo,BigDecimal amount,BigDecimal total);

    /** 查询指定退款编号的模拟结果。 */
    JSONObject queryRefundPayment(Long id,String refundNo);
}
