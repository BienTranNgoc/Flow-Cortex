/**
 * Film module: films a member makes from a story, with their script, cast, places, scenes, lines and the tries at
 * each item, up to the finished video.
 * <p>
 * This is a Spring Modulith application module. It reaches the llm module through its public ports to write the
 * script, the workflow module to run each item and to hear that a run completed, the credit module for the balance,
 * the media module to sign links to a film's files, the jobs module for the sweep that moves films, the settings
 * module for the limits on scripts, plus the shared web library.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Film",
        allowedDependencies = {
                "llm :: api",
                "llm :: image",
                "workflow :: api",
                "credit :: api",
                "media :: api",
                "jobs :: api",
                "settings :: api",
                "shared :: web"
        }
)
package com.flowcortex.film;
