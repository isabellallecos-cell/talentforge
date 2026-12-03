package com.talentforge.api.interview;

import com.talentforge.api.requisition.PersonRef;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One clash found while scheduling: an interviewer ({@code interviewer_busy},
 * {@code person} set) or the candidate ({@code candidate_busy}) already has a
 * scheduled interview in the requested slot. Only the other interview's ID and
 * times are shown — never its candidate, title or location. Local times are on
 * the wall clock of the time zone used in the request.
 */
public record SchedulingConflict(String reason, PersonRef person, UUID interviewId, OffsetDateTime startsAt,
        OffsetDateTime endsAt, LocalDateTime localStart, LocalDateTime localEnd) {

    public static final String INTERVIEWER_BUSY = "interviewer_busy";
    public static final String CANDIDATE_BUSY = "candidate_busy";
}
