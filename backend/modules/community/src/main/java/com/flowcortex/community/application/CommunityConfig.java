package com.flowcortex.community.application;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The module's settings and its budgets, shared by every backend instance. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CommunityProperties.class)
public class CommunityConfig {

    public static final String FOLLOW = "community-follow-member";
    public static final String VISITOR_READ = "community-visitor-read";
    static final String POST = "community-post";
    static final String REPLY = "community-reply";
    static final String REPORT = "community-report";
    private static final int REPORTS_PER_HOUR = 10;

    @Bean
    RateLimitDefinition communityFollowLimit(CommunityProperties properties) {
        return new RateLimitDefinition(FOLLOW, properties.followsPerHour(), Duration.ofHours(1));
    }

    @Bean
    RateLimitDefinition communityVisitorReadLimit(CommunityProperties properties) {
        return new RateLimitDefinition(VISITOR_READ, properties.visitorReadsPerMinute(), Duration.ofMinutes(1));
    }

    @Bean
    RateLimitDefinition communityPostLimit(CommunityProperties properties) {
        return new RateLimitDefinition(POST, properties.postsPerHour(), Duration.ofHours(1));
    }

    @Bean
    RateLimitDefinition communityReplyLimit(CommunityProperties properties) {
        return new RateLimitDefinition(REPLY, properties.repliesPerHour(), Duration.ofHours(1));
    }

    @Bean
    RateLimitDefinition communityReportLimit() {
        return new RateLimitDefinition(REPORT, REPORTS_PER_HOUR, Duration.ofHours(1));
    }
}
