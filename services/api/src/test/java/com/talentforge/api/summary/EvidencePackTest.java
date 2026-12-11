package com.talentforge.api.summary;

import static com.talentforge.api.summary.SummaryFixtures.interview;
import static com.talentforge.api.summary.SummaryFixtures.rating;
import static com.talentforge.api.summary.SummaryFixtures.submitted;
import static org.assertj.core.api.Assertions.assertThat;

import com.talentforge.api.interview.Interview;
import com.talentforge.api.scorecard.Scorecard;
import com.talentforge.api.scorecard.ScorecardCriterion;
import com.talentforge.api.scorecard.ScorecardRating;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvidencePackTest {

    private static final UUID ORG = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final OffsetDateTime T = OffsetDateTime.parse("2026-03-02T10:00:00Z");

    @Test
    void numbersSummariesThenRatingsInInterviewAndSubmissionOrder() {
        Interview first = interview(ORG, APP, T, A, B);
        Interview second = interview(ORG, APP, T.plusDays(2), A);
        Scorecard late = submitted(first, B, T.plusHours(5), "Second card.",
                rating(ScorecardCriterion.COMMUNICATION, 2, null));
        Scorecard early = submitted(first, A, T.plusHours(2), "First card.",
                rating(ScorecardCriterion.COLLABORATION, 3, "Shared credit."),
                rating(ScorecardCriterion.ROLE_SKILLS, 4, null));
        Scorecard other = submitted(second, A, T.plusDays(2).plusHours(2), "Third card.");

        EvidencePack pack = EvidencePack.from(List.of(second, first), List.of(other, late, early));

        assertThat(pack.items()).extracting(EvidenceItem::id).containsExactly("E1", "E2", "E3", "E4", "E5", "E6");
        assertThat(pack.items()).extracting(EvidenceItem::text).containsExactly(
                "First card.",
                "Role skills: rated 4 of 4 (Exceeds).",
                "Collaboration: rated 3 of 4 (Meets). Notes: Shared credit.",
                "Second card.",
                "Communication: rated 2 of 4 (Partly meets).",
                "Third card.");
        assertThat(pack.items().get(1).criterion()).isEqualTo("role_skills");
        assertThat(pack.items().get(1).rating()).isEqualTo(4);
        assertThat(pack.items().get(0).scorecardId()).isEqualTo(early.getId());
        assertThat(pack.interviewIds()).containsExactly(first.getId(), second.getId());
        assertThat(pack.truncated()).isFalse();
    }

    @Test
    void sameScorecardsGiveTheSameDigestWhateverTheInputOrder() {
        Interview first = interview(ORG, APP, T, A, B);
        Scorecard a = submitted(first, A, T.plusHours(2), "One.", rating(ScorecardCriterion.ROLE_SKILLS, 3, null));
        Scorecard b = submitted(first, B, T.plusHours(3), "Two.");
        String digest = EvidencePack.from(List.of(first), List.of(a, b)).sha256();
        assertThat(EvidencePack.from(List.of(first), List.of(b, a)).sha256()).isEqualTo(digest).hasSize(64);
        assertThat(EvidencePack.from(List.of(first), List.of(a)).sha256()).isNotEqualTo(digest);
    }

    @Test
    void scorecardsOfOtherInterviewsAreIgnoredAndRecommendationsAreNeverEvidence() {
        Interview first = interview(ORG, APP, T, A);
        Interview unrelated = interview(ORG, UUID.randomUUID(), T, A);
        Scorecard card = submitted(first, A, T.plusHours(2), "Kept.");
        Scorecard stray = submitted(unrelated, A, T.plusHours(2), "Not this application.");

        EvidencePack pack = EvidencePack.from(List.of(first), List.of(card, stray));

        assertThat(pack.items()).extracting(EvidenceItem::text).containsExactly("Kept.");
        assertThat(pack.items()).noneMatch(item -> item.text().toLowerCase().contains("yes"));
    }

    @Test
    void wholeScorecardsAreDroppedPastTheLimit() {
        Interview first = interview(ORG, APP, T, A);
        List<Scorecard> cards = new ArrayList<>();
        ScorecardRating[] four = {rating(ScorecardCriterion.ROLE_SKILLS, 3, null),
                rating(ScorecardCriterion.PROBLEM_SOLVING, 3, null),
                rating(ScorecardCriterion.COMMUNICATION, 3, null), rating(ScorecardCriterion.COLLABORATION, 3, null)};
        for (int i = 0; i < 13; i++) {
            cards.add(submitted(first, UUID.randomUUID(), T.plusMinutes(i + 1), "Card " + i + ".", four));
        }
        EvidencePack pack = EvidencePack.from(List.of(first), cards);
        // 13 cards x 5 items = 65 > 60, so the 13th card is left out entirely.
        assertThat(pack.items()).hasSize(60);
        assertThat(pack.truncated()).isTrue();
        assertThat(pack.items().get(59).text()).startsWith("Collaboration");
    }

    @Test
    void noScorecardsMeansAnEmptyPack() {
        EvidencePack pack = EvidencePack.from(List.of(), List.of());
        assertThat(pack.isEmpty()).isTrue();
        assertThat(pack.sha256()).hasSize(64);
    }
}
