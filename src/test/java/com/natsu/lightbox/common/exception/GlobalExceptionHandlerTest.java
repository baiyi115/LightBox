package com.natsu.lightbox.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.natsu.lightbox.common.ResultCode;
import org.junit.jupiter.api.Test;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void businessExceptionShouldUseMatchingHttpStatus() {
        var response = handler.handleBusinessException(
            new BusinessException(ResultCode.NOT_FOUND, "Note does not exist"));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(404);
        assertThat(response.getBody().getMessage()).isEqualTo("Note does not exist");
    }

    @Test
    void businessExceptionShouldCarryDataPayload() {
        var data = new Object();
        var response = handler.handleBusinessException(
            new BusinessException(ResultCode.CONFLICT, "Note has been modified", data));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getData()).isSameAs(data);
    }

    @Test
    void serviceUnavailableExceptionShouldUseMatchingHttpStatus() {
        var response = handler.handleBusinessException(
            new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Search is unavailable"));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(503);
    }
}
