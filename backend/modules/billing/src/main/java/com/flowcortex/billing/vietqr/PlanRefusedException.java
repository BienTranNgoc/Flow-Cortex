package com.flowcortex.billing.vietqr;

import java.util.Map;

/** The member's plan periods rule the request out, so nothing is stored or moved. */
class PlanRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The problem's {@code code} and the message it carries. */
    enum Reason {
        ALREADY_ACTIVE("plan_already_active", "billing.planAlreadyActive"),
        CHANGE_NOT_ALLOWED("plan_change_not_allowed", "billing.planChangeNotAllowed"),
        RENEWAL_NOT_OPEN("renewal_not_open", "billing.renewalNotOpen"),
        NEXT_PLAN_WAITING("next_plan_waiting", "billing.nextPlanWaiting"),
        NO_RUNNING_PLAN("no_running_plan", "billing.noRunningPlan"),
        ALREADY_IN_RENEWAL_WINDOW("already_in_renewal_window", "billing.alreadyInRenewalWindow");

        private final String code;
        private final String messageKey;

        Reason(String code, String messageKey) {
            this.code = code;
            this.messageKey = messageKey;
        }

        String code() {
            return code;
        }

        String messageKey() {
            return messageKey;
        }
    }

    private final Reason reason;
    private final transient Map<String, String> properties;

    PlanRefusedException(Reason reason) {
        this(reason, Map.of());
    }

    PlanRefusedException(Reason reason, Map<String, String> properties) {
        super(reason.code());
        this.reason = reason;
        this.properties = properties;
    }

    Reason reason() {
        return reason;
    }

    /** What the page shows beside the message, added to the problem as is. */
    Map<String, String> properties() {
        return properties;
    }
}
