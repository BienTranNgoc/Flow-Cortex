package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ShareOriginTest {

    @Test
    void masksNetworkTruncatesLongUserAgentAndHidesRawAddressInToString() {
        ShareOrigin shortUa = ShareOrigin.of("203.0.113.42", "Mozilla/5.0");
        assertThat(shortUa.network()).isEqualTo("203.0.x.x");
        assertThat(shortUa.remoteAddr()).isEqualTo("203.0.113.42");
        assertThat(shortUa.userAgent()).isEqualTo("Mozilla/5.0");
        assertThat(shortUa.toString()).isEqualTo("ShareOrigin[network=203.0.x.x]");

        ShareOrigin nullUa = ShareOrigin.of("203.0.113.42", null);
        assertThat(nullUa.userAgent()).isNull();

        String oversized = "a".repeat(ShareOrigin.MAX_USER_AGENT_CHARS + 50);
        ShareOrigin truncated = ShareOrigin.of("203.0.113.42", oversized);
        assertThat(truncated.userAgent()).hasSize(ShareOrigin.MAX_USER_AGENT_CHARS);
    }
}
