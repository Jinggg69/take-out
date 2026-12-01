package com.junzhou.service.impl;

import static com.junzhou.service.StoreSettingsService.withinHours;

import com.junzhou.service.StoreSettingsService;

import com.junzhou.entity.StoreSettings;
import com.junzhou.exception.OrderBusinessException;
import com.junzhou.mapper.StoreSettingsMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

@Service("storeSettingsService")
public class StoreSettingsServiceImpl implements StoreSettingsService {
    @Autowired private StoreSettingsMapper mapper;
    @Autowired private RedisTemplate<String,Object> redisTemplate;

    /** 读取当前门店的配置并计算营业状态。 */
    @Override
    public StoreSettings current() {
        StoreSettings settings = mapper.current();
        if (settings == null) throw new OrderBusinessException("门店已停用，请重新选店");
        settings.setOpen(isOpen(settings));
        return settings;
    }

    /** 读取可访问门店的配置及营业状态。 */
    @Override
    public List<StoreSettings> stores() {
        List<StoreSettings> stores = mapper.stores();
        for (StoreSettings store : stores) store.setOpen(isOpen(store));
        return stores;
    }

    /** 结合手动开关和营业时段判断门店是否营业。 */
    @Override
    public boolean isOpen(StoreSettings settings) {
        String key = "junzhou:v2:tenant:" + com.junzhou.context.RequestScope.requireTenantId()
                + ":store:" + settings.getId() + ":shop-status";
        Object status = redisTemplate.opsForValue().get(key);
        return (status == null || Integer.valueOf(1).equals(status)) && withinHours(settings, LocalTime.now(ZoneId.of("Asia/Shanghai")));
    }

    /** 确认门店可接受订单并返回当前配置。 */
    @Override
    public StoreSettings requireOpen() {
        StoreSettings settings = current();
        if (!settings.getOpen()) throw new OrderBusinessException("门店当前休息，请在营业时间下单");
        return settings;
    }

    /** 锁定门店并检查提交时使用的配置版本。 */
    @Override
    public void lockVersion(Long version) {
        if (mapper.lockStore() == null || !current().getVersion().equals(version))
            throw new OrderBusinessException("门店配置已变化，请重新确认订单");
    }

    /** 校验并保存门店配置，递增配置版本。 */
    @Override
    @Transactional
    public void save(StoreSettings settings) {
        validate(settings);
        lockVersion(settings.getVersion());
        settings.setVersion(settings.getVersion() + 1);
        mapper.save(settings);
    }

    /** 检查门店配置字段的取值和组合。 */
    private void validate(StoreSettings s) {
        if (s == null || s.getVersion() == null || s.getVersion() < 0 || s.getVersion() == Long.MAX_VALUE
                || s.getAddress() == null || s.getAddress().trim().isEmpty() || s.getAddress().length() > 255
                || s.getLatitude() == null || s.getLatitude().abs().compareTo(new BigDecimal("90")) > 0
                || s.getLongitude() == null || s.getLongitude().abs().compareTo(new BigDecimal("180")) > 0
                || s.getLatitude().scale() > 6 || s.getLongitude().scale() > 6
                || s.getDeliveryRadiusMeters() == null || s.getDeliveryRadiusMeters() <= 0 || s.getDeliveryRadiusMeters() > 100000) {
            throw new OrderBusinessException("请填写有效的门店地址、坐标及配送范围");
        }
        try {
            if (!s.getOpensAt().matches("[0-2][0-9]:[0-5][0-9]") || !s.getClosesAt().matches("[0-2][0-9]:[0-5][0-9]")) throw new IllegalArgumentException();
            LocalTime.parse(s.getOpensAt()); LocalTime.parse(s.getClosesAt());
        } catch (RuntimeException ex) { throw new OrderBusinessException("请填写有效的营业时间"); }
        money(s.getMinimumOrderAmount()); money(s.getPackFeePerItem()); money(s.getDeliveryFee());
        if (s.getFreeDeliveryThreshold() != null) money(s.getFreeDeliveryThreshold());
        if (s.getContactPhone() != null) {
            String phone = s.getContactPhone().trim();
            if (!phone.isEmpty() && (phone.length() > 32 || !phone.matches("[+0-9() -]+") || !phone.matches(".*[0-9].*")))
                throw new OrderBusinessException("请填写有效的门店联系电话，最多32个字符");
            s.setContactPhone(phone.isEmpty() ? null : phone);
        }
    }

    /** 校验配置金额的取值与精度。 */
    private void money(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.scale() > 2 || value.compareTo(new BigDecimal("99999999.99")) > 0)
            throw new OrderBusinessException("费用须为非负金额，最多两位小数");
    }
}
