package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.api.SimulatedPayments;
import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.user.api.UserDirectory;
import java.util.List;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Everybody in a {@code dev} deployment, elsewhere only the members whose email is on the configured list. */
@Component
class SimulatedPaymentAccess implements SimulatedPayments {

    private final PaymentProviders providers;
    private final VietqrProperties properties;
    private final boolean dev;
    private final UserDirectory users;

    SimulatedPaymentAccess(PaymentProviders providers, VietqrProperties properties, Environment environment,
            UserDirectory users) {
        this.providers = providers;
        this.properties = properties;
        this.dev = environment.acceptsProfiles(Profiles.of("dev"));
        this.users = users;
    }

    @Override
    public boolean openTo(UUID member) {
        if (providers.find(VietqrSimulatedProvider.KEY).isEmpty()) {
            return false;
        }
        if (dev) {
            return true;
        }
        if (member == null || properties.allowedEmails().isEmpty()) {
            return false;
        }
        String email = users.findEmailsByIds(List.of(member)).get(member);
        return email != null && properties.allowedEmails().contains(VietqrProperties.normalised(email));
    }
}
