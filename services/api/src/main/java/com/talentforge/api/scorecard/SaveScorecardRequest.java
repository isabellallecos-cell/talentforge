package com.talentforge.api.scorecard;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Saves the caller's draft. {@code version} is null when the caller has no
 * scorecard yet and the current version otherwise. Every field may be partial
 * while drafting; completeness is checked on submit.
 */
public record SaveScorecardRequest(Long version, String recommendation,
        @Size(max = 4000, message = "must be at most 4000 characters") String summary,
        @NotNull(message = "must be a list (it can be empty)")
        @Size(max = 20, message = "must have at most 20 entries") List<@Valid @NotNull RatingInput> ratings) {

    public record RatingInput(@NotNull(message = "is required") String criterion,
            @NotNull(message = "is required") Integer rating,
            @Size(max = 2000, message = "must be at most 2000 characters") String notes) {
    }
}
