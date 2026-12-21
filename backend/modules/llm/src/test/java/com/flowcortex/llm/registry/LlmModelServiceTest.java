package com.flowcortex.llm.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.registry.LlmModelService.AiModel;
import com.flowcortex.llm.registry.ModelEntryRules.ModelDraft;
import com.flowcortex.llm.registry.RegisteredProvider.ConfigStatus;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import com.flowcortex.llm.registry.RegisteredProvider.SlotView;
import com.flowcortex.llm.registry.RegisteredProvider.VendorModels;
import com.flowcortex.llm.web.LlmProblemException;
import com.flowcortex.shared.web.PageView;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;

class LlmModelServiceTest {

    private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");

    private final LlmModelRepository repository = mock(LlmModelRepository.class);
    private final FakeTextProvider textProvider = new FakeTextProvider("gemini", true, List.of());
    private final FakeTextProvider unconfiguredProvider = new FakeTextProvider("ark", false, List.of("ARK_API_KEY"));
    private final ProviderRegistry providers = new ProviderRegistry(List.of(textProvider, unconfiguredProvider));
    private final LlmModelService service = new LlmModelService(repository, providers,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static LlmModel entity(String modelKey, String providerKey, boolean active) {
        try {
            var ctor = LlmModel.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            LlmModel model = ctor.newInstance();
            set(model, "modelKey", modelKey);
            set(model, "providerKey", providerKey);
            set(model, "displayName", "Display " + modelKey);
            set(model, "maxOutputTokens", 4096);
            set(model, "supportsVision", true);
            set(model, "supportsAudio", false);
            set(model, "active", active);
            set(model, "displayOrder", (short) 2);
            set(model, "createdAt", CREATED);
            set(model, "updatedAt", CREATED);
            return model;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void pageClampsBoundsAndMapsModels() {
        LlmModel row = entity("gemini-2.5-flash", "gemini", true);
        when(repository.findAllByOrderByDisplayOrderAscModelKeyAsc(PageRequest.of(0, 50)))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 50), 1));

        PageView<AiModel> page = service.page(-5, 999);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).modelKey()).isEqualTo("gemini-2.5-flash");
        assertThat(page.items().get(0).displayOrder()).isEqualTo(2);
        assertThat(page.total()).isEqualTo(1);
    }

    @Test
    void getReturnsModelOrThrowsNotFound() {
        LlmModel row = entity("gemini-2.5-flash", "gemini", true);
        when(repository.findById("gemini-2.5-flash")).thenReturn(Optional.of(row));
        when(repository.findById("missing")).thenReturn(Optional.empty());

        AiModel found = service.get("gemini-2.5-flash");
        assertThat(found.displayName()).isEqualTo("Display gemini-2.5-flash");
        assertThat(found.createdAt()).isEqualTo(CREATED);

        assertThatThrownBy(() -> service.get("missing"))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> assertThat(((LlmProblemException) e).code()).isEqualTo("llm-model-not-found"));
    }

    @Test
    void createInsertsValidModelAndRejectsConflictOrInvalidDraft() {
        ModelDraft valid = new ModelDraft("gemini-2.5-flash", "gemini", "Flash", 2048, true, false, true, (short) 1);
        LlmModel inserted = entity("gemini-2.5-flash", "gemini", true);
        when(repository.insertIfAbsent("gemini-2.5-flash", "gemini", "Flash", 2048, true, false, true, (short) 1, NOW))
                .thenReturn(1)
                .thenReturn(0);
        when(repository.findById("gemini-2.5-flash")).thenReturn(Optional.of(inserted));

        AiModel created = service.create(valid);
        assertThat(created.modelKey()).isEqualTo("gemini-2.5-flash");

        assertThatThrownBy(() -> service.create(valid))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> {
                    LlmProblemException ex = (LlmProblemException) e;
                    assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.code()).isEqualTo("llm-model-exists");
                });

        ModelDraft invalid = new ModelDraft("bad-key", "gemini", "Bad", null, null, null, null, null);
        assertThatThrownBy(() -> service.create(invalid))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> {
                    LlmProblemException ex = (LlmProblemException) e;
                    assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.code()).isEqualTo("llm-model-invalid");
                    assertThat(ex.fieldErrors()).containsKey("modelKey");
                });
    }

    @Test
    void replaceUpdatesEditableFieldsAndPreservesCreatedAt() {
        LlmModel row = entity("gemini-2.5-flash", "gemini", true);
        when(repository.findById("gemini-2.5-flash")).thenReturn(Optional.of(row));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));

        AiModel updated = service.replace("gemini-2.5-flash",
                new ModelDraft("ignored-key", "gemini", "Flash Updated", 8192, false, true, false, (short) 9));

        assertThat(updated.modelKey()).isEqualTo("gemini-2.5-flash");
        assertThat(updated.displayName()).isEqualTo("Flash Updated");
        assertThat(updated.maxOutputTokens()).isEqualTo(8192);
        assertThat(updated.supportsVision()).isFalse();
        assertThat(updated.supportsAudio()).isTrue();
        assertThat(updated.active()).isFalse();
        assertThat(updated.displayOrder()).isEqualTo(9);
        assertThat(updated.createdAt()).isEqualTo(CREATED);
        assertThat(updated.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void deleteRemovesExistingModel() {
        LlmModel row = entity("gemini-2.5-flash", "gemini", true);
        when(repository.findById("gemini-2.5-flash")).thenReturn(Optional.of(row));

        service.delete("gemini-2.5-flash");

        verify(repository).delete(row);
    }

    @Test
    void testHandlesConfiguredUnconfiguredAndMissingProviders() {
        when(repository.findById("gemini-2.5-flash"))
                .thenReturn(Optional.of(entity("gemini-2.5-flash", "gemini", true)));
        when(repository.findById("ark-1")).thenReturn(Optional.of(entity("ark-1", "ark", true)));
        when(repository.findById("ghost-1")).thenReturn(Optional.of(entity("ghost-1", "ghost", true)));

        assertThat(service.test("gemini-2.5-flash")).isEqualTo(ProbeResult.reachable(25L));
        assertThat(service.test("ark-1")).isEqualTo(ProbeResult.missingConfig(List.of("ARK_API_KEY")));
        assertThatThrownBy(() -> service.test("ghost-1"))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> assertThat(((LlmProblemException) e).code()).isEqualTo("ai-provider-not-found"));
    }

    @Test
    void modelActivityReturnsEmptyWithoutQueryingAndMapsFoundModels() {
        ModelActivity activity = new ModelActivity(repository);

        assertThat(activity.activeByModelKey(List.of())).isEmpty();
        verify(repository, never()).findAllById(any());

        when(repository.findAllById(List.of("a", "b", "c")))
                .thenReturn(List.of(entity("a", "gemini", true), entity("b", "gemini", false)));
        assertThat(activity.activeByModelKey(List.of("a", "b", "c")))
                .isEqualTo(Map.of("a", true, "b", false));
    }

    @Test
    void providerRegistryRejectsDuplicateKeysAndHandlesNullLookup() {
        assertThat(providers.find(null)).isEmpty();
        assertThat(providers.list()).containsExactly(textProvider, unconfiguredProvider);

        FakeTextProvider duplicate = new FakeTextProvider("gemini", true, List.of());
        assertThatThrownBy(() -> new ProviderRegistry(List.of(textProvider, duplicate)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gemini");
    }

    private record FakeTextProvider(String key, boolean configured, List<String> missing)
            implements RegisteredProvider {

        @Override
        public ProviderCategory category() {
            return ProviderCategory.TEXT;
        }

        @Override
        public ConfigStatus configStatus() {
            return new ConfigStatus(configured, missing);
        }

        @Override
        public boolean liveCheckable() {
            return true;
        }

        @Override
        public ProbeResult liveCheck() {
            return ProbeResult.reachable(10L);
        }

        @Override
        public boolean acceptsModelKey(String modelKey) {
            return modelKey.startsWith(key + "-");
        }

        @Override
        public VendorModels listModels() {
            return new VendorModels(List.of(), null);
        }

        @Override
        public ProbeResult testModel(String modelKey) {
            return ProbeResult.reachable(25L);
        }

        @Override
        public List<SlotView> slots() {
            return List.of();
        }
    }
}
