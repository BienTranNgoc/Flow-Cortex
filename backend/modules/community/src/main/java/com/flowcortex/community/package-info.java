/**
 * Community module: public member profiles, who follows whom, who blocked whom, and the feed of posts and replies.
 * <p>
 * This is a Spring Modulith application module. It reaches other modules only through their public
 * {@code api} ports, plus the shared libraries. Who has a profile at all is decided by the
 * {@code community_member} view, and who may see it by {@code MemberVisibility}.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Community",
        allowedDependencies = {
                "user :: api",
                "profile :: api",
                "media :: api",
                "workflow :: api",
                "notification :: api",
                "shared :: web",
                "shared :: security",
                "shared :: ratelimit"
        }
)
package com.flowcortex.community;
