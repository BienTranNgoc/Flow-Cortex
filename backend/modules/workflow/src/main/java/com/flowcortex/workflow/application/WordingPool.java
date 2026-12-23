package com.flowcortex.workflow.application;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * The threads the model calls for wording suggestions run on, so that a hanging AI service never holds the shared
 * pool every workflow runs on. Deliberately not an {@link java.util.concurrent.Executor}: an Executor bean would
 * switch off Boot's shared {@code applicationTaskExecutor}.
 */
interface WordingPool {

    /** @throws TaskRejectedException when every thread is busy and the queue is full */
    void execute(Runnable task);

    @Component("wordingThreads")
    final class Threads implements WordingPool, DisposableBean {

        private static final int THREADS = 2;
        private static final int QUEUE = 50;

        private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

        Threads() {
            executor.setThreadNamePrefix("wording-");
            executor.setCorePoolSize(THREADS);
            executor.setMaxPoolSize(THREADS);
            executor.setQueueCapacity(QUEUE);
            // The trace follows the task, as on the shared pool.
            executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
            executor.initialize();
        }

        @Override
        public void execute(Runnable task) {
            executor.execute(task);
        }

        @Override
        public void destroy() {
            executor.shutdown();
        }
    }
}
