package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.ModelOption;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CapabilityModelsReaderTest {

    private final CatalogModelRepository models = mock(CatalogModelRepository.class);
    private final CapabilityModelsReader reader = new CapabilityModelsReader(models);

    private static CatalogModel row(String capability, String modelKey, boolean enabled, boolean notImplemented) {
        CatalogModel row = mock(CatalogModel.class);
        when(row.capability()).thenReturn(capability);
        when(row.modelKey()).thenReturn(modelKey);
        when(row.providerKey()).thenReturn("fal");
        when(row.vendorLabel()).thenReturn("Vendor " + modelKey);
        when(row.makerLabel()).thenReturn("Maker " + modelKey);
        when(row.tier()).thenReturn("standard");
        when(row.enabled()).thenReturn(enabled);
        when(row.notImplemented()).thenReturn(notImplemented);
        return row;
    }

    private void stored(CatalogModel... rows) {
        when(models.findByCapabilityIn(anyCollection())).thenReturn(List.of(rows));
    }

    @Test
    void anEnabledImplementedRowIsListed() {
        stored(row("generate_video", "fal-ai/a", true, false));

        Map<String, List<ModelOption>> result = reader.runnable(List.of("generate_video"));

        assertThat(result.get("generate_video")).extracting(ModelOption::modelKey).containsExactly("fal-ai/a");
    }

    @Test
    void aDisabledRowIsLeftOut() {
        stored(row("generate_video", "fal-ai/a", false, false), row("generate_video", "fal-ai/b", true, false));

        Map<String, List<ModelOption>> result = reader.runnable(List.of("generate_video"));

        assertThat(result.get("generate_video")).extracting(ModelOption::modelKey).containsExactly("fal-ai/b");
    }

    @Test
    void aNotImplementedRowIsLeftOut() {
        stored(row("generate_video", "fal-ai/a", true, true), row("generate_video", "fal-ai/b", true, false));

        Map<String, List<ModelOption>> result = reader.runnable(List.of("generate_video"));

        assertThat(result.get("generate_video")).extracting(ModelOption::modelKey).containsExactly("fal-ai/b");
    }

    @Test
    void rowsAreSortedByModelKey() {
        stored(row("generate_video", "fal-ai/c", true, false), row("generate_video", "fal-ai/a", true, false),
                row("generate_video", "fal-ai/b", true, false));

        Map<String, List<ModelOption>> result = reader.runnable(List.of("generate_video"));

        assertThat(result.get("generate_video")).extracting(ModelOption::modelKey)
                .containsExactly("fal-ai/a", "fal-ai/b", "fal-ai/c");
    }

    @Test
    void eachCapabilityGetsItsOwnList() {
        stored(row("generate_video", "fal-ai/a", true, false), row("tts", "fal-ai/voice", true, false));

        Map<String, List<ModelOption>> result = reader.runnable(List.of("generate_video", "tts", "lipsync_video"));

        assertThat(result).containsOnlyKeys("generate_video", "tts", "lipsync_video");
        assertThat(result.get("generate_video")).extracting(ModelOption::modelKey).containsExactly("fal-ai/a");
        assertThat(result.get("tts")).extracting(ModelOption::modelKey).containsExactly("fal-ai/voice");
        assertThat(result.get("lipsync_video")).isEmpty();
    }

    @Test
    void emptyInputReadsNothing() {
        assertThat(reader.runnable(List.of())).isEmpty();

        verify(models, never()).findByCapabilityIn(anyCollection());
    }

    @Test
    void oneStatementServesManyCapabilities() {
        stored();

        reader.runnable(List.of("generate_video", "tts"));

        verify(models, times(1)).findByCapabilityIn(anyCollection());
    }

    @Test
    void tierAndLabelsAreCarried() {
        CatalogModel stored = row("generate_video", "fal-ai/a", true, false);
        when(stored.tier()).thenReturn("vn_native");
        when(stored.makerLabel()).thenReturn(null);
        stored(stored);

        ModelOption option = reader.runnable(List.of("generate_video")).get("generate_video").get(0);

        assertThat(option).isEqualTo(new ModelOption("fal-ai/a", "fal", "Vendor fal-ai/a", null, "vn_native"));
    }
}
