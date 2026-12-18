package com.flowcortex.workflow.web;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

/**
 * Marks an endpoint that can start a clip step: it may answer 403 {@code CLIP_REGION_BLOCKED}. The daily-limit refusal,
 * 429 {@code CLIP_DAILY_LIMIT} with {@code limit} and {@code reopensAt}, is not declared here: the 429 slot of these
 * routes belongs to the shared token daily-limit response, and a clip refusal differs from it by its {@code code}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@ApiResponse(responseCode = "403", description = "CLIP_REGION_BLOCKED; no run is started",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                schema = @Schema(implementation = ProblemDetail.class)))
public @interface ClipGuardProblems {
}
