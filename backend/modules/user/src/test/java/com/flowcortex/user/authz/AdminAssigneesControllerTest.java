package com.flowcortex.user.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.user.api.AdminAssignee;
import com.flowcortex.user.api.AdminPermissions;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.LocaleResolver;

class AdminAssigneesControllerTest {

    private final AdminPermissions permissions = mock(AdminPermissions.class);
    private final AdminAssigneesController controller = new AdminAssigneesController(permissions);

    @Test
    void listReturnsHoldersWhenCallerHasPermission() {
        UUID callerId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").subject(callerId.toString()).build();
        List<AdminAssignee> expected = List.of(new AdminAssignee(UUID.randomUUID(), "Agent", "agent@example.com"));
        when(permissions.holders(Permission.SUPPORT_TICKET_REPLY)).thenReturn(expected);

        ResponseEntity<List<AdminAssignee>> response = controller.list(jwt, "support.ticket.reply");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(expected);
        verify(permissions).require(callerId, Permission.SUPPORT_TICKET_ASSIGN);
    }

    @Test
    void listThrowsInvalidAssigneeListWhenUnknownOrMissing() {
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").subject(UUID.randomUUID().toString()).build();

        assertThatThrownBy(() -> controller.list(jwt, "unknown.key"))
                .isInstanceOf(InvalidAssigneeListException.class);
        assertThatThrownBy(() -> controller.list(jwt, null))
                .isInstanceOf(InvalidAssigneeListException.class);
    }

    @Test
    void problemHandlerFormatsBadRequestProblemDetail() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        AssigneesProblemHandler handler = new AssigneesProblemHandler(messages, localeResolver);
        HttpServletRequest request = mock(HttpServletRequest.class);
        LocalizedMessage reason = new LocalizedMessage("user.assignees.error.for");

        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH)))
                .thenReturn("Validation failed", "Invalid list");

        ProblemDetail detail = handler.invalidList(new InvalidAssigneeListException(reason), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("for", "Invalid list"));
    }
}
