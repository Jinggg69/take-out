package com.junzhou.service;

import com.junzhou.dto.*;
import com.junzhou.mapper.*;
import com.junzhou.result.PageResult;

public interface MerchantDiscoveryService {
    /** 按筛选条件分页查询公开商家。 */
    PageResult merchants(String keyword, Integer page, Integer pageSize);

    /** 读取指定商家的公开资料。 */
    MerchantSummaryDTO merchant(String id);

    /** 分页查询指定商家的可选门店。 */
    PageResult stores(String merchantId,String keyword,Integer page,Integer pageSize);

    /** 读取指定门店的营业及配送公开信息。 */
    StoreContextDTO context(String storeId);
}
