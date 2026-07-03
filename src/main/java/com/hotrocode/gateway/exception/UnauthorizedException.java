package com.hotrocode.gateway.exception;

public class UnauthorizedException extends ApiException {
    public UnauthorizedException(String code, String message) {
        super(code, message, 401);
    }
}
