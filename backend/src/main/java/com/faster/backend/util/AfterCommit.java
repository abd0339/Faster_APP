package com.faster.backend.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Runs something once the current transaction has committed. */
@Slf4j
public final class AfterCommit {

    private AfterCommit() {
    }

    // An email, push or live message about a change that was then rolled
    // back would be wrong, and cannot be taken back. Once the change is
    // committed, a failing follow-up must not turn the request into an error.
    //
    // Do not call this from inside an action: Spring would never run it.
    public static void run(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        try {
                            action.run();
                        } catch (RuntimeException e) {
                            log.error("After-commit step failed: {}", e.getMessage());
                        }
                    }
                });
    }
}
