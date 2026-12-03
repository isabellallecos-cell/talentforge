package com.talentforge.api.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Moves an application to {@code stage}. {@code version} is the version the
 * client last saw; {@code reason} is required for step-backs, rejections,
 * withdrawals and reconsidering a rejection.
 */
public record StageChangeRequest(
        @NotBlank String stage,
        @Size(max = 2000) String reason,
        @NotNull Long version) {
}
