package com.junzhou.service;

import com.junzhou.entity.StoreSettings;
import java.time.LocalTime;
import java.util.List;

public interface StoreSettingsService {
    /** 读取当前门店的配置并计算营业状态。 */
    StoreSettings current();

    /** 读取可访问门店的配置及营业状态。 */
    List<StoreSettings> stores();

    /** 结合手动开关和营业时段判断门店是否营业。 */
    boolean isOpen(StoreSettings settings);

    /** 判断指定时间是否处于营业时段，兼容跨午夜的营业设置。 */
    public static boolean withinHours(StoreSettings settings, LocalTime now) {
        LocalTime start = LocalTime.parse(settings.getOpensAt());
        LocalTime end = LocalTime.parse(settings.getClosesAt());
        if (start.equals(end)) return true;
        if (start.isBefore(end)) return !now.isBefore(start) && now.isBefore(end);
        return !now.isBefore(start) || now.isBefore(end);
    }

    /** 确认门店可接受订单并返回当前配置。 */
    StoreSettings requireOpen();

    /** 锁定门店并检查提交时使用的配置版本。 */
    void lockVersion(Long version);

    /** 校验并保存门店配置，递增配置版本。 */
    void save(StoreSettings settings);
}
