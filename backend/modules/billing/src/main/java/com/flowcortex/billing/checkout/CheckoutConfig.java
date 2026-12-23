package com.flowcortex.billing.checkout;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CheckoutProperties.class)
class CheckoutConfig {

    static final String MEMBER_LIMIT = "checkout-member";
    static final long PER_MINUTE = 10;

    @Bean
    RateLimitDefinition checkoutMemberLimit() {
        return new RateLimitDefinition(MEMBER_LIMIT, PER_MINUTE, Duration.ofMinutes(1));
    }
}
