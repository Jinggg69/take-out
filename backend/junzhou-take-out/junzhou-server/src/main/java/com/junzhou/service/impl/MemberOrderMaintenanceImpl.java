package com.junzhou.service.impl;

import com.junzhou.service.MemberOrderMaintenance;
import com.junzhou.entity.Orders;
import com.junzhou.mapper.OrderMapper;
import com.junzhou.mapper.OrderMaintenanceMapper;
import com.junzhou.membership.MembershipCheckoutService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
/** Execute lifecycle changes and account effects under one order lock and transaction. */
@Service("memberOrderMaintenance")
public class MemberOrderMaintenanceImpl implements MemberOrderMaintenance {
 private final OrderMapper orders;private final OrderMaintenanceMapper maintenance;private final MembershipCheckoutService members;
 /** 初始化服务及其依赖。 */
 public MemberOrderMaintenanceImpl(OrderMapper orders,OrderMaintenanceMapper maintenance,MembershipCheckoutService members){this.orders=orders;this.maintenance=maintenance;this.members=members;}
 /** 处理订单会员资产状态的补偿任务。 */
 @Override
 @Transactional public void process(Long id,boolean timeout,LocalDateTime cutoff,LocalDateTime now){
  Orders order=orders.getByIdForUpdate(id);if(order==null)return;
  int changed=timeout?maintenance.cancelOrderBefore(id,cutoff,now):maintenance.completeOrderBefore(id,cutoff,now);
  if(changed==1){if(timeout)members.release(order);else members.complete(order);}
 }
}
