package com.loopback.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.loopback.exception.FieldError;
import com.loopback.exception.ValidationException;

/**
 * Collects input mistakes. Usage:
 *   Validator v = new Validator();
 *   v.required("email", email).email("email", email);
 *   v.throwIfInvalid();
 */
public class Validator {

    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PHONE = Pattern.compile("^[0-9+()\\- ]{7,20}$");

    private final List<FieldError> errors = new ArrayList<>();

    public Validator required(String field, String value) {
        if (value == null || value.isBlank()) {
            errors.add(new FieldError(field, "This field is required"));
        }
        return this;
    }

    public Validator maxLength(String field, String value, int max) {
        if (value != null && value.length() > max) {
            errors.add(new FieldError(field, "Must be at most " + max + " characters"));
        }
        return this;
    }

    public Validator email(String field, String value) {
        if (value != null && !value.isBlank() && (value.length() > 190 || !EMAIL.matcher(value).matches())) {
            errors.add(new FieldError(field, "Enter a valid email address"));
        }
        return this;
    }

    public Validator phone(String field, String value) {
        if (value != null && !value.isBlank() && !PHONE.matcher(value).matches()) {
            errors.add(new FieldError(field, "Enter a valid phone number"));
        }
        return this;
    }

    /** At least 8 characters with a letter and a digit; at most 72 (BCrypt's limit). */
    public Validator password(String field, String value) {
        if (value == null || value.length() < 8 || value.length() > 72
                || value.chars().noneMatch(Character::isLetter) || value.chars().noneMatch(Character::isDigit)) {
            errors.add(new FieldError(field, "Password must be 8-72 characters with at least one letter and one digit"));
        }
        return this;
    }

    public Validator range(String field, Integer value, int min, int max) {
        if (value == null || value < min || value > max) {
            errors.add(new FieldError(field, "Must be between " + min + " and " + max));
        }
        return this;
    }

    public Validator check(boolean condition, String field, String message) {
        if (!condition) {
            errors.add(new FieldError(field, message));
        }
        return this;
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }

    public void throwIfInvalid() {
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
    }
}
