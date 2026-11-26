package com.junzhou.platform;

import com.junzhou.result.PageResult;
import java.util.*;

public interface PlatformManagementService {
    /** 按关键字分页查询平台可管理的商家。 */
    PageResult tenants(int page,int pageSize,String keyword);

    /** 按商家和关键字分页查询门店。 */
    PageResult stores(int page,int pageSize,String keyword,Long tenantId);

    /** 创建商家并初始化默认配置和管理权限。 */
    Long createTenant(Map<String,Object> form);

    /** 为指定商家创建门店和营业配置。 */
    Long createStore(Map<String,Object> form);

    /** 修改指定商家的基础资料。 */
    void updateTenant(Long id,Map<String,Object> form);

    /** 修改指定门店及其配置。 */
    void updateStore(Long id,Map<String,Object> form);

    /** 启用或停用指定商家。 */
    void tenantStatus(Long id,Integer status);

    /** 启用或停用指定门店。 */
    void storeStatus(Long id,Integer status);

    /** 校验待处理业务后删除指定商家。 */
    void deleteTenant(Long id);

    /** 校验待处理业务后删除指定门店。 */
    void deleteStore(Long id);
}
