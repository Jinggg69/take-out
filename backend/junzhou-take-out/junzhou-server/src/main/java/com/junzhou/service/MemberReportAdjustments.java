package com.junzhou.service;

import com.junzhou.report.ReportFilter;
import com.junzhou.report.ReportRow;
import java.util.*;

public interface MemberReportAdjustments {
    /** 把会员资产调整计入按日汇总。 */
    void daily(ReportFilter f,SortedMap<String,ReportRow> days);

    /** 修正订单报表中的会员支付金额。 */
    List<ReportRow> sales(ReportFilter f,List<ReportRow> rows);

    /** 把会员资金调整合并到导出明细。 */
    void export(ReportFilter f,List<ReportRow> ledger,List<ReportRow> items);
}
