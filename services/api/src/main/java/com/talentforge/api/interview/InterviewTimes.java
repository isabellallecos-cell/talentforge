package com.talentforge.api.interview;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Turns the local wall-clock time people agree on ("14:30 in Madrid") into an
 * instant. No I/O, so it is unit tested directly.
 *
 * <p>Only IANA region zones are accepted (not bare offsets such as
 * {@code +01:00}), because an offset does not follow daylight-saving changes.
 * A local time that does not exist (skipped by a clock change) or exists twice
 * (repeated by a clock change) is refused instead of being silently shifted.
 */
public final class InterviewTimes {

    private static final Set<String> REGION_IDS = ZoneId.getAvailableZoneIds();

    private InterviewTimes() {
    }

    /** The zone for an IANA region ID, or empty for unknown IDs and fixed offsets. */
    public static Optional<ZoneId> zone(String id) {
        if (id == null || !REGION_IDS.contains(id)) {
            return Optional.empty();
        }
        try {
            return Optional.of(ZoneId.of(id));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    /** Parses {@code yyyy-MM-ddTHH:mm} (seconds allowed only as {@code :00}); no offset or zone. */
    public static Optional<LocalDateTime> localTime(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            LocalDateTime parsed = LocalDateTime.parse(value.strip());
            return parsed.getSecond() == 0 && parsed.getNano() == 0 ? Optional.of(parsed) : Optional.empty();
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /** Result of placing a local time in a zone. */
    public sealed interface Placement {
    }

    public record Exact(ZonedDateTime at) implements Placement {
    }

    /** The local time falls in a gap, e.g. 02:30 on the night clocks go forward. */
    public record Skipped(ZonedDateTime nextValid) implements Placement {
    }

    /** The local time happens twice, e.g. 02:30 on the night clocks go back. */
    public record Repeated(ZoneOffset earlier, ZoneOffset later) implements Placement {
    }

    public static Placement place(LocalDateTime local, ZoneId zone) {
        List<ZoneOffset> offsets = zone.getRules().getValidOffsets(local);
        if (offsets.size() == 1) {
            return new Exact(ZonedDateTime.ofLocal(local, zone, offsets.get(0)));
        }
        if (offsets.isEmpty()) {
            // ZonedDateTime.of moves a time in a gap forward by the gap length.
            return new Skipped(ZonedDateTime.of(local, zone));
        }
        return new Repeated(offsets.get(0), offsets.get(1));
    }
}
