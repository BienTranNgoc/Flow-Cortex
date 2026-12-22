package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.PriceRow;
import com.flowcortex.credit.api.PriceTable;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.api.AccessLogEntryView;
import com.flowcortex.workflow.api.BuilderSummaryView;
import com.flowcortex.workflow.api.DayCount;
import com.flowcortex.workflow.api.LinkGrantView;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.SharePage;
import com.flowcortex.workflow.api.ShareSettingsView;
import com.flowcortex.workflow.api.SharedWorkflowView;
import com.flowcortex.workflow.api.StepParamSchema;
import com.flowcortex.workflow.api.VisibilityAuditEntryView;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.api.WorkflowGraphView;
import com.flowcortex.workflow.api.WorkflowGraphs;
import com.flowcortex.workflow.api.WorkflowReadiness;
import com.flowcortex.workflow.api.WorkflowReadinessReader;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.application.Caller;
import com.flowcortex.workflow.application.ShareExpiry;
import com.flowcortex.workflow.application.StepTypesView;
import com.flowcortex.workflow.application.WorkflowDataStore;
import com.flowcortex.workflow.application.WorkflowExamples;
import com.flowcortex.workflow.application.WorkflowSharingService;
import com.flowcortex.workflow.application.WorkflowUsage;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class WorkflowFeaturesControllerTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID wfId = UUID.randomUUID();
    private final UUID stepId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-01T10:00:00Z");
    private final Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);

    @BeforeEach
    void setUp() {
        when(users.require(jwt)).thenReturn(userId);
    }

    @Test
    void workflowSharingControllerCoversAllRoutesAndRateLimitBranches() {
        WorkflowSharingService sharing = mock(WorkflowSharingService.class);
        RateLimiters limiters = mock(RateLimiters.class);
        RateLimiter limiter = mock(RateLimiter.class);
        when(limiters.named(ShareKeyRateLimits.SHARE_KEY)).thenReturn(limiter);

        WorkflowSharingController controller = new WorkflowSharingController(sharing, users, limiters);
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setRemoteAddr("10.0.0.1");
        http.addHeader("User-Agent", "JUnit");

        ShareSettingsView settings = new ShareSettingsView(WorkflowVisibility.UNLISTED, "k1", now, now);
        when(sharing.setVisibility(eq(Caller.member(userId)), eq(wfId), eq(WorkflowVisibility.UNLISTED),
                eq(ShareExpiry.KEEP), any()))
                .thenReturn(settings);
        assertThat(controller.setVisibility(jwt, wfId, new SetVisibilityRequest("unlisted", null), http)
                .getBody().shareKey()).isEqualTo("k1");

        when(sharing.sharingSettings(Caller.member(userId), wfId)).thenReturn(settings);
        assertThat(controller.getSharing(jwt, wfId).getBody().visibility()).isEqualTo(WorkflowVisibility.UNLISTED);

        when(sharing.regenerateKey(eq(Caller.member(userId)), eq(wfId), any())).thenReturn(settings);
        assertThat(controller.regenerateKey(jwt, wfId, http).getBody().shareKey()).isEqualTo("k1");

        SharedWorkflowView shared = new SharedWorkflowView(wfId, "Demo", "Alice",
                List.of(new SharedWorkflowView.Step(1, "S1", "llm")));
        when(limiter.tryAcquire("10.0.0.1")).thenReturn(Optional.of(Duration.ofSeconds(5)));
        assertThatThrownBy(() -> controller.getByKey(null, "k1", http))
                .isInstanceOf(ShareKeyRateLimitedException.class);

        when(limiter.tryAcquire("10.0.0.1")).thenReturn(Optional.empty());
        when(sharing.sharedView(eq(null), eq("k1"), any())).thenReturn(shared);
        assertThat(controller.getByKey(null, "k1", http).getBody().steps()).hasSize(1);

        when(sharing.sharedView(eq(userId), eq("k1"), any())).thenReturn(shared);
        assertThat(controller.getByKey(jwt, "k1", http).getBody().name()).isEqualTo("Demo");

        LinkGrantView grant = new LinkGrantView(userId, "Alice", now);
        when(sharing.linkGrants(Caller.member(userId), wfId, 100, null))
                .thenReturn(new SharePage<>(List.of(grant), false, null, null));
        assertThat(controller.listLinkGrants(jwt, wfId, 100, null).getBody().data()).hasSize(1);

        when(sharing.revokeGrant(Caller.member(userId), wfId, userId)).thenReturn(1);
        assertThat(controller.revokeLinkGrant(jwt, wfId, userId).getBody().revoked()).isEqualTo(1);

        when(sharing.revokeAllGrants(Caller.member(userId), wfId)).thenReturn(3);
        assertThat(controller.revokeAllLinkGrants(jwt, wfId).getBody().revoked()).isEqualTo(3);

        AccessLogEntryView logEntry = new AccessLogEntryView(UUID.randomUUID(), now, userId, "Alice", "10.0.0.0/24",
                "JUnit");
        when(sharing.accessLog(Caller.member(userId), wfId, 100, null))
                .thenReturn(new SharePage<>(List.of(logEntry), false, null, 7L));
        assertThat(controller.getAccessLog(jwt, wfId, 100, null).getBody().meta().total7d()).isEqualTo(7L);

        when(sharing.accessLog(Caller.member(userId), wfId, 100, "c2"))
                .thenReturn(new SharePage<>(List.of(logEntry), true, "c3", null));
        assertThat(controller.getAccessLog(jwt, wfId, 100, "c2").getBody().meta().total7d()).isZero();

        VisibilityAuditEntryView auditEntry = new VisibilityAuditEntryView(UUID.randomUUID(), now, userId, "Alice",
                WorkflowVisibility.PRIVATE, WorkflowVisibility.UNLISTED, "owner", "10.0.0.0/24", "JUnit");
        when(sharing.visibilityAudit(Caller.member(userId), wfId, 100, null))
                .thenReturn(new SharePage<>(List.of(auditEntry), false, null, null));
        assertThat(controller.getVisibilityAudit(jwt, wfId, 100, null).getBody().data()).hasSize(1);
    }

    @Test
    void dataStoreGraphEstimateReadinessExamplesStepTypesAndBuilderDashboard() throws Exception {
        WorkflowDataStore dataStore = mock(WorkflowDataStore.class);
        WorkflowDataStoreController dsController = new WorkflowDataStoreController(dataStore, users);
        WorkflowDataStore.Entry entry = new WorkflowDataStore.Entry(
                "k1", new ObjectMapper().readTree("{\"a\":1}"), "json", 7, true, now, now);
        WorkflowDataStore.Summary summary = new WorkflowDataStore.Summary("k1", "json", 7, true, now, now);
        when(dataStore.list(Caller.member(userId), wfId))
                .thenReturn(new WorkflowDataStore.Listing(List.of(summary), 100, 65536));
        assertThat(dsController.listWorkflowData(jwt, wfId).getBody().entries()).hasSize(1);

        when(dataStore.get(Caller.member(userId), wfId, "k1")).thenReturn(entry);
        assertThat(dsController.getWorkflowData(jwt, wfId, "k1").getBody().key()).isEqualTo("k1");

        when(dataStore.put(eq(Caller.member(userId)), eq(wfId), eq("k1"), any(WorkflowDataStore.Change.class), any()))
                .thenReturn(entry);
        assertThat(dsController.putWorkflowData(jwt, wfId, "k1", "{\"value\":{\"a\":1}}").getBody().valueText())
                .isEqualTo("{\"a\":1}");

        assertThat(dsController.deleteWorkflowData(jwt, wfId, "k1", now).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        verify(dataStore).delete(Caller.member(userId), wfId, "k1", WorkflowDataStore.Seen.at(now));
        dsController.deleteWorkflowData(jwt, wfId, "k1", null);
        verify(dataStore).delete(Caller.member(userId), wfId, "k1", WorkflowDataStore.Seen.UNCHECKED);

        WorkflowGraphs graphs = mock(WorkflowGraphs.class);
        WorkflowGraphController graphController = new WorkflowGraphController(graphs, users);
        WorkflowGraphView graphView = new WorkflowGraphView(wfId,
                List.of(new WorkflowGraphView.Node(stepId, 1, "S1", "llm", "inline", true)),
                List.of(new WorkflowGraphView.Edge(stepId, stepId, "previous")),
                List.of(new WorkflowGraphView.Problem(stepId, 1, "MALFORMED")));
        when(graphs.graphOf(userId, wfId)).thenReturn(graphView);
        assertThat(graphController.getWorkflowGraph(jwt, wfId).getBody().nodes()).hasSize(1);

        WorkflowEstimates estimates = mock(WorkflowEstimates.class);
        WorkflowEstimateController estController = new WorkflowEstimateController(estimates, users, credits);
        when(credits.enabled()).thenReturn(false);
        assertThatThrownBy(() -> estController.getWorkflowEstimate(jwt, wfId))
                .isInstanceOf(LocalizedStatusException.class);
        when(credits.enabled()).thenReturn(true);
        when(estimates.estimateOf(userId, wfId)).thenReturn(new WorkflowEstimateView(10,
                List.of(new WorkflowEstimateView.Line(stepId, 1, "llm", 10))));
        assertThat(estController.getWorkflowEstimate(jwt, wfId).getBody().totalCredits()).isEqualTo(10);

        WorkflowReadinessReader readinessReader = mock(WorkflowReadinessReader.class);
        MessageSource messages = mock(MessageSource.class);
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH))).thenReturn("Missing key");
        WorkflowReadinessController readinessController = new WorkflowReadinessController(
                readinessReader, users, messages);
        WorkflowReadiness readiness = new WorkflowReadiness(false,
                List.of(new WorkflowReadiness.Fault(1, stepId, WorkflowReadiness.Kind.INCOMPLETE,
                        new LocalizedMessage("fault"))),
                List.of(new WorkflowReadiness.Warning(1, stepId, new LocalizedMessage("warning"))),
                List.of("video"));
        when(readinessReader.readinessOf(userId, wfId)).thenReturn(readiness);
        assertThat(readinessController.getWorkflowReadiness(jwt, wfId, Locale.ENGLISH).getBody().faults())
                .hasSize(1);

        WorkflowExamples examples = mock(WorkflowExamples.class);
        WorkflowExamplesController examplesController = new WorkflowExamplesController(
                examples, users, credits, mock(WorkflowCostEstimator.class));
        WorkflowExamples.Example example = new WorkflowExamples.Example("ex-1", "chain", "Title", "Desc", "hi",
                List.of("llm"));
        when(examples.list(Locale.ENGLISH)).thenReturn(List.of(example));
        when(credits.estimate(List.of("llm"))).thenReturn(5L);
        assertThat(examplesController.listWorkflowExamples(jwt, Locale.ENGLISH).getBody().get(0).estimatedCredits())
                .isEqualTo(5L);
        when(credits.enabled()).thenReturn(false);
        assertThat(examplesController.listWorkflowExamples(jwt, Locale.ENGLISH).getBody().get(0).estimatedCredits())
                .isNull();

        WorkflowView createdWf = new WorkflowView(wfId, userId, "Demo", WorkflowVisibility.PRIVATE, now, now, List.of(),
                true, "draft", null, null);
        when(examples.instantiate(userId, "ex-1", Locale.ENGLISH)).thenReturn(createdWf);
        assertThat(examplesController.useWorkflowExample(jwt, "ex-1", Locale.ENGLISH).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        StepTypesView stepTypes = mock(StepTypesView.class);
        StepTypesController stepTypesController = new StepTypesController(stepTypes, users);
        StepTypesView.Entry stEntry = new StepTypesView.Entry("llm",
                StepParamSchema.open(ParamField.text("prompt")),
                List.of(new ModelOption("gpt", "openai", "OpenAI", "OpenAI", "pro")),
                List.of("pro"),
                new PriceTable("rate_card", List.of(new PriceRow(PricingUnit.PER_REQUEST, "openai", "gpt",
                        Map.of(), BigDecimal.ONE, true)), 5L),
                true,
                new StepTypesView.Files(List.of(), List.of(), false, false));
        when(stepTypes.list()).thenReturn(List.of(stEntry));
        assertThat(stepTypesController.getStepTypes(jwt).getBody()).hasSize(1);

        WorkflowUsage usage = mock(WorkflowUsage.class);
        BuilderDashboardController dashController = new BuilderDashboardController(usage, users);
        when(usage.builderSummary(userId)).thenReturn(new BuilderSummaryView(3, 1, 42));
        assertThat(dashController.summary(jwt).getBody().totalRuns()).isEqualTo(42);
        when(usage.builderChart(userId, 7))
                .thenReturn(List.of(new DayCount(LocalDate.of(2026, 12, 1), 2, 0)));
        assertThat(dashController.runsChart(jwt, "7d").getBody().series()).hasSize(1);
    }
}
