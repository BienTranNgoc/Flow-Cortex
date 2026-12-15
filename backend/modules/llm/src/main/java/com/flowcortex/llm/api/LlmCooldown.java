package com.flowcortex.llm.api;

import java.time.Instant;

/**
 * A model skipped by every slot until {@code until}.
 *
 * @param vendor {@code gemini} or {@code ark}
 * @param model  the model id
 * @param until  when the cooldown ends
 * @param reason the failure kind that tripped it, lower case (such as {@code timeout})
 */
public record LlmCooldown(String vendor, String model, Instant until, String reason) {
}
