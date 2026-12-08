package com.talentforge.api.scorecard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScorecardTest {

    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 3, 9, 10, 0, 0, 0, ZoneOffset.UTC);

    private final Scorecard card = new Scorecard(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), T0);

    @Test
    void savingTheSameContentAgainChangesNothing() {
        card.edit(Recommendation.YES, "Clear answers.", List.of(
                new ScorecardRating(ScorecardCriterion.COMMUNICATION, 3, null),
                new ScorecardRating(ScorecardCriterion.ROLE_SKILLS, 4, "Strong exercise.")), T0.plusMinutes(1));
        // Same ratings in another order.
        card.edit(Recommendation.YES, "Clear answers.", List.of(
                new ScorecardRating(ScorecardCriterion.ROLE_SKILLS, 4, "Strong exercise."),
                new ScorecardRating(ScorecardCriterion.COMMUNICATION, 3, null)), T0.plusMinutes(5));

        assertThat(card.getUpdatedAt()).isEqualTo(T0.plusMinutes(1));
        assertThat(card.getRatings()).extracting(ScorecardRating::getCriterion)
                .containsExactly(ScorecardCriterion.ROLE_SKILLS, ScorecardCriterion.COMMUNICATION);
    }

    @Test
    void anyChangeMovesTheUpdateTime() {
        card.edit(null, null, List.of(), T0.plusMinutes(1));
        assertThat(card.getUpdatedAt()).isEqualTo(T0);
        card.edit(Recommendation.NO, null, List.of(), T0.plusMinutes(2));
        assertThat(card.getUpdatedAt()).isEqualTo(T0.plusMinutes(2));
        card.edit(Recommendation.NO, null, List.of(new ScorecardRating(ScorecardCriterion.COLLABORATION, 2, null)),
                T0.plusMinutes(3));
        assertThat(card.getUpdatedAt()).isEqualTo(T0.plusMinutes(3));
    }

    @Test
    void missingListsUnratedCriteriaThenRecommendationThenSummary() {
        assertThat(ScorecardService.missing(Recommendation.YES, null,
                List.of(new ScorecardRating(ScorecardCriterion.PROBLEM_SOLVING, 3, null))))
                .containsExactly("ratings.role_skills", "ratings.communication", "ratings.collaboration", "summary");
    }
}
