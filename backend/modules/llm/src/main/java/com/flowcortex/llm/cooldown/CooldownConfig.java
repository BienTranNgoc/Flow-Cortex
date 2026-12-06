package com.flowcortex.llm.cooldown;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the cooldown gate over the Postgres store and its dedicated pool. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CooldownProperties.class)
class CooldownConfig {

    /**
     * Same database and credentials as the application pool, taken from the connection details Boot itself
     * uses. Absent when cooldowns are switched off, so no connection is ever opened.
     */
    @Bean
    @ConditionalOnProperty(name = "flowcortex.llm.cooldown.enabled", havingValue = "true", matchIfMissing = true)
    CooldownStorePool cooldownStorePool(JdbcConnectionDetails connection, CooldownProperties properties) {
        return CooldownStorePool.open(
                connection.getJdbcUrl(), connection.getUsername(), connection.getPassword(), properties);
    }

    /** Also the module's {@code LlmCooldowns}: a switched-off gate lists nothing and reads no store. */
    @Bean
    CooldownGate cooldownGate(CooldownProperties properties, ObjectProvider<CooldownStorePool> pool,
            MeterRegistry meters) {
        CooldownStorePool opened = pool.getIfAvailable();
        PostgresCooldownStore store =
                opened == null ? null : new PostgresCooldownStore(opened.dataSource(), properties, meters);
        return new CooldownGate(properties, store);
    }
}
