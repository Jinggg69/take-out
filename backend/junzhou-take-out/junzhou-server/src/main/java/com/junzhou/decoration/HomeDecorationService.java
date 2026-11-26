package com.junzhou.decoration;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Value;

public interface HomeDecorationService {
    /** 读取商家首页装修的草稿和发布状态。 */
    AdminState read();

    /** 校验版本并保存最新装修草稿。 */
    AdminState save(long expectedVersion, JsonNode config);

    /** 校验并发布当前装修草稿。 */
    AdminState publish(long expectedVersion);

    /** 撤下已发布的装修配置并保留草稿。 */
    AdminState reset(long expectedVersion);

    /** 获取指定门店用户可见的已发布装修。 */
    PublicState publicHome(String storeId);

    @Value
    public static class AdminState {
        long version;
        JsonNode draft;
        JsonNode published;
    }

    @Value
    public static class PublicState {
        String merchantId;
        JsonNode config;
    }
}
