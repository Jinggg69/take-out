package com.junzhou.service;

import com.junzhou.entity.*;
import com.junzhou.mapper.*;
import com.junzhou.vo.DishVO;
import java.util.List;

public interface StoreMenuService {
    /** 读取当前门店的指定商品目录及上架状态。 */
    List<StoreMenuItem> list(String type);

    /** 更新当前门店的商品上架配置。 */
    void save(String type, StoreMenuItem item);

    /** 按分类读取当前门店对外出售的菜品。 */
    List<DishVO> publicDishes(Long categoryId);

    /** 按分类读取当前门店对外出售的套餐。 */
    List<Setmeal> publicSetmeals(Long categoryId);
}
