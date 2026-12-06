package com.flowcortex.chat.memory;

import java.sql.SQLException;
import java.util.function.Supplier;

/**
 * Runs a unit of work and, when PostgreSQL aborted it as a deadlock victim (SQLState 40P01 anywhere in the
 * exception's cause chain), runs it once more. Wrap the whole transaction, never a statement inside one: the
 * aborted transaction has rolled back, so the second run starts clean. A second deadlock and any other failure
 * propagate.
 */
final class DeadlockRetry {

    private static final String DEADLOCK_DETECTED = "40P01";

    private DeadlockRetry() {
    }

    static <T> T once(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException first) {
            if (!deadlock(first)) {
                throw first;
            }
            return work.get();
        }
    }

    private static boolean deadlock(Throwable failure) {
        int depth = 0;
        for (Throwable cause = failure; cause != null && depth < 32; cause = cause.getCause(), depth++) {
            if (cause instanceof SQLException sql && DEADLOCK_DETECTED.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
