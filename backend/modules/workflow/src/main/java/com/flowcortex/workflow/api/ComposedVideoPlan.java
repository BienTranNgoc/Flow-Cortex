package com.flowcortex.workflow.api;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The approved scene plan of one composed video, always 9:16. {@link #of} is the validating entry point: it trims the
 * texts and refuses a plan outside the limits, naming the failing field.
 */
public record ComposedVideoPlan(
        @NotBlank @Size(max = 120) @Pattern(regexp = "\\P{Cc}*") String title,
        @NotNull Audio audio,
        @NotNull @Size(min = 1, max = 6) List<@NotNull @Valid Scene> scenes) {

    /** The database stores no NUL character in a JSON value. */
    private static final String NO_NUL = "[^\\x00]*";

    /** Who reads the narration, or nobody. */
    public enum Audio {
        VOICE_FEMALE, VOICE_MALE, NONE
    }

    /** The rules that hold only when a voice reads the plan. */
    interface Voiced {
    }

    /** One scene: its narration and exactly one picture source, a member's photo or an English picture prompt. */
    public record Scene(
            @NotNull @Size(max = 300) @Pattern(regexp = NO_NUL) @NotBlank(groups = Voiced.class) String narration,
            UUID uploadId,
            @Size(max = 2000) @Pattern(regexp = NO_NUL) String prompt) {

        @AssertTrue(message = "a scene takes exactly one of uploadId and prompt")
        boolean hasOnePictureSource() {
            return (uploadId == null) != (prompt == null);
        }
    }

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    /**
     * @throws ConstraintViolationException (a 400 with field errors) if the title, the audio, the number of scenes or
     *         a scene is outside the limits
     */
    public static ComposedVideoPlan of(String title, Audio audio, List<Scene> scenes) {
        List<Scene> trimmed = scenes == null ? null : scenes.stream().map(ComposedVideoPlan::trimmed).toList();
        ComposedVideoPlan plan = new ComposedVideoPlan(title == null ? null : title.strip(), audio, trimmed);
        Class<?>[] groups = audio == Audio.NONE
                ? new Class<?>[] {Default.class}
                : new Class<?>[] {Default.class, Voiced.class};
        Set<ConstraintViolation<ComposedVideoPlan>> violations = VALIDATOR.validate(plan, groups);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        return plan;
    }

    private static Scene trimmed(Scene scene) {
        if (scene == null) {
            return null;
        }
        String narration = scene.narration() == null ? "" : scene.narration().strip();
        String prompt = scene.prompt() == null || scene.prompt().isBlank() ? null : scene.prompt().strip();
        return new Scene(narration, scene.uploadId(), prompt);
    }
}
