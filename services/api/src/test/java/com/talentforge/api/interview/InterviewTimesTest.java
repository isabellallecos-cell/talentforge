package com.talentforge.api.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentforge.api.interview.InterviewTimes.Exact;
import com.talentforge.api.interview.InterviewTimes.Repeated;
import com.talentforge.api.interview.InterviewTimes.Skipped;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    /** Madrid: 02:00 → 03:00 on 29 March 2026 and 03:00 → 02:00 on 25 October 2026. */
    @ParameterizedTest(name = "{0} in Europe/Madrid is {1}")
    @CsvSource({
            "2026-03-29T01:59, exact",
            "2026-03-29T02:00, skipped",
            "2026-03-29T02:59, skipped",
            "2026-03-29T03:00, exact",
            "2026-10-25T01:59, exact",
            "2026-10-25T02:00, repeated",
            "2026-10-25T02:59, repeated",
            "2026-10-25T03:00, exact"})
    void clockChangeEdgesAreExactToTheMinute(String local, String expected) {
        assertThat(kind(InterviewTimes.place(LocalDateTime.parse(local), MADRID))).isEqualTo(expected);
    }

    @Test
    void eachZoneFollowsItsOwnClockChangeDates() {
        // The United States moves to summer time three weeks before Europe.
        var newYork = ZoneId.of("America/New_York");
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 3, 8, 2, 30), newYork)).isInstanceOf(Skipped.class);
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 3, 29, 2, 30), newYork)).isInstanceOf(Exact.class);
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 11, 1, 1, 30), newYork))
                .isEqualTo(new Repeated(ZoneOffset.ofHours(-4), ZoneOffset.ofHours(-5)));

        // Southern hemisphere: Sydney leaves summer time in April and enters it in October.
        var sydney = ZoneId.of("Australia/Sydney");
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 4, 5, 2, 30), sydney))
                .isEqualTo(new Repeated(ZoneOffset.ofHours(11), ZoneOffset.ofHours(10)));
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 10, 4, 2, 30), sydney)).isInstanceOf(Skipped.class);

        // No daylight saving at all: every local time exists exactly once.
        for (String id : List.of("America/Bogota", "Asia/Kolkata", "Asia/Kathmandu", "UTC")) {
            assertThat(InterviewTimes.place(LocalDateTime.of(2026, 3, 29, 2, 30), ZoneId.of(id)))
                    .as(id).isInstanceOf(Exact.class);
        }
    }

    @Test
    void halfHourClockChangesAndOffsetsAreHandled() {
        // Lord Howe Island moves its clocks by 30 minutes: 02:00 → 01:30 on 5 April 2026.
        var lordHowe = ZoneId.of("Australia/Lord_Howe");
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 4, 5, 1, 45), lordHowe))
                .isEqualTo(new Repeated(ZoneOffset.ofHours(11), ZoneOffset.ofHoursMinutes(10, 30)));
        assertThat(InterviewTimes.place(LocalDateTime.of(2026, 4, 5, 1, 29), lordHowe)).isInstanceOf(Exact.class);
        var gap = InterviewTimes.place(LocalDateTime.of(2026, 10, 4, 2, 15), lordHowe);
        assertThat(((Skipped) gap).nextValid().toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 10, 4, 2, 45));

        var kathmandu = InterviewTimes.place(LocalDateTime.of(2026, 3, 17, 14, 45), ZoneId.of("Asia/Kathmandu"));
        assertThat(((Exact) kathmandu).at().toInstant()).isEqualTo(Instant.parse("2026-03-17T09:00:00Z"));
    }

    private static String kind(InterviewTimes.Placement placement) {
        return switch (placement) {
            case Exact e -> "exact";
            case Skipped s -> "skipped";
            case Repeated r -> "repeated";
        };
    }
}
