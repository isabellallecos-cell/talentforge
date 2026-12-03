package com.talentforge.api.interview;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Cancels a scheduled interview; {@code version} is the version the client last saw. */
public record CancelInterviewRequest(
        @NotBlank @Size(max = 2000) String reason,
        @NotNull Long version) {
}
