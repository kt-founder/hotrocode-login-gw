package com.hotrocode.gateway.exception;

import com.hotrocode.gateway.dto.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApiException(ApiException ex, HttpServletRequest request) {
        String requestId = request.getHeader("X-Request-Id");
        ApiResponse.ErrorDetail errorDetail = new ApiResponse.ErrorDetail(requestId, null);
        ApiResponse<Void> body = ApiResponse.failure(ex.getCode(), ex.getMessage(), errorDetail);
        return ResponseEntity.status(ex.getStatus()).body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String requestId = request.getHeader("X-Request-Id");
        
        List<ApiResponse.ErrorDetail.FieldError> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> new ApiResponse.ErrorDetail.FieldError(err.getField(), err.getDefaultMessage()))
                .toList();

        ApiResponse.ErrorDetail errorDetail = new ApiResponse.ErrorDetail(requestId, fieldErrors);
        ApiResponse<Void> body = ApiResponse.failure("VALIDATION_ERROR", "Request validation failed", errorDetail);
        
        return ResponseEntity.status(400).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGenericException(Exception ex, HttpServletRequest request) {
        ex.printStackTrace(); // Log error trace
        String requestId = request.getHeader("X-Request-Id");
        ApiResponse.ErrorDetail errorDetail = new ApiResponse.ErrorDetail(requestId, null);
        ApiResponse<Void> body = ApiResponse.failure("INTERNAL_ERROR", "An unexpected internal error occurred: " + ex.getMessage(), errorDetail);
        return ResponseEntity.status(500).body(body);
    }
}
