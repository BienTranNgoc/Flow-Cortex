package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.web.AuthController.RegisterRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.text.Normalizer;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StrongPasswordValidatorTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    record Subject(@StrongPassword String password) {
    }

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static Set<ConstraintViolation<Subject>> validate(String password) {
        return validator.validate(new Subject(password));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Abcdef1!",
            "Abcdef1ế!",
            "Pass phrase 1!",
            "Abcdef1₫",
            "Abcdef1_",
            "VietNam2026#ế"
    })
    void acceptsPasswordsWithAllFourGroups(String password) {
        assertThat(validate(password)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "abcd1234!",
            "ABCD1234!",
            "Abcdefgh!",
            "Abcd1234",
            "Abcdef1 ",
            "Abcdef1ế",
            "12345678",
            "password123"
    })
    void rejectsPasswordsMissingAnyGroup(String password) {
        Set<ConstraintViolation<Subject>> violations = validate(password);

        assertThat(violations).singleElement().satisfies(violation -> {
            assertThat(violation.getPropertyPath()).hasToString("password");
            assertThat(violation.getMessage())
                    .isEqualTo("must include an uppercase letter, a lowercase letter, a number, and a special character");
        });
    }

    @Test
    void rejectsDecomposedVietnameseDiacriticsAsSpecialCharacters() {
        String decomposed = Normalizer.normalize("Abcdef1ế", Normalizer.Form.NFD);
        assertThat(decomposed).isNotEqualTo("Abcdef1ế");
        assertThat(validate(decomposed)).hasSize(1);
    }

    @Test
    void enforcesMinCharactersAndMaxUtf8BytesIndependentlyOnRegisterRequest() {
        String exact72Bytes = "Ab1!" + "ế".repeat(22) + "xy";
        String over72Bytes = "Ab1!" + "ế".repeat(23);
        String sevenCharsNineBytes = "Ab1!xxế";

        assertThat(validator.validate(new RegisterRequest("An", "Tran", null, "an@example.com", exact72Bytes, true)))
                .isEmpty();
        assertThat(validator.validate(new RegisterRequest("An", "Tran", null, "an@example.com", over72Bytes, true)))
                .extracting(v -> v.getPropertyPath().toString())
                .containsOnly("password");
        assertThat(validator.validate(
                new RegisterRequest("An", "Tran", null, "an@example.com", sevenCharsNineBytes, true)))
                .extracting(v -> v.getPropertyPath().toString())
                .containsOnly("password");
    }

    @Test
    void leavesNullAndEmptyToNotBlank() {
        assertThat(validate(null)).isEmpty();
        assertThat(validate("")).isEmpty();
    }
}
