package com.flowcortex.community.web;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** At least one character is neither a space of any kind, a control nor a zero-width one; {@code null} is valid. */
@Documented
@Constraint(validatedBy = VisibleText.Validator.class)
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@interface VisibleText {

    String message() default "must not be blank";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** {@code @NotBlank} alone lets every space above U+0020 through. */
    final class Validator implements ConstraintValidator<VisibleText, String> {

        @Override
        public boolean isValid(String text, ConstraintValidatorContext context) {
            return text == null || text.codePoints().anyMatch(Validator::visible);
        }

        private static boolean visible(int character) {
            return !Character.isWhitespace(character) && !Character.isSpaceChar(character)
                    && !Character.isISOControl(character) && Character.getType(character) != Character.FORMAT;
        }
    }
}
