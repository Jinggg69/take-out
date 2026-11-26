package com.junzhou.service;



public interface MembershipDefaults {
    /** 为新租户初始化会员等级和积分规则。 */
    void initialize(Long tenant);
}
