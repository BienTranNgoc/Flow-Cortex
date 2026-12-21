package com.flowcortex.billing.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.profile.BillingProfileRules.Invalid;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class BuyerNameAndProfileRulesEdgeTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void buyerNameStripsEveryPictographRangeAndKeepsBoundaries() {
        assertThat(BuyerName.readable(null)).isEmpty();
        assertThat(BuyerName.readable("\uD83D\uDE00\u2600\uFE0F\uD83C\uDC04\u200D\u20E3")).isEmpty();
        String boundaries = "\u25FF\u27C0\uFDFF\uFE10\uD83C\uDC30\uD83E\uDF00 A \uD83D\uDE00 B";
        assertThat(BuyerName.readable(boundaries)).isPresent().get().asString().contains("A B");
        assertThat(BuyerName.readable("\u2600A\u27BF\uFE00\uD83C\uDC00\uD83C\uDC2F\uD83C\uDF00\uD83E\uDEFF"))
                .contains("A");
    }

    @Test
    void billingProfileRulesCoversNonTextAndLongFieldsAndNullDefault() throws Exception {
        String wrongTypes = """
                {"type":123,"legalName":123,"personalIdNumber":123,"taxCode":123,
                 "address":123,"email":123,"isDefault":null}
                """;
        Invalid inv1 = (Invalid) BillingProfileRules.create(mapper.readTree(wrongTypes));
        assertThat(inv1.errors()).containsKeys("type", "legalName", "personalIdNumber", "taxCode",
                "address", "email");

        String personalNonTextId = """
                {"type":"personal","legalName":"Nguyen Van A","personalIdNumber":123,
                 "address":"123 Le Loi","email":"a@example.com","isDefault":null}
                """;
        Invalid inv2 = (Invalid) BillingProfileRules.create(mapper.readTree(personalNonTextId));
        assertThat(inv2.errors()).containsOnlyKeys("personalIdNumber");

        String businessNonTextTax = """
                {"type":"business","legalName":"Cong ty A","taxCode":123,
                 "address":"123 Le Loi","email":"%s@example.com"}
                """.formatted("a".repeat(250));
        Invalid inv3 = (Invalid) BillingProfileRules.create(mapper.readTree(businessNonTextTax));
        assertThat(inv3.errors()).containsOnlyKeys("taxCode", "email");

        String unknownType = """
                {"type":"other","legalName":"Nguyen Van A","address":"123 Le Loi"}
                """;
        Invalid inv4 = (Invalid) BillingProfileRules.create(mapper.readTree(unknownType));
        assertThat(inv4.errors()).containsOnlyKeys("type");
    }
}
