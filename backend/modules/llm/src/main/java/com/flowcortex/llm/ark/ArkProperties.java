package com.flowcortex.llm.ark;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * BytePlus ModelArk settings. A blank {@code apiKey} still lets the app start; every Ark model is then
 * left out of every chain. {@code strictSchemaModels} lists the model ids whose endpoint is known to
 * validate {@code response_format} strictly; any other model gets a non-strict schema.
 */
@ConfigurationProperties("flowcortex.llm.ark")
public record ArkProperties(String apiKey, String baseUrl, List<String> strictSchemaModels) {

    static final String DEFAULT_BASE_URL = "https://ark.ap-southeast.bytepluses.com/api/v3";

    public ArkProperties {
        apiKey = apiKey == null ? "" : apiKey.strip();
        baseUrl = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.strip();
        strictSchemaModels = strictSchemaModels == null ? List.of()
                : strictSchemaModels.stream().filter(model -> model != null && !model.isBlank()).map(String::strip)
                        .toList();
    }

    boolean hasApiKey() {
        return !apiKey.isEmpty();
    }

    boolean strictSchema(String model) {
        return strictSchemaModels.contains(model);
    }

    /** The base URL without a trailing slash. */
    String endpoint() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    /** The key is left out so that a logged properties object cannot leak it. */
    @Override
    public String toString() {
        return "ArkProperties[baseUrl=" + baseUrl + ", strictSchemaModels=" + strictSchemaModels + "]";
    }
}
