package com.loopback.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an endpoint that every logged-in user may call (the service then decides what each role may see).
 * It exists so that "no role rule" is always a visible, deliberate choice, never an oversight.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface AnyRole {
}
