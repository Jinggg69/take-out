package com.junzhou.service.impl;

import com.junzhou.service.PaymentLifecycleService;
import com.junzhou.service.RefundTransactionService;
import com.junzhou.payment.PaymentAmounts;

import com.alibaba.fastjson.JSONObject;
import com.junzhou.entity.Orders;
import com.junzhou.entity.User;
import com.junzhou.exception.OrderBusinessException;
import com.junzhou.mapper.OrderMapper;
import com.junzhou.mapper.UserMapper;
import com.junzhou.properties.WeChatProperties;
import com.junzhou.websocket.WebSocketServer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

@Service
@Slf4j
public class PaymentLifecycleServiceImpl implements PaymentLifecycleService {
    @Autowired(required=false) private com.junzhou.membership.MembershipCheckoutService members;
    @Autowired private OrderMapper orders;
    @Autowired private UserMapper users;
    @Autowired private com.junzhou.service.PaymentAccountService paymentAccounts;
    @Autowired private RefundTransactionService refunds;
    @Autowired private WebSocketServer sockets;

    /** 校验并登记支付结果，推进订单及相关资产状态。 */
    @Transactional
    @Override
    public void confirmPayment(JSONObject payment) {
        if(payment==null) throw new OrderBusinessException("支付交易信息缺失");
        Orders order=orders.getByNumberForUpdate(payment.getString("out_trade_no"));
        if(order==null) throw new OrderBusinessException("订单不存在");
        WeChatProperties properties=paymentAccounts.properties(order);
        if(blank(properties.getMchid()) || blank(properties.getAppid())) throw new IllegalStateException("Payment merchant is not configured");
        if(payment==null || !properties.getMchid().equals(payment.getString("mchid"))
                || !properties.getAppid().equals(payment.getString("appid")) || !"SUCCESS".equals(payment.getString("trade_state"))
                || !"JSAPI".equals(payment.getString("trade_type"))) throw new OrderBusinessException("支付交易信息不匹配");
        String number=payment.getString("out_trade_no"),transaction=payment.getString("transaction_id");
        if(blank(number)||blank(transaction)||transaction.length()>64) throw new OrderBusinessException("支付交易信息缺失");
        JSONObject amount=payment.getJSONObject("amount"),payer=payment.getJSONObject("payer");
        User user=users.getPaymentUserByOrderId(order.getId());
        long expected;
        try { expected=com.junzhou.payment.OrderPaymentAmounts.external(order).movePointRight(2).longValueExact(); }
        catch(RuntimeException ex) { throw new OrderBusinessException("订单金额异常"); }
        if(amount==null || !"CNY".equals(amount.getString("currency")) || PaymentAmounts.fen(amount.get("total"))!=expected
                || payer==null || user==null || blank(user.getOpenid()) || !user.getOpenid().equals(payer.getString("openid"))) {
            throw new OrderBusinessException("支付金额或付款人信息不匹配");
        }
        if(order.getWechatTransactionId()!=null && !transaction.equals(order.getWechatTransactionId())) throw new OrderBusinessException("支付交易号不匹配");
        LocalDateTime paidAt;
        try { paidAt=OffsetDateTime.parse(payment.getString("success_time")).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime(); }
        catch(RuntimeException ex) { throw new OrderBusinessException("支付时间信息异常"); }
        boolean newlyPaid=Orders.PENDING_PAYMENT.equals(order.getStatus()) && Orders.UN_PAID.equals(order.getPayStatus());
        Orders update=Orders.builder().id(order.getId()).wechatTransactionId(transaction).wechatTradeState("SUCCESS")
                .paymentCheckTime(LocalDateTime.now()).build();
        if(order.getCheckoutTime()==null) update.setCheckoutTime(paidAt);
        if(newlyPaid && members!=null) members.paid(order);
        if(newlyPaid) { update.setStatus(Orders.TO_BE_CONFIRMED); update.setPayStatus(Orders.PAID); }
        orders.update(update);
        order.setWechatTransactionId(transaction);
        if(Orders.CANCELLED.equals(order.getStatus())) {
            // A late payment records the money and creates one durable refund intent without reopening fulfilment.
            if(Orders.UN_PAID.equals(order.getPayStatus())) order.setPayStatus(Orders.PAID);
            refunds.request(order);
        }
        if(newlyPaid) {
            final JSONObject message=new JSONObject(); message.put("type",1); message.put("orderId",order.getId()); message.put("content","订单号:"+number);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** 在事务提交后发送订单通知。 */
                @Override public void afterCommit() {
                    try { sockets.sendToStore(order.getTenantId(), order.getStoreId(), message.toJSONString()); }
                    catch(RuntimeException ex) { log.warn("订单支付提醒发送失败，orderId={}",order.getId()); }
                }
            });
        }
    }

    /** 判断字符串是否为空。 */
    private boolean blank(String value) { return value==null||value.trim().isEmpty(); }
}
