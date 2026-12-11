package com.talentforge.api.privacy;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs retention for every organization once a day (03:30 UTC by default;
 * {@code TALENTFORGE_RETENTION_CRON=-} turns it off). Each organization runs in
 * its own transaction, so one failure does not stop the others, and the
 * per-organization advisory lock keeps several API instances from deleting
 * the same rows twice.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class RetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(RetentionScheduler.class);

    private final PrivacyService service;

    public RetentionScheduler(PrivacyService service) {
        this.service = service;
    }

    @Scheduled(cron = "${talentforge.privacy.retention-cron:0 30 3 * * *}", zone = "UTC")
    public void runDaily() {
        int failed = 0;
        for (UUID organizationId : service.organizationIds()) {
            try {
                service.runScheduled(organizationId);
            } catch (RuntimeException ex) {
                failed++;
                // Class name only: messages from the database can quote row values.
                log.error("scheduled retention run for organization {} failed: {}", organizationId,
                        ex.getClass().getSimpleName());
            }
        }
        if (failed > 0) {
            log.warn("scheduled retention finished with {} failed organizations", failed);
        }
    }
}
