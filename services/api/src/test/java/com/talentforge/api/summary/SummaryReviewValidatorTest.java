package com.talentforge.api.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Boundaries of a reviewer's decision: note length in code points, allowed
 * characters, point and citation limits, and citations restricted to the
 * draft's own evidence. Each limit is checked at the boundary and one past it.
 */
class SummaryReviewValidatorTest {

    private static final Set<String> EVIDENCE = Set.of("E1", "E2", "E3", "E4", "E5", "E6", "E7");

    // ---- decision -----------------------------------------------------------------------------------------

    @Test
    void anApprovalWithoutEditsKeepsTheModelsPoints() {
        SummaryReviewValidator.Decision decision = validate(new ReviewSummaryRequest("approve", null, null));
        assertThat(decision.approve()).isTrue();
        assertThat(decision.points()).isNull();
        assertThat(decision.note()).isNull();
    }

    @Test
    void theDecisionMustBeApproveOrReject() {
        assertThat(fields(new ReviewSummaryRequest(null, null, null))).containsExactly("decision");
        assertThat(fields(new ReviewSummaryRequest("Approve", null, null))).containsExactly("decision");
        assertThat(fields(new ReviewSummaryRequest("approved", null, null))).containsExactly("decision");
        assertThatThrownBy(() -> SummaryReviewValidator.validate(null, EVIDENCE))
                .isInstanceOf(SummaryValidationException.class);
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        ReviewSummaryRequest request = new ReviewSummaryRequest("maybe", "x".repeat(1001),
                List.of(new ReviewSummaryRequest.Point("", List.of("E99"))));
        assertThat(fields(request)).containsExactly("decision", "note", "points[0].text", "points[0].citations");
    }

    // ---- note ---------------------------------------------------------------------------------------------

    @Test
    void aRejectionNeedsANoteThatIsNotJustWhitespace() {
        assertThat(fields(new ReviewSummaryRequest("reject", null, null))).containsExactly("note");
        assertThat(fields(new ReviewSummaryRequest("reject", " \n\t ", null))).containsExactly("note");
        SummaryReviewValidator.Decision decision = validate(new ReviewSummaryRequest("reject", "  Too vague.\n", null));
        assertThat(decision.approve()).isFalse();
        assertThat(decision.note()).isEqualTo("Too vague.");
    }

    @Test
    void aBlankNoteOnAnApprovalIsDropped() {
        assertThat(validate(new ReviewSummaryRequest("approve", "   ", null)).note()).isNull();
    }

    @Test
    void theNoteLimitCountsCodePointsNotUtf16Units() {
        String atLimit = "😀".repeat(SummaryReviewValidator.MAX_NOTE_CODE_POINTS);
        assertThat(atLimit.length()).isEqualTo(2 * SummaryReviewValidator.MAX_NOTE_CODE_POINTS);
        assertThat(validate(new ReviewSummaryRequest("reject", atLimit, null)).note()).isEqualTo(atLimit);
        assertThat(fields(new ReviewSummaryRequest("reject", atLimit + "😀", null))).containsExactly("note");
        assertThat(fields(new ReviewSummaryRequest("reject", "a".repeat(1001), null))).containsExactly("note");
    }

    @Test
    void notesMaySpanLinesButRefuseOtherControlAndFormatCharacters() {
        assertThat(validate(new ReviewSummaryRequest("reject", "First line.\r\n\tSecond line.", null)).note())
                .isEqualTo("First line.\r\n\tSecond line.");
        for (String hidden : List.of("\u0000", "\u0007", "\u001b[31m", "​", "‮", "﻿")) {
            assertThat(fields(new ReviewSummaryRequest("reject", "Reason " + hidden + "here", null)))
                    .as("note with U+%04X", (int) hidden.charAt(0))
                    .containsExactly("note");
        }
    }

    // ---- edited points ------------------------------------------------------------------------------------

    @Test
    void aRejectionCannotCarryPoints() {
        assertThat(fields(new ReviewSummaryRequest("reject", "No.", List.of(point("Text.", "E1")))))
                .containsExactly("points");
    }

    @Test
    void betweenOneAndTwelvePoints() {
        assertThat(fields(new ReviewSummaryRequest("approve", null, List.of()))).containsExactly("points");
        assertThat(validate(new ReviewSummaryRequest("approve", null, points(12))).points()).hasSize(12);
        assertThat(fields(new ReviewSummaryRequest("approve", null, points(13)))).containsExactly("points");
    }

    @Test
    void pointTextIsStrippedAndLimitedTo500CodePoints() {
        String atLimit = "é".repeat(SummaryOutputParser.MAX_TEXT_CODE_POINTS);
        SummaryReviewValidator.Decision decision = validate(new ReviewSummaryRequest("approve", null,
                List.of(point("  " + atLimit + "  ", "E1"))));
        assertThat(decision.points()).singleElement()
                .satisfies(p -> assertThat(p.text()).isEqualTo(atLimit));
        assertThat(fields(approve(point("a".repeat(501), "E1")))).containsExactly("points[0].text");
        assertThat(fields(approve(point("   ", "E1")))).containsExactly("points[0].text");
        assertThat(fields(approve(new ReviewSummaryRequest.Point(null, List.of("E1")))))
                .containsExactly("points[0].text");
    }

    @Test
    void pointTextRefusesLineBreaksAndHiddenCharacters() {
        for (String hidden : List.of("\n", "\t", "​", "‮")) {
            assertThat(fields(approve(point("Strong " + hidden + "skills.", "E1"))))
                    .as("text with U+%04X", (int) hidden.charAt(0))
                    .containsExactly("points[0].text");
        }
    }

    @Test
    void betweenOneAndSixDistinctCitationsFromTheDraftsOwnEvidence() {
        assertThat(validate(approve(point("Six.", "E1", "E2", "E3", "E4", "E5", "E6"))).points()).hasSize(1);
        assertThat(fields(approve(point("Seven.", "E1", "E2", "E3", "E4", "E5", "E6", "E7"))))
                .containsExactly("points[0].citations");
        assertThat(fields(approve(point("None.")))).containsExactly("points[0].citations");
        assertThat(fields(approve(new ReviewSummaryRequest.Point("Null list.", null))))
                .containsExactly("points[0].citations");
        assertThat(fields(approve(point("Twice.", "E1", "E1")))).containsExactly("points[0].citations");
        assertThat(fields(approve(point("Foreign.", "E8")))).containsExactly("points[0].citations");
        assertThat(fields(approve(point("Case.", "e1")))).containsExactly("points[0].citations");
        assertThat(fields(approve(new ReviewSummaryRequest.Point("Null id.",
                Collections.singletonList(null))))).containsExactly("points[0].citations");
    }

    @Test
    void aMissingPointIsReportedByIndex() {
        List<ReviewSummaryRequest.Point> input = new ArrayList<>();
        input.add(point("Fine.", "E1"));
        input.add(null);
        assertThat(fields(new ReviewSummaryRequest("approve", null, input))).containsExactly("points[1]");
    }

    @Test
    void editedPointsAreCopiedSoLaterChangesToTheRequestDoNotLeakIn() {
        List<String> citations = new ArrayList<>(List.of("E2"));
        SummaryReviewValidator.Decision decision = validate(approve(
                new ReviewSummaryRequest.Point("Kept.", citations)));
        citations.add("E9");
        assertThat(decision.points().get(0).citations()).containsExactly("E2");
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private static SummaryReviewValidator.Decision validate(ReviewSummaryRequest request) {
        return SummaryReviewValidator.validate(request, EVIDENCE);
    }

    private static List<String> fields(ReviewSummaryRequest request) {
        try {
            SummaryReviewValidator.validate(request, EVIDENCE);
        } catch (SummaryValidationException ex) {
            return ex.getFields().stream().map(FieldIssue::field).toList();
        }
        throw new AssertionError("expected the review to be refused");
    }

    private static ReviewSummaryRequest approve(ReviewSummaryRequest.Point point) {
        return new ReviewSummaryRequest("approve", null, List.of(point));
    }

    private static ReviewSummaryRequest.Point point(String text, String... citations) {
        return new ReviewSummaryRequest.Point(text, List.of(citations));
    }

    private static List<ReviewSummaryRequest.Point> points(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> point("Point " + i + ".", "E1")).toList();
    }
}
