package com.flowcortex.asset.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.asset.application.AssetInUse;
import com.flowcortex.asset.domain.AssetRequestRejected;
import com.flowcortex.asset.web.AssetResponses.AssetUsageEntitiesResponse;
import com.flowcortex.asset.web.AssetResponses.AssetUserResponse;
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
import org.springframework.web.servlet.LocaleResolver;

class AssetRejectionHandlerTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final AssetRejectionHandler handler = new AssetRejectionHandler(messages, localeResolver);

    @Test
    void rejectedMapsParameterIntoValidationProblemDetail() {
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH)).thenReturn("Validation failed");
        when(messages.getMessage("asset.query.invalid", new Object[] {"sort"}, Locale.ENGLISH))
                .thenReturn("Invalid sort");

        ProblemDetail detail = handler.rejected(new AssetRequestRejected("sort"), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getDetail()).isEqualTo("Validation failed");
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("sort", "Invalid sort"));
    }

    @Test
    void unreadableMapsToBodyParameterValidationError() {
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH)).thenReturn("Validation failed");
        when(messages.getMessage("asset.query.invalid", new Object[] {"body"}, Locale.ENGLISH))
                .thenReturn("Invalid body");

        ProblemDetail detail = handler.unreadable(request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("body", "Invalid body"));
    }

    @Test
    void inUseReturnsConflictWithUsageEntities() {
        UUID entityId = UUID.randomUUID();
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("asset.inUse", null, Locale.ENGLISH)).thenReturn("Asset is in use");

        ProblemDetail detail = handler.inUse(new AssetInUse(List.of(new AssetUser(entityId, "brand", "Brand A"))),
                request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(detail.getDetail()).isEqualTo("Asset is in use");
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/conflict"));
        assertThat(detail.getProperties()).containsEntry("code", "asset.inUse");
        assertThat(detail.getProperties().get("usage")).isEqualTo(
                new AssetUsageEntitiesResponse(List.of(new AssetUserResponse(entityId, "brand", "Brand A"))));
    }
}
