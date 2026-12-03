package com.talentforge.api.interview;

import com.talentforge.api.requisition.PersonRef;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * An interview as staff and assigned interviewers see it. {@code startsAt} and
 * {@code endsAt} are UTC instants; {@code localStart}/{@code localEnd} are the
 * same moments on the wall clock of {@code timeZone}. The candidate appears by
 * name only — no contact details.
 */
public record InterviewResponse(
        UUID id,
        Candidate candidate,
        String jobTitle,
        String title,
        String format,
        String location,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        String timeZone,
        LocalDateTime localStart,
        LocalDateTime localEnd,
        long durationMinutes,
        String status,
        List<PersonRef> interviewers,
        PersonRef createdBy,
        OffsetDateTime createdAt,
        Cancellation cancellation,
        long version) {

    public record Candidate(UUID applicationId, String fullName) {
    }

    public record Cancellation(String reason, PersonRef by, OffsetDateTime at) {
    }
}
