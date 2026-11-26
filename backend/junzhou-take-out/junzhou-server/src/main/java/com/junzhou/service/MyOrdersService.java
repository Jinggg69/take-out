package com.junzhou.service;

import com.junzhou.result.PageResult;
import com.junzhou.vo.*;
import java.util.*;

public interface MyOrdersService {
    /** 按商家和筛选条件分页查询当前用户的订单。 */
    PageResult list(Long merchantId, Long storeId, Integer status, Boolean refundOnly, Integer page, Integer pageSize);

    /** 读取当前用户可访问的指定订单详情。 */
    MyOrderDetail detail(Long merchantId, Long orderId);

    /** 查询当前用户在指定商家下可选的历史门店筛选项。 */
    MyOrderFilters filters(Long merchantId);
}
