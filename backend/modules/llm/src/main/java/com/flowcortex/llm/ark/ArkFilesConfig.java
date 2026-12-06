package com.flowcortex.llm.ark;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

/** Wires the Ark Files API client, its cleanup ledger and the sweep that empties it. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ArkProperties.class)
class ArkFilesConfig {

    @Bean
    ArkFileLedger arkFileLedger(JdbcTemplate jdbc) {
        return new ArkFileLedger(jdbc);
    }

    /** Over the module's one HTTP client, so the JVM proxy settings apply to the file requests too. */
    @Bean
    ArkFiles arkFiles(ArkProperties properties, HttpClient geminiHttpClient, ArkFileLedger ledger, Clock clock) {
        return new ArkFiles(properties, readTimeout -> restClient(geminiHttpClient, readTimeout), ledger,
                Thread::sleep, clock);
    }

    @Bean
    ArkFileSweep arkFileSweep(ArkFileLedger ledger, ArkFiles files, ArkProperties properties, Clock clock) {
        return new ArkFileSweep(ledger, files, properties, clock);
    }

    private static RestClient restClient(HttpClient http, Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(requests).build();
    }
}
