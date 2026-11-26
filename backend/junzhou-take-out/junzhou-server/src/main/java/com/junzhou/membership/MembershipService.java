package com.junzhou.membership;

import com.junzhou.security.PermissionAction;

import java.util.List;
import java.util.Map;

/** 面向会员业务入口的服务契约。 */
public interface MembershipService {
    /** 校验管理端的操作权限和权限范围。 */
    void admin(PermissionAction p, boolean wide);

    /** 读取当前用户的会员资料和权益配置。 */
    Map<String,Object> profile();

    /** 读取前端所需的会员积分抵扣和叠加规则。 */
    Map<String,Object> settings();

    /** 为当前用户开通会员。 */
    Map<String,Object> join(Map<String,Object>b);

    /** 更新管理端可编辑的会员资料。 */
    void update(long id,Map<String,Object>b);

    /** 更新当前用户自己的会员资料。 */
    void updateOwn(Map<String,Object>b);

    /** 按当前员工可访问范围分页查询会员。 */
    Map<String,Object> pageMembers(Map<String,String>q);

    /** 读取会员资料及当前员工有权查看的历史明细。 */
    Map<String,Object> detail(long id);

    /** 按管理端请求调整会员积分或余额。 */
    void adjust(long id,Map<String,Object>b,boolean points);

    /** 按类型分页读取指定会员的历史记录。 */
    Map<String,Object> history(long id,String type,Map<String,String>q);

    /** 读取当前用户自己的会员历史记录。 */
    Map<String,Object> ownHistory(String type,Map<String,String>q);

    /** 授权后读取管理端可见的会员历史记录。 */
    Map<String,Object> adminHistory(String type,Map<String,String>q);

    /** 读取指定类别的会员配置信息。 */
    List<Map<String,Object>> config(String kind,boolean user);

    /** 校验并保存指定类型的会员配置。 */
    Map<String,Object> saveConfig(String kind,Long id,Map<String,Object>b);

    /** 保存当前租户的会员积分规则。 */
    void saveSettings(Map<String,Object>b);

    /** 由管理员创建会员档案。 */
    Map<String,Object> createAdmin(Map<String,Object>b);

    /** 由管理员更新指定会员资料。 */
    void updateAdmin(long id,Map<String,Object>b);

    /** 启用或停用会员。 */
    void status(long id,Map<String,Object>b);

    /** 为当前会员创建充值订单。 */
    Map<String,Object> recharge(Map<String,Object>b);

    /** 处理模拟环境中的会员充值结果。 */
    Map<String,Object> mockRecharge(long id,Map<String,Object>b);

    /** 校验并执行会员充值退款。 */
    Map<String,Object> refundRecharge(long id,Map<String,Object>b,boolean admin);

    /** 分页查询用户可领取的优惠券模板。 */
    Map<String,Object> center(Map<String,String>q);

    /** 校验领取条件并为会员发放优惠券。 */
    Map<String,Object> claim(long template,Map<String,Object>b,boolean exchange);

    /** 按管理员请求为选定会员发放优惠券。 */
    void issue(long template,Map<String,Object>b);
}
