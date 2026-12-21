package com.flowcortex.workflow.application;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Region block and daily limit for runs that render clips on the restricted provider. {@code provider} is the
 * worker's own {@code VIDEO_PROVIDER}; a blank {@code blockedCountries} means the default list.
 */
@ConfigurationProperties("flowcortex.clip-guard")
record ClipGuardProperties(
        @DefaultValue("fixture") String provider,
        @DefaultValue("") String blockedCountries,
        @DefaultValue("5") int dailyRuns,
        @DefaultValue("") String geoipDbPath) {

    static final String DEFAULT_BLOCKED = "US,GB,KR,AT,BE,BG,HR,CY,CZ,DK,EE,FI,FR,DE,GR,HU,IE,IT,LV,LT,LU,MT,NL,PL,"
            + "PT,RO,SK,SI,ES,SE";

    private static final String RESTRICTED_PROVIDER = "h3";

    boolean active() {
        return provider != null && RESTRICTED_PROVIDER.equals(provider.trim().toLowerCase(Locale.ROOT));
    }

    boolean limitOn() {
        return dailyRuns > 0;
    }

    Set<String> blocked() {
        String list = blockedCountries == null || blockedCountries.isBlank() ? DEFAULT_BLOCKED : blockedCountries;
        return Arrays.stream(list.split(","))
                .map(code -> code.trim().toUpperCase(Locale.ROOT))
                .filter(code -> !code.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
