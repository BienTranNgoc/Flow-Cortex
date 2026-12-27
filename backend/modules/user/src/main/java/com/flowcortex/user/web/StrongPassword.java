package com.flowcortex.user.web;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Requires at least one uppercase letter, lowercase letter, digit, and non-whitespace special
 * character. Null or empty values pass so {@code @NotBlank} reports missing input once.
 */
@Documented
@Constraint(validatedBy = StrongPasswordValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface StrongPassword {

    String OPENAPI_DESCRIPTION =
            "At least 8 characters and at most 72 UTF-8 bytes, with uppercase, lowercase, digit, and symbol.";

    String message() default "must include an uppercase letter, a lowercase letter, a number, and a special character";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
