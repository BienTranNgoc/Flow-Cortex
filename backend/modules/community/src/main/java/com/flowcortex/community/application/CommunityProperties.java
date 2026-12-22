package com.flowcortex.community.application;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.community.*}; read at startup.
 *
 * @param enabled               off means every {@code /api/v1/community} route answers 503
 * @param followsPerHour        new follows one member may make per hour
 * @param visitorReadsPerMinute reads one address may make per minute without signing in
 * @param postsPerHour          posts one member may publish per hour
 * @param repliesPerHour        replies one member may send per hour
 */
@Validated
@ConfigurationProperties("flowcortex.community")
public record CommunityProperties(@DefaultValue("false") boolean enabled,
        @Positive @DefaultValue("30") int followsPerHour,
        @Positive @DefaultValue("120") int visitorReadsPerMinute,
        @Positive @DefaultValue("10") int postsPerHour,
        @Positive @DefaultValue("60") int repliesPerHour) {
}
