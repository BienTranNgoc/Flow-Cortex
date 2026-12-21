package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.api.ModelDescriptor;
import com.flowcortex.llm.api.ModelDescriptor.Knob;
import com.flowcortex.llm.api.ModelDescriptor.Limits;
import com.flowcortex.llm.api.ModelDescriptor.Modality;
import com.flowcortex.llm.api.ModelDescriptor.Status;
import com.flowcortex.llm.api.ModelDescriptor.StructuredOutput;
import com.flowcortex.llm.api.ModelDescriptor.Thinking;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.catalog.AdapterReadinessTest.FakeProvider;
import com.flowcortex.llm.catalog.CatalogModelRepository.ModelFields;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityDraft;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityList;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityView;
import com.flowcortex.llm.catalog.ModelCatalogService.ModelView;
import com.flowcortex.llm.catalog.ModelRowRules.ModelRowDraft;
import com.flowcortex.llm.registry.ProviderRegistry;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import com.flowcortex.llm.web.LlmProblemException;
import com.flowcortex.shared.web.PageView;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;

class ModelCatalogServiceTest {

    private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

    private final CatalogCapabilityRepository capabilities = mock(CatalogCapabilityRepository.class);
    private final CatalogModelRepository models = mock(CatalogModelRepository.class);
    private final ProviderRegistry providers = mock(ProviderRegistry.class);
    private final ModelDescriptors descriptors = mock(ModelDescriptors.class);
    private final DeclaredCapabilities declared = new DeclaredCapabilities();
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ModelCatalogService service = new ModelCatalogService(capabilities, models, providers,
            descriptors, declared, events, Clock.fixed(NOW, ZoneOffset.UTC));

    ModelCatalogServiceTest() {
        when(providers.find("fal")).thenReturn(Optional.of(
                new FakeProvider("fal", ProviderCategory.IMAGE, true, Set.of("nano-banana", "imagen-4"))));
        when(providers.find("gemini")).thenReturn(Optional.of(
                new FakeProvider("gemini", ProviderCategory.TEXT, true, Set.of("gemini-2.5-flash"))));
        when(providers.find("byteplus")).thenReturn(Optional.empty());
        when(capabilities.save(any())).thenAnswer(call -> call.getArgument(0));
        when(models.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static CatalogCapability capability(String key, boolean enabled) {
        try {
            var constructor = CatalogCapability.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            CatalogCapability row = constructor.newInstance();
            set(row, "capability", key);
            set(row, "category", "generate");
            set(row, "uiGroup", "generate");
            set(row, "enabled", enabled);
            set(row, "createdAt", CREATED);
            set(row, "updatedAt", CREATED);
            return row;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static ModelFields fields(String capability, String modelKey, String providerKey, boolean enabled) {
        ModelFields fields = mock(ModelFields.class);
        when(fields.getCapability()).thenReturn(capability);
        when(fields.getModelKey()).thenReturn(modelKey);
        when(fields.getProviderKey()).thenReturn(providerKey);
        when(fields.getMode()).thenReturn("image");
        when(fields.getEnabled()).thenReturn(enabled);
        when(fields.getNotImplemented()).thenReturn(false);
        return fields;
    }

    private void holds(String capability, boolean enabled, ModelFields... rows) {
        when(capabilities.findById(capability)).thenReturn(Optional.of(capability(capability, enabled)));
        when(models.findFieldsByCapabilityOrderByModelKeyAsc(capability)).thenReturn(List.of(rows));
    }

    @Test
    void switchingOffPublishesTheChangeAndTheViewReadsDisabled() {
        holds("generate_video", true);

        CapabilityView view = service.switchCapability("generate_video", false);

        assertThat(view.enabled()).isFalse();
        assertThat(view.updatedAt()).isEqualTo(NOW);
        assertThat(view.resolution().status()).isEqualTo("CAPABILITY_DISABLED");
        verify(events).publishEvent(any(CatalogChanged.class));
    }

    @Test
    void switchingToTheValueTheRowHoldsKeepsUpdatedAtAndStillPublishes() {
        holds("generate_video", true);

        CapabilityView view = service.switchCapability("generate_video", true);

        assertThat(view.enabled()).isTrue();
        assertThat(view.updatedAt()).isEqualTo(CREATED);
        verify(events).publishEvent(any(CatalogChanged.class));
    }

    @Test
    void anUnknownCapabilityIsRefusedAndNothingIsPublished() {
        when(capabilities.findById("nope")).thenReturn(Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.switchCapability("nope", false))
                .hasMessageContaining("capability");

        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void aCapabilityWithoutRowsTakesNoModelAndOneWithAReadyRowResolvesIt() {
        holds("echo", true);
        holds("generate_keyframe", true, fields("generate_keyframe", "nano-banana", "fal", true));

        assertThat(service.capability("echo").resolution().status()).isEqualTo("MODEL_LESS");
        var resolved = service.capability("generate_keyframe").resolution();
        assertThat(resolved.status()).isEqualTo("RESOLVED");
        assertThat(resolved.modelKey()).isEqualTo("nano-banana");
    }

    @Test
    void aRowOfAnUnregisteredProviderLeavesNoModelAndSeveralRunnableRowsAreAmbiguous() {
        holds("generate_video", true, fields("generate_video", "seedance-1-pro", "byteplus", true));
        holds("translate", true, fields("translate", "imagen-4", "fal", true),
                fields("translate", "nano-banana", "fal", true));

        var none = service.capability("generate_video").resolution();
        var several = service.capability("translate").resolution();

        assertThat(none.status()).isEqualTo("NO_MODEL");
        assertThat(none.runnableModelKeys()).isEmpty();
        assertThat(several.status()).isEqualTo("AMBIGUOUS");
        assertThat(several.runnableModelKeys()).containsExactly("imagen-4", "nano-banana");
    }

    @Test
    void theListReadsEveryModelRowOnceAndCountsThemPerCapability() {
        CatalogCapability video = capability("generate_video", true);
        CatalogCapability echo = capability("echo", true);
        when(capabilities.findAllByOrderByCategoryAscCapabilityAsc()).thenReturn(List.of(echo, video));
        List<ModelFields> rows = List.of(fields("generate_video", "a", "fal", true),
                fields("generate_video", "b", "fal", false));
        when(models.findAllByOrderByCapabilityAscModelKeyAsc()).thenReturn(rows);
        declared.declareModelRouted(List.of("generate_video"));

        CapabilityList list = service.capabilities();

        assertThat(list.capabilities()).extracting(CapabilityView::capability).containsExactly("echo",
                "generate_video");
        CapabilityView listedVideo = list.capabilities().get(1);
        assertThat(listedVideo.modelCount()).isEqualTo(2);
        assertThat(listedVideo.enabledModelCount()).isEqualTo(1);
        assertThat(listedVideo.modelRouted()).isTrue();
        assertThat(list.capabilities().get(0).modelRouted()).isFalse();
        verify(models, times(1)).findAllByOrderByCapabilityAscModelKeyAsc();
    }

    @Test
    void everyWriteOfAModelRowPublishesTheChange() {
        CatalogModel row = mock(CatalogModel.class);
        when(capabilities.existsById(any())).thenReturn(true);
        when(models.findById(any())).thenReturn(Optional.of(row));

        service.deleteModel("generate_video", "a");

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(published.capture());
        assertThat(published.getValue()).isInstanceOf(CatalogChanged.class);
    }

    private static CatalogModel modelEntity(String capability, String modelKey, String providerKey, String mode) {
        try {
            var ctor = CatalogModel.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            CatalogModel row = ctor.newInstance();
            set(row, "capability", capability);
            set(row, "modelKey", modelKey);
            set(row, "providerKey", providerKey);
            set(row, "vendorLabel", "Vendor");
            set(row, "makerLabel", "Maker");
            set(row, "mode", mode);
            set(row, "enabled", true);
            set(row, "notImplemented", false);
            set(row, "tier", "standard");
            set(row, "createdAt", CREATED);
            set(row, "updatedAt", CREATED);
            return row;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static ModelDescriptor descriptor(String id) {
        return new ModelDescriptor(id, "gemini", "gemini-2.5", List.of(Modality.TEXT),
                new Limits(1_000_000, 8192), true, StructuredOutput.RESPONSE_SCHEMA,
                new Thinking(Knob.NONE, List.of(), null), true, Status.STABLE, null, null, null);
    }

    @Test
    void replaceCapabilityUpdatesDisplayFieldsAndPublishesEvent() {
        holds("generate_video", true);

        CapabilityView view = service.replaceCapability("generate_video",
                new CapabilityDraft("transform", "edit", "film"));

        assertThat(view.category()).isEqualTo("transform");
        assertThat(view.uiGroup()).isEqualTo("edit");
        assertThat(view.uiIcon()).isEqualTo("film");
        assertThat(view.createdAt()).isEqualTo(CREATED);
        assertThat(view.updatedAt()).isEqualTo(NOW);
        verify(events).publishEvent(any(CatalogChanged.class));
    }

    @Test
    void modelsPagesWithClampedBoundsAndAttachesDescriptorOnlyForTextMode() {
        holds("translate", true);
        CatalogModel textRow = modelEntity("translate", "gemini-2.5-flash", "gemini", "text");
        CatalogModel imageRow = modelEntity("translate", "nano-banana", "fal", "image");
        ModelDescriptor desc = descriptor("gemini-2.5-flash");
        when(descriptors.describe("gemini-2.5-flash")).thenReturn(Optional.of(desc));
        when(models.findByCapabilityOrderByModelKeyAsc("translate", PageRequest.of(0, 50)))
                .thenReturn(new PageImpl<>(List.of(textRow, imageRow), PageRequest.of(0, 50), 2));

        PageView<ModelView> page = service.models("translate", -1, 100);

        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).descriptor()).isSameAs(desc);
        assertThat(page.items().get(0).adapterStatus()).isEqualTo(AdapterStatus.READY);
        assertThat(page.items().get(1).descriptor()).isNull();
    }

    @Test
    void getModelAndMissingCapabilityVsMissingModelErrors() {
        CatalogModel row = modelEntity("translate", "gemini-2.5-flash", "gemini", "text");
        when(models.findById(new CatalogModel.Key("translate", "gemini-2.5-flash"))).thenReturn(Optional.of(row));
        when(descriptors.describe("gemini-2.5-flash")).thenReturn(Optional.empty());

        ModelView found = service.model("translate", "gemini-2.5-flash");
        assertThat(found.modelKey()).isEqualTo("gemini-2.5-flash");
        assertThat(found.descriptor()).isNull();

        when(models.findById(new CatalogModel.Key("translate", "absent"))).thenReturn(Optional.empty());
        when(capabilities.existsById("translate")).thenReturn(true);
        assertThatThrownBy(() -> service.model("translate", "absent"))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> assertThat(((LlmProblemException) e).code()).isEqualTo("catalog-model-not-found"));

        when(models.findById(new CatalogModel.Key("nope", "absent"))).thenReturn(Optional.empty());
        when(capabilities.existsById("nope")).thenReturn(false);
        assertThatThrownBy(() -> service.model("nope", "absent"))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> assertThat(((LlmProblemException) e).code()).isEqualTo("capability-not-found"));
    }

    @Test
    void createReplaceAndDescriptorsWorkAndValidate() {
        holds("generate_keyframe", true);
        ModelRowDraft draft = new ModelRowDraft("nano-banana", "fal", "Fal", "Google", "image", true, false,
                "standard");
        CatalogModel row = modelEntity("generate_keyframe", "nano-banana", "fal", "image");
        when(models.insertIfAbsent("generate_keyframe", "nano-banana", "fal", "Fal", "Google", "image",
                true, false, "standard", NOW)).thenReturn(1).thenReturn(0);
        when(models.findById(new CatalogModel.Key("generate_keyframe", "nano-banana"))).thenReturn(Optional.of(row));

        ModelView created = service.createModel("generate_keyframe", draft);
        assertThat(created.modelKey()).isEqualTo("nano-banana");

        assertThatThrownBy(() -> service.createModel("generate_keyframe", draft))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> {
                    LlmProblemException ex = (LlmProblemException) e;
                    assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.code()).isEqualTo("catalog-model-exists");
                });

        ModelRowDraft invalid = new ModelRowDraft("nano-banana", "fal", "Fal", "Google", "text", true, false, null);
        assertThatThrownBy(() -> service.createModel("generate_keyframe", invalid))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> {
                    LlmProblemException ex = (LlmProblemException) e;
                    assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.code()).isEqualTo("catalog-model-invalid");
                });

        ModelRowDraft replacement = new ModelRowDraft("nano-banana", "fal", "Fal2", "Google2", "image",
                false, true, "cheap");
        ModelView replaced = service.replaceModel("generate_keyframe", "nano-banana", replacement);
        assertThat(replaced.vendorLabel()).isEqualTo("Fal2");
        assertThat(replaced.makerLabel()).isEqualTo("Google2");
        assertThat(replaced.enabled()).isFalse();
        assertThat(replaced.notImplemented()).isTrue();
        assertThat(replaced.tier()).isEqualTo("cheap");
        assertThat(replaced.updatedAt()).isEqualTo(NOW);

        List<ModelDescriptor> all = List.of(descriptor("gemini-2.5-flash"));
        when(descriptors.all()).thenReturn(all);
        assertThat(service.descriptors()).isSameAs(all);
    }

    @Test
    void catalogModelKeyEqualsHashCodeAndNoArgConstructor() {
        CatalogModel.Key empty = new CatalogModel.Key();
        CatalogModel.Key a = new CatalogModel.Key("cap", "model");
        CatalogModel.Key b = new CatalogModel.Key("cap", "model");
        CatalogModel.Key diffCap = new CatalogModel.Key("other", "model");
        CatalogModel.Key diffModel = new CatalogModel.Key("cap", "other");

        assertThat(empty).isNotEqualTo(a);
        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(diffCap);
        assertThat(a).isNotEqualTo(diffModel);
        assertThat(a).isNotEqualTo("not-a-key");
    }
}
