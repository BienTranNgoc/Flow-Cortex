package com.flowcortex.cvcheck.application;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The CV check settings and its per-minute limit per member, shared by every instance. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CvCheckProperties.class)
class CvCheckConfig {

    static final String MEMBER_MINUTE = "cvcheck-member-minute";

    @Bean
    RateLimitDefinition cvCheckMemberMinuteLimit(CvCheckProperties properties) {
        return definition(properties);
    }

    static RateLimitDefinition definition(CvCheckProperties properties) {
        return new RateLimitDefinition(MEMBER_MINUTE, properties.memberPerMinute(), Duration.ofMinutes(1));
    }
}
