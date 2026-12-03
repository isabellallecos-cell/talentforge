package com.talentforge.api.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentforge.api.interview.InterviewTimes.Exact;
import com.talentforge.api.interview.InterviewTimes.Repeated;
import com.talentforge.api.interview.InterviewTimes.Skipped;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InterviewTimesTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    @Test
    void acceptsRegionZonesOnly() {
        assertThat(InterviewTimes.zone("Europe/Madrid")).contains(MADRID);
        assertThat(InterviewTimes.zone("America/Bogota")).isPresent();
        assertThat(InterviewTimes.zone("UTC")).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+01:00", "UTC+1", "GMT+02:00", "europe/madrid", "Mars/Olympus", "", " Europe/Madrid"})
    void refusesOffsetsAndUnknownZones(String id) {
        assertThat(InterviewTimes.zone(id)).isEmpty();
    }

    @Test
    void parsesLocalTimesOnWholeMinutes() {
        assertThat(InterviewTimes.localTime("2026-12-10T14:30")).contains(LocalDateTime.of(2026, 12, 10, 14, 30));
        assertThat(InterviewTimes.localTime("2026-12-10T14:30:00")).contains(LocalDateTime.of(2026, 12, 10, 14, 30));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-10T14:30:15", "2026-12-10T14:30Z", "2026-12-10T14:30+01:00", "2026-12-10",
            "10/12/2026 14:30", "2026-02-30T10:00", ""})
    void refusesOffsetsSecondsAndInvalidDates(String value) {
        assertThat(InterviewTimes.localTime(value)).isEmpty();
    }

    @Test
    void placesAnOrdinaryTimeWithTheZonesOffset() {
        var winter = InterviewTimes.place(LocalDateTime.of(2026, 12, 10, 14, 30), MADRID);
        assertThat(winter).isInstanceOf(Exact.class);
        assertThat(((Exact) winter).at().toInstant()).isEqualTo(Instant.parse("2026-12-10T13:30:00Z"));

        var summer = InterviewTimes.place(LocalDateTime.of(2026, 7, 10, 14, 30), MADRID);
        assertThat(((Exact) summer).at().toInstant()).isEqualTo(Instant.parse("2026-07-10T12:30:00Z"));
    }

    @Test
    void timeSkippedByTheSpringChangeIsReportedWithTheNextValidTime() {
        var placed = InterviewTimes.place(LocalDateTime.of(2026, 3, 29, 2, 30), MADRID);
        assertThat(placed).isInstanceOf(Skipped.class);
        assertThat(((Skipped) placed).nextValid().toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 3, 29, 3, 30));
    }

    @Test
    void timeRepeatedByTheAutumnChangeIsReportedWithBothOffsets() {
        var placed = InterviewTimes.place(LocalDateTime.of(2026, 10, 25, 2, 30), MADRID);
        assertThat(placed).isEqualTo(new Repeated(ZoneOffset.ofHours(2), ZoneOffset.ofHours(1)));
    }
}
