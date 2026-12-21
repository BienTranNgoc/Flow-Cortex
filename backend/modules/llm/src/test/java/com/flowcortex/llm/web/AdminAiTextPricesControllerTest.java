package com.flowcortex.llm.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.TextDirection;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPrices;
import com.flowcortex.llm.api.ModelDescriptor;
import com.flowcortex.llm.api.ModelDescriptor.Knob;
import com.flowcortex.llm.api.ModelDescriptor.Limits;
import com.flowcortex.llm.api.ModelDescriptor.Modality;
import com.flowcortex.llm.api.ModelDescriptor.Status;
import com.flowcortex.llm.api.ModelDescriptor.StructuredOutput;
import com.flowcortex.llm.api.ModelDescriptor.Thinking;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.web.AdminAiTextPricesController.ChangeTextPriceRequest;
import com.flowcortex.llm.web.AdminAiTextPricesController.TextPriceChangeResponse;
import com.flowcortex.llm.web.AdminAiTextPricesController.TextPriceModelResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AdminAiTextPricesControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");

    private final ModelDescriptors descriptors = mock(ModelDescriptors.class);
    private final TextPrices prices = mock(TextPrices.class);
    private final AdminAiTextPricesController controller = new AdminAiTextPricesController(descriptors, prices);

    private static ModelDescriptor descriptor(String id, String providerKey, Status status) {
        return new ModelDescriptor(id, providerKey, "gemini-2.5", List.of(Modality.TEXT),
                new Limits(1_000_000, 8192), true, StructuredOutput.RESPONSE_SCHEMA,
                new Thinking(Knob.NONE, List.of(), null), true, status, null, null, null);
    }

    @Test
    void listMapsActiveAndMissingPricesForEachDescribedModel() {
        ModelDescriptor flash = descriptor("gemini-2.5-flash", "gemini", Status.STABLE);
        ModelDescriptor pro = descriptor("gemini-2.5-pro", "gemini", Status.PREVIEW);
        UUID inId = UUID.randomUUID();
        TextPrice inPrice = new TextPrice(inId, new BigDecimal("10.500000"), new BigDecimal("15.00"), NOW);

        TextModel flashModel = new TextModel("gemini", "gemini-2.5-flash");
        TextModel proModel = new TextModel("gemini", "gemini-2.5-pro");
        when(descriptors.all()).thenReturn(List.of(flash, pro));
        when(prices.pricesOf(List.of(flashModel, proModel)))
                .thenReturn(List.of(new TextModelPrices(flashModel, inPrice, null),
                        new TextModelPrices(proModel, null, null)));

        List<TextPriceModelResponse> result = controller.list();

        assertThat(result).hasSize(2);
        assertThat(result.get(0).modelKey()).isEqualTo("gemini-2.5-flash");
        assertThat(result.get(0).in()).isNotNull();
        assertThat(result.get(0).in().id()).isEqualTo(inId);
        assertThat(result.get(0).out()).isNull();
        assertThat(result.get(1).in()).isNull();
        assertThat(result.get(1).out()).isNull();
    }

    @Test
    void changeUpdatesKnownModelAndRejectsUnknownModel() {
        ModelDescriptor flash = descriptor("gemini-2.5-flash", "gemini", Status.STABLE);
        UUID id = UUID.randomUUID();
        BigDecimal credits = new BigDecimal("25.000000");
        BigDecimal markup = new BigDecimal("10.00");
        when(descriptors.describe("gemini-2.5-flash")).thenReturn(Optional.of(flash));
        when(prices.change(new TextModel("gemini", "gemini-2.5-flash"), TextDirection.IN, credits, markup))
                .thenReturn(new TextPrice(id, credits, markup, NOW));

        TextPriceChangeResponse response = controller.change(
                new ChangeTextPriceRequest("gemini-2.5-flash", "in", credits, markup));

        assertThat(response).isEqualTo(
                new TextPriceChangeResponse("gemini-2.5-flash", "in", id, credits, markup, NOW));

        when(descriptors.describe("unknown")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.change(new ChangeTextPriceRequest("unknown", "out", credits, markup)))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> {
                    LlmProblemException ex = (LlmProblemException) e;
                    assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.code()).isEqualTo("validation-failed");
                    assertThat(ex.fieldErrors()).containsKey("modelKey");
                });
    }
}
