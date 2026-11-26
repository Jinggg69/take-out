package com.junzhou.service.impl;

import com.junzhou.dto.ShoppingCartDTO;
import com.junzhou.entity.ShoppingCart;
import com.junzhou.exception.ShoppingCartBusinessException;
import com.junzhou.mapper.ShoppingCartMapper;
import com.junzhou.service.CartAccessService;
import com.junzhou.service.OrderPricingService;
import com.junzhou.service.ShoppingCartService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class ShoppingCartServiceImpl implements ShoppingCartService {
    @Autowired private ShoppingCartMapper shoppingCartMapper;
    @Autowired private CartAccessService cartAccessService;
    @Autowired private OrderPricingService orderPricingService;

    /** 将一份商品加入当前用户、商户和门店的购物车。 */
    @Override
    @Transactional
    public void add(ShoppingCartDTO input) { add(input, 1); }

    /** 按数量加入商品，并校验商品归属及实际写入结果。 */
    @Override
    @Transactional
    public void add(ShoppingCartDTO input, int quantity) {
        ShoppingCart key = itemKey(input);
        if (quantity <= 0) throw new ShoppingCartBusinessException("商品数量必须大于零");
        key.setUserId(cartAccessService.lockCurrentCart());
        key.setNumber(quantity);
        ShoppingCart fresh = orderPricingService.refreshItem(key);
        ShoppingCart existing = consolidate(key);
        if (existing == null) {
            fresh.setCreateTime(LocalDateTime.now());
            if (shoppingCartMapper.insert(fresh) != 1) throw new SecurityException("无权关联该商品");
        } else {
            if (shoppingCartMapper.increment(existing.getId(), key.getUserId(), quantity) != 1) {
                throw new ShoppingCartBusinessException("购物车数量超出范围，请减少商品");
            }
            fresh.setId(existing.getId());
            if (shoppingCartMapper.refreshItem(fresh) != 1) throw new ShoppingCartBusinessException("购物车已变化，请重试");
        }
    }

    /** 查询当前用户在当前门店的购物车。 */
    @Override
    public List<ShoppingCart> showShoppingCart() {
        return shoppingCartMapper.list(ShoppingCart.builder().userId(cartAccessService.currentUserId()).build());
    }

    /** 仅清空当前用户在当前门店的购物车。 */
    @Override
    @Transactional
    public void clean() { shoppingCartMapper.delete(cartAccessService.lockCurrentCart()); }

    /** 在当前用户与门店范围内减少商品数量。 */
    @Override
    @Transactional
    public void sub(ShoppingCartDTO input) {
        ShoppingCart key = itemKey(input);
        key.setUserId(cartAccessService.lockCurrentCart());
        ShoppingCart existing = consolidate(key);
        if (existing == null) return;
        if (shoppingCartMapper.decrement(existing.getId(), key.getUserId()) == 0) {
            shoppingCartMapper.deleteSingle(existing.getId(), key.getUserId());
        }
    }

    /** 用商品和口味构建购物车条目的合并标识。 */
    private ShoppingCart itemKey(ShoppingCartDTO input) {
        if (input == null || (input.getDishId() == null) == (input.getSetmealId() == null)
                || (input.getDishId() != null && input.getDishId() <= 0)
                || (input.getSetmealId() != null && input.getSetmealId() <= 0)) {
            throw new ShoppingCartBusinessException("请指定一个有效的菜品或套餐");
        }
        String flavor = input.getDishId() == null ? "" : normalize(input.getDishFlavor());
        if (flavor.length() > 50) throw new ShoppingCartBusinessException("口味信息不能超过50个字符");
        return ShoppingCart.builder().dishId(input.getDishId()).setmealId(input.getSetmealId()).dishFlavor(flavor).build();
    }

    /**
     * 合并购物车中商品和口味相同的记录。
     *
     * Compare canonical flavors in Java, including old null and surrounding whitespace.
     */
    private ShoppingCart consolidate(ShoppingCart key) {
        List<ShoppingCart> matches = new ArrayList<>();
        long count = 0;
        for (ShoppingCart row : shoppingCartMapper.list(key)) {
            String flavor = key.getSetmealId() == null ? normalize(row.getDishFlavor()) : "";
            if (!key.getDishFlavor().equals(flavor)) continue;
            if (row.getNumber() == null || row.getNumber() <= 0) throw new ShoppingCartBusinessException("购物车数量异常，请清空后重试");
            count += row.getNumber();
            if (count > Integer.MAX_VALUE) throw new ShoppingCartBusinessException("购物车数量超出范围，请减少商品");
            matches.add(row);
        }
        if (matches.isEmpty()) return null;
        ShoppingCart kept = matches.get(0);
        if (matches.size() > 1 || !key.getDishFlavor().equals(kept.getDishFlavor())) {
            kept.setNumber((int) count);
            kept.setDishFlavor(key.getDishFlavor());
            if (shoppingCartMapper.consolidate(kept) != 1) throw new ShoppingCartBusinessException("购物车已变化，请重试");
        }
        for (int i=1;i<matches.size();i++) shoppingCartMapper.deleteByIdAndUserId(matches.get(i).getId(), key.getUserId());
        return kept;
    }

    /** 统一口味值以便匹配同类购物车条目。 */
    private String normalize(String flavor) { return flavor == null ? "" : flavor.trim(); }
}
