package com.junzhou.service;

import org.springframework.transaction.support.*;

public interface WalletOrderPaymentService {
    /** 幂等处理仅使用会员钱包支付的订单。 */
    void pay(Long id);
}
