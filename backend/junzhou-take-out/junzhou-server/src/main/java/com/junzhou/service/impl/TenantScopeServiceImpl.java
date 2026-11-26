package com.junzhou.service.impl;

import com.junzhou.context.RequestScope;
import com.junzhou.mapper.TenantScopeMapper;
import com.junzhou.service.TenantScopeService;
import org.springframework.stereotype.Service;

import java.util.Collections;

/** 租户与门店请求范围服务实现。 */
@Service
public class TenantScopeServiceImpl implements TenantScopeService {

    private final TenantScopeMapper mapper;

    /** 初始化服务及其依赖。 */
    public TenantScopeServiceImpl(TenantScopeMapper mapper) {
        this.mapper = mapper;
    }

    @org.springframework.beans.factory.annotation.Autowired private com.junzhou.service.RbacService rbac;

    /** 建立只包含员工和租户身份的请求范围。 */
    @Override public RequestScope forEmployeeIdentity(Long employeeId){
        Long tenant=mapper.activeEmployeeTenant(employeeId);
        if(tenant==null || tenant<=0)throw new SecurityException("Inactive employee tenant");
        return new RequestScope(employeeId,null,tenant,null,Collections.emptySet());
    }

    /** 确认当前数据库仍处于允许的单店过渡状态。 */
    @Override
    public void requireLegacySingleStore() {
        if (mapper.isLegacySingleStore() != 1) {
            throw new SecurityException("Single store required until isolation is complete");
        }
    }

    /** 根据员工所属租户与允许门店建立管理端请求范围。 */
    @Override
    public RequestScope forEmployee(Long employeeId, Long selectedStore) {
        Long tenant = mapper.activeEmployeeTenant(employeeId);
        if (tenant == null || tenant <= 0) {
            throw new SecurityException("No active employee tenant");
        }
        java.util.Set<Long> allowed = rbac.accessibleStores(tenant,employeeId);
        Long store=selectedStore;
        if(store==null && allowed.size()==1)store=allowed.iterator().next();
        if(store==null || !allowed.contains(store))throw new SecurityException("Store not authorised");
        return new RequestScope(employeeId,null,tenant,store,allowed);
    }

    /** 根据有效门店建立用户端请求范围。 */
    @Override
    public RequestScope forUser(Long userId, Long selectedStore) {
        if (selectedStore == null || selectedStore <= 0) {
            throw new SecurityException("Store is required");
        }
        Long tenant = mapper.activeStoreTenant(selectedStore);
        if (tenant == null || tenant <= 0) {
            throw new SecurityException("Store is inactive or missing");
        }
        return new RequestScope(null, userId, tenant, selectedStore, Collections.emptySet());
    }
    /** 为门店公开访问建立有效的请求范围。 */
    @Override
    public RequestScope forStoreDiscovery(Long userId, Long selectedStore) {
        if (selectedStore == null || selectedStore <= 0) throw new SecurityException("Store is required");
        Long tenant = mapper.storeTenantForDiscovery(selectedStore);
        if (tenant == null) throw new SecurityException("Store or tenant is missing");
        return new RequestScope(null,userId,tenant,selectedStore,Collections.emptySet());
    }
}
