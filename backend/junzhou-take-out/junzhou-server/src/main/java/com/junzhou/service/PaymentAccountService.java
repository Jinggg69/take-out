package com.junzhou.service;

import com.junzhou.entity.Orders;
import com.junzhou.properties.WeChatProperties;
import com.junzhou.utils.WeChatPayUtil;
import com.junzhou.payment.VerifiedNotification;

public interface PaymentAccountService {
    /**
     * 取得当前门店绑定的支付账户编号。
     *
     * Return the current store's configured account ID for a new order.
     * @return immutable account ID
     * @throws IllegalStateException if account configuration is missing or inconsistent
     */
    String currentAccountId();
    /** 取得新订单应使用的支付渠道。 */
    default String channelForNewOrders() { return "WECHAT"; }
    /**
     * 读取订单原支付账户的商户配置并校验归属。
     *
     * Resolve and validate the original account under the current order scope.
     * @param order persisted order carrying its original ownership and account
     * @return matching deployment credentials
     * @throws SecurityException if ownership differs from the current scope
     * @throws IllegalStateException if the original configuration is unavailable or changed
     */
    WeChatProperties properties(Orders order);
    /**
     * 按订单的支付渠道和账户创建支付客户端。
     *
     * Resolve a provider using the order's original account without fallback.
     * @param order persisted order to pay, query, close or refund
     * @return provider authenticated with that account
     * @throws SecurityException if account ownership differs from the order scope
     * @throws IllegalStateException if the original credentials are unavailable
     */
    WeChatPayUtil provider(Orders order);
    /**
     * 根据已验签通知及其支付账户定位订单。
     *
     * Locate ownership using a verified account and order number.
     * @param notice cryptographically verified and decrypted notification
     * @return matching persisted order, to establish system scope before business processing
     * @throws SecurityException if the account does not own the order
     */
    Orders locate(VerifiedNotification notice);
}
