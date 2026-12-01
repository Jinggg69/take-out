package com.junzhou.membership;

import static com.junzhou.membership.MembershipOperations.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.junzhou.context.RequestScope;
import com.junzhou.service.PaymentAccountService;
import com.junzhou.service.RbacService;
import com.junzhou.security.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Tenant-scoped membership commands. All asset changes go through locked accounts and append-only ledger. */
@Service("membershipService")
public class MembershipServiceImpl implements MembershipOperations {
 @org.springframework.beans.factory.annotation.Autowired com.junzhou.payment.PaymentChannelSettings channelSettings;
 private final JdbcTemplate db; private final ObjectMapper json; private final PaymentAccountService payments; private final RbacService rbac;
 /** 初始化服务及其依赖。 */
 public MembershipServiceImpl(JdbcTemplate db,ObjectMapper json,PaymentAccountService payments,RbacService rbac){this.db=db;this.json=json;this.payments=payments;this.rbac=rbac;}
 /** 提供会员域内部使用的数据库访问对象。 */
 @Override
 public JdbcTemplate jdbc(){return db;}
 /** 获取当前会员操作所属的租户。 */
 @Override
 public long tenant(){return RequestScope.requireTenantId();}
 /** 获取当前会员操作所属的门店。 */
 @Override
 public long store(){return RequestScope.requireStoreId();}
 /** 确定当前会员资产对应的支付环境。 */
 @Override
 public String env(){return "MOCK".equals(payments.channelForNewOrders())?"MOCK":"WECHAT";}
 /** 将会员业务快照序列化为 JSON。 */
 @Override
 public String encode(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalArgumentException(e);}}
 /** 将会员业务快照解析为键值记录。 */
 @Override
 public Map<String,Object> decode(String x){try{return json.readValue(x,Map.class);}catch(Exception e){throw new IllegalStateException(e);}}
 /** 执行带参数的会员查询并返回记录列表。 */
 @Override
 public List<Map<String,Object>> rows(String sql,Object...a){return db.queryForList(sql,a);}
 /** 执行带参数查询并读取首条记录。 */
 @Override
 public Map<String,Object> one(String sql,Object...a){List<Map<String,Object>> r=rows(sql,a);return r.isEmpty()?null:r.get(0);}
 /** 插入会员业务记录并返回生成的主键。 */
 @Override
 public long insert(String sql,Object...a){GeneratedKeyHolder k=new GeneratedKeyHolder();db.update(c->{PreparedStatement p=c.prepareStatement(sql,new String[]{"id"});for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);return p;},k);return k.getKey().longValue();}
 /** 确认会员已开通且处于启用状态。 */
 @Override
 public void active(Map<String,Object> m){if(m==null||n(m,"status")!=1)throw new IllegalArgumentException("会员未开通或已禁用");}
 /** 读取当前用户在本租户下的会员资料。 */
 @Override
 public Map<String,Object> own(){return one("select * from member where tenant_id=? and user_id=?",tenant(),RequestScope.requireUserId());}
 /** 读取指定会员，并按需锁定记录。 */
 @Override
 public Map<String,Object> member(long id,boolean lock){Map<String,Object> m=one("select * from member where tenant_id=? and id=?"+(lock?" for update":""),tenant(),id);if(m==null)throw new IllegalArgumentException("会员不存在");return m;}
 /** 读取或初始化指定支付环境中的会员资产账户。 */
 @Override
 public Map<String,Object> account(long id,String e,boolean lock){Map<String,Object> w=one("select * from member_wallet where tenant_id=? and member_id=? and environment=?"+(lock?" for update":""),tenant(),id,e);if(w==null&&lock){db.update("insert into member_wallet(tenant_id,member_id,environment) values(?,?,?)",tenant(),id,e);return account(id,e,true);}return w==null?new HashMap<>():w;}
 /** 读取当前租户的会员积分规则。 */
 @Override
 public Map<String,Object> rules(){Map<String,Object> r=one("select * from member_rule where tenant_id=?",tenant());if(r==null){r=new HashMap<>();r.put("earn_per_yuan",1);r.put("points_per_yuan",100);r.put("max_deduction_percent",10);r.put("allow_coupon_with_points",1);r.put("allow_coupon_with_level",0);r.put("version",0);}return r;}
 /** 把数据库列名转换为接口字段名。 */
 @Override
 public Map<String,Object> camel(Map<String,Object> r){Map<String,Object> out=new LinkedHashMap<>();r.forEach((k,v)->{StringBuilder b=new StringBuilder();boolean up=false;for(char c:k.toLowerCase(Locale.ROOT).toCharArray()){if(c=='_'){up=true;continue;}b.append(up?Character.toUpperCase(c):c);up=false;}String key=b.toString();if((key.equals("id")||key.endsWith("Id"))&&v!=null)v=v.toString();if(v instanceof Timestamp)v=((Timestamp)v).toLocalDateTime().toString();out.put(key,v);});return out;}
 /** 组装会员展示字段并按权限控制资产信息。 */
 Map<String,Object> displayMember(Map<String,Object> m,boolean assets){Map<String,Object> o=camel(m);long id=n(m,"id");Map<String,Object> envAccount=account(id,env(),false);Object effectiveLevel=envAccount.get("level_id")!=null?envAccount.get("level_id"):m.get("level_id");o.put("levelId",effectiveLevel==null?null:effectiveLevel.toString());Map<String,Object> l=one("select name from member_level where tenant_id=? and id=?",tenant(),effectiveLevel);o.put("levelName",l==null?"普通会员":s(l,"name"));Map<String,Object> st=one("select name from store where tenant_id=? and id=?",tenant(),m.get("store_id"));o.put("storeName",st==null?"":s(st,"name"));List<Map<String,Object>> tags=rows("select t.id,t.name from member_tag t join member_tag_relation r on r.tenant_id=t.tenant_id and r.tag_id=t.id where r.tenant_id=? and r.member_id=?",tenant(),id);List<String> ids=new ArrayList<>(),names=new ArrayList<>();tags.forEach(t->{ids.add(s(t,"id"));names.add(s(t,"name"));});o.put("tagIds",ids);o.put("tagNames",names);if(assets){Map<String,Object>w=account(id,env(),false);o.put("points",n(w,"points")-n(w,"points_held"));o.put("principalBalance",yuan(n(w,"principal")-n(w,"principal_held")));o.put("giftBalance",yuan(n(w,"gift")-n(w,"gift_held")));o.put("balance",yuan(n(w,"principal")+n(w,"gift")-n(w,"principal_held")-n(w,"gift_held")));o.put("totalSpent",yuan(n(w,"total_spent")));o.put("orderCount",n(w,"order_count"));}else{o.remove("totalSpent");o.remove("orderCount");String p=s(m,"phone");o.put("phone",p.length()>6?p.substring(0,3)+"****"+p.substring(p.length()-4):"***");}return o;}
 /** 读取当前用户的会员资料和权益配置。 */
 @Override
 public Map<String,Object> profile(){RequestScope.requireUserId();Map<String,Object> out=new LinkedHashMap<>(),m=own();out.put("joined",m!=null);if(m!=null)out.put("member",displayMember(m,true));out.put("settings",settings());out.put("simulation","MOCK".equals(env()));return out;}
 /** 读取前端所需的会员积分抵扣和叠加规则。 */
 @Override
 public Map<String,Object> settings(){Map<String,Object> o=camel(rules());o.put("allowCouponWithPoints",n(rules(),"allow_coupon_with_points")==1);o.put("allowCouponWithLevel",n(rules(),"allow_coupon_with_level")==1);return o;}
 /** 为当前用户开通会员。 */
 @Override
 @Transactional public Map<String,Object> join(Map<String,Object>b){RequestScope.requireUserId();if(own()==null)createMember(b,RequestScope.requireUserId());return profile();}
 /** 确保当前租户的默认会员配置已存在。 */
 void defaults(){if(scalar("select count(*) from member_level where tenant_id=?",tenant())==0){db.queryForObject("select id from tenant where id=? for update",Long.class,tenant());if(scalar("select count(*) from member_level where tenant_id=?",tenant())==0){db.update("insert into member_level(tenant_id,name,threshold) values(?,'普通会员',0),(?,'银卡',50000),(?,'金卡',200000)",tenant(),tenant(),tenant());}}}
 /** 读取会员查询返回的单个数值。 */
 long scalar(String sql,Object...a){Long x=db.queryForObject(sql,Long.class,a);return x==null?0:x;}
 /** 创建会员主记录及其门店关联。 */
 long createMember(Map<String,Object>b,Long user){defaults();long id=insert("insert into member(tenant_id,user_id,store_id,member_no,name,phone,birthday,remark) values(?,?,?,?,?,?,?,?)",tenant(),user,store(),"M"+UUID.randomUUID().toString().replace("-",""),val(b,"name",""),val(b,"phone",""),b.get("birthday"),val(b,"remark",""));db.update("insert into member_store(tenant_id,member_id,store_id) values(?,?,?)",tenant(),id,store());setTags(id,b);Map<String,Object> basic=one("select id from member_level where tenant_id=? and status=1 and threshold=0 order by id limit 1",tenant());db.update("update member set level_id=? where tenant_id=? and id=?",basic==null?null:basic.get("id"),tenant(),id);if(user==null&&b.get("levelId")!=null){if(one("select id from member_level where tenant_id=? and id=?",tenant(),b.get("levelId"))==null)throw new IllegalArgumentException("等级不存在");account(id,env(),true);db.update("update member_wallet set level_id=? where tenant_id=? and member_id=? and environment=?",b.get("levelId"),tenant(),id,env());}return id;}
 /** 更新指定会员的标签关联。 */
 void setTags(long id,Map<String,Object>b){if(!b.containsKey("tagIds"))return;db.update("delete from member_tag_relation where tenant_id=? and member_id=?",tenant(),id);for(Object tag:(List<?>)b.get("tagIds")){if(one("select id from member_tag where tenant_id=? and id=?",tenant(),tag)==null)throw new IllegalArgumentException("标签不存在");db.update("insert into member_tag_relation values(?,?,?)",tenant(),id,tag);}}
 /** 更新管理端可编辑的会员资料。 */
 @Override
 @Transactional public void update(long id,Map<String,Object>b){member(id,true);if(!b.containsKey("version"))throw new IllegalArgumentException("缺少版本号");if(b.get("levelId")!=null&&one("select id from member_level where tenant_id=? and id=?",tenant(),b.get("levelId"))==null)throw new IllegalArgumentException("等级不存在");int c=db.update("update member set name=?,phone=?,birthday=?,remark=?,level_id=?,version=version+1 where tenant_id=? and id=? and version=?",val(b,"name",""),val(b,"phone",""),b.get("birthday"),val(b,"remark",""),member(id,false).get("level_id"),tenant(),id,b.get("version"));if(c!=1)throw new IllegalArgumentException("资料已更新，请刷新");setTags(id,b);if(b.containsKey("levelId")){account(id,env(),true);db.update("update member_wallet set level_id=? where tenant_id=? and member_id=? and environment=?",b.get("levelId"),tenant(),id,env());}}
 /** 更新当前用户自己的会员资料。 */
 @Override
 @Transactional public void updateOwn(Map<String,Object>b){Map<String,Object>m=own();active(m);Map<String,Object> safe=new HashMap<>();for(String k:Arrays.asList("name","phone","birthday","version"))if(b.containsKey(k))safe.put(k,b.get(k));safe.put("remark",m.get("remark"));update(n(m,"id"),safe);}
 /** 校验管理端的操作权限和权限范围。 */
 @Override
 public void admin(PermissionAction p,boolean wide){RequestScope.requireEmployeeTenantId();rbac.require(p);if(wide){AuthorizationSnapshot a=RbacRequestContext.current();if(a==null||!a.tenantWide(p))throw new SecurityException("需要商户全门店权限");}}
 /** 判断当前操作是否具备租户级数据访问范围。 */
 boolean wide(){AuthorizationSnapshot a=RbacRequestContext.current();return a!=null&&a.tenantWide(PermissionAction.MEMBER_READ);}
 /** 获取当前员工可读取会员资料的门店集合。 */
 Set<Long> readableStores(){AuthorizationSnapshot a=RbacRequestContext.current();Set<Long> ids=new TreeSet<>();if(a!=null)for(Long id:RequestScope.current().getAllowedStoreIds())if(a.permits(id,PermissionAction.MEMBER_READ))ids.add(id);return ids;}
 /** 校验当前员工能否访问指定会员。 */
 void visible(long id){if(wide())return;Set<Long> stores=readableStores();boolean visible=false;for(long st:stores)if(one("select member_id from member_store where tenant_id=? and member_id=? and store_id=?",tenant(),id,st)!=null)visible=true;if(!visible)throw new SecurityException("会员不在授权门店范围");}
 /** 按当前员工可访问范围分页查询会员。 */
 @Override
 public Map<String,Object> pageMembers(Map<String,String>q){admin(PermissionAction.MEMBER_READ,false);StringBuilder where=new StringBuilder(" from member m left join member_wallet mw on mw.tenant_id=m.tenant_id and mw.member_id=m.id and mw.environment=? where m.tenant_id=?");List<Object>a=new ArrayList<>();a.add(env());a.add(tenant());if(!wide()){Set<Long> stores=readableStores();if(stores.isEmpty())return page(Collections.emptyList(),q);where.append(" and exists(select 1 from member_store ms where ms.tenant_id=m.tenant_id and ms.member_id=m.id and ms.store_id in (").append(String.join(",",Collections.nCopies(stores.size(),"?"))).append("))");a.addAll(stores);}filter(where,a,q,"status","m.status");filter(where,a,q,"levelId","COALESCE(mw.level_id,m.level_id)");if(has(q,"tagId")){where.append(" and exists(select 1 from member_tag_relation tr where tr.tenant_id=m.tenant_id and tr.member_id=m.id and tr.tag_id=?)");a.add(q.get("tagId"));}if(has(q,"keyword")){where.append(" and (m.name like ? or m.phone like ? or m.member_no like ?)");for(int i=0;i<3;i++)a.add("%"+q.get("keyword")+"%");}dateFilters(where,a,q,"m.create_time");return queryPage("select m.*",where.toString()," order by m.id desc",a,q,m->displayMember(m,wide()));}
 /** 判断查询参数是否提供了非空值。 */
 boolean has(Map<String,String>q,String k){return q.containsKey(k)&&!q.get(k).isEmpty();}
 /** 将有值的筛选条件追加到参数化查询。 */
 void filter(StringBuilder w,List<Object>a,Map<String,String>q,String key,String column){if(has(q,key)){w.append(" and ").append(column).append("=?");a.add(q.get(key));}}
 /** 将开始日期和结束日期应用于会员查询。 */
 void dateFilters(StringBuilder w,List<Object>a,Map<String,String>q,String column){if(has(q,"startDate")){w.append(" and ").append(column).append(">=?");a.add(parseDate(q.get("startDate"),false));}if(has(q,"endDate")){w.append(" and ").append(column).append("<?");a.add(parseDate(q.get("endDate"),true));}}
 /** 将客户端日期解析为查询使用的时间值。 */
 String parseDate(String value,boolean end){try{if(value.length()==10)return LocalDate.parse(value).plusDays(end?1:0).atStartOfDay().toString();return LocalDateTime.parse(value.replace(' ','T')).plusSeconds(end?1:0).toString();}catch(java.time.format.DateTimeParseException ex){throw new IllegalArgumentException("日期格式无效");}}
 /** 执行计数和分页查询并映射返回记录。 */
 @Override
 public Map<String,Object> queryPage(String select,String where,String sort,List<Object>a,Map<String,String>q,java.util.function.Function<Map<String,Object>,Map<String,Object>> map){long total=scalar("select count(*)"+where,a.toArray());int p=Math.max(1,Integer.parseInt(q.getOrDefault("page","1"))),z=Math.min(100,Math.max(1,Integer.parseInt(q.getOrDefault("pageSize","20"))));List<Object>args=new ArrayList<>(a);args.add(z);args.add((long)(p-1)*z);List<Map<String,Object>> records=new ArrayList<>();for(Map<String,Object> row:rows(select+where+sort+" limit ? offset ?",args.toArray()))records.add(map.apply(row));Map<String,Object>out=new LinkedHashMap<>();out.put("records",records);out.put("total",total);return out;}
 /** 将已有记录整理为分页结果。 */
 Map<String,Object> page(List<Map<String,Object>> list,Map<String,String>q){int p=Math.max(1,Integer.parseInt(q.getOrDefault("page","1"))),z=Math.min(100,Math.max(1,Integer.parseInt(q.getOrDefault("pageSize","20"))));Map<String,Object>r=new HashMap<>();r.put("total",list.size());r.put("records",list.subList(Math.min(list.size(),(p-1)*z),Math.min(list.size(),p*z)));return r;}
 /** 读取会员资料及当前员工有权查看的历史明细。 */
 @Override
 public Map<String,Object> detail(long id){admin(PermissionAction.MEMBER_READ,false);visible(id);Map<String,Object>o=new HashMap<>();o.put("member",displayMember(member(id,false),wide()));Map<String,String> q=new HashMap<>();q.put("pageSize","100");o.put("orders",history(id,"orders",q).get("records"));o.put("points",wide()?history(id,"points",q).get("records"):Collections.emptyList());o.put("wallet",wide()?history(id,"wallet",q).get("records"):Collections.emptyList());o.put("coupons",wide()?history(id,"coupons",q).get("records"):Collections.emptyList());return o;}
 /** 读取已处理过的幂等请求结果并核对请求参数。 */
 boolean replay(String key,Object payload){String p=encode(payload);Map<String,Object>r=one("select * from member_operation_log where tenant_id=? and environment=? and operation_key=? for update",tenant(),env(),key);if(r!=null){if(!p.equals(s(r,"payload")))throw new IllegalArgumentException("相同请求号的参数不一致");return true;}db.update("insert into member_operation_log(tenant_id,environment,operation_key,payload) values(?,?,?,?)",tenant(),env(),key,p);return false;}
 /** 解析并校验会员操作的幂等请求编号。 */
 String request(Map<String,Object>b){String r=s(b,"requestId");if(r.isEmpty()||r.length()>80)throw new IllegalArgumentException("需要有效requestId");return r;}
 /** 更新会员资产并登记相应流水。 */
 @Override
 public void ledger(long id,String e,String asset,long delta,String key,String reason,long st){Map<String,Object>w=account(id,e,true);String col=asset.toLowerCase(Locale.ROOT);if(!Arrays.asList("points","points_debt","principal","gift").contains(col))throw new IllegalArgumentException("资产类型错误");long before=n(w,col),after=Math.addExact(before,delta);if(after< n(w,col+"_held"))throw new IllegalArgumentException("可用资产不足");db.update("update member_wallet set "+col+"=? where tenant_id=? and member_id=? and environment=?",after,tenant(),id,e);db.update("insert into member_asset_ledger(tenant_id,member_id,store_id,environment,asset,delta,before_amount,after_amount,business_key,reason,operator_id) values(?,?,?,?,?,?,?,?,?,?,?)",tenant(),id,st,e,asset,delta,before,after,key,reason,RequestScope.current().getEmployeeId());}
 /** 登记会员积分变动，入账前处理已有积分欠账。 */
 @Override
 public void creditPoints(long id,String e,long amount,String key,long st){creditPoints(id,e,amount,key,"消费积分",st);}
 /** 登记会员积分变动，入账前处理已有积分欠账。 */
 @Override
 public void creditPoints(long id,String e,long amount,String key,String reason,long st){Map<String,Object>w=account(id,e,true);long debt=n(w,"points_debt"),repay=Math.min(debt,amount);if(repay>0)ledger(id,e,"POINTS_DEBT",-repay,key+":debt","后续积分冲抵待扣",st);ledger(id,e,"POINTS",amount-repay,key,reason,st);}
 /** 按管理端请求调整会员积分或余额。 */
 @Override
 @Transactional public void adjust(long id,Map<String,Object>b,boolean points){admin(points?PermissionAction.MEMBER_POINT:PermissionAction.MEMBER_BALANCE,true);member(id,true);String reason=s(b,"reason").trim();if(reason.isEmpty())throw new IllegalArgumentException("必须填写原因");String key="adjust:"+id+":"+(points?"point:":"balance:")+request(b);if(replay(key,new TreeMap<>(b)))return;long delta=points?n(b,"delta"):fen(b.get("amount"));if(delta==0)throw new IllegalArgumentException("调整值不能为0");String e=env();account(id,e,true);if(points){if(delta>0)creditPoints(id,e,delta,key,reason,store());else ledger(id,e,"POINTS",delta,key,reason,store());}else{if(delta>0){insert("insert into member_recharge_order(tenant_id,member_id,store_id,environment,number,amount,gift_amount,status,principal_remaining) values(?,?,?,?,?,?,0,'MANUAL',?)",tenant(),id,store(),e,"A"+UUID.randomUUID(),delta,delta);ledger(id,e,"PRINCIPAL",delta,key,reason,store());}else{consumeBatches(id,e,-delta,key);ledger(id,e,"PRINCIPAL",delta,key,reason,store());}}}
 /** 按充值批次扣减会员余额。 */
 void consumeBatches(long id,String e,long amount,String key){long remain=amount;for(Map<String,Object>r:rows("select * from member_recharge_order where tenant_id=? and member_id=? and environment=? and status in ('SUCCESS','MANUAL') order by id for update",tenant(),id,e)){long use=Math.min(remain,n(r,"principal_remaining")-n(r,"principal_held"));if(use>0)db.update("update member_recharge_order set principal_remaining=principal_remaining-? where tenant_id=? and id=?",use,tenant(),r.get("id"));remain-=use;}if(remain!=0)throw new IllegalArgumentException("本金批次不足");}
 /** 按类型分页读取指定会员的历史记录。 */
 @Override
 public Map<String,Object> history(long id,String type,Map<String,String>q){member(id,false);return readHistory(id,type,q);}
 /** 读取当前用户自己的会员历史记录。 */
 @Override
 public Map<String,Object> ownHistory(String type,Map<String,String>q){Map<String,Object>m=own();if(m==null)return page(new ArrayList<>(),q);return history(n(m,"id"),type,q);}
 /** 授权后读取管理端可见的会员历史记录。 */
 @Override
 public Map<String,Object> adminHistory(String type,Map<String,String>q){admin(PermissionAction.MEMBER_READ,true);Long id=has(q,"memberId")?Long.parseLong(q.get("memberId")):null;if(id!=null)member(id,false);return readHistory(id,type,q);}
 /** 根据记录类型选择会员历史查询。 */
 Map<String,Object> readHistory(Long id,String type,Map<String,String>q){String table="orders".equals(type)?"orders":"coupons".equals(type)?"member_coupon":"recharges".equals(type)?"member_recharge_order":"member_asset_ledger";boolean order="orders".equals(type),coupon="coupons".equals(type),recharge="recharges".equals(type);StringBuilder w=new StringBuilder(" from "+table+" h join member m on m.tenant_id=h.tenant_id and "+(order?"m.user_id=h.user_id":"m.id=h.member_id")+" where h.tenant_id=?");List<Object>a=new ArrayList<>();a.add(tenant());if(id!=null){w.append(" and m.id=?");a.add(id);}if(!order){w.append(" and h.environment=?");a.add(env());}if(!order&&!coupon&&!recharge)w.append(" and h.asset "+("points".equals(type)?"in":"not in")+" ('POINTS','POINTS_DEBT')");if(order&&RequestScope.current().getEmployeeId()!=null&&!wide()){Set<Long> ids=readableStores();if(ids.isEmpty())return page(Collections.emptyList(),q);w.append(" and h.store_id in (").append(String.join(",",Collections.nCopies(ids.size(),"?"))).append(")");a.addAll(ids);}if(has(q,"keyword")){w.append(" and (m.name like ? or m.member_no like ? or m.phone like ?)");for(int i=0;i<3;i++)a.add("%"+q.get("keyword")+"%");}dateFilters(w,a,q,order?"h.order_time":"h.create_time");if(coupon&&has(q,"status")){String status=q.get("status");if("EXPIRED".equals(status))w.append(" and (h.status='EXPIRED' or (h.status='AVAILABLE' and cast(JSON_UNQUOTE(JSON_EXTRACT(h.snapshot,'$.endTime')) as datetime)<CURRENT_TIMESTAMP))");else if("AVAILABLE".equals(status))w.append(" and h.status='AVAILABLE' and cast(JSON_UNQUOTE(JSON_EXTRACT(h.snapshot,'$.endTime')) as datetime)>=CURRENT_TIMESTAMP");else{w.append(" and h.status=?");a.add(status);}}return queryPage("select h.*,m.member_no,m.name member_name",w.toString()," order by h.id desc",a,q,r->{if(order)return camel(r);if(coupon)return couponDisplay(r);if(recharge)return rechargeDisplay(r);Map<String,Object>o=camel(r);boolean point=s(r,"asset").startsWith("POINTS");o.put("assetType",r.get("asset"));o.put("businessNo",r.get("business_key"));o.put("beforeValue",point?n(r,"before_amount"):yuan(n(r,"before_amount")));o.put("afterValue",point?n(r,"after_amount"):yuan(n(r,"after_amount")));o.put("delta",point?n(r,"delta"):yuan(n(r,"delta")));return o;});}
 /** 将会员充值记录转换为接口展示字段。 */
 Map<String,Object> rechargeDisplay(Map<String,Object>r){Map<String,Object>o=camel(r);o.put("amount",yuan(n(r,"amount")));o.put("giftAmount",yuan(n(r,"gift_amount")));o.put("paymentChannel",s(r,"environment"));o.put("refundEligible","SUCCESS".equals(s(r,"status"))&&n(r,"principal_remaining")==n(r,"amount")&&n(r,"gift_remaining")==n(r,"gift_amount")&&n(r,"principal_held")+n(r,"gift_held")==0);o.put("simulation","MOCK".equals(s(r,"environment")));return o;}
 /** 将优惠券模板或快照转换为展示字段。 */
 @Override
 public Map<String,Object> couponDisplay(Map<String,Object>r){Map<String,Object>o=new LinkedHashMap<>(decode(s(r,"snapshot")));o.remove("tenant_id");o.put("templateId",s(r,"template_id"));o.put("id",s(r,"id"));String status=s(r,"status");if("AVAILABLE".equals(status)&&expired(o))status="EXPIRED";o.put("status",status);return o;}
 /** 判断优惠券是否已超过有效时间。 */
 @Override
 public boolean expired(Map<String,Object>coupon){return LocalDateTime.now().isAfter(LocalDateTime.parse(s(coupon,"endTime").replace(' ','T')));}
 /** 读取指定类别的会员配置信息。 */
 @Override
 public List<Map<String,Object>> config(String kind,boolean user){if(!user)admin("coupons".equals(kind)?PermissionAction.COUPON_READ:PermissionAction.MEMBER_READ,false);String table=configTable(kind);List<Map<String,Object>>out=new ArrayList<>();for(Map<String,Object>r:rows("select * from "+table+" where tenant_id=? order by id",tenant())){if(user&&n(r,"status")!=1)continue;out.add(configDisplay(kind,r));}return out;}
 /** 将受支持的会员配置类型映射到对应表。 */
 String configTable(String kind){switch(kind){case"levels":return"member_level";case"tags":return"member_tag";case"recharge-plans":return"member_recharge_plan";case"coupons":return"coupon_template";default:throw new IllegalArgumentException("未知配置");}}
 /** 格式化会员配置供前端展示。 */
 Map<String,Object> configDisplay(String kind,Map<String,Object>r){Map<String,Object>o=camel(r);if("levels".equals(kind))o.put("threshold",yuan(n(r,"threshold")));if("recharge-plans".equals(kind)){o.put("amount",yuan(n(r,"amount")));o.put("giftAmount",yuan(n(r,"gift_amount")));}if("coupons".equals(kind)){o.put("value","DISCOUNT".equals(s(r,"type"))?n(r,"value"):yuan(n(r,"value")));o.put("minSpend",yuan(n(r,"min_spend")));o.put("maxDiscount",r.get("max_discount")==null?null:yuan(n(r,"max_discount")));try{o.put("storeIds",json.readValue(s(r,"store_ids"),List.class));o.put("fulfillmentTypes",json.readValue(s(r,"fulfillment_types"),List.class));}catch(Exception e){throw new IllegalStateException(e);}}return o;}
 /** 校验表单数值是否在指定范围内。 */
 long bounded(Map<String,Object>b,String k,long def,long min,long max){long v=b.containsKey(k)?n(b,k):def;if(v<min||v>max)throw new IllegalArgumentException(k+"超出范围");return v;}
 /** 校验金额非负并转换为分。 */
 long nonnegativeMoney(Object v){long x=fen(v);if(x<0||x>10000000000L)throw new IllegalArgumentException("金额超出范围");return x;}
 /** 校验并保存指定类型的会员配置。 */
 @Override
 @Transactional public Map<String,Object> saveConfig(String kind,Long id,Map<String,Object>b){admin("coupons".equals(kind)?PermissionAction.COUPON_MANAGE:PermissionAction.MEMBER_MANAGE,true);if("levels".equals(kind))defaults();String table=configTable(kind);LinkedHashMap<String,Object>v=new LinkedHashMap<>();String name=s(b,"name").trim();if(name.isEmpty()||name.length()>100)throw new IllegalArgumentException("请输入名称");v.put("name",name);v.put("status",bounded(b,"status",1,0,1));switch(kind){case"levels":v.put("threshold",nonnegativeMoney(val(b,"threshold",0)));v.put("discount_percent",bounded(b,"discountPercent",100,1,100));break;case"recharge-plans":long amount=nonnegativeMoney(b.get("amount"));if(amount==0)throw new IllegalArgumentException("充值金额必须大于0");v.put("amount",amount);v.put("gift_amount",nonnegativeMoney(val(b,"giftAmount",0)));break;case"coupons":String type=s(b,"type");if(!Arrays.asList("FIXED","DISCOUNT").contains(type))throw new IllegalArgumentException("优惠券类型错误");v.put("type",type);v.put("value","DISCOUNT".equals(type)?bounded(b,"value",100,1,100):nonnegativeMoney(b.get("value")));v.put("min_spend",nonnegativeMoney(val(b,"minSpend",0)));v.put("max_discount",b.get("maxDiscount")==null?null:nonnegativeMoney(b.get("maxDiscount")));LocalDateTime start=LocalDateTime.parse(s(b,"startTime").replace(' ','T')),end=LocalDateTime.parse(s(b,"endTime").replace(' ','T'));if(!end.isAfter(start))throw new IllegalArgumentException("有效期错误");v.put("start_time",Timestamp.valueOf(start));v.put("end_time",Timestamp.valueOf(end));v.put("total_stock",bounded(b,"totalStock",0,0,100000000));v.put("per_member_limit",bounded(b,"perMemberLimit",1,1,100000));v.put("points_cost",bounded(b,"pointsCost",0,0,100000000));List<?> stores=(List<?>)val(b,"storeIds",Collections.emptyList());for(Object st:stores)if(one("select id from store where tenant_id=? and id=?",tenant(),st)==null)throw new IllegalArgumentException("门店不属于当前商户");v.put("store_ids",encode(stores));List<?> types=(List<?>)val(b,"fulfillmentTypes",Collections.emptyList());for(Object ft:types)if(!Arrays.asList("DELIVERY","PICKUP","DINE_IN").contains(ft.toString()))throw new IllegalArgumentException("履约类型错误");v.put("fulfillment_types",encode(types));break;default:break;}
 if(id==null){v.put("tenant_id",tenant());List<String> quoted=new ArrayList<>();v.keySet().forEach(k->quoted.add("`"+k+"`"));String cols=String.join(",",quoted);id=insert("insert into "+table+"("+cols+") values("+String.join(",",Collections.nCopies(v.size(),"?"))+")",v.values().toArray());}else{Map<String,Object>old=one("select * from "+table+" where tenant_id=? and id=? for update",tenant(),id);if(old==null)throw new IllegalArgumentException("配置不存在");if("coupons".equals(kind)&&n(v,"total_stock")<n(old,"issued"))throw new IllegalArgumentException("库存不能小于已发行数量");List<Object>a=new ArrayList<>(v.values());a.add(tenant());a.add(id);a.add(b.get("version"));List<String>sets=new ArrayList<>();v.keySet().forEach(k->sets.add("`"+k+"`=?"));if(db.update("update "+table+" set "+String.join(",",sets)+",version=version+1 where tenant_id=? and id=? and version=?",a.toArray())!=1)throw new IllegalArgumentException("配置已更新，请刷新");}return configDisplay(kind,one("select * from "+table+" where tenant_id=? and id=?",tenant(),id));}
 /** 保存当前租户的会员积分规则。 */
 @Override
 @Transactional public void saveSettings(Map<String,Object>b){admin(PermissionAction.MEMBER_MANAGE,true);Map<String,Object>r=one("select * from member_rule where tenant_id=? for update",tenant());if(r==null)db.update("insert into member_rule(tenant_id) values(?)",tenant());int updated=db.update("update member_rule set earn_per_yuan=?,points_per_yuan=?,max_deduction_percent=?,allow_coupon_with_points=?,allow_coupon_with_level=?,version=version+1 where tenant_id=? and version=?",bounded(b,"earnPerYuan",1,0,10000),bounded(b,"pointsPerYuan",100,1,100000),bounded(b,"maxDeductionPercent",10,0,100),Boolean.parseBoolean(s(b,"allowCouponWithPoints"))?1:0,Boolean.parseBoolean(s(b,"allowCouponWithLevel"))?1:0,tenant(),val(b,"version",0));if(updated!=1)throw new IllegalArgumentException("设置已更新，请刷新");}
 /** 由管理员创建会员档案。 */
 @Override
 @Transactional public Map<String,Object> createAdmin(Map<String,Object>b){admin(PermissionAction.MEMBER_CREATE,true);return displayMember(member(createMember(b,null),false),true);}
 /** 由管理员更新指定会员资料。 */
 @Override
 @Transactional public void updateAdmin(long id,Map<String,Object>b){admin(PermissionAction.MEMBER_UPDATE,true);update(id,b);}
 /** 启用或停用会员。 */
 @Override
 @Transactional public void status(long id,Map<String,Object>b){admin(PermissionAction.MEMBER_STATUS,true);bounded(b,"status",1,0,1);if(db.update("update member set status=?,version=version+1 where tenant_id=? and id=? and version=?",b.get("status"),tenant(),id,b.get("version"))!=1)throw new IllegalArgumentException("资料已更新，请刷新");}
 /** 为当前会员创建充值订单。 */
 @Override
 @Transactional public Map<String,Object> recharge(Map<String,Object>b){channelSettings.requireMock();if(!"MOCK".equals(env()))throw new IllegalArgumentException("充值当前只支持模拟环境");Map<String,Object>m=own();active(m);long mid=n(m,"id");member(mid,true);String key="recharge:"+mid+":"+request(b);if(replay(key,new TreeMap<>(b))){Map<String,Object>op=one("select result_id from member_operation_log where tenant_id=? and environment=? and operation_key=?",tenant(),env(),key);return rechargeDisplay(one("select * from member_recharge_order where tenant_id=? and id=?",tenant(),op.get("result_id")));}Map<String,Object>p=one("select * from member_recharge_plan where tenant_id=? and id=? and status=1",tenant(),b.get("planId"));if(p==null)throw new IllegalArgumentException("套餐已下架");long id=insert("insert into member_recharge_order(tenant_id,member_id,store_id,environment,number,amount,gift_amount,payment_account_id) values(?,?,?,?,?,?,?,?)",tenant(),mid,store(),env(),"R"+UUID.randomUUID().toString().replace("-",""),p.get("amount"),p.get("gift_amount"),payments.currentAccountId());db.update("update member_operation_log set result_id=? where tenant_id=? and environment=? and operation_key=?",id,tenant(),env(),key);return rechargeDisplay(one("select * from member_recharge_order where tenant_id=? and id=?",tenant(),id));}
 /** 按归属校验并读取充值订单，按需锁定记录。 */
 @Override
 public Map<String,Object> ownedRecharge(long id,boolean admin){Map<String,Object>r=one("select * from member_recharge_order where tenant_id=? and id=? and environment=?",tenant(),id,env());if(r==null)throw new IllegalArgumentException("充值记录不存在");if(!admin){Map<String,Object>m=own();if(m==null||n(m,"id")!=n(r,"member_id"))throw new SecurityException("无权访问充值记录");}return r;}
 /** 处理模拟环境中的会员充值结果。 */
 @Override
 @Transactional public Map<String,Object> mockRecharge(long id,Map<String,Object>b){channelSettings.requireMock();if(!"MOCK".equals(env()))throw new SecurityException("仅模拟环境可使用");Map<String,Object>r=ownedRecharge(id,false);long mid=n(r,"member_id");active(member(mid,true));account(mid,env(),true);r=one("select * from member_recharge_order where tenant_id=? and id=? for update",tenant(),id);String outcome=s(b,"outcome");if(!Arrays.asList("SUCCESS","FAIL","CANCEL").contains(outcome))throw new IllegalArgumentException("模拟结果无效");String status=s(r,"status");if(!"PENDING".equals(status)){if(!status.equals(outcome))throw new IllegalArgumentException("充值已结束，结果不一致");return rechargeDisplay(r);}if("SUCCESS".equals(outcome)){ledger(mid,env(),"PRINCIPAL",n(r,"amount"),"recharge:"+id,"模拟充值，不涉及真实资金",n(r,"store_id"));ledger(mid,env(),"GIFT",n(r,"gift_amount"),"recharge:"+id,"模拟充值赠送",n(r,"store_id"));db.update("update member_recharge_order set principal_remaining=amount,gift_remaining=gift_amount where tenant_id=? and id=?",tenant(),id);}db.update("update member_recharge_order set status=? where tenant_id=? and id=?",outcome,tenant(),id);return rechargeDisplay(ownedRecharge(id,false));}
 /** 校验并执行会员充值退款。 */
 @Override
 @Transactional public Map<String,Object> refundRecharge(long id,Map<String,Object>b,boolean admin){if(admin)admin(PermissionAction.MEMBER_REFUND,true);channelSettings.requireMock();if(!"MOCK".equals(env()))throw new IllegalArgumentException("真实充值退款尚未启用");Map<String,Object>r=ownedRecharge(id,admin);long mid=n(r,"member_id");member(mid,true);account(mid,env(),true);r=one("select * from member_recharge_order where tenant_id=? and id=? for update",tenant(),id);String key="rechargeRefund:"+id+":"+request(b);if(replay(key,new TreeMap<>(b)))return rechargeDisplay(r);if(!"SUCCESS".equals(s(r,"status"))||n(r,"principal_remaining")!=n(r,"amount")||n(r,"gift_remaining")!=n(r,"gift_amount")||n(r,"principal_held")!=0||n(r,"gift_held")!=0)throw new IllegalArgumentException("仅完全未使用且未冻结的充值批次可退款");if(s(b,"reason").trim().isEmpty())throw new IllegalArgumentException("请填写退款原因");ledger(mid,env(),"PRINCIPAL",-n(r,"amount"),"rechargeRefund:"+id,s(b,"reason"),n(r,"store_id"));ledger(mid,env(),"GIFT",-n(r,"gift_amount"),"rechargeRefund:"+id,s(b,"reason"),n(r,"store_id"));db.update("update member_recharge_order set status='REFUNDED',principal_remaining=0,gift_remaining=0 where tenant_id=? and id=?",tenant(),id);return rechargeDisplay(ownedRecharge(id,admin));}
 /** 分页查询用户可领取的优惠券模板。 */
 @Override
 public Map<String,Object> center(Map<String,String>q){RequestScope.requireUserId();Map<String,Object>m=own();List<Object>a=new ArrayList<>();a.add(tenant());return queryPage("select t.*"," from coupon_template t where t.tenant_id=? and t.status=1 and t.end_time>CURRENT_TIMESTAMP and t.issued<t.total_stock"," order by t.id desc",a,q,r->{Map<String,Object>o=configDisplay("coupons",r);long claimed=m==null?0:scalar("select count(*) from member_coupon where tenant_id=? and member_id=? and environment=? and template_id=?",tenant(),m.get("id"),env(),r.get("id"));o.put("remaining",n(r,"total_stock")-n(r,"issued"));o.put("claimedCount",claimed);o.put("claimable",m!=null&&n(m,"status")==1&&claimed<n(r,"per_member_limit"));return o;});}
 /** 校验领取条件并为会员发放优惠券。 */
 @Override
 @Transactional public Map<String,Object> claim(long template,Map<String,Object>b,boolean exchange){Map<String,Object>m=own();active(m);return issueOne(n(m,"id"),template,b,exchange,"claim");}
 /** 为单个符合条件的会员创建优惠券记录。 */
 Map<String,Object> issueOne(long mid,long template,Map<String,Object>b,boolean exchange,String source){active(member(mid,true));account(mid,env(),true);String key=source+":"+mid+":"+template+":"+request(b);Map<String,Object>payload=new TreeMap<>(b);payload.put("exchange",exchange);if(replay(key,payload)){Map<String,Object>o=one("select result_id from member_operation_log where tenant_id=? and environment=? and operation_key=?",tenant(),env(),key);return couponDisplay(one("select * from member_coupon where tenant_id=? and id=?",tenant(),o.get("result_id")));}Map<String,Object>t=one("select * from coupon_template where tenant_id=? and id=? for update",tenant(),template);if(t==null||n(t,"status")!=1||n(t,"issued")>=n(t,"total_stock"))throw new IllegalArgumentException("优惠券已下架或库存不足");Map<String,Object>snap=configDisplay("coupons",t);if(expired(snap))throw new IllegalArgumentException("优惠券已过期");long count=db.queryForObject("select count(*) from member_coupon where tenant_id=? and member_id=? and environment=? and template_id=?",Long.class,tenant(),mid,env(),template);if(count>=n(t,"per_member_limit"))throw new IllegalArgumentException("已达到每人限领数量");if(exchange){long cost=n(t,"points_cost");if(cost<=0)throw new IllegalArgumentException("该券不支持积分兑换");ledger(mid,env(),"POINTS",-cost,key,"积分兑换优惠券",store());}else if(!"issue".equals(source)&&n(t,"points_cost")>0)throw new IllegalArgumentException("该券需要积分兑换");long id=insert("insert into member_coupon(tenant_id,member_id,environment,template_id,snapshot) values(?,?,?,?,?)",tenant(),mid,env(),template,encode(snap));db.update("update coupon_template set issued=issued+1 where tenant_id=? and id=?",tenant(),template);db.update("update member_operation_log set result_id=? where tenant_id=? and environment=? and operation_key=?",id,tenant(),env(),key);return couponDisplay(one("select * from member_coupon where tenant_id=? and id=?",tenant(),id));}
 /** 按管理员请求为选定会员发放优惠券。 */
 @Override
 @Transactional public void issue(long template,Map<String,Object>b){admin(PermissionAction.COUPON_ISSUE,true);List<Long>ids=new ArrayList<>();for(Object o:(List<?>)val(b,"memberIds",Collections.emptyList()))ids.add(Long.parseLong(o.toString()));Collections.sort(ids);for(long id:ids){active(member(id,true));account(id,env(),true);}String operation="batchIssue:"+template+":"+request(b);if(replay(operation,new TreeMap<>(b)))return;for(long id:ids)issueOne(id,template,b,false,"issue");}
}
