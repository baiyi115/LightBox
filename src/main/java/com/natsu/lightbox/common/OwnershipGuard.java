package com.natsu.lightbox.common;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.natsu.lightbox.common.exception.BusinessException;

public final class OwnershipGuard {

    private OwnershipGuard() {
    }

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
