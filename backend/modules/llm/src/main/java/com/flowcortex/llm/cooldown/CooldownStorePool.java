package com.flowcortex.llm.cooldown;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;

/**
 * The cooldown store's dedicated connection pool. Held in a holder rather than declared as a
 * {@code DataSource} bean so Spring Boot's {@code DataSource}, Flyway and JPA keep the primary pool.
 * Small and fast to fail: a stalled store must not hold a model call and must not drain the application pool.
 */
public final class CooldownStorePool implements AutoCloseable {

    static final String POOL_NAME = "llm-cooldown-store";

    private static final int MAX_POOL_SIZE = 4;

    private final HikariDataSource dataSource;

    private CooldownStorePool(HikariDataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * Opens without failing when the database is down: the first connection is retried by the pool and
     * the store answers "not cooling" meanwhile.
     */
    public static CooldownStorePool open(String jdbcUrl, String username, String password,
            CooldownProperties properties) {
        long timeoutMillis = properties.storeTimeout().toMillis();
        HikariConfig config = new HikariConfig();
        config.setPoolName(POOL_NAME);
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(MAX_POOL_SIZE);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(timeoutMillis);
        config.setInitializationFailTimeout(-1);
        config.setConnectionInitSql("SET statement_timeout = " + timeoutMillis + "; SET lock_timeout = " + timeoutMillis);
        config.addDataSourceProperty("ApplicationName", POOL_NAME);
        // statement_timeout cannot reach a dead network; socketTimeout (whole seconds) is only the backstop.
        long socketSeconds = Math.max(1, (2 * timeoutMillis + 999) / 1000);
        config.addDataSourceProperty("socketTimeout", String.valueOf(socketSeconds));
        return new CooldownStorePool(new HikariDataSource(config));
    }

    public DataSource dataSource() {
        return dataSource;
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
