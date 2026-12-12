package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.catalog.AdapterReadinessTest.FakeProvider;
import com.flowcortex.llm.catalog.CatalogModelRepository.ModelFields;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityList;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityView;
import com.flowcortex.llm.registry.ProviderRegistry;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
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

class ModelCatalogServiceTest {

    private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

    private final CatalogCapabilityRepository capabilities = mock(CatalogCapabilityRepository.class);
    private final CatalogModelRepository models = mock(CatalogModelRepository.class);
    private final ProviderRegistry providers = mock(ProviderRegistry.class);
    private final DeclaredCapabilities declared = new DeclaredCapabilities();
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ModelCatalogService service = new ModelCatalogService(capabilities, models, providers,
            mock(ModelDescriptors.class), declared, events, Clock.fixed(NOW, ZoneOffset.UTC));

    ModelCatalogServiceTest() {
        when(providers.find("fal")).thenReturn(Optional.of(
                new FakeProvider("fal", ProviderCategory.IMAGE, true, Set.of("nano-banana", "imagen-4"))));
        when(providers.find("byteplus")).thenReturn(Optional.empty());
        when(capabilities.save(any())).thenAnswer(call -> call.getArgument(0));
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
}
