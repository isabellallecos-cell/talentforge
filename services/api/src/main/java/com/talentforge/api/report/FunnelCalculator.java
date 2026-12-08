package com.talentforge.api.report;

import com.talentforge.api.application.ApplicationStage;
import com.talentforge.api.report.FunnelQueries.CohortApplication;
import com.talentforge.api.report.FunnelQueries.FirstReach;
import com.talentforge.api.report.FunnelReportResponse.Exit;
import com.talentforge.api.report.FunnelReportResponse.StageStep;
import com.talentforge.api.report.FunnelReportResponse.TimeToReach;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Pure funnel arithmetic over one cohort; no I/O, so every rule is unit tested. */
final class FunnelCalculator {

    /** The pipeline in order. Rejected and withdrawn are exits, not steps. */
    static final List<ApplicationStage> STEPS = List.of(ApplicationStage.SUBMITTED, ApplicationStage.SCREENING,
            ApplicationStage.INTERVIEW, ApplicationStage.OFFER, ApplicationStage.HIRED);

    /** Stages an application can be rejected or withdrawn from. */
    static final List<ApplicationStage> EXIT_STAGES = List.of(ApplicationStage.SUBMITTED,
            ApplicationStage.SCREENING, ApplicationStage.INTERVIEW, ApplicationStage.OFFER);

    record Result(long applications, List<StageStep> funnel, Map<String, Long> currentStages, List<Exit> exits) {
    }

    private FunnelCalculator() {
    }

    static Result compute(List<CohortApplication> cohort, List<FirstReach> reaches) {
        Map<UUID, CohortApplication> byId = new HashMap<>();
        for (CohortApplication a : cohort) {
            byId.put(a.id(), a);
        }

        Map<ApplicationStage, List<Long>> secondsToReach = new EnumMap<>(ApplicationStage.class);
        for (ApplicationStage step : STEPS) {
            secondsToReach.put(step, new ArrayList<>());
        }
        Map<ApplicationStage, Set<UUID>> reachedBy = new EnumMap<>(ApplicationStage.class);
        for (ApplicationStage step : STEPS) {
            reachedBy.put(step, new HashSet<>());
        }
        for (CohortApplication a : cohort) {
            reachedBy.get(ApplicationStage.SUBMITTED).add(a.id());
            if (reachedBy.containsKey(a.stage())) {
                reachedBy.get(a.stage()).add(a.id());
            }
        }
        for (FirstReach r : reaches) {
            CohortApplication a = byId.get(r.applicationId());
            if (a == null || !reachedBy.containsKey(r.stage()) || r.stage() == ApplicationStage.SUBMITTED) {
                continue;
            }
            reachedBy.get(r.stage()).add(a.id());
            secondsToReach.get(r.stage()).add(secondsBetween(a.submittedAt(), r.at()));
        }

        long total = cohort.size();
        List<StageStep> funnel = new ArrayList<>();
        long previous = -1;
        for (ApplicationStage step : STEPS) {
            long reached = reachedBy.get(step).size();
            Double conversion = previous < 0 ? null : ratio(reached, previous);
            TimeToReach time = step == ApplicationStage.SUBMITTED ? null : timeToReach(secondsToReach.get(step));
            funnel.add(new StageStep(step.dbValue(), reached, conversion, ratio(reached, total), time));
            previous = reached;
        }

        Map<String, Long> current = new LinkedHashMap<>();
        for (ApplicationStage stage : ApplicationStage.values()) {
            current.put(stage.dbValue(), 0L);
        }
        Map<ApplicationStage, long[]> exitCounts = new EnumMap<>(ApplicationStage.class);
        for (ApplicationStage stage : EXIT_STAGES) {
            exitCounts.put(stage, new long[2]);
        }
        for (CohortApplication a : cohort) {
            current.merge(a.stage().dbValue(), 1L, Long::sum);
            if ((a.stage() == ApplicationStage.REJECTED || a.stage() == ApplicationStage.WITHDRAWN)
                    && a.leftStage() != null && exitCounts.containsKey(a.leftStage())) {
                exitCounts.get(a.leftStage())[a.stage() == ApplicationStage.REJECTED ? 0 : 1]++;
            }
        }
        List<Exit> exits = EXIT_STAGES.stream()
                .map(s -> new Exit(s.dbValue(), exitCounts.get(s)[0], exitCounts.get(s)[1]))
                .toList();
        return new Result(total, funnel, current, exits);
    }

    /** Fraction rounded half up to four decimals; null when the denominator is zero. */
    static Double ratio(long part, long whole) {
        if (whole == 0) {
            return null;
        }
        return BigDecimal.valueOf(part).divide(BigDecimal.valueOf(whole), 4, RoundingMode.HALF_UP).doubleValue();
    }

    /** Nearest-rank percentile ({@code p} in (0, 1]) of sorted values. */
    static long nearestRank(List<Long> sorted, double p) {
        int rank = (int) Math.ceil(p * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }

    private static TimeToReach timeToReach(List<Long> seconds) {
        if (seconds.isEmpty()) {
            return null;
        }
        List<Long> sorted = seconds.stream().sorted().toList();
        return new TimeToReach(sorted.size(), hours(nearestRank(sorted, 0.5)), hours(nearestRank(sorted, 0.9)));
    }

    private static long secondsBetween(OffsetDateTime from, OffsetDateTime to) {
        // Clock skew between rows must not produce negative durations.
        return Math.max(0, Duration.between(from, to).getSeconds());
    }

    private static double hours(long seconds) {
        return BigDecimal.valueOf(seconds).divide(BigDecimal.valueOf(3600), 1, RoundingMode.HALF_UP).doubleValue();
    }
}
