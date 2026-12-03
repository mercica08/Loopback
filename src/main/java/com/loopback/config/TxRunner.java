package com.loopback.config;

import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a block of code as ONE database transaction: either everything inside succeeds, or
 * (on any exception) everything is rolled back. Written explicitly so the beginning and end of
 * each transaction is visible in the code.
 */
@Component
public class TxRunner {

    private final TransactionTemplate template;

    public TxRunner(PlatformTransactionManager manager) {
        this.template = new TransactionTemplate(manager);
        // READ COMMITTED: after we lock a donation row, every later read sees the newest committed data
        // (with MySQL's default REPEATABLE READ a read could show an older snapshot, which would be unsafe here).
        this.template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T run(Supplier<T> work) {
        return template.execute(status -> work.get());
    }

    public void runVoid(Runnable work) {
        template.execute(status -> {
            work.run();
            return null;
        });
    }

    /** For tests only: runs the work and then ALWAYS rolls back, so the database is left untouched. */
    public void runAndRollback(Runnable work) {
        template.execute(status -> {
            try {
                work.run();
            } finally {
                status.setRollbackOnly();
            }
            return null;
        });
    }
}
