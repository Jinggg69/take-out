package com.junzhou.membership;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 会员域内结算、赠分和报表查询共享的内部操作。 */
interface MembershipOperations extends MembershipService {
    /** 提供会员域内部使用的数据库访问对象。 */
    JdbcTemplate jdbc();

    /** 将金额精确转换为分。 */
    static long fen(Object v){try{return new BigDecimal(String.valueOf(v)).movePointRight(2).longValueExact();}catch(Exception e){throw new IllegalArgumentException("金额必须精确到分");}}

    /** 将整数分换算为元。 */
    static BigDecimal yuan(long v){return BigDecimal.valueOf(v,2);}

    /** 从记录读取整数值，缺失时返回零。 */
    static long n(Map<String,Object> m,String k){Object v=m.get(k);return v==null?0:Long.parseLong(v.toString());}

    /** 从记录读取文本值，缺失时返回空字符串。 */
    static String s(Map<String,Object> m,String k){Object v=m.get(k);return v==null?"":v.toString();}

    /** 读取已存在的字段，缺失时返回默认值。 */
    static Object val(Map<String,Object> m,String k,Object d){return m.containsKey(k)?m.get(k):d;}

    /** 获取当前会员操作所属的租户。 */
    long tenant();

    /** 获取当前会员操作所属的门店。 */
    long store();

    /** 确定当前会员资产对应的支付环境。 */
    String env();

    /** 将会员业务快照序列化为 JSON。 */
    String encode(Object o);

    /** 将会员业务快照解析为键值记录。 */
    Map<String,Object> decode(String x);

    /** 执行带参数的会员查询并返回记录列表。 */
    List<Map<String,Object>> rows(String sql,Object...a);

    /** 执行带参数查询并读取首条记录。 */
    Map<String,Object> one(String sql,Object...a);

    /** 插入会员业务记录并返回生成的主键。 */
    long insert(String sql,Object...a);

    /** 确认会员已开通且处于启用状态。 */
    void active(Map<String,Object> m);

    /** 读取当前用户在本租户下的会员资料。 */
    Map<String,Object> own();

    /** 读取指定会员，并按需锁定记录。 */
    Map<String,Object> member(long id,boolean lock);

    /** 读取或初始化指定支付环境中的会员资产账户。 */
    Map<String,Object> account(long id,String e,boolean lock);

    /** 读取当前租户的会员积分规则。 */
    Map<String,Object> rules();

    /** 把数据库列名转换为接口字段名。 */
    Map<String,Object> camel(Map<String,Object> r);

    /** 执行计数和分页查询并映射返回记录。 */
    Map<String,Object> queryPage(String select,String where,String sort,List<Object>a,Map<String,String>q,java.util.function.Function<Map<String,Object>,Map<String,Object>> map);

    /** 更新会员资产并登记相应流水。 */
    void ledger(long id,String e,String asset,long delta,String key,String reason,long st);

    /** 登记会员积分变动，入账前处理已有积分欠账。 */
    void creditPoints(long id,String e,long amount,String key,long st);

    /** 登记会员积分变动，入账前处理已有积分欠账。 */
    void creditPoints(long id,String e,long amount,String key,String reason,long st);

    /** 将优惠券模板或快照转换为展示字段。 */
    Map<String,Object> couponDisplay(Map<String,Object>r);

    /** 判断优惠券是否已超过有效时间。 */
    boolean expired(Map<String,Object>coupon);

    /** 按归属校验并读取充值订单，按需锁定记录。 */
    Map<String,Object> ownedRecharge(long id,boolean admin);
}
