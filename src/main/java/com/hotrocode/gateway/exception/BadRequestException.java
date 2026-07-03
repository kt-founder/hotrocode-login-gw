package com.hotrocode.gateway.exception;

public class BadRequestException extends ApiException {
    public BadRequestException(String code, String message) {
        super(code, message, 400);
    }
}
