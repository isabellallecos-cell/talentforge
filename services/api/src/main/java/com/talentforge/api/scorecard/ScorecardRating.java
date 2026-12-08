package com.talentforge.api.scorecard;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.Objects;

/** One criterion's rating (1–4) with optional notes. */
@Embeddable
public class ScorecardRating {

    @Column(nullable = false)
    private String criterion;

    @Column(nullable = false)
    private int rating;

    private String notes;

    protected ScorecardRating() {
    }

    public ScorecardRating(ScorecardCriterion criterion, int rating, String notes) {
        this.criterion = criterion.key();
        this.rating = rating;
        this.notes = notes;
    }

    public ScorecardCriterion getCriterion() {
        return ScorecardCriterion.parse(criterion)
                .orElseThrow(() -> new IllegalStateException("Unknown criterion: " + criterion));
    }

    public int getRating() {
        return rating;
    }

    public String getNotes() {
        return notes;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ScorecardRating r && rating == r.rating && Objects.equals(criterion, r.criterion)
                && Objects.equals(notes, r.notes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(criterion, rating, notes);
    }
}
