package com.junzhou.membership;

import java.util.Map;

public interface PointsQueryService {
    /** 汇总当前授权范围内的会员积分指标。 */
    Map<String, Object> overview(Map<String, String> filters);

    /** 按筛选条件分页查询会员积分账户。 */
    Map<String, Object> accounts(Map<String, String> filters);

    /** 按条件分页查询积分流水。 */
    Map<String, Object> ledger(Map<String, String> filters);

    /** 按查询条件生成积分流水的 Excel 工作簿。 */
    byte[] export(Map<String, String> filters);
}
