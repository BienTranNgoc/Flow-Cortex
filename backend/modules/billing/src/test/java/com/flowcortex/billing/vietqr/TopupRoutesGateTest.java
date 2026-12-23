package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.region.PaymentsRegionGated;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Opening a payment is subject to the region gate; reading one is not. */
class TopupRoutesGateTest {

    @Test
    void onlyOpeningAnOrderIsRegionGated() {
        assertThat(Arrays.stream(TopupOrdersController.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(PaymentsRegionGated.class)))
                .extracting("name")
                .containsExactly("open");
    }

    @Test
    void openingAPlanOrderIsRegionGatedAndReadingThePlanIsNot() {
        assertThat(Arrays.stream(PlanOrdersController.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(PaymentsRegionGated.class)))
                .extracting("name")
                .containsExactly("open");
    }
}
