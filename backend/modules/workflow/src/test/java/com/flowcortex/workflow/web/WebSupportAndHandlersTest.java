package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.InvalidStepPositionException;
import com.flowcortex.workflow.api.InvalidVersionSideException;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.StepEdit;
import com.flowcortex.workflow.api.UpdateWorkflow;
import com.flowcortex.workflow.api.batch.BatchRequestException;
import com.flowcortex.workflow.api.runhistory.RunHistoryRequestException;
import com.flowcortex.workflow.api.schedule.ScheduleRequestException;
import com.flowcortex.workflow.application.MarketplaceStepTypeCatalogue;
import com.flowcortex.workflow.application.RunFeedbackRequestException;
import com.flowcortex.workflow.application.StepEditRequestException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;

class WebSupportAndHandlersTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private void stubMessages() {
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(eq("problem.validationFailed"), eq(null), eq(Locale.ENGLISH)))
                .thenReturn("Validation failed");
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH)))
                .thenReturn("Invalid field value");
    }

    @Test
    void allRejectionHandlersProduce400ProblemDetail() {
        stubMessages();
        LocalizedMessage msg = new LocalizedMessage("field.invalid");

        ProblemDetail batch = new BatchRejectionHandler(messages, localeResolver)
                .rejected(new BatchRequestException("rows", msg), request);
        assertProblem(batch, "rows");

        RunFeedbackRequestException fbEx = mock(RunFeedbackRequestException.class);
        when(fbEx.field()).thenReturn("verdict");
        when(fbEx.detail()).thenReturn(msg);
        ProblemDetail fb = new RunFeedbackRejectionHandler(messages, localeResolver).rejected(fbEx, request);
        assertProblem(fb, "verdict");

        ProblemDetail hist = new RunHistoryRejectionHandler(messages, localeResolver)
                .rejected(new RunHistoryRequestException("status", msg), request);
        assertProblem(hist, "status");

        ProblemDetail sched = new ScheduleRejectionHandler(messages, localeResolver)
                .rejected(new ScheduleRequestException("timezone", msg), request);
        assertProblem(sched, "timezone");

        StepEditRequestException stepEditEx = mock(StepEditRequestException.class);
        when(stepEditEx.field()).thenReturn("fields");
        when(stepEditEx.detail()).thenReturn(msg);
        ProblemDetail stepEdit = new StepEditRejectionHandler(messages, localeResolver).rejected(stepEditEx, request);
        assertProblem(stepEdit, "fields");

        ProblemDetail stepPos = new StepPositionRejectionHandler(messages, localeResolver)
                .rejected(new InvalidStepPositionException(msg), request);
        assertProblem(stepPos, "position");

        ProblemDetail upload = new UploadRejectionHandler(messages, localeResolver)
                .rejected(new UploadRejectedException("file", msg), request);
        assertProblem(upload, "file");

        ProblemDetail side = new VersionSideRejectionHandler(messages, localeResolver)
                .rejected(new InvalidVersionSideException("source", msg), request);
        assertProblem(side, "source");
    }

    private static void assertProblem(ProblemDetail detail, String field) {
        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getDetail()).isEqualTo("Validation failed");
        assertThat(detail.getProperties()).containsKey("errors");
        @SuppressWarnings("unchecked")
        Map<String, String> errors = (Map<String, String>) detail.getProperties().get("errors");
        assertThat(errors).containsEntry(field, "Invalid field value");
    }

    @Test
    void currentUserResolverReturnsIdOrThrowsNotFound() {
        UserDirectory directory = mock(UserDirectory.class);
        CurrentUserResolver resolver = new CurrentUserResolver(directory);
        UUID userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();

        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(userId);
        when(directory.findById(userId)).thenReturn(Optional.of(user));
        assertThat(resolver.require(jwt)).isEqualTo(userId);

        when(directory.findById(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resolver.require(jwt)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void authoringRequestsMapAllBranches() {
        JsonMapper mapper = JsonMapper.builder().build();
        assertThat(AuthoringRequests.name(new CreateWorkflowRequest("  Demo  "))).isEqualTo("Demo");

        UpdateWorkflow withName = AuthoringRequests.update(new UpdateWorkflowRequest("  New  ", "published", true, false));
        assertThat(withName.name()).isEqualTo("New");
        assertThat(withName.status()).isEqualTo("published");

        UpdateWorkflow withoutName = AuthoringRequests.update(new UpdateWorkflowRequest(null, null, null, null));
        assertThat(withoutName.name()).isNull();

        NewStep stepNullConfig = AuthoringRequests.newStep(new CreateStepRequest("s", "llm", null, null, 1));
        assertThat(stepNullConfig.config()).isNull();

        NewStep stepJsonNull = AuthoringRequests.newStep(new CreateStepRequest("s", "llm", null, NullNode.getInstance(), 1));
        assertThat(stepJsonNull.config()).isNull();

        NewStep stepWithConfig = AuthoringRequests.newStep(
                new CreateStepRequest("s", "llm", "in", mapper.readTree("{\"a\":1}"), 2));
        assertThat(stepWithConfig.config()).isEqualTo("{\"a\":1}");

        StepEdit edit = AuthoringRequests.stepEdit(new UpdateStepRequest("n", "ref", mapper.readTree("{\"b\":2}"), "llm"));
        assertThat(edit.config()).isEqualTo("{\"b\":2}");
    }

    @Test
    void shareKeyRateLimitsAndExceptionsAndValidators() {
        ShareKeyRateLimitProperties props = new ShareKeyRateLimitProperties(30, Duration.ofMinutes(1));
        RateLimitDefinition def = new ShareKeyRateLimits().workflowShareKeyLimit(props);
        assertThat(def.name()).isEqualTo(ShareKeyRateLimits.SHARE_KEY);
        assertThat(def.capacity()).isEqualTo(30);
        assertThat(def.period()).isEqualTo(Duration.ofMinutes(1));

        ShareKeyRateLimitedException exSubSec = new ShareKeyRateLimitedException(Duration.ofMillis(100));
        assertThat(exSubSec.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");

        ShareKeyRateLimitedException exTwoSec = new ShareKeyRateLimitedException(Duration.ofMillis(1500));
        assertThat(exTwoSec.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");

        MarketplaceSearch.Validator searchValidator = new MarketplaceSearch.Validator();
        assertThat(searchValidator.isValid(null, null)).isTrue();
        assertThat(searchValidator.isValid("one two", null)).isTrue();
        assertThat(searchValidator.isValid("a ".repeat(10), null)).isFalse();

        MarketplaceSort.Validator sortValidator = new MarketplaceSort.Validator();
        assertThat(sortValidator.isValid(null, null)).isTrue();
        assertThat(sortValidator.isValid("trending", null)).isTrue();
        assertThat(sortValidator.isValid("invalid", null)).isFalse();

        MarketplaceStepTypeCatalogue catalogue = mock(MarketplaceStepTypeCatalogue.class);
        when(catalogue.types()).thenReturn(Set.of("llm", "http"));
        MarketplaceStepTypes.Validator stepTypesValidator = new MarketplaceStepTypes.Validator(catalogue);
        assertThat(stepTypesValidator.isValid(null, null)).isTrue();
        assertThat(stepTypesValidator.isValid(List.of("llm"), null)).isTrue();
        assertThat(stepTypesValidator.isValid(List.of("unknown"), null)).isFalse();

        AdminSurfaceInterceptor interceptor = new AdminSurfaceInterceptor(true);
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration reg = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(reg);
        interceptor.addInterceptors(registry);
        verify(reg).addPathPatterns("/api/v1/admin/**");
    }

    @Test
    void csvTableAndStrictDeserializersCoverEdgeCases() {
        String csv = CsvTable.render(List.of("A", "B"), List.of(List.of("", "plain")));
        assertThat(csv).contains("\"\",\"plain\"");

        JsonMapper mapper = JsonMapper.builder().build();
        RatingHolder rating = mapper.readValue("{\"rating\":4.5}", RatingHolder.class);
        assertThat(rating.rating()).isEqualByComparingTo(new BigDecimal("4.5"));
    }

    private record RatingHolder(
            @tools.jackson.databind.annotation.JsonDeserialize(using = StrictRatingDeserializer.class)
            BigDecimal rating) {
    }
}
