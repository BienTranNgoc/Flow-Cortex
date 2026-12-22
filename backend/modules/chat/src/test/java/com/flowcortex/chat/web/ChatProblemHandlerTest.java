package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.LocaleResolver;

class ChatProblemHandlerTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final ChatProblemHandler handler = new ChatProblemHandler(messages, localeResolver);

    @Test
    void rendersProblemDetailWithPropertiesAndFieldErrors() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH)))
                .thenAnswer(inv -> ((LocalizedMessage) inv.getArgument(0)).getCodes()[0]);

        ChatProblemException withErrors = ChatProblemException.cardInvalid(
                Map.of("productName", new LocalizedMessage("chat.card.invalid.name")))
                .with("extra", 42);

        ProblemDetail detail = handler.problem(withErrors, request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/chat-card-invalid"));
        assertThat(detail.getProperties()).containsEntry("code", "chat-card-invalid");
        assertThat(detail.getProperties()).containsEntry("extra", 42);
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("productName", "chat.card.invalid.name"));

        ChatProblemException withoutErrors = ChatProblemException.disabled();
        ProblemDetail simple = handler.problem(withoutErrors, request);
        assertThat(simple.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        assertThat(simple.getProperties()).doesNotContainKey("errors");
    }

    @Test
    void allProblemExceptionFactoriesCarryExpectedStatusCodeAndProperties() {
        Instant at = Instant.parse("2026-12-01T10:00:00Z");

        assertThat(ChatProblemException.conversationNotFound().code()).isEqualTo("chat-conversation-not-found");
        assertThat(ChatProblemException.memoryFactNotFound().code()).isEqualTo("chat-memory-fact-not-found");
        assertThat(ChatProblemException.folderNotFound().code()).isEqualTo("chat-folder-not-found");
        assertThat(ChatProblemException.folderLimit(10).code()).isEqualTo("chat-folder-limit");
        assertThat(ChatProblemException.messageNotFound().code()).isEqualTo("chat-message-not-found");
        assertThat(ChatProblemException.turnInProgress().code()).isEqualTo("chat-turn-in-progress");
        assertThat(ChatProblemException.turnNotRetryable().code()).isEqualTo("chat-turn-not-retryable");
        assertThat(ChatProblemException.idempotencyKeyReused().code()).isEqualTo("idempotency-key-reused");
        assertThat(ChatProblemException.cardImagesExpired().code()).isEqualTo("chat-card-images-expired");
        assertThat(ChatProblemException.cardExpired().code()).isEqualTo("chat-card-expired");
        assertThat(ChatProblemException.cardEstimateChanged(Map.of("totalCredits", 5)).properties())
                .containsKey("estimate");
        assertThat(ChatProblemException.quotaExhausted(at).properties()).containsEntry("resumeAt", at);
        assertThat(ChatProblemException.rateLimited(at).properties()).containsEntry("resumeAt", at);
        assertThat(ChatProblemException.validationFailed(Map.of("k", new LocalizedMessage("m"))).fieldErrors())
                .containsKey("k");
    }
}
