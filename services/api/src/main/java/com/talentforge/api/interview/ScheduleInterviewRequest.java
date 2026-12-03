package com.talentforge.api.interview;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Schedules an interview. {@code startsAt} is the local wall-clock time in
 * {@code timeZone} (an IANA zone such as {@code Europe/Madrid}), written
 * without an offset, e.g. {@code 2026-12-10T14:30}.
 */
public record ScheduleInterviewRequest(
        @NotBlank @Size(max = 120) String title,
        @NotBlank String format,
        @Size(max = 300) String location,
        @NotBlank String startsAt,
        @NotBlank @Size(max = 64) String timeZone,
        @NotNull @Min(15) @Max(480) Integer durationMinutes,
        @NotNull @Size(min = 1, max = 5) List<@NotNull UUID> interviewerIds) {
}
