package com.talentforge.api.report;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Recruiting funnel for the applications submitted between {@code from} and
 * {@code to} (inclusive UTC dates). Aggregates only: no applicant, reviewer or
 * feedback data. Ratios are fractions rounded to four decimals, durations are
 * hours rounded to one decimal.
 */
public record FunnelReportResponse(Range range, PostingSummary posting, long applications, List<StageStep> funnel,
        Map<String, Long> currentStages, List<Exit> exits, OffsetDateTime generatedAt) {

    /** {@code timeZone} is always UTC: dates are cut at UTC midnight. */
    public record Range(LocalDate from, LocalDate to, String timeZone) {
    }

    public record PostingSummary(UUID id, String title) {
    }

    /**
     * One pipeline step. {@code reached} counts applications that ever entered
     * the stage (later rejection included). {@code conversionFromPrevious} is
     * null when the previous step was reached by nobody.
     */
    public record StageStep(String stage, long reached, Double conversionFromPrevious, Double rateFromSubmitted,
            TimeToReach timeToReach) {
    }

    /**
     * Hours from submission to the first move into the stage, over the
     * {@code samples} applications that got there. Percentiles are nearest-rank,
     * so each is an observed value. Null for {@code submitted} and when no
     * application reached the stage.
     */
    public record TimeToReach(long samples, double medianHours, double p90Hours) {
    }

    /** Applications now rejected or withdrawn, by the stage they were in when it happened. */
    public record Exit(String fromStage, long rejected, long withdrawn) {
    }
}
