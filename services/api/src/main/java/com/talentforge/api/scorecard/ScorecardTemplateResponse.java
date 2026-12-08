package com.talentforge.api.scorecard;

import java.util.List;

/** The criteria, rating scale and recommendations every scorecard uses. */
public record ScorecardTemplateResponse(List<Criterion> criteria, List<Option> ratingScale,
        List<Option> recommendations) {

    public record Criterion(String key, String label, String description) {
    }

    public record Option(String value, String label) {
    }
}
