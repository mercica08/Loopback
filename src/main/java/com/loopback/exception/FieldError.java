package com.loopback.exception;

/** One invalid input field and what is wrong with it. */
public record FieldError(String field, String message) {
}
