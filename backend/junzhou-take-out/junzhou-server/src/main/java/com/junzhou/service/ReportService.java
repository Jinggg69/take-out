package com.junzhou.service;
import com.junzhou.report.ReportFilter;
import java.util.*;
/** Shanghai calendar-day operational reporting. */
public interface ReportService {
 /**
  * 解析报表参数并构建查询范围。
  *
  * Validate inclusive date bounds and each store's current read/export authority; rejects absent identity or forbidden stores.
  */
 ReportFilter filter(String begin,String end,List<Long> stores,boolean export);
 /**
  * 查询营业额随日期变化的趋势。
  *
  * Return daily confirmed receipts, confirmed refunds and net receipts for validated scope.
  */
 Map<String,Object> turnover(ReportFilter f);
 /**
  * 查询订单量和有效订单量趋势。
  *
  * Return separate placed, paid, completed and cancelled event counts.
  */
 Map<String,Object> orders(ReportFilter f);
 /**
  * 查询新增用户和累计用户趋势。
  *
  * Return scoped first-order customer cohorts, never global registered users.
  */
 Map<String,Object> users(ReportFilter f);
 /**
  * 查询销量排名前十的商品。
  *
  * Return top ten paid item snapshot quantities, net of full refunds confirmed by interval end.
  */
 Map<String,Object> top10(ReportFilter f);
 /**
  * 查询指定范围的营业统计。
  *
  * Return today's current-store financial summary in Asia/Shanghai.
  */
 Map<String,Object> business();
 /**
  * 查询工作台订单状态概览。
  *
  * Return today's placed-order status distribution for the current store.
  */
 Map<String,Object> overview();
 /**
  * 查询菜品和套餐在售情况。
  *
  * Return current store's saleable and discontinued menu counts; kind is dish or setmeal.
  */
 Map<String,Object> menu(String kind);
 /**
  * 生成当前筛选条件下的经营报表。
  *
  * Export same daily aggregates, item totals and event reconciliation; fails if over 50000 events.
  */
 byte[] export(ReportFilter f);
}
