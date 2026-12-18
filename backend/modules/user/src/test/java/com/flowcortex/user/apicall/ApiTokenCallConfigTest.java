package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.HandlerExceptionResolver;

class ApiTokenCallConfigTest {

    @Test
    void buildsFilterBeanAndDailyLimitExceptionFormatsRetryAfter() {
        ApiTokenCallConfig config = new ApiTokenCallConfig();
        ApiTokenCallsProperties props = new ApiTokenCallsProperties(
                0, 0, Duration.ofDays(30), Duration.ofHours(24), Duration.ofMinutes(2),
                DataSize.ofBytes(1024), DataSize.ofBytes(1024));
        ApiTokenCallFilter filter = config.apiTokenCallFilter(props, mock(JdbcApiTokenCallWriter.class),
                mock(IdempotencyStore.class), Clock.systemUTC(), mock(HandlerExceptionResolver.class));
        assertThat(filter).isNotNull();

        ApiTokenDailyLimitException subSecond = new ApiTokenDailyLimitException(Duration.ofMillis(100));
        assertThat(subSecond.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(subSecond.getBody().getProperties()).containsEntry("code", "API_TOKEN_DAILY_LIMIT")
                .containsEntry("retryAfterSeconds", 1L);

        ApiTokenDailyLimitException roundedUp = new ApiTokenDailyLimitException(Duration.ofMillis(1500));
        assertThat(roundedUp.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
    }
}
