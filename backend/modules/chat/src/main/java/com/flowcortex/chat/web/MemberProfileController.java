package com.flowcortex.chat.web;

import com.flowcortex.chat.personal.InstructionStore;
import com.flowcortex.chat.personal.MemberContext;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/chat/profile} — what the assistant is told about the signed-in member besides the remembered
 * facts of {@link MemoryController}. Not gated by the chat switch: nothing here calls the model. A part that
 * cannot be read fails the request, so the member is never shown it as empty.
 */
@RestController("chatMemberProfileController")
@RequestMapping("/api/v1/chat/profile")
class MemberProfileController {

    private final OnboardingProfiles onboarding;
    private final MemberContext members;
    private final InstructionStore instructions;
    private final ChatCaller caller;

    MemberProfileController(OnboardingProfiles onboarding, MemberContext members, InstructionStore instructions,
            ChatCaller caller) {
        this.onboarding = onboarding;
        this.members = members;
        this.instructions = instructions;
        this.caller = caller;
    }

    @Schema(name = "ChatMemberAnswers", description = "The stored onboarding answers; null or empty when unanswered. "
            + "The answer 'other' is stored but tells the assistant nothing.")
    record AnswersView(String aiLevel, List<String> industries, List<String> contentTypes, String usageType) {

        static AnswersView of(OnboardingProfile profile) {
            return new AnswersView(profile.aiLevel(), profile.industries(), profile.contentTypes(),
                    profile.usageType());
        }
    }

    @Schema(name = "ChatMemberProfile")
    record ProfileView(AnswersView answers,
            @Schema(allowableValues = {"new", "activating", "returning", "neutral"},
                    description = "neutral when the stage could not be read") String stage,
            @Schema(description = "Empty when the member wrote none") String instructions) {
    }

    @Schema(name = "ChatInstructions")
    record InstructionsBody(@Schema(requiredMode = Schema.RequiredMode.REQUIRED,
            description = "At most 1500 characters; empty removes them") String text) {
    }

    @Operation(operationId = "getChatMemberProfile")
    @ApiResponse(responseCode = "200")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ProfileView profile(@AuthenticationPrincipal Jwt jwt) {
        UUID owner = caller.require(jwt).id();
        AnswersView answers = onboarding.find(owner).map(AnswersView::of)
                .orElseGet(() -> new AnswersView(null, List.of(), List.of(), null));
        return new ProfileView(answers, members.stage(owner).wire(), instructions.find(owner).orElse(""));
    }

    @Operation(operationId = "saveChatInstructions")
    @ApiResponse(responseCode = "200", description = "The text as stored")
    @ApiResponse(responseCode = "400", description = "validation-failed (errors.text)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PutMapping(value = "/instructions", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    InstructionsBody saveInstructions(@AuthenticationPrincipal Jwt jwt, @RequestBody InstructionsBody body) {
        UUID owner = caller.require(jwt).id();
        InstructionsInput input = InstructionsInput.of(body.text());
        instructions.save(owner, input.text());
        return new InstructionsBody(input.text());
    }
}
