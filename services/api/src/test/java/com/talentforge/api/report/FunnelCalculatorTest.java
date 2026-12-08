package com.talentforge.api.report;

import static com.talentforge.api.application.ApplicationStage.HIRED;
import static com.talentforge.api.application.ApplicationStage.INTERVIEW;
import static com.talentforge.api.application.ApplicationStage.OFFER;
import static com.talentforge.api.application.ApplicationStage.REJECTED;
import static com.talentforge.api.application.ApplicationStage.SCREENING;
import static com.talentforge.api.application.ApplicationStage.SUBMITTED;
import static com.talentforge.api.application.ApplicationStage.WITHDRAWN;
import static org.assertj.core.api.Assertions.assertThat;

import com.talentforge.api.application.ApplicationStage;
import com.talentforge.api.report.FunnelQueries.CohortApplication;
import com.talentforge.api.report.FunnelQueries.FirstReach;
import com.talentforge.api.report.FunnelReportResponse.Exit;
import com.talentforge.api.report.FunnelReportResponse.StageStep;
import com.talentforge.api.report.FunnelReportResponse.TimeToReach;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FunnelCalculatorTest {

    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 10, 1, 9, 0, 0, 0, ZoneOffset.UTC);

    private final List<CohortApplication> cohort = new ArrayList<>();
    private final List<FirstReach> reaches = new ArrayList<>();

    private UUID app(int n, ApplicationStage stage, ApplicationStage left) {
        UUID id = new UUID(0, n);
        cohort.add(new CohortApplication(id, T0, stage, left));
        return id;
    }

    private void reach(UUID id, ApplicationStage stage, long hoursAfterSubmit) {
        reaches.add(new FirstReach(id, stage, T0.plusHours(hoursAfterSubmit)));
    }

    private StageStep step(FunnelCalculator.Result r, ApplicationStage stage) {
        return r.funnel().stream().filter(s -> s.stage().equals(stage.dbValue())).findFirst().orElseThrow();
    }

    @Test
    void emptyCohortHasZeroCountsAndNoRatios() {
        FunnelCalculator.Result r = FunnelCalculator.compute(List.of(), List.of());

        assertThat(r.applications()).isZero();
        assertThat(r.funnel()).extracting(StageStep::stage)
                .containsExactly("submitted", "screening", "interview", "offer", "hired");
        assertThat(r.funnel()).allSatisfy(s -> {
            assertThat(s.reached()).isZero();
            assertThat(s.conversionFromPrevious()).isNull();
            assertThat(s.rateFromSubmitted()).isNull();
            assertThat(s.timeToReach()).isNull();
        });
        assertThat(r.currentStages()).hasSize(7).allSatisfy((k, v) -> assertThat(v).isZero());
        assertThat(r.exits()).extracting(Exit::fromStage)
                .containsExactly("submitted", "screening", "interview", "offer");
    }

    @Test
    void reachedCountsEveryApplicationThatEverEnteredTheStage() {
        UUID hired = app(1, HIRED, null);
        reach(hired, SCREENING, 24);
        reach(hired, INTERVIEW, 48);
        reach(hired, OFFER, 96);
        reach(hired, HIRED, 120);
        UUID rejectedAtInterview = app(2, REJECTED, INTERVIEW);
        reach(rejectedAtInterview, SCREENING, 10);
        reach(rejectedAtInterview, INTERVIEW, 72);
        reach(rejectedAtInterview, REJECTED, 80);
        UUID screening = app(3, SCREENING, null);
        reach(screening, SCREENING, 30);
        app(4, SUBMITTED, null);

        FunnelCalculator.Result r = FunnelCalculator.compute(cohort, reaches);

        assertThat(r.applications()).isEqualTo(4);
        assertThat(r.funnel()).extracting(StageStep::reached).containsExactly(4L, 3L, 2L, 1L, 1L);
        assertThat(step(r, SUBMITTED).conversionFromPrevious()).isNull();
        assertThat(step(r, SUBMITTED).rateFromSubmitted()).isEqualTo(1.0);
        assertThat(step(r, SCREENING).conversionFromPrevious()).isEqualTo(0.75);
        assertThat(step(r, INTERVIEW).conversionFromPrevious()).isEqualTo(0.6667);
        assertThat(step(r, OFFER).conversionFromPrevious()).isEqualTo(0.5);
        assertThat(step(r, HIRED).conversionFromPrevious()).isEqualTo(1.0);
        assertThat(step(r, HIRED).rateFromSubmitted()).isEqualTo(0.25);
        assertThat(r.currentStages()).containsEntry("hired", 1L).containsEntry("rejected", 1L)
                .containsEntry("screening", 1L).containsEntry("submitted", 1L).containsEntry("interview", 0L);
        assertThat(r.exits()).contains(new Exit("interview", 1, 0), new Exit("submitted", 0, 0));
    }

    @Test
    void timeToReachUsesNearestRankOverApplicationsThatGotThere() {
        long[] hours = {1, 2, 3, 4, 5, 6, 7, 8, 9, 100};
        for (int i = 0; i < hours.length; i++) {
            reach(app(i, SCREENING, null), SCREENING, hours[i]);
        }
        app(99, SUBMITTED, null);

        FunnelCalculator.Result r = FunnelCalculator.compute(cohort, reaches);

        assertThat(step(r, SCREENING).timeToReach()).isEqualTo(new TimeToReach(10, 5.0, 9.0));
        assertThat(step(r, SUBMITTED).timeToReach()).isNull();
        assertThat(step(r, INTERVIEW).timeToReach()).isNull();
    }

    @Test
    void reconsideredApplicationCountsOnceWithItsFirstEntry() {
        UUID id = app(1, SCREENING, null);
        // screening at 2h, rejected, reconsidered: the query already keeps the first entry per stage.
        reach(id, SCREENING, 2);
        reach(id, REJECTED, 5);

        FunnelCalculator.Result r = FunnelCalculator.compute(cohort, reaches);

        assertThat(step(r, SCREENING).reached()).isEqualTo(1);
        assertThat(step(r, SCREENING).timeToReach()).isEqualTo(new TimeToReach(1, 2.0, 2.0));
        assertThat(r.currentStages()).containsEntry("rejected", 0L);
    }

    @Test
    void exitsAreSplitByStageAndKind() {
        app(1, REJECTED, SUBMITTED);
        app(2, REJECTED, SUBMITTED);
        app(3, WITHDRAWN, SCREENING);
        app(4, WITHDRAWN, OFFER);
        app(5, REJECTED, OFFER);

        FunnelCalculator.Result r = FunnelCalculator.compute(cohort, reaches);

        assertThat(r.exits()).containsExactly(new Exit("submitted", 2, 0), new Exit("screening", 0, 1),
                new Exit("interview", 0, 0), new Exit("offer", 1, 1));
    }

    @Test
    void reachesOutsideTheCohortAndNegativeDurationsAreIgnoredOrClamped() {
        UUID id = app(1, SCREENING, null);
        reaches.add(new FirstReach(id, SCREENING, T0.minusMinutes(3)));
        reaches.add(new FirstReach(new UUID(9, 9), INTERVIEW, T0.plusHours(1)));

        FunnelCalculator.Result r = FunnelCalculator.compute(cohort, reaches);

        assertThat(step(r, SCREENING).timeToReach()).isEqualTo(new TimeToReach(1, 0.0, 0.0));
        assertThat(step(r, INTERVIEW).reached()).isZero();
    }

    @Test
    void ratiosRoundHalfUpToFourDecimals() {
        assertThat(FunnelCalculator.ratio(1, 3)).isEqualTo(0.3333);
        assertThat(FunnelCalculator.ratio(2, 3)).isEqualTo(0.6667);
        assertThat(FunnelCalculator.ratio(1, 0)).isNull();
        assertThat(FunnelCalculator.nearestRank(List.of(7L), 0.9)).isEqualTo(7L);
        assertThat(FunnelCalculator.nearestRank(List.of(1L, 2L), 0.5)).isEqualTo(1L);
    }
}
