package com.ebee.common;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.retry.annotation.Retryable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * InventoryService puts {@code @Retryable(ObjectOptimisticLockingFailureException)} and {@code @Transactional}
 * on the same methods. A retry only helps if each attempt gets its own transaction (retry outside, transaction
 * inside). This proves how Spring orders the two with the same annotations and @EnableRetry as the app.
 */
class RetryTransactionOrderTest {

    static class Worker {
        int calls;

        @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 3, backoff = @Backoff(delay = 1))
        @Transactional
        public void work() {
            if (++calls < 3) {
                throw new ObjectOptimisticLockingFailureException(Worker.class, "x");
            }
        }
    }

    static final List<String> events = new ArrayList<>();

    @Configuration
    @EnableRetry
    @EnableTransactionManagement
    static class Config {
        @Bean Worker worker() { return new Worker(); }

        @Bean PlatformTransactionManager txManager() {
            return new PlatformTransactionManager() {
                public TransactionStatus getTransaction(TransactionDefinition d) {
                    events.add("begin");
                    return new org.springframework.transaction.support.SimpleTransactionStatus();
                }
                public void commit(TransactionStatus s) { events.add("commit"); }
                public void rollback(TransactionStatus s) { events.add("rollback"); }
            };
        }
    }

    @Test
    void everyAttemptRunsInItsOwnTransaction() {
        events.clear();
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(Config.class)) {
            ctx.getBean(Worker.class).work();
        }
        assertThat(events).containsExactly("begin", "rollback", "begin", "rollback", "begin", "commit");
    }
}
