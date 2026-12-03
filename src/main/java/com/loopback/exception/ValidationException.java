package com.loopback.exception;

import java.util.List;

/** Several input mistakes reported together, so the user can fix them all at once. */
public class ValidationException extends RuntimeException {

    private final transient List<FieldError> errors;

    public ValidationException(List<FieldError> errors) {
        super("Some fields are not valid");
        this.errors = List.copyOf(errors);
    }

    public List<FieldError> getErrors() {
        return errors;
    }
}
