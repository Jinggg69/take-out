package com.junzhou.controller.admin;
import com.junzhou.security.*;

import com.junzhou.result.Result;
import com.junzhou.cache.ScopedCache;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.web.bind.annotation.*;

@RestController("adminShopController")
@RequestMapping("/admin/shop")
@Tag(name = "店铺相关接口")
@Slf4j
public class ShopController {

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;
    /**
     * 设置店铺营业状态
     */
    @PutMapping("/{status}")
    @Operation(summary = "设置店铺营业状态")
    @RequireActions({PermissionAction.SHOP_UPDATE})
    public Result setStatus(@PathVariable("status") Integer status) {
        log.info("设置店铺营业状态为：{}", status == 1 ? "营业中" : "打烊中");
        redisTemplate.opsForValue().set(ScopedCache.shopStatusKey(), status);
        return Result.success();
    }

    /**
     * 获取店铺营业状态
     */
    @GetMapping("/status")
    @Operation(summary = "获取店铺营业状态")
    @RequireActions({PermissionAction.SHOP_READ})
    public Result<Integer> getStatus() {
        Integer status = (Integer) redisTemplate.opsForValue().get(ScopedCache.shopStatusKey());
        if (status == null) {
            status = 1; // 默认状态为营业中
        }
        log.info("获取店铺营业状态为：{}", status == 1 ? "营业中" : "打烊中");
        return Result.success(status);
    }
}
