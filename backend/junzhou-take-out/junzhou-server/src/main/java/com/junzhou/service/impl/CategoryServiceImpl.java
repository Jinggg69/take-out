package com.junzhou.service.impl;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.junzhou.constant.MessageConstant;
import com.junzhou.constant.StatusConstant;
import com.junzhou.context.RequestScope;
import com.junzhou.dto.CategoryDTO;
import com.junzhou.dto.CategoryPageQueryDTO;
import com.junzhou.entity.Category;
import com.junzhou.exception.DeletionNotAllowedException;
import com.junzhou.mapper.CategoryMapper;
import com.junzhou.mapper.DishMapper;
import com.junzhou.mapper.SetmealMapper;
import com.junzhou.result.PageResult;
import com.junzhou.service.CategoryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.List;

/**
 * 分类业务层
 */
@Service
@Slf4j
public class CategoryServiceImpl implements CategoryService {

    @Autowired
    private CategoryMapper categoryMapper;
    @Autowired
    private DishMapper dishMapper;
    @Autowired
    private SetmealMapper setmealMapper;

    /**
     * 新增分类
     * @param categoryDTO
     */
    @Override
    public void save(CategoryDTO categoryDTO) {
        Category category = new Category();
        //属性拷贝
        BeanUtils.copyProperties(categoryDTO, category);

        //分类状态默认为禁用状态0
        category.setStatus(StatusConstant.DISABLE);

        //设置创建时间、修改时间、创建人、修改人
        // category.setCreateTime(LocalDateTime.now());
        // category.setUpdateTime(LocalDateTime.now());
        // category.setCreateUser(BaseContext.getCurrentId());
        // category.setUpdateUser(BaseContext.getCurrentId());

        if (categoryMapper.insert(category, currentTenant()) != 1) throw new SecurityException("分类归属已变更");
    }

    /**
     * 分页查询
     * @param categoryPageQueryDTO
     * @return
     */
    @Override
    public PageResult pageQuery(CategoryPageQueryDTO categoryPageQueryDTO) {
        Long tenantId = currentTenant();
        //下一条sql进行分页，自动加入limit关键字分页
        PageHelper.startPage(categoryPageQueryDTO.getPage(),categoryPageQueryDTO.getPageSize());
        Page<Category> page = categoryMapper.pageQuery(categoryPageQueryDTO, tenantId);
        return new PageResult(page.getTotal(), page.getResult());
    }

    /**
     * 根据id删除分类
     * @param id
     */
    @Override
    @org.springframework.transaction.annotation.Transactional
    public void deleteById(Long id) {
        Long tenantId = currentTenant();
        if (categoryMapper.lockOwned(id, tenantId) == null) {
            throw new SecurityException("分类不存在或无权访问");
        }
        //查询当前分类是否关联了菜品，如果关联了就抛出业务异常
        Integer count = dishMapper.countByCategoryId(id, tenantId);
        if(count > 0){
            //当前分类下有菜品，不能删除
            throw new DeletionNotAllowedException(MessageConstant.CATEGORY_BE_RELATED_BY_DISH);
        }

        //查询当前分类是否关联了套餐，如果关联了就抛出业务异常
        count = setmealMapper.countByCategoryId(id, tenantId);
        if(count > 0){
            //当前分类下有菜品，不能删除
            throw new DeletionNotAllowedException(MessageConstant.CATEGORY_BE_RELATED_BY_SETMEAL);
        }

        //删除分类数据
        if (categoryMapper.deleteById(id, tenantId) != 1) {
            throw new SecurityException("分类不存在或无权访问");
        }
    }

    /**
     * 修改分类
     * @param categoryDTO
     */
    @Override
    public void update(CategoryDTO categoryDTO) {
        Category category = new Category();
        BeanUtils.copyProperties(categoryDTO,category);

        //设置修改时间、修改人
        // category.setUpdateTime(LocalDateTime.now());
        // category.setUpdateUser(BaseContext.getCurrentId());

        if (categoryMapper.update(category, currentTenant()) != 1) {
            throw new SecurityException("分类不存在或无权访问");
        }
    }

    /**
     * 启用、禁用分类
     * @param status
     * @param id
     */
    @Override
    public void startOrStop(Integer status, Long id) {
        Category category = Category.builder()
                .id(id)
                .status(status)
                // .updateTime(LocalDateTime.now())
                // .updateUser(BaseContext.getCurrentId())
                .build();
        if (categoryMapper.update(category, currentTenant()) != 1) {
            throw new SecurityException("分类不存在或无权访问");
        }
    }

    /**
     * 根据类型查询分类
     * @param type
     * @return
     */
    @Override
    public List<Category> list(Integer type) {
        return categoryMapper.list(type, currentTenant());
    }

    /** 取得当前请求的租户编号。 */
    private Long currentTenant() {
        RequestScope scope = RequestScope.current();
        if (scope == null || scope.getTenantId() == null || scope.getTenantId() <= 0) {
            throw new SecurityException("缺少商户上下文");
        }
        return scope.getTenantId();
    }
}
