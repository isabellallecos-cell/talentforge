package com.talentforge.api.scorecard;

import jakarta.validation.constraints.NotNull;

/** Submits the caller's draft as it is stored at {@code version}. */
public record SubmitScorecardRequest(@NotNull(message = "is required") Long version) {
}
