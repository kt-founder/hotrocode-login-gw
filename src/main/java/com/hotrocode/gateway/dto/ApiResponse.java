package com.hotrocode.gateway.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
    boolean success,
    String code,
    String message,
    T data,
    ErrorDetail error,
    Instant timestamp
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorDetail(
        String traceId,
        List<FieldError> fields
    ) {
        public record FieldError(String field, String message) {}
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, "OK", null, data, null, Instant.now());
    }

    public static <T> ApiResponse<T> ok(T data, String message) {
        return new ApiResponse<>(true, "OK", message, data, null, Instant.now());
    }

    public static <T> ApiResponse<T> failure(String code, String message, ErrorDetail error) {
        return new ApiResponse<>(false, code, message, null, error, Instant.now());
    }
}
