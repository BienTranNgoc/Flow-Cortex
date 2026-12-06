package com.flowcortex.llm.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ImageGenerationServiceTest {

    private static final ImageOutcome GENERATED = new Generated(List.of(new GeneratedImage(new byte[] {1}, "image/png")));

    private static ImageRequest request(String aspectRatio, Integer count) {
        return new ImageRequest("a red cup", aspectRatio, count, null, null, null, null, null, null, null);
    }

    @Test
    void anUnknownModelKeyIsInvalidAndNoAdapterIsCalled() {
        FakeAdapter fal = new FakeAdapter("fal", "nano-banana", "imagen-4");
        ImageGenerationService service = service(List.of(fal), List.of(new FakeProvider("fal", true)));

        assertThat(service.generate("flux2-klein", request(null, null)))
                .isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST));
        assertThat(service.generate(null, request(null, null)))
                .isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST));
        assertThat(fal.calls).isEmpty();
    }

    @Test
    void aModelWithoutFactsIsInvalidEvenWhenAnAdapterClaimsIt() {
        FakeAdapter adapter = new FakeAdapter("ideogram", "ideogram");
        ImageGenerationService service = service(List.of(adapter), List.of(new FakeProvider("ideogram", true)));

        assertThat(service.generate("ideogram", request(null, null)))
                .isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST));
        assertThat(adapter.calls).isEmpty();
    }

    @Test
    void aParameterOutsideTheModelFactsIsInvalidNamingItAndNoAdapterIsCalled() {
        FakeAdapter fal = new FakeAdapter("fal", "nano-banana", "imagen-4");
        ImageGenerationService service = service(List.of(fal), List.of(new FakeProvider("fal", true)));

        ImageOutcome outcome = service.generate("nano-banana", request("7:5", null));

        assertThat(outcome).isInstanceOfSatisfying(Failed.class, failed -> {
            assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST);
            assertThat(failed.vendorStatus()).isNull();
            assertThat(failed.detail()).contains("aspectRatio");
        });
        assertThat(((Failed) service.generate("nano-banana", request(null, 9))).detail()).contains("count");
        assertThat(fal.calls).isEmpty();
    }

    @Test
    void aProviderWithoutItsSettingsIsNotConfiguredNamingTheSettingAndNoAdapterIsCalled() {
        FakeAdapter fal = new FakeAdapter("fal", "nano-banana", "imagen-4");
        ImageGenerationService service = service(List.of(fal), List.of(new FakeProvider("fal", false)));

        assertThat(service.generate("nano-banana", request(null, null))).isInstanceOfSatisfying(Failed.class, failed -> {
            assertThat(failed.reason()).isEqualTo(Reason.NOT_CONFIGURED);
            assertThat(failed.vendorStatus()).isNull();
            assertThat(failed.detail()).contains("FAL_KEY");
        });
        assertThat(fal.calls).isEmpty();
    }

    @Test
    void aRequestTheCheckRefusesIsInvalidBeforeTheConfigurationIsLookedAt() {
        FakeAdapter fal = new FakeAdapter("fal", "nano-banana");
        ImageGenerationService service = service(List.of(fal), List.of(new FakeProvider("fal", false)));

        assertThat(service.generate("nano-banana", request("7:5", null)))
                .isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST));
    }

    @Test
    void twoAdaptersClaimingOneModelKeyFailTheStartupNamingTheKey() {
        FakeAdapter first = new FakeAdapter("fal", "nano-banana");
        FakeAdapter second = new FakeAdapter("gemini-image", "nano-banana");
        List<RegisteredProvider> providers = List.of(new FakeProvider("fal", true), new FakeProvider("gemini-image", true));

        assertThatThrownBy(() -> service(List.of(first, second), providers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nano-banana");
    }

    @Test
    void anAdapterWhoseProviderIsNotRegisteredFailsTheStartupNamingTheProvider() {
        FakeAdapter adapter = new FakeAdapter("fal", "nano-banana");

        assertThatThrownBy(() -> service(List.of(adapter), List.of(new FakeProvider("ideogram", true))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fal");
    }

    @Test
    void aValidRequestReachesExactlyTheOwningAdapterWithTheModelFacts() {
        FakeAdapter fal = new FakeAdapter("fal", "nano-banana", "imagen-4");
        FakeAdapter ideogram = new FakeAdapter("ideogram", "ideogram-v3-turbo");
        ImageGenerationService service = service(List.of(fal, ideogram),
                List.of(new FakeProvider("fal", true), new FakeProvider("ideogram", true)));
        ImageRequest request = request("16:9", 2);

        ImageOutcome outcome = service.generate("imagen-4", request);

        assertThat(outcome).isSameAs(GENERATED);
        assertThat(ideogram.calls).isEmpty();
        assertThat(fal.calls).hasSize(1);
        assertThat(fal.calls.get(0).modelKey()).isEqualTo("imagen-4");
        assertThat(fal.calls.get(0).request()).isSameAs(request);
        assertThat(fal.calls.get(0).facts()).isEqualTo(ImageModelFacts.forModel("imagen-4").orElseThrow());

        service.generate("ideogram-v3-turbo", request("1:1", null));
        assertThat(ideogram.calls).hasSize(1);
        assertThat(ideogram.calls.get(0).facts()).isEqualTo(ImageModelFacts.forModel("ideogram-v3-turbo").orElseThrow());
    }

    @Test
    void theProviderOfAModelIsTheKeyOfTheAdapterThatOwnsIt() {
        ImageGenerationService service = service(
                List.of(new FakeAdapter("fal", "nano-banana", "imagen-4"),
                        new FakeAdapter("gemini-image", "nano-banana-pro"),
                        new FakeAdapter("ideogram", "ideogram-v3-turbo")),
                List.of(new FakeProvider("fal", true), new FakeProvider("gemini-image", true),
                        new FakeProvider("ideogram", true)));

        assertThat(service.providerOf("nano-banana")).contains("fal");
        assertThat(service.providerOf("imagen-4")).contains("fal");
        assertThat(service.providerOf("nano-banana-pro")).contains("gemini-image");
        assertThat(service.providerOf("ideogram-v3-turbo")).contains("ideogram");
    }

    @Test
    void anUnknownOrMissingModelHasNoProviderEvenWhenItsProviderIsNotConfigured() {
        ImageGenerationService service = service(List.of(new FakeAdapter("fal", "nano-banana")),
                List.of(new FakeProvider("fal", false)));

        assertThat(service.providerOf("flux2-klein")).isEmpty();
        assertThat(service.providerOf(null)).isEmpty();
        assertThat(service.providerOf("nano-banana")).contains("fal");
    }

    @Test
    void theWorstCaseIsTheConfiguredDeadline() {
        ImageGenerationService service = new ImageGenerationService(List.of(), List.of(), Duration.ofSeconds(90));

        assertThat(service.worstCase()).isEqualTo(Duration.ofSeconds(90));
    }

    private static ImageGenerationService service(List<ImageModelAdapter> adapters, List<RegisteredProvider> providers) {
        return new ImageGenerationService(adapters, providers, Duration.ofSeconds(600));
    }

    private record Call(String modelKey, ImageRequest request, ImageModelFacts facts) {
    }

    private static final class FakeAdapter implements ImageModelAdapter {

        private final String providerKey;
        private final Set<String> modelKeys;
        private final List<Call> calls = new ArrayList<>();

        FakeAdapter(String providerKey, String... modelKeys) {
            this.providerKey = providerKey;
            this.modelKeys = Set.of(modelKeys);
        }

        @Override
        public String providerKey() {
            return providerKey;
        }

        @Override
        public Set<String> modelKeys() {
            return modelKeys;
        }

        @Override
        public ImageOutcome generate(String modelKey, ImageRequest request, ImageModelFacts facts) {
            calls.add(new Call(modelKey, request, facts));
            return GENERATED;
        }
    }

    private record FakeProvider(String key, boolean configured) implements RegisteredProvider {

        @Override
        public ProviderCategory category() {
            return ProviderCategory.IMAGE;
        }

        @Override
        public ConfigStatus configStatus() {
            return new ConfigStatus(configured, configured ? List.of() : List.of("FAL_KEY"));
        }

        @Override
        public boolean liveCheckable() {
            return false;
        }

        @Override
        public ProbeResult liveCheck() {
            return ProbeResult.notTested();
        }

        @Override
        public boolean acceptsModelKey(String modelKey) {
            return false;
        }

        @Override
        public VendorModels listModels() {
            return new VendorModels(List.of(), null);
        }

        @Override
        public ProbeResult testModel(String modelKey) {
            return ProbeResult.notTested();
        }

        @Override
        public List<SlotView> slots() {
            return List.of();
        }
    }
}
