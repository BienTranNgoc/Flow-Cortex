/**
 * Workflow module: workflow definitions and the run engine.
 * <p>
 * This is a Spring Modulith application module. Inter-module dependencies are
 * declared explicitly below: it depends on the user module only through its
 * public {@code api} port (for the current user), on the media module only through
 * its {@code api} port (to dispatch remote steps and receive their results), on the credit
 * module only through its {@code api} port (to estimate, charge and refund run steps), on the
 * realtime module only through its {@code api} port (to publish run updates and authorize the
 * run topic), on the jobs module only through its {@code api} port (the lease reaper runs on the
 * cluster runner), on the llm module only through its {@code api} port (to ask the model by
 * purpose for the dub steps) and through its {@code image} port (the {@code image.gen} step), on the connector module only through its {@code api} port (to call a
 * member's saved HTTP connector), on the settings module only through its {@code api} port (the run
 * cancellation switch), on the notification module only through its {@code api} port (the bell for a
 * paused or unstarted scheduled run), on the trash module only through its {@code api} port (a deleted
 * workflow goes to its owner's Trash), on the mail module only through its {@code api} port (the email
 * delivery step), plus the shared libraries.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Workflow",
        allowedDependencies = {
                "user :: api",
                "media :: api",
                "credit :: api",
                "realtime :: api",
                "jobs :: api",
                "llm :: api",
                "llm :: image",
                "connector :: api",
                "settings :: api",
                "notification :: api",
                "mail :: api",
                "cvcheck :: api",
                "trash :: api",
                "shared :: web",
                "shared :: security",
                "shared :: ratelimit"
        }
)
package com.flowcortex.workflow;
