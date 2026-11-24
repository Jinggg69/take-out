package com.junzhou.controller.admin;
import com.junzhou.security.*;

import com.junzhou.dto.DishDTO;
import com.junzhou.dto.DishPageQueryDTO;
import com.junzhou.entity.Dish;
import com.junzhou.result.PageResult;
import com.junzhou.result.Result;
import com.junzhou.cache.ScopedCache;
import com.junzhou.context.RequestScope;
import com.junzhou.service.DishService;
import com.junzhou.vo.DishVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/admin/dish")
@Tag(name = "菜品相关接口")
@Slf4j
public class DishController {
    @Autowired
    private DishService dishService;
    @Autowired
    private RedisTemplate<String, Object> redisTemplate;
    /**
     * 新增菜品
     * @param dishDTO
     * @return
     */
    @PostMapping
    @Operation(summary = "新增菜品")
    @RequireActions({PermissionAction.DISH_CREATE})
    public Result save(@RequestBody DishDTO dishDTO) {
        log.info("新增菜品：{}",dishDTO);
        RequestScope.requireStoreId();
        dishService.saveWithFlavor(dishDTO);

        //清理缓存数据
        ScopedCache.evictDishes(redisTemplate);
        return Result.success();
    }

    /**
     * 菜品分页查询
     * @param dishPageQueryDTO
     * @return
     */
    @GetMapping("/page")
    @Operation(summary = "菜品分页查询")
    @RequireActions({PermissionAction.DISH_READ})
    public Result<PageResult> page(DishPageQueryDTO dishPageQueryDTO) {
        log.info("菜品分页查询：{}", dishPageQueryDTO);
        PageResult pageResult = dishService.pageQuery(dishPageQueryDTO);
        return Result.success(pageResult);
    }

    /**
     * 批量删除菜品
     * @param ids
     * @return
     */
    @DeleteMapping
    @Operation(summary = "批量删除菜品")
    @RequireActions({PermissionAction.DISH_DELETE})
    public Result delete(@RequestParam("ids") List<Long> ids) {
        log.info("批量删除菜品：{}", ids);
        RequestScope.requireStoreId();
        dishService.deleteBatch(ids);

        //清理当前租户的菜品缓存数据
        ScopedCache.evictDishes(redisTemplate);
        return Result.success();
    }

    /**
     * 根据id查询菜品和对应的口味
     * @param id
     * @return
     */
    @GetMapping("/{id}")
    @Operation(summary = "根据id查询菜品")
    @RequireActions({PermissionAction.DISH_READ})
    public Result<DishVO> getById(@PathVariable Long id) {
        log.info("根据id查询菜品：{}", id);
        DishVO dishVO = dishService.getByIdWithFlavor(id);
        return Result.success(dishVO);
    }

    /**
     * 根据分类id查询在售菜品，供套餐选择菜品使用
     * @param categoryId
     * @return
     */
    @GetMapping("/list")
    @Operation(summary = "根据分类id查询在售菜品")
    @RequireActions({PermissionAction.DISH_READ})
    public Result<List<Dish>> list(@RequestParam Long categoryId) {
        log.info("根据分类id查询在售菜品：{}", categoryId);
        return Result.success(dishService.list(categoryId));
    }

    /**
     * 修改菜品
     * @param dishDTO
     * @return
     */
    @PutMapping()
    @Operation(summary = "修改菜品")
    @RequireActions({PermissionAction.DISH_UPDATE})
    public Result update(@RequestBody DishDTO dishDTO) {
        log.info("修改菜品：{}", dishDTO);
        RequestScope.requireStoreId();
        dishService.updateWithFlavor(dishDTO);

        //清理当前租户的菜品缓存数据
        ScopedCache.evictDishes(redisTemplate);
        return Result.success();
    }

    /**
     * 菜品起售、停售
     * @param status 1为起售，0为停售
     * @param id 菜品id
     */
    @PostMapping("/status/{status}")
    @Operation(summary = "菜品起售、停售")
    @RequireActions({PermissionAction.DISH_STATUS})
    public Result startOrStop(@PathVariable Integer status, @RequestParam Long id) {
        log.info("菜品起售停售：status={}, id={}", status, id);
        RequestScope.requireStoreId();
        dishService.startOrStop(status, id);

        //清理当前租户的菜品缓存数据
        ScopedCache.evictDishes(redisTemplate);
        return Result.success();
    }
}
