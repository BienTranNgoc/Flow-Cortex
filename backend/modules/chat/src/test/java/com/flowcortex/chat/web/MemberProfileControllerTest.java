package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.personal.InstructionStore;
import com.flowcortex.chat.personal.MemberContext;
import com.flowcortex.chat.personal.Stage;
import com.flowcortex.chat.web.MemberProfileController.AnswersView;
import com.flowcortex.chat.web.MemberProfileController.InstructionsBody;
import com.flowcortex.chat.web.MemberProfileController.ProfileView;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import com.flowcortex.user.api.CurrentUser;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class MemberProfileControllerTest {

    private final OnboardingProfiles onboarding = mock(OnboardingProfiles.class);
    private final MemberContext members = mock(MemberContext.class);
    private final InstructionStore instructions = mock(InstructionStore.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final MemberProfileController controller = new MemberProfileController(onboarding, members, instructions,
            caller);

    private final UUID owner = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(owner);
        when(caller.require(jwt)).thenReturn(user);
        when(members.stage(owner)).thenReturn(Stage.NEW);
    }

    @Test
    void theProfileShowsTheAnswersStageAndInstructionsOrThatThereAreNone() {
        when(onboarding.find(owner)).thenReturn(Optional.empty(), Optional.of(
                new OnboardingProfile("tried", List.of("sales"), List.of("video"), "team", null)));
        when(instructions.find(owner)).thenReturn(Optional.empty(), Optional.of("Short"));

        assertThat(controller.profile(jwt)).isEqualTo(
                new ProfileView(new AnswersView(null, List.of(), List.of(), null), "new", ""));
        assertThat(controller.profile(jwt)).isEqualTo(
                new ProfileView(new AnswersView("tried", List.of("sales"), List.of("video"), "team"), "new", "Short"));
    }

    @Test
    void anUnreadablePartFailsTheRequestInsteadOfLookingEmpty() {
        when(onboarding.find(owner)).thenThrow(new IllegalStateException("db"));

        assertThatThrownBy(() -> controller.profile(jwt)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void instructionsAreCleanedBeforeTheyAreStoredAndAnEmptyTextRemovesThem() {
        InstructionsBody saved = controller.saveInstructions(jwt, new InstructionsBody("  Line 1\r\nLine\u0000 2  "));

        assertThat(saved.text()).isEqualTo("Line 1\nLine 2");
        verify(instructions).save(owner, "Line 1\nLine 2");

        assertThat(controller.saveInstructions(jwt, new InstructionsBody(" \n ")).text()).isEmpty();
        verify(instructions).save(owner, "");
    }

    @Test
    void aMissingOrTooLongTextIsRefusedOnItsField() {
        controller.saveInstructions(jwt, new InstructionsBody("😀".repeat(1500)));
        verify(instructions).save(owner, "😀".repeat(1500));

        for (String text : new String[] {null, "x".repeat(1501)}) {
            assertThatThrownBy(() -> controller.saveInstructions(jwt, new InstructionsBody(text)))
                    .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                        assertThat(e.code()).isEqualTo("validation-failed");
                        assertThat(e.fieldErrors()).containsOnlyKeys("text");
                    });
        }
        verify(instructions, never()).save(any(), org.mockito.ArgumentMatchers.startsWith("x"));
    }
}
