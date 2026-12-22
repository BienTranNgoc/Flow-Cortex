package com.flowcortex.app;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Counts the statements Hibernate prepares, per calling thread. The IT profile registers it as the
 * session factory's statement inspector. Hibernate's own {@code Statistics} is global to the session factory,
 * so statements from scheduled jobs and async listeners of the shared context would inflate a count taken
 * on the test thread; this counter only sees the thread that asks.
 */
public class ThreadStatementCounter implements StatementInspector {

    private static final ThreadLocal<int[]> COUNT = ThreadLocal.withInitial(() -> new int[1]);

    /** Zeroes the count of the calling thread. */
    public static void reset() {
        COUNT.get()[0] = 0;
    }

    /** Statements prepared on the calling thread since its last {@link #reset()}. */
    public static int count() {
        return COUNT.get()[0];
    }

    @Override
    public String inspect(String sql) {
        COUNT.get()[0]++;
        return sql;
    }
}
