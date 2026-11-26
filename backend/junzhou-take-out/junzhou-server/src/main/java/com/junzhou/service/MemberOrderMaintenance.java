package com.junzhou.service;

import java.time.LocalDateTime;

public interface MemberOrderMaintenance {
    /** 处理订单会员资产状态的补偿任务。 */
    void process(Long id,boolean timeout,LocalDateTime cutoff,LocalDateTime now);
}
