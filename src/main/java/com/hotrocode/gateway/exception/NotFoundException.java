package com.hotrocode.gateway.exception;

public class NotFoundException extends ApiException {
    public NotFoundException(String code, String message) {
        super(code, message, 404);
    }
}
