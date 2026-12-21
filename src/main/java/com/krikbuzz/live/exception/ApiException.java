package com.krikbuzz.live.exception;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String retryAfterSeconds;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
        this.retryAfterSeconds = null;
    }

    public ApiException(HttpStatus status, String message, int retryAfterSeconds) {
        super(message);
        this.status = status;
        this.retryAfterSeconds = String.valueOf(retryAfterSeconds);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
