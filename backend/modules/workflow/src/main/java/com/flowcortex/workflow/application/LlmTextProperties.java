package com.flowcortex.workflow.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("flowcortex.llm.text")
record LlmTextProperties(
        @DefaultValue("gemini-3.8-flash") @NotBlank String defaultModel,
        @DefaultValue("1000") @Positive long estimateInputTokens,
        @DefaultValue("500") @Positive long estimateOutputTokens,
        @DefaultValue("2m") @NotNull Duration maxRuntime) {

    static final LlmTextProperties DEFAULTS = new LlmTextProperties(
            "gemini-3.8-flash", 1000L, 500L, Duration.ofMinutes(2));
}
