package com.flowcortex.onboarding.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.application.FirstResultService;
import com.flowcortex.onboarding.infrastructure.FirstResultRepository.Reported;
import com.flowcortex.onboarding.web.FirstResultController.FirstResultClaimResponse;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class FirstResultControllerTest {

    private final UUID userId = UUID.randomUUID();
    private FirstResultService firstResults;
    private UserDirectory userDirectory;
    private FirstResultController controller;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        firstResults = mock(FirstResultService.class);
        userDirectory = mock(UserDirectory.class);
        controller = new FirstResultController(firstResults, userDirectory);
        jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(userId.toString());
        CurrentUser user = new CurrentUser(userId, userId, "member@flowcortex.dev", "Member", "MEMBER", "ACTIVE",
                true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
    }

    @Test
    void claimReturnsOkWhenReportedAndNoContentWhenEmpty() {
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        when(firstResults.claim(userId))
                .thenReturn(Optional.of(new Reported(runId, workflowId)))
                .thenReturn(Optional.empty());

        ResponseEntity<FirstResultClaimResponse> claimed = controller.claim(jwt);
        assertThat(claimed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(claimed.getBody()).isEqualTo(new FirstResultClaimResponse(runId, workflowId));

        ResponseEntity<FirstResultClaimResponse> empty = controller.claim(jwt);
        assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(empty.getBody()).isNull();
    }

    @Test
    void claimThrowsNotFoundWhenUserDoesNotExist() {
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.claim(jwt)).isInstanceOf(NotFoundException.class);
    }
}
