package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.i18n.FixedLocaleResolver;

class TopupProblemHandlerTest {

    private static final Instant ENDS_AT = Instant.parse("2027-01-20T00:00:00Z");
    private static final Instant EXPIRES_AT = Instant.parse("2026-12-23T10:15:00Z");
    private static final UUID ORDER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @RestController
    static class ThrowingController {

        @GetMapping("/no-notice")
        void noNotice() {
            throw new NoNoticeToResendException();
        }

        @GetMapping("/same-plan")
        void samePlan() {
            throw new PlanRefusedException(PlanRefusedException.Reason.ALREADY_ACTIVE,
                    Map.of("planId", "pro", "endsAt", ENDS_AT.toString()));
        }

        @GetMapping("/lower-plan")
        void lowerPlan() {
            throw new PlanRefusedException(PlanRefusedException.Reason.CHANGE_NOT_ALLOWED,
                    Map.of("planId", "ultra", "endsAt", ENDS_AT.toString()));
        }

        @GetMapping("/open-order")
        void openOrder() {
            throw new OpenOrderExistsException(openOrderFixture());
        }
    }

    private static VietqrOrder openOrderFixture() {
        return new VietqrOrder(ORDER_ID, "topup", "topup:pkg", "Goi nho", 50_000L, 100L,
                "pending", "ord-1", "req-1", "FCABCDEFGH23", EXPIRES_AT, null, null, null);
    }

    private static TopupProblemHandler createHandler() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.addMessage("billing.noNoticeToResend", Locale.ENGLISH, "No notice stored");
        messages.addMessage("billing.planAlreadyActive", Locale.ENGLISH, "Plan already active");
        messages.addMessage("billing.planChangeNotAllowed", Locale.ENGLISH, "Plan change not allowed");
        messages.addMessage("billing.noRunningPlan", Locale.ENGLISH, "No running plan");
        messages.addMessage("billing.openOrderExists", Locale.ENGLISH, "Another order is open");
        return new TopupProblemHandler(messages, new FixedLocaleResolver(Locale.ENGLISH));
    }

    @Test
    void mapsEachTopupConflictExceptionOverHttpAndPopulatesProblemProperties() throws Exception {
        TopupProblemHandler handler = createHandler();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(handler)
                .build();

        mvc.perform(get("/no-notice"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://flow-cortex.dev/problems/no-notice-to-resend"))
                .andExpect(jsonPath("$.detail").value("No notice stored"));

        mvc.perform(get("/same-plan"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://flow-cortex.dev/problems/plan-already-active"))
                .andExpect(jsonPath("$.detail").value("Plan already active"));

        mvc.perform(get("/lower-plan"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://flow-cortex.dev/problems/plan-change-not-allowed"))
                .andExpect(jsonPath("$.detail").value("Plan change not allowed"));

        mvc.perform(get("/open-order"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://flow-cortex.dev/problems/open-order-exists"))
                .andExpect(jsonPath("$.detail").value("Another order is open"));

        MockHttpServletRequest request = new MockHttpServletRequest();

        ProblemDetail noNotice = handler.noNoticeToResend(request);
        assertThat(noNotice.getStatus()).isEqualTo(409);
        assertThat(noNotice.getProperties()).containsEntry("code", "no_notice_to_resend");

        ProblemDetail samePlan = handler.planRefused(
                new PlanRefusedException(PlanRefusedException.Reason.ALREADY_ACTIVE,
                        Map.of("planId", "pro", "endsAt", ENDS_AT.toString())),
                request);
        assertThat(samePlan.getProperties())
                .containsEntry("code", "plan_already_active")
                .containsEntry("planId", "pro")
                .containsEntry("endsAt", ENDS_AT.toString());

        ProblemDetail lowerPlan = handler.planRefused(
                new PlanRefusedException(PlanRefusedException.Reason.CHANGE_NOT_ALLOWED,
                        Map.of("planId", "ultra", "endsAt", ENDS_AT.toString())),
                request);
        assertThat(lowerPlan.getProperties())
                .containsEntry("code", "plan_change_not_allowed")
                .containsEntry("planId", "ultra")
                .containsEntry("endsAt", ENDS_AT.toString());

        ProblemDetail noRunning = handler.planRefused(
                new PlanRefusedException(PlanRefusedException.Reason.NO_RUNNING_PLAN), request);
        assertThat(noRunning.getProperties()).containsEntry("code", "no_running_plan");

        ProblemDetail openOrder = handler.openOrderExists(new OpenOrderExistsException(openOrderFixture()), request);
        assertThat(openOrder.getProperties())
                .containsEntry("code", "open_order_exists")
                .containsEntry("orderId", ORDER_ID.toString())
                .containsEntry("description", "Goi nho")
                .containsEntry("amount", 50_000L)
                .containsEntry("expiresAt", EXPIRES_AT.toString());
    }
}
