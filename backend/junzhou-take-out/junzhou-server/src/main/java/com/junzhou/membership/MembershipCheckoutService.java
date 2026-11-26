package com.junzhou.membership;

import com.junzhou.entity.Orders;
import java.math.*;
import java.time.*;
import java.util.*;

public interface MembershipCheckoutService {
    public static final class Quote {
     final Map<String,Object> values; final BigDecimal goods,fees; final String fulfillment; final Long coupon,requestedCoupon; final long requested; final boolean balance; final long tenant,user,store; final String environment;
     /** 初始化报价及其适用范围。 */
     Quote(Map<String,Object>v,BigDecimal g,BigDecimal f,String ft,Long c,long p,boolean b,long t,long u,long st,String e,Long requestedCouponId){requestedCoupon=requestedCouponId;values=Collections.unmodifiableMap(v);goods=g;fees=f;fulfillment=ft;coupon=c;requested=p;balance=b;tenant=t;user=u;store=st;environment=e;}
     /** 读取计入会员权益后的订单应付金额。 */
     public BigDecimal getAmount(){return (BigDecimal)values.get("amount");}
     /** 复制报价字段供接口响应使用。 */
     public Map<String,Object> asMap(){return new LinkedHashMap<>(values);}
    }

    /** 计算会员等级折扣、优惠券、积分和余额抵扣。 */
    Quote quote(BigDecimal goods,BigDecimal fees,String fulfillmentType,Long couponId,long requestedPoints,boolean useBalance);

    /** 在订单创建时冻结所选会员资产。 */
    void reserve(Orders o,Quote q);

    /** 支付成功后结转订单冻结的会员资产。 */
    void paid(Orders o);

    /** 释放未完成支付的订单占用的会员资产。 */
    void release(Orders o);

    /** 完成订单时登记消费并发放积分。 */
    void complete(Orders o);

    /** 按原付款构成返还会员资产并冲回奖励积分。 */
    void refund(Orders o);
}
