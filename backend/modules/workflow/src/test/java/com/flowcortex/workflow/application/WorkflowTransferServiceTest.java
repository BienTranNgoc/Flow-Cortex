package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.application.WorkflowTransferService.ImportResult;
import com.flowcortex.workflow.application.WorkflowTransferService.ReviewView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowDataEntry;
import com.flowcortex.workflow.domain.WorkflowImportReview;
import com.flowcortex.workflow.domain.WorkflowStatus;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import com.flowcortex.workflow.infrastructure.WorkflowImportReviewRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import jakarta.validation.Validation;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/** {@link WorkflowTransferService}. */
class WorkflowTransferServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-09T10:00:00Z");
    private static final UUID ADMIN = UUID.randomUUID();
    private static final UUID OTHER_ADMIN = UUID.randomUUID();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowStepRepository stepRepository = mock(WorkflowStepRepository.class);
    private final WorkflowImportReviewRepository reviewRepository = mock(WorkflowImportReviewRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final WorkflowDataEntryRepository dataEntryRepository = mock(WorkflowDataEntryRepository.class);
    private final WorkflowDataStore dataStore = mock(WorkflowDataStore.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());
    private final WorkflowTransferService service = new WorkflowTransferService(workflowRepository, stepRepository,
            reviewRepository, dataEntryRepository, dataStore,
            new WorkflowWriteAccess(workflowRepository, registry,
                    Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                    CatalogFixtures.messages()),
            new WorkflowReadinessGuard(), registry, jdbc, Clock.fixed(NOW, ZoneOffset.UTC),
            Map.of("echo", List.of("url")));

    /** A registry that knows {@code workflow.call}, so a review does not also refuse the step's type. */
    private final StepExecutorRegistry registryWithCall = new StepExecutorRegistry(List.of(new EchoStepExecutor(),
            new StepExecutor() {
                @Override
                public String type() {
                    return WorkflowCallStepExecutor.TYPE;
                }

                @Override
                public Mode mode() {
                    return Mode.NESTED;
                }

                @Override
                public Duration maxRuntime() {
                    return Duration.ofMinutes(5);
                }

                @Override
                public String execute(StepContext context) {
                    throw new UnsupportedOperationException();
                }
            }));
    private final WorkflowTransferService serviceWithCall = new WorkflowTransferService(workflowRepository,
            stepRepository, reviewRepository, dataEntryRepository, dataStore,
            new WorkflowWriteAccess(workflowRepository, registryWithCall,
                    Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                    CatalogFixtures.messages()),
            new WorkflowReadinessGuard(), registryWithCall, jdbc, Clock.fixed(NOW, ZoneOffset.UTC), Map.of());

    {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(stepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(reviewRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(reviewRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static StepDefinition step(int order, String type, String config, String inputRef) {
        return new StepDefinition(order, "Step " + order, type, config, inputRef);
    }

    private static byte[] artifactBytes(String name, StepDefinition... steps) {
        return WorkflowArtifacts.write(name, List.of(steps), NOW).toString().getBytes(StandardCharsets.UTF_8);
    }

    private static WorkflowStep entity(UUID workflowId, StepDefinition step) {
        return new WorkflowStep(UUID.randomUUID(), workflowId, (short) step.stepOrder(), step.name(), step.type(),
                step.inputRef(), step.config());
    }

    private static WorkflowImportReview storedReview(UUID owner, byte[] artifact, boolean outbound, Instant expiresAt) {
        return new WorkflowImportReview(UUID.randomUUID(), owner, new String(artifact, StandardCharsets.UTF_8), "{}",
                outbound, artifact.length, NOW.minus(Duration.ofMinutes(1)), expiresAt);
    }

    private WorkflowImportReview openReview(UUID owner, byte[] artifact, boolean outbound) {
        WorkflowImportReview row = storedReview(owner, artifact, outbound, NOW.plus(Duration.ofMinutes(14)));
        when(reviewRepository.findLockedByToken(row.getToken())).thenReturn(Optional.of(row));
        return row;
    }

    private static void assertRefusedWith(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(UnprocessableEntityException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }

    // Export

    @Test
    void exportWritesTheLiveDefinition() {
        Workflow workflow = new Workflow(UUID.randomUUID(), UUID.randomUUID(), "Tóm tắt hằng ngày", true);
        StepDefinition first = step(1, "echo", null, null);
        StepDefinition second = step(2, "echo", "{\"profile\":\"a\"}", "{step:1.output}");
        when(workflowRepository.findActiveById(workflow.getId())).thenReturn(Optional.of(workflow));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId()))
                .thenReturn(List.of(entity(workflow.getId(), first), entity(workflow.getId(), second)));

        WorkflowTransferService.Exported exported = service.export(ADMIN, workflow.getId());

        assertThat(exported.filename()).isEqualTo("tom-tat-hang-ngay.workflow.json");
        assertThat(exported.artifact().get("workflow").get("name").asText()).isEqualTo("Tóm tắt hằng ngày");
        assertThat(exported.artifact().get("steps")).hasSize(2);
        assertThat(exported.artifact().get("exportedAt").asText()).isEqualTo(NOW.toString());
    }

    @Test
    void exportOfADeletedWorkflowIsNotFound() {
        UUID id = UUID.randomUUID();
        when(workflowRepository.findActiveById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.export(ADMIN, id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void exportOfAdVideoIs409() {
        Workflow adVideo = new Workflow(AdVideoWorkflow.ID, Workflow.SYSTEM_OWNER_ID, "Ad Video", true);
        when(workflowRepository.findActiveById(AdVideoWorkflow.ID)).thenReturn(Optional.of(adVideo));

        assertThatThrownBy(() -> service.export(ADMIN, AdVideoWorkflow.ID))
                .isInstanceOf(ConflictException.class);
        verify(stepRepository, never()).findByWorkflowIdOrderByStepOrderAsc(any());
    }

    @Test
    void anExportOverTheReviewCapIsRefusedWith422() {
        Workflow workflow = new Workflow(UUID.randomUUID(), UUID.randomUUID(), "Huge", true);
        String config = "{\"p\":\"" + "x".repeat(49_000) + "\"}";
        List<WorkflowStep> steps = new java.util.ArrayList<>();
        for (int order = 1; order <= 50; order++) {
            steps.add(entity(workflow.getId(), step(order, "echo", config, null)));
        }
        when(workflowRepository.findActiveById(workflow.getId())).thenReturn(Optional.of(workflow));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);

        assertRefusedWith(() -> service.export(ADMIN, workflow.getId()), "ARTIFACT_TOO_LARGE");
    }

    // Review

    @Test
    void aReviewStoresTheParsedArtifactWithA15MinuteToken() {
        byte[] body = artifactBytes("Daily recap", step(1, "echo", null, null), step(2, "echo", null, null));
        when(reviewRepository.countByUserIdAndWorkflowIdIsNullAndExpiresAtAfter(ADMIN, NOW)).thenReturn(0L);

        ReviewView view = service.review(ADMIN, body);

        ArgumentCaptor<WorkflowImportReview> stored = ArgumentCaptor.forClass(WorkflowImportReview.class);
        verify(reviewRepository).saveAndFlush(stored.capture());
        assertThat(stored.getValue().getToken()).isEqualTo(view.token());
        assertThat(stored.getValue().getUserId()).isEqualTo(ADMIN);
        assertThat(stored.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(stored.getValue().getArtifactBytes()).isEqualTo(body.length);
        assertThat(stored.getValue().getWorkflowId()).isNull();
        assertThat(WorkflowArtifacts.read(stored.getValue().getArtifact().getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(WorkflowArtifacts.Parsed.class);
        assertThat(view.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(view.workflowName()).isEqualTo("Daily recap");
        assertThat(view.stepCount()).isEqualTo(2);
        assertThat(view.blocked()).isFalse();
        assertThat(view.issues()).isEmpty();
    }

    @Test
    void anUnknownStepTypeBlocksTheReviewOnThatStepsType() {
        byte[] body = artifactBytes("Daily recap", step(1, "echo", null, null), step(2, "video.teleport", null, null));

        ReviewView view = service.review(ADMIN, body);

        assertThat(view.blocked()).isTrue();
        assertThat(view.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.code()).isEqualTo("step_type_unavailable");
            assertThat(issue.severity()).isEqualTo("blocking");
            assertThat(issue.stepOrder()).isEqualTo(2);
            assertThat(issue.field()).isEqualTo("type");
        });
    }

    private WorkflowTransferService servicePinning(String... runnableEchoModels) {
        CapabilityModels models = mock(CapabilityModels.class);
        when(models.runnable(any())).thenReturn(Map.of("echo", java.util.Arrays.stream(runnableEchoModels)
                .map(key -> new ModelOption(key, "fal", null, null, null)).toList()));
        return new WorkflowTransferService(workflowRepository, stepRepository, reviewRepository, dataEntryRepository,
                dataStore,
                new WorkflowWriteAccess(workflowRepository, registry,
                        Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                        CatalogFixtures.messages(), models),
                new WorkflowReadinessGuard(), registry, jdbc, Clock.fixed(NOW, ZoneOffset.UTC),
                Map.of("echo", List.of("url")));
    }

    @Test
    void importGradingListsAPinFaultAtItsStep() {
        byte[] body = artifactBytes("Daily recap", step(1, "echo", null, null),
                step(2, "echo", "{\"model\":\"veo-3\"}", null));

        ReviewView view = servicePinning("seedance-1-pro").review(ADMIN, body);

        assertThat(view.blocked()).isTrue();
        assertThat(view.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.code()).isEqualTo("step_config_invalid");
            assertThat(issue.severity()).isEqualTo("blocking");
            assertThat(issue.stepOrder()).isEqualTo(2);
            assertThat(issue.field()).isEqualTo("config");
        });
    }

    @Test
    void importGradingAcceptsARunnablePin() {
        byte[] body = artifactBytes("Daily recap", step(1, "echo", "{\"model\":\"seedance-1-pro\"}", null));

        ReviewView view = servicePinning("seedance-1-pro").review(ADMIN, body);

        assertThat(view.blocked()).isFalse();
        assertThat(view.issues()).isEmpty();
    }

    @Test
    void aReferenceToALaterStepIsAdvisoryAndOutboundDestinationsAreListed() {
        byte[] body = artifactBytes("Daily recap",
                step(1, "echo", "{\"url\":\"https://hooks.example.com/x\"}", "{step:2.text}"), step(2, "echo", null, null));

        ReviewView view = service.review(ADMIN, body);

        assertThat(view.blocked()).isFalse();
        assertThat(view.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.code()).isEqualTo("reference_not_earlier");
            assertThat(issue.severity()).isEqualTo("advisory");
            assertThat(issue.stepOrder()).isEqualTo(1);
            assertThat(issue.field()).isEqualTo("inputRef");
        });
        assertThat(view.outbound()).isTrue();
        assertThat(view.outboundTargets()).singleElement().satisfies(target -> {
            assertThat(target.stepOrder()).isEqualTo(1);
            assertThat(target.field()).isEqualTo("url");
            assertThat(target.value()).isEqualTo("https://hooks.example.com/x");
        });
    }

    @Test
    void anInvalidArtifactStoresNothing() {
        assertRefusedWith(() -> service.review(ADMIN, "{\"formatVersion\":2}".getBytes(StandardCharsets.UTF_8)),
                "ARTIFACT_INVALID");

        verifyNoInteractions(reviewRepository, jdbc);
    }

    @Test
    void anInvalidArtifactNamesEachFaultByItsOwnMessageKeyAndKeepsTheMachineReason() {
        String body = "{\"formatVersion\":1,\"exportedAt\":\"yesterday\",\"workflow\":{\"name\":\"X\"},"
                + "\"steps\":[{\"stepOrder\":1,\"name\":null,\"type\":\"echo\",\"inputRef\":null,\"config\":null,"
                + "\"ownerId\":\"x\"}]}";

        assertThatThrownBy(() -> service.review(ADMIN, body.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getDetail().code()).isEqualTo("workflow.artifact.invalid");
                    assertThat(e.getDetail().args()).isEmpty();
                    assertThat(e.getErrors().get("exportedAt").code()).isEqualTo("workflow.artifact.reason.not_a_timestamp");
                    assertThat(e.getErrors().get("steps[0].ownerId").code())
                            .isEqualTo("workflow.artifact.reason.unknown_key");
                    assertThat(e.getErrors().values()).allSatisfy(message -> assertThat(message.args()).isEmpty());
                    assertThat(e.getReasons()).containsEntry("exportedAt", "not_a_timestamp")
                            .containsEntry("steps[0].ownerId", "unknown_key");
                });
    }

    @Test
    void everyReasonTheReaderCanReportHasAMessageKey() throws Exception {
        for (java.lang.reflect.Field field : WorkflowArtifacts.Reason.class.getFields()) {
            String reason = (String) field.get(null);
            assertThat(WorkflowTransferService.reasonMessage(reason).code())
                    .isEqualTo("workflow.artifact.reason." + reason);
        }
    }

    @Test
    void theSixthOpenReviewIs429() {
        when(reviewRepository.countByUserIdAndWorkflowIdIsNullAndExpiresAtAfter(ADMIN, NOW)).thenReturn(5L);

        assertThatThrownBy(() -> service.review(ADMIN, artifactBytes("A", step(1, "echo", null, null))))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(reviewRepository, never()).saveAndFlush(any());
    }

    @Test
    void theReviewTakesTheUserLockBeforeCounting() {
        service.review(ADMIN, artifactBytes("A", step(1, "echo", null, null)));

        InOrder order = inOrder(jdbc, reviewRepository);
        order.verify(jdbc).query(eq("SELECT pg_advisory_xact_lock(hashtext(?))"), (RowCallbackHandler) any(),
                eq("workflow-import-review:" + ADMIN));
        order.verify(reviewRepository).countByUserIdAndWorkflowIdIsNullAndExpiresAtAfter(ADMIN, NOW);
        order.verify(reviewRepository).saveAndFlush(any());
    }

    // Import

    @Test
    void importCreatesADraftUnsharedWorkflowOfTheCallerWithForkingOff() {
        WorkflowImportReview row = openReview(ADMIN,
                artifactBytes("Daily recap", step(1, "echo", null, null), step(2, "echo", "{\"a\":1}", "{step:1.x}")),
                false);

        ImportResult result = service.importReviewed(ADMIN, row.getToken().toString(), null);

        ArgumentCaptor<Workflow> saved = ArgumentCaptor.forClass(Workflow.class);
        verify(workflowRepository).save(saved.capture());
        assertThat(saved.getValue().getOwnerId()).isEqualTo(ADMIN);
        assertThat(saved.getValue().getName()).isEqualTo("Daily recap");
        assertThat(saved.getValue().getStatus()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(saved.getValue().getVisibility()).isEqualTo(WorkflowVisibility.PRIVATE);
        assertThat(saved.getValue().isAllowFork()).isFalse();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<WorkflowStep>> steps = ArgumentCaptor.forClass(List.class);
        verify(stepRepository).saveAll(steps.capture());
        assertThat(steps.getValue()).extracting(WorkflowStep::getWorkflowId)
                .containsOnly(saved.getValue().getId());
        assertThat(steps.getValue()).extracting(WorkflowStep::getStepOrder).containsExactly((short) 1, (short) 2);
        assertThat(steps.getValue().get(1).getConfig()).isEqualTo("{\"a\":1}");
        assertThat(steps.getValue().get(1).getInputRef()).isEqualTo("{step:1.x}");
        assertThat(result.created()).isTrue();
        assertThat(result.view().id()).isEqualTo(saved.getValue().getId());
        assertThat(result.view().steps()).hasSize(2);
    }

    @Test
    void importMarksTheReviewImportedAndDropsTheArtifactAndReview() {
        WorkflowImportReview row = openReview(ADMIN, artifactBytes("A", step(1, "echo", null, null)), false);

        ImportResult result = service.importReviewed(ADMIN, row.getToken().toString(), null);

        assertThat(row.getWorkflowId()).isEqualTo(result.view().id());
        assertThat(row.getImportedAt()).isEqualTo(NOW);
        assertThat(row.getArtifact()).isNull();
        assertThat(row.getReview()).isNull();
        verify(reviewRepository).save(row);
    }

    @Test
    void aRepeatedImportReturnsTheSameWorkflowWith200() {
        Workflow made = Workflow.draft(UUID.randomUUID(), ADMIN, "Daily recap");
        WorkflowImportReview row = storedReview(ADMIN, artifactBytes("A", step(1, "echo", null, null)), false,
                NOW.minus(Duration.ofHours(3)));
        row.markImported(made.getId(), NOW.minus(Duration.ofHours(3)));
        when(reviewRepository.findLockedByToken(row.getToken())).thenReturn(Optional.of(row));
        when(workflowRepository.findActiveById(made.getId())).thenReturn(Optional.of(made));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(made.getId()))
                .thenReturn(List.of(entity(made.getId(), step(1, "echo", null, null))));

        ImportResult result = service.importReviewed(ADMIN, row.getToken().toString(), null);

        assertThat(result.created()).isFalse();
        assertThat(result.view().id()).isEqualTo(made.getId());
        verify(workflowRepository, never()).save(any());
        verify(stepRepository, never()).saveAll(any());
    }

    @Test
    void anExpiredTokenIsRefused() {
        WorkflowImportReview row = storedReview(ADMIN, artifactBytes("A", step(1, "echo", null, null)), false,
                NOW.minusSeconds(1));
        when(reviewRepository.findLockedByToken(row.getToken())).thenReturn(Optional.of(row));

        assertRefusedWith(() -> service.importReviewed(ADMIN, row.getToken().toString(), null),
                "IMPORT_TOKEN_EXPIRED");
        verify(workflowRepository, never()).save(any());
    }

    @Test
    void anotherAdminsTokenIsRefusedLikeAnExpiredOne() {
        WorkflowImportReview row = openReview(OTHER_ADMIN, artifactBytes("A", step(1, "echo", null, null)), false);

        assertRefusedWith(() -> service.importReviewed(ADMIN, row.getToken().toString(), null),
                "IMPORT_TOKEN_EXPIRED");
        assertRefusedWith(() -> service.importReviewed(ADMIN, UUID.randomUUID().toString(), null),
                "IMPORT_TOKEN_EXPIRED");
        verify(workflowRepository, never()).save(any());
    }

    @Test
    void aMalformedTokenIsRefusedLikeAnExpiredOne() {
        assertRefusedWith(() -> service.importReviewed(ADMIN, "abc", null), "IMPORT_TOKEN_EXPIRED");
        assertRefusedWith(() -> service.importReviewed(ADMIN, null, null), "IMPORT_TOKEN_EXPIRED");

        verifyNoInteractions(reviewRepository);
    }

    @Test
    void aTypeSwitchedOffSinceTheReviewBlocksTheImport() {
        WorkflowImportReview row = openReview(ADMIN,
                artifactBytes("A", step(1, "echo", null, null), step(2, "video.teleport", null, null)), false);

        assertThatThrownBy(() -> service.importReviewed(ADMIN, row.getToken().toString(), null))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("IMPORT_BLOCKED");
                    assertThat(e.getErrors()).containsOnlyKeys("step2.type");
                });
        verify(workflowRepository, never()).save(any());
        assertThat(row.getWorkflowId()).isNull();
    }

    @Test
    void anOutboundReviewWithoutAcknowledgmentIsRefused() {
        WorkflowImportReview row = openReview(ADMIN,
                artifactBytes("A", step(1, "echo", "{\"url\":\"https://hooks.example.com/x\"}", null)), true);

        assertRefusedWith(() -> service.importReviewed(ADMIN, row.getToken().toString(), null),
                "OUTBOUND_ACK_REQUIRED");
        assertRefusedWith(() -> service.importReviewed(ADMIN, row.getToken().toString(), false),
                "OUTBOUND_ACK_REQUIRED");
        verify(workflowRepository, never()).save(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void anArtifactWithAConnectorCallStepIsReviewedOutboundAndNeedsTheAcknowledgment() {
        ConnectorCallStepExecutor connectorCall = new ConnectorCallStepExecutor(
                mock(com.flowcortex.connector.api.HttpConnector.class),
                mock(com.flowcortex.workflow.infrastructure.WorkflowRunRepository.class), DubFixtures.dub(),
                mock(org.springframework.beans.factory.ObjectProvider.class));
        StepExecutorRegistry withConnector = new StepExecutorRegistry(List.of(new EchoStepExecutor(), connectorCall));
        WorkflowTransferService production = new WorkflowTransferService(workflowRepository, stepRepository,
                reviewRepository, dataEntryRepository, dataStore,
                new WorkflowWriteAccess(workflowRepository, withConnector,
                        Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                    CatalogFixtures.messages()),
                new WorkflowReadinessGuard(), withConnector, jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
        byte[] body = artifactBytes("CRM export", step(1, "connector.call",
                "{\"connector\":\"crm\",\"method\":\"POST\",\"url\":\"https://api.crm.example/v1/export\","
                        + "\"bodyFromInput\":true}", null));

        ReviewView view = production.review(ADMIN, body);

        assertThat(view.blocked()).isFalse();
        assertThat(view.outbound()).isTrue();
        assertThat(view.outboundTargets()).singleElement().satisfies(target -> {
            assertThat(target.stepOrder()).isEqualTo(1);
            assertThat(target.field()).isEqualTo("url");
            assertThat(target.value()).isEqualTo("https://api.crm.example/v1/export");
        });
        WorkflowImportReview row = openReview(ADMIN, body, true);
        assertRefusedWith(() -> production.importReviewed(ADMIN, row.getToken().toString(), null),
                "OUTBOUND_ACK_REQUIRED");
        assertThat(production.importReviewed(ADMIN, row.getToken().toString(), true).created()).isTrue();
    }

    @Test
    void anOutboundReviewWithAcknowledgmentImports() {
        WorkflowImportReview row = openReview(ADMIN,
                artifactBytes("A", step(1, "echo", "{\"url\":\"https://hooks.example.com/x\"}", null)), true);

        ImportResult result = service.importReviewed(ADMIN, row.getToken().toString(), true);

        assertThat(result.created()).isTrue();
    }

    @Test
    void anExportedArtifactImportsToTheSameDefinition() throws Exception {
        Workflow source = new Workflow(UUID.randomUUID(), UUID.randomUUID(), "Tóm tắt", true);
        List<StepDefinition> definition = List.of(
                step(1, "echo", "{\"limit\":3,\"price\":2.50,\"nested\":{\"keep\":[1,2,{\"a\":null}]}}", null),
                step(2, "echo", null, "{step:1.script}"), step(3, "echo", "{\"profile\":\"a\"}", "{step:2.x}"));
        when(workflowRepository.findActiveById(source.getId())).thenReturn(Optional.of(source));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(source.getId()))
                .thenReturn(definition.stream().map(step -> entity(source.getId(), step)).toList());
        byte[] file = service.export(ADMIN, source.getId()).artifact().toString().getBytes(StandardCharsets.UTF_8);

        ReviewView review = service.review(ADMIN, file);
        ArgumentCaptor<WorkflowImportReview> stored = ArgumentCaptor.forClass(WorkflowImportReview.class);
        verify(reviewRepository).saveAndFlush(stored.capture());
        when(reviewRepository.findLockedByToken(review.token())).thenReturn(Optional.of(stored.getValue()));
        service.importReviewed(ADMIN, review.token().toString(), null);

        ArgumentCaptor<Workflow> workflow = ArgumentCaptor.forClass(Workflow.class);
        verify(workflowRepository).save(workflow.capture());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<WorkflowStep>> steps = ArgumentCaptor.forClass(List.class);
        verify(stepRepository).saveAll(steps.capture());
        assertThat(workflow.getValue().getName()).isEqualTo(source.getName());
        assertThat(steps.getValue()).hasSize(3);
        for (int i = 0; i < definition.size(); i++) {
            StepDefinition expected = definition.get(i);
            WorkflowStep actual = steps.getValue().get(i);
            assertThat(actual.getStepOrder()).isEqualTo((short) expected.stepOrder());
            assertThat(actual.getName()).isEqualTo(expected.name());
            assertThat(actual.getType()).isEqualTo(expected.type());
            assertThat(actual.getInputRef()).isEqualTo(expected.inputRef());
            assertThat(configTree(actual.getConfig())).isEqualTo(configTree(expected.config()));
        }
    }

    private static JsonNode configTree(String config) throws Exception {
        return config == null ? null : JSON.readTree(config);
    }

    // Data store

    private static WorkflowDataEntry row(UUID workflowId, String key, String dataType, String value) {
        return new WorkflowDataEntry(UUID.randomUUID(), workflowId, key, dataType, value, value.length(), NOW);
    }

    private static WorkflowDataEntry marked(UUID workflowId, String key, String dataType, String value) {
        WorkflowDataEntry row = row(workflowId, key, dataType, value);
        row.markReadableByRunners(true);
        return row;
    }

    private static WorkflowDataStore.Seed seed(String key, String dataType, String json) throws Exception {
        return new WorkflowDataStore.Seed(key, dataType, DataStoreJson.mapper().readTree(json));
    }

    private static byte[] artifactBytesWithStore(List<WorkflowDataStore.Seed> entries, StepDefinition... steps) {
        return WorkflowArtifacts.write("Dub", List.of(steps), entries, NOW).toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    private Workflow exportable() {
        Workflow workflow = new Workflow(UUID.randomUUID(), UUID.randomUUID(), "Dub", true);
        when(workflowRepository.findActiveById(workflow.getId())).thenReturn(Optional.of(workflow));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId()))
                .thenReturn(List.of(entity(workflow.getId(), step(1, "echo", null, null))));
        return workflow;
    }

    @Test
    void exportCarriesTheMarkedDataStoreRowsSortedByKeyAndNoOther() {
        Workflow workflow = exportable();
        when(dataEntryRepository.findMarked(workflow.getId())).thenReturn(List.of(
                marked(workflow.getId(), "promo", "template", "{\"data\":{\"brief\":\"Spring sale\"}}"),
                row(workflow.getId(), "private", "json", "\"token-123\""),
                marked(workflow.getId(), "notes", "json", "[1,2]")));

        JsonNode entries = service.export(ADMIN, workflow.getId()).artifact().get("dataStore");

        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).get("key").asText()).isEqualTo("notes");
        assertThat(entries.get(0).get("dataType").asText()).isEqualTo("json");
        assertThat(entries.get(1).get("key").asText()).isEqualTo("promo");
        assertThat(entries.get(1).get("value").toString()).isEqualTo("{\"data\":{\"brief\":\"Spring sale\"}}");
    }

    @Test
    void anExportOfAWorkflowWithoutRowsHasNoDataStoreSection() {
        Workflow workflow = exportable();

        assertThat(service.export(ADMIN, workflow.getId()).artifact().has("dataStore")).isFalse();
    }

    @Test
    void anExportWhoseValueNestsPastTheReadLimitIsRefusedAsNotPortable() {
        Workflow workflow = exportable();
        String deep = "[".repeat(WorkflowArtifacts.MAX_NESTING_DEPTH) + "]".repeat(WorkflowArtifacts.MAX_NESTING_DEPTH);
        when(dataEntryRepository.findMarked(workflow.getId()))
                .thenReturn(List.of(marked(workflow.getId(), "deep", "json", deep)));

        assertRefusedWith(() -> service.export(ADMIN, workflow.getId()), "ARTIFACT_NOT_PORTABLE");
    }

    @Test
    void aReviewKeepsTheDataStoreInTheStoredFileAndIsNotBlockedByRowsTheStoreAccepts() throws Exception {
        byte[] body = artifactBytesWithStore(List.of(seed("promo", "template", "{\"data\":{\"a\":2.50}}")),
                step(1, "echo", null, null));

        ReviewView view = service.review(ADMIN, body);

        assertThat(view.dataStoreKeys()).containsExactly("promo");
        ArgumentCaptor<WorkflowImportReview> stored = ArgumentCaptor.forClass(WorkflowImportReview.class);
        verify(reviewRepository).saveAndFlush(stored.capture());
        assertThat(view.blocked()).isFalse();
        assertThat(WorkflowArtifacts.read(stored.getValue().getArtifact().getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(WorkflowArtifacts.Parsed.class, parsed -> {
                    assertThat(parsed.artifact().dataStore()).hasSize(1);
                    assertThat(parsed.artifact().dataStore().get(0).value().toString()).contains("2.50");
                });
    }

    @Test
    void aRowTheStoreRefusesBlocksTheReviewAtItsFieldWithTheStoresMessage() throws Exception {
        byte[] body = artifactBytesWithStore(List.of(seed("ok", "json", "1"), seed("bad key", "json", "1")),
                step(1, "echo", null, null));

        ReviewView view = service.review(ADMIN, body);

        assertThat(view.blocked()).isTrue();
        assertThat(view.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.code()).isEqualTo("data_store_entry_invalid");
            assertThat(issue.severity()).isEqualTo("blocking");
            assertThat(issue.field()).isEqualTo("dataStore[0].key");
            assertThat(issue.message().code()).isEqualTo("workflow.dataStore.keyInvalid");
        });
    }

    @Test
    void importSeedsTheNewWorkflowsStoreWithTheFilesRows() throws Exception {
        WorkflowImportReview row = openReview(ADMIN, artifactBytesWithStore(
                List.of(seed("promo", "template", "{\"data\":{\"brief\":\"Spring sale\"}}"), seed("n", "json", "[1]")),
                step(1, "echo", null, null)), false);

        ImportResult result = service.importReviewed(ADMIN, row.getToken().toString(), null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<WorkflowDataStore.Seed>> seeded = ArgumentCaptor.forClass(List.class);
        verify(dataStore).seed(eq(result.view().id()), seeded.capture());
        assertThat(seeded.getValue()).extracting(WorkflowDataStore.Seed::key).containsExactly("n", "promo");
        assertThat(seeded.getValue()).extracting(WorkflowDataStore.Seed::dataType).containsExactly("json", "template");
    }

    @Test
    void anArtifactWithoutDataStoreStillImportsAndSeedsNothing() {
        WorkflowImportReview row = openReview(ADMIN, artifactBytes("A", step(1, "echo", null, null)), false);

        ImportResult result = service.importReviewed(ADMIN, row.getToken().toString(), null);

        assertThat(result.created()).isTrue();
        verify(dataStore).seed(result.view().id(), List.of());
    }

    @Test
    void aRowTheStoreRefusesBlocksTheImportAndCreatesNothing() throws Exception {
        WorkflowImportReview row = openReview(ADMIN, artifactBytesWithStore(List.of(seed("bad key", "json", "1")),
                step(1, "echo", null, null)), false);

        assertThatThrownBy(() -> service.importReviewed(ADMIN, row.getToken().toString(), null))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("IMPORT_BLOCKED");
                    assertThat(e.getErrors()).containsOnlyKeys("workflow.dataStore[0].key");
                });
        verify(workflowRepository, never()).save(any());
        verifyNoInteractions(dataStore);
        assertThat(row.getWorkflowId()).isNull();
    }

    @Test
    void anExportedWorkflowWithRowsReviewsAndImportsItsRows() {
        Workflow workflow = exportable();
        when(dataEntryRepository.findMarked(workflow.getId())).thenReturn(List.of(
                marked(workflow.getId(), "promo", "template", "{\"data\":{\"price\":2.50}}")));
        byte[] file = service.export(ADMIN, workflow.getId()).artifact().toString().getBytes(StandardCharsets.UTF_8);

        ReviewView review = service.review(ADMIN, file);
        ArgumentCaptor<WorkflowImportReview> stored = ArgumentCaptor.forClass(WorkflowImportReview.class);
        verify(reviewRepository).saveAndFlush(stored.capture());
        when(reviewRepository.findLockedByToken(review.token())).thenReturn(Optional.of(stored.getValue()));
        ImportResult result = service.importReviewed(ADMIN, review.token().toString(), null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<WorkflowDataStore.Seed>> seeded = ArgumentCaptor.forClass(List.class);
        verify(dataStore).seed(eq(result.view().id()), seeded.capture());
        assertThat(seeded.getValue()).singleElement().satisfies(entry -> {
            assertThat(entry.key()).isEqualTo("promo");
            assertThat(entry.dataType()).isEqualTo("template");
            assertThat(entry.value().toString()).isEqualTo("{\"data\":{\"price\":2.50}}");
        });
    }

    // workflow.call references

    private static StepDefinition callStep(int order, UUID target) {
        return step(order, WorkflowCallStepExecutor.TYPE, "{\"workflowId\":\"" + target + "\"}", null);
    }

    @Test
    void aCallToAWorkflowTheAdminCannotSeeBlocksTheReviewOnThatStepsConfig() {
        UUID elsewhere = UUID.randomUUID();
        when(workflowRepository.findVisibleIds(any(), eq(ADMIN))).thenReturn(List.of());

        ReviewView view = serviceWithCall.review(ADMIN, artifactBytes("Parent", step(1, "echo", null, null),
                callStep(2, elsewhere)));

        assertThat(view.blocked()).isTrue();
        assertThat(view.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.code()).isEqualTo("reference_unresolved");
            assertThat(issue.severity()).isEqualTo("blocking");
            assertThat(issue.stepOrder()).isEqualTo(2);
            assertThat(issue.field()).isEqualTo("config");
        });
        verify(workflowRepository).findVisibleIds(Set.of(elsewhere), ADMIN);
    }

    @Test
    void aCallToAWorkflowTheAdminCanSeeDoesNotBlock() {
        UUID here = UUID.randomUUID();
        when(workflowRepository.findVisibleIds(any(), eq(ADMIN))).thenReturn(List.of(here));

        ReviewView view = serviceWithCall.review(ADMIN, artifactBytes("Parent", callStep(1, here)));

        assertThat(view.blocked()).isFalse();
        assertThat(view.issues()).isEmpty();
    }

    @Test
    void aCalledWorkflowDeletedSinceTheReviewBlocksTheImport() {
        UUID target = UUID.randomUUID();
        WorkflowImportReview row = openReview(ADMIN, artifactBytes("Parent", callStep(1, target)), false);
        when(workflowRepository.findVisibleIds(any(), eq(ADMIN))).thenReturn(List.of());

        assertThatThrownBy(() -> serviceWithCall.importReviewed(ADMIN, row.getToken().toString(), null))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("IMPORT_BLOCKED");
                    assertThat(e.getErrors()).containsOnlyKeys("step1.config");
                });
        verify(workflowRepository, never()).save(any());
    }

    @Test
    void aFileWithNoCallStepNeverAsksWhichWorkflowsAreVisible() {
        service.review(ADMIN, artifactBytes("A", step(1, "echo", null, null)));

        verify(workflowRepository, never()).findVisibleIds(any(), any());
    }

    @Test
    void aDeletedWorkflowBehindAReplayAnswersLikeAnExpiredToken() {
        UUID gone = UUID.randomUUID();
        WorkflowImportReview row = storedReview(ADMIN, artifactBytes("A", step(1, "echo", null, null)), false,
                NOW.minus(Duration.ofHours(3)));
        row.markImported(gone, NOW.minus(Duration.ofHours(3)));
        when(reviewRepository.findLockedByToken(row.getToken())).thenReturn(Optional.of(row));
        when(workflowRepository.findActiveById(gone)).thenReturn(Optional.empty());

        assertRefusedWith(() -> service.importReviewed(ADMIN, row.getToken().toString(), null),
                "IMPORT_TOKEN_EXPIRED");
        verify(workflowRepository, never()).save(any());
    }
}
