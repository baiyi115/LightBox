package com.natsu.lightbox.common.exception;

import com.natsu.lightbox.common.ResultCode;
import lombok.Getter;

@Getter
public class BusinessException extends RuntimeException {

    private final int code;
    private final transient Object data;

    public BusinessException(ResultCode resultCode) {
        this(resultCode, resultCode.getMessage(), null);
    }

    public BusinessException(ResultCode resultCode, String message) {
        this(resultCode, message, null);
    }

    public BusinessException(ResultCode resultCode, String message, Object data) {
        super(message);
        this.code = resultCode.getCode();
        this.data = data;
    }
}
