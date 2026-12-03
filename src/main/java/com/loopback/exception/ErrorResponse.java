package com.loopback.exception;

import java.util.List;

/** The JSON shape of every error the API returns. */
public record ErrorResponse(int status, String code, String message, List<FieldError> fieldErrors) {

    public static ErrorResponse of(int status, String code, String message) {
        return new ErrorResponse(status, code, message, List.of());
    }
}
