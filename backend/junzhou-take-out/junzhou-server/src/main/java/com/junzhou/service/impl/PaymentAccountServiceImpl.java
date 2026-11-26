package com.junzhou.service.impl;

import com.junzhou.context.RequestScope;
import com.junzhou.entity.*;
import com.junzhou.mapper.PaymentAccountMapper;
import com.junzhou.payment.VerifiedNotification;
import com.junzhou.properties.WeChatProperties;
import com.junzhou.service.PaymentAccountService;
import com.junzhou.utils.WeChatPayUtil;
import org.springframework.stereotype.Service;

@Service
public class PaymentAccountServiceImpl implements PaymentAccountService {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.junzhou.payment.MockPaymentGateway mock;
    private final PaymentAccountMapper mapper;
    private final WeChatProperties configuration;
    private final WeChatPayUtil legacyProvider;
    /** 初始化服务及其依赖。 */
    public PaymentAccountServiceImpl(PaymentAccountMapper mapper,WeChatProperties configuration,WeChatPayUtil legacyProvider) {
        this.mapper=mapper; this.configuration=configuration; this.legacyProvider=legacyProvider;
    }
    /** 取得当前门店绑定的支付账户编号。 */
    @Override public String currentAccountId() {
        PaymentAccount account=mapper.current();
        if(mock==null || !mock.enabled()) validate(account);
        else if(account==null) throw new IllegalStateException("Store payment account is missing");
        return account.getId();
    }
    /** 取得新订单应使用的支付渠道。 */
    @Override public String channelForNewOrders() { return mock==null ? "WECHAT" : mock.newOrderChannel(); }
    /** 读取订单原支付账户的商户配置并校验归属。 */
    @Override public WeChatProperties properties(Orders order) {
        if(order==null || order.getPaymentAccountId()==null) throw new IllegalStateException("Order has no payment account");
        PaymentAccount account=mapper.find(order.getPaymentAccountId());
        if(account==null || !RequestScope.requireTenantId().equals(account.getTenantId())
                || !RequestScope.requireStoreId().equals(account.getStoreId())
                || !account.getTenantId().equals(order.getTenantId()) || !account.getStoreId().equals(order.getStoreId()))
            throw new SecurityException("Payment account ownership mismatch");
        if("MOCK".equals(order.getPaymentChannel())) {
            if(mock==null || !mock.enabled()) throw new SecurityException("Mock payment is disabled");
            return com.junzhou.payment.MockPaymentGateway.identity();
        }
        return validate(account);
    }
    /** 按订单的支付渠道和账户创建支付客户端。 */
    @Override public WeChatPayUtil provider(Orders order) {
        WeChatProperties properties=properties(order);
        if("MOCK".equals(order.getPaymentChannel())) return com.junzhou.payment.MockPaymentGateway.provider(mock,order.getId());
        return "legacy".equals(order.getPaymentAccountId()) ? legacyProvider : new WeChatPayUtil(properties);
    }
    /** 根据已验签通知及其支付账户定位订单。 */
    @Override public Orders locate(VerifiedNotification notice) {
        Orders order=mapper.locate(notice.getResource().getString("out_trade_no"),notice.getPaymentAccountId());
        if(order==null) throw new SecurityException("Notification account does not own order");
        return order;
    }
    /** 核对支付账户与运行配置中的商户和应用标识。 */
    private WeChatProperties validate(PaymentAccount account) {
        if(account==null) throw new IllegalStateException("Store payment account is missing");
        WeChatProperties properties="legacy".equals(account.getId()) ? configuration : configuration.getAccounts().get(account.getId());
        if(properties==null || account.getMchid()==null || account.getAppid()==null
                || !account.getMchid().equals(properties.getMchid()) || !account.getAppid().equals(properties.getAppid()))
            throw new IllegalStateException("Payment account identity changed or configuration missing");
        return properties;
    }
}
