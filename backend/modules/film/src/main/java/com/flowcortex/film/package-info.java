/**
 * Film module: films a member makes from a story, with their script, cast, places, scenes, lines and the tries at
 * each item, up to the finished video.
 * <p>
 * This is a Spring Modulith application module. It reaches the llm module through its public ports to write the
 * script, to look at made clips and to answer an owner's questions, the workflow module to run each item and to hear
 * that a run completed, the credit module for the balance,
 * the media module to sign links to a film's files and to keep the pictures it is drawn from, the entity module for
 * the characters a member saved, the jobs module for the sweep that moves films, the settings module for the limits
 * on scripts, checks and questions, the trash module to keep a deleted film until it is restored or purged, plus the
 * shared web, security and rate-limit libraries.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Film",
        allowedDependencies = {
                "llm :: api",
                "llm :: image",
                "workflow :: api",
                "credit :: api",
                "media :: api",
                "entity :: api",
                "jobs :: api",
                "settings :: api",
                "trash :: api",
                "shared :: web",
                "shared :: security",
                "shared :: ratelimit"
        }
)
package com.flowcortex.film;
