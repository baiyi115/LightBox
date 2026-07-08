package com.natsu.lightbox.common;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.natsu.lightbox.common.exception.BusinessException;

/**
 * Shared helper for the recurring "load a row scoped to the current user,
 * or fail with NOT_FOUND" ownership check used across services.
 */
public final class OwnershipGuard {

    private OwnershipGuard() {
    }

    /**
     * Loads the single entity matching both the id column and the owning user id.
     *
     * @throws BusinessException with {@code code}/{@code message} when no row matches
     */
    public static <T> T getOwned(BaseMapper<T> mapper,
                                 SFunction<T, ?> idColumn, Object id,
                                 SFunction<T, ?> userIdColumn, Long userId,
                                 ResultCode code, String message) {
        T entity = mapper.selectOne(new LambdaQueryWrapper<T>()
            .eq(idColumn, id)
            .eq(userIdColumn, userId));
        if (entity == null) {
            throw new BusinessException(code, message);
        }
        return entity;
    }
}
