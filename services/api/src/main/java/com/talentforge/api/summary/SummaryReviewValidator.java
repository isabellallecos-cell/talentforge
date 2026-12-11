package com.talentforge.api.summary;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks a review decision before anything is locked or written. Edited points
 * follow the same rules as model output ({@link SummaryOutputParser}): 1-12
 * points, text 1-500 characters without control characters, 1-6 distinct
 * citations that exist in the draft's own evidence. A reviewer can reword a
 * point but cannot make it rest on nothing or on evidence the draft never had.
 */
final class SummaryReviewValidator {

    static final int MAX_NOTE_CODE_POINTS = 1000;

    private static final Pattern TEXT_CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    /** Notes may span lines; other control and format characters are refused. */
    private static final Pattern NOTE_CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}&&[^\\n\\r\\t]]");

    record Decision(boolean approve, String note, List<SummaryPoint> points) {
    }

    private SummaryReviewValidator() {
    }

    /**
     * Returns the cleaned decision. {@code points} is null for an approval
     * without edits (the model's points are approved) and for a rejection.
     */
    static Decision validate(ReviewSummaryRequest request, Set<String> evidenceIds) {
        List<FieldIssue> issues = new ArrayList<>();
        if (request == null) {
            throw new SummaryValidationException(List.of(new FieldIssue("decision", "Choose approve or reject.")));
        }
        String decision = request.decision();
        boolean approve = ReviewSummaryRequest.APPROVE.equals(decision);
        boolean reject = ReviewSummaryRequest.REJECT.equals(decision);
        if (!approve && !reject) {
            issues.add(new FieldIssue("decision", "Choose approve or reject."));
        }

        String note = request.note() == null ? null : request.note().strip();
        if (note != null && note.isEmpty()) {
            note = null;
        }
        if (note != null && note.codePointCount(0, note.length()) > MAX_NOTE_CODE_POINTS) {
            issues.add(new FieldIssue("note", "Keep the note to " + MAX_NOTE_CODE_POINTS + " characters."));
        } else if (note != null && NOTE_CONTROL.matcher(note).find()) {
            issues.add(new FieldIssue("note", "The note contains characters that are not allowed."));
        }
        if (reject && note == null) {
            issues.add(new FieldIssue("note", "Say why the summary is rejected."));
        }

        List<SummaryPoint> points = null;
        if (request.points() != null) {
            if (reject) {
                issues.add(new FieldIssue("points", "A rejected summary has no points to edit."));
            } else {
                points = points(request.points(), evidenceIds, issues);
            }
        }
        if (!issues.isEmpty()) {
            throw new SummaryValidationException(issues);
        }
        return new Decision(approve, note, points);
    }

    private static List<SummaryPoint> points(List<ReviewSummaryRequest.Point> input, Set<String> evidenceIds,
            List<FieldIssue> issues) {
        if (input.isEmpty() || input.size() > SummaryOutputParser.MAX_POINTS) {
            issues.add(new FieldIssue("points",
                    "Keep between 1 and " + SummaryOutputParser.MAX_POINTS + " points."));
            return null;
        }
        List<SummaryPoint> points = new ArrayList<>();
        for (int i = 0; i < input.size(); i++) {
            ReviewSummaryRequest.Point point = input.get(i);
            String prefix = "points[" + i + "]";
            if (point == null) {
                issues.add(new FieldIssue(prefix, "Each point needs text and citations."));
                continue;
            }
            String text = point.text() == null ? "" : point.text().strip();
            int length = text.codePointCount(0, text.length());
            if (length == 0 || length > SummaryOutputParser.MAX_TEXT_CODE_POINTS) {
                issues.add(new FieldIssue(prefix + ".text",
                        "Write 1 to " + SummaryOutputParser.MAX_TEXT_CODE_POINTS + " characters."));
            } else if (TEXT_CONTROL.matcher(text).find()) {
                issues.add(new FieldIssue(prefix + ".text", "The text contains characters that are not allowed."));
            }
            List<String> citations = point.citations();
            if (citations == null || citations.isEmpty() || citations.size() > SummaryOutputParser.MAX_CITATIONS) {
                issues.add(new FieldIssue(prefix + ".citations",
                        "Cite 1 to " + SummaryOutputParser.MAX_CITATIONS + " evidence items."));
            } else if (citations.stream().anyMatch(id -> id == null || !evidenceIds.contains(id))) {
                issues.add(new FieldIssue(prefix + ".citations", "Cite only evidence items of this summary."));
            } else if (new HashSet<>(citations).size() != citations.size()) {
                issues.add(new FieldIssue(prefix + ".citations", "Cite each evidence item once per point."));
            }
            points.add(new SummaryPoint(text, citations == null ? List.of() : new ArrayList<>(citations)));
        }
        return points;
    }
}
