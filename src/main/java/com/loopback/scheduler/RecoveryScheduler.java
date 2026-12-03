package com.loopback.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.loopback.service.RecoveryEngine;

/** Runs the engine's sweep on a timer. Switch off with loopback.scheduler.enabled=false. */
@Component
@ConditionalOnProperty(name = "loopback.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class RecoveryScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(RecoveryScheduler.class);
    private final RecoveryEngine engine;

    public RecoveryScheduler(RecoveryEngine engine) {
        this.engine = engine;
    }

    @Scheduled(fixedDelayString = "${loopback.scheduler.interval-ms:60000}", initialDelayString = "${loopback.scheduler.interval-ms:60000}")
    public void run() {
        try {
            RecoveryEngine.SweepResult r = engine.sweep(false);
            if (r.expiredRequests() + r.failedPlans() + r.cancelledProposals() + r.attempts() > 0) {
                LOG.info("Recovery sweep: {}", r);
            }
        } catch (RuntimeException e) {
            LOG.error("Recovery sweep failed; it will run again", e);
        }
    }
}
