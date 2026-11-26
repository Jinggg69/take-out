package com.junzhou.service.impl;

import com.junzhou.service.RbacSnapshotLoader;

import com.junzhou.service.RbacService;
import com.junzhou.context.RequestScope;
import com.junzhou.security.*;
import com.junzhou.mapper.RbacMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
@Service public class RbacServiceImpl implements RbacService {
 private final RbacMapper mapper;
 private final RbacSnapshotLoader loader;
 /** 初始化服务及其依赖。 */
 public RbacServiceImpl(RbacMapper mapper){this(mapper,new RbacSnapshotLoaderImpl(mapper));}
 /** 初始化服务及其依赖。 */
 @org.springframework.beans.factory.annotation.Autowired
 public RbacServiceImpl(RbacMapper mapper,RbacSnapshotLoader loader){this.mapper=mapper;this.loader=loader;}
 /** 读取当前请求的员工授权快照。 */
 private AuthorizationSnapshot authorization(Long tenant,Long employee){
  AuthorizationSnapshot cached=RbacRequestContext.current();
  if(cached!=null&&cached.matches(tenant,employee))return cached;
  AuthorizationSnapshot fresh=loader.load(tenant,employee);RbacRequestContext.store(fresh);return fresh;
 }
 /** 判断员工在指定租户和门店是否具备相应权限。 */
 @Override public boolean permits(Long tenant,Long employee,Long store,PermissionAction action){
  return store!=null&&action!=null&&authorization(tenant,employee).permits(store,action);
 }
 /** 校验当前员工是否具备所需权限。 */
 @Override public void require(PermissionAction action){
  Long tenant=RequestScope.requireEmployeeTenantId();RequestScope scope=RequestScope.current();
  AuthorizationSnapshot snapshot=authorization(tenant,scope.getEmployeeId());
  if(!snapshot.permits(scope.getStoreId(),action))throw new SecurityException("Action denied");
  if(AuthorizationSnapshot.tenantShared(action)&&!snapshot.tenantWide(action))throw new SecurityException("Tenant-wide action required for shared resource");
 }
 /** 列出当前员工有权访问的门店编号。 */
 @Override public Set<Long> accessibleStores(Long tenant,Long employee){return authorization(tenant,employee).accessibleStores();}
 /**
  * 锁定当前租户的授权变更并使请求缓存失效。
  *
  * Caller must hold this tenant row lock until the whole mutation commits.
  */
 @Override
 public void lock(){if(mapper.lockTenant(RequestScope.requireEmployeeTenantId())==null)throw new SecurityException("Inactive tenant");RbacRequestContext.invalidateAfterTransaction();}
 /** 校验变更后租户仍保有管理员。 */
 @Override
 public void ensureAdministrator(){lock();if(mapper.adminCount(RequestScope.requireEmployeeTenantId())<1)throw new SecurityException("Last merchant administrator required");}
 /** 组装当前员工的授权上下文和门店信息。 */
 @Override
 public Map<String,Object> context(){
  Long t=RequestScope.requireAuthenticatedEmployeeTenantId();Long e=RequestScope.current().getEmployeeId();
  AuthorizationSnapshot snapshot=authorization(t,e);
  List<Map<String,Object>> stores=new ArrayList<>();
  for(Long id:snapshot.accessibleStores()){
   Map<String,Object> row=new LinkedHashMap<>();row.put("id",id);row.put("name",snapshot.storeName(id));
   List<String> actions=new ArrayList<>();
   for(PermissionAction action:PermissionAction.values())if(snapshot.effective(id,action))actions.add(action.getCode());
   row.put("permissions",actions);stores.add(row);
  }
  stringifyIds(stores);
  Map<String,Object> result=new LinkedHashMap<>();result.put("stores",stores);
  List<String> tenantPermissions=new ArrayList<>();
  for(PermissionAction action:PermissionAction.values())if(snapshot.tenantWide(action))tenantPermissions.add(action.getCode());
  result.put("tenantPermissions",tenantPermissions);
  Map<String,Object> identity=new LinkedHashMap<>();
  identity.put("tenantName",mapper.tenantName(t));identity.put("roleNames",mapper.employeeRoleNames(t,e));
  result.put("identity",identity);return result;
 }
 /** 将门店编号转换为字符串供客户端安全读取。 */
 private void stringifyIds(List<Map<String,Object>> rows){
  for(Map<String,Object> row:rows)for(Map.Entry<String,Object> entry:row.entrySet()){
   String key=entry.getKey().toLowerCase(java.util.Locale.ROOT);
   if((key.equals("id") || key.endsWith("_id")) && entry.getValue()!=null)entry.setValue(String.valueOf(entry.getValue()));
  }
 }
 /** 读取管理员可维护的角色与权限配置。 */
 @Override
 public Map<String,Object> configuration(){
  requireTenantManager();Long t=RequestScope.requireEmployeeTenantId();Map<String,Object> result=new LinkedHashMap<>();
  result.put("employees",mapper.employees(t));result.put("roles",mapper.roles(t));result.put("permissions",mapper.permissions(t));
  result.put("rolePermissions",mapper.rolePermissions(t));result.put("assignments",mapper.allAssignments(t));result.put("roleStores",mapper.allRoleStores(t));
  List<Map<String,Object>> stores=new ArrayList<>();for(Long id:mapper.activeStores(t)){Map<String,Object> row=new LinkedHashMap<>();row.put("id",id);row.put("name",mapper.storeName(t,id));stores.add(row);}result.put("stores",stores);
  for(Object rows:result.values()){
   @SuppressWarnings("unchecked") List<Map<String,Object>> typed=(List<Map<String,Object>>)rows;
   stringifyIds(typed);
  }
  return result;
 }
 /** 校验当前操作者是否有权管理租户级配置。 */
 private void requireTenantManager(){
  require(PermissionAction.EMPLOYEE_MANAGE);

 }
 /** 替换指定角色的权限集合。 */
 @Override
 @Transactional public void replacePermissions(String role,List<String> actions){
  try{
  lock();requireTenantManager();Long t=RequestScope.requireEmployeeTenantId();
  if(actions==null || mapper.roleExists(t,role)!=1)throw new SecurityException("Invalid role");
  try{for(String action:actions)PermissionAction.fromCode(action);}catch(IllegalArgumentException ex){throw new SecurityException("Invalid action");}
  mapper.deletePermissions(t,role);
  for(String action:new HashSet<>(actions))mapper.addPermission(t,role,action);
  ensureAdministrator();mapper.revokeTenant(t);
  }finally{RbacRequestContext.invalidateAfterTransaction();}
 }
 /** 替换员工的角色和门店授权。 */
 @Override
 @Transactional public void replaceAssignments(Long employee,List<RoleGrantInput> grants){
  try{
  lock();requireTenantManager();Long t=RequestScope.requireEmployeeTenantId();
  if(grants==null || mapper.activeEmployee(t,employee)!=1)throw new SecurityException("Invalid employee");
  Set<Long> stores=new HashSet<>();Set<String> roles=new HashSet<>();
  for(RoleGrantInput g:grants){
   if(g==null || g.getDataScope()==null || g.getStoreIds()==null || !roles.add(g.getRoleCode()) || mapper.roleExists(t,g.getRoleCode())!=1)throw new SecurityException("Invalid assignment");
   stores.addAll(g.getStoreIds());
  }
  if(!mapper.activeStores(t).containsAll(stores))throw new SecurityException("Invalid store");
  mapper.deleteRoleStores(t,employee);mapper.deleteRoles(t,employee);mapper.deleteStores(t,employee);
  for(Long store:stores)mapper.addStore(t,employee,store);
  for(RoleGrantInput g:grants){mapper.addRole(t,employee,g.getRoleCode(),g.getDataScope().name());
   if(g.getDataScope()!=DataScope.TENANT_STORES)for(Long store:g.getStoreIds())mapper.addRoleStore(t,employee,g.getRoleCode(),store);
  }
  ensureAdministrator();mapper.revokeTenant(t);
  }finally{RbacRequestContext.invalidateAfterTransaction();}
 }
}
