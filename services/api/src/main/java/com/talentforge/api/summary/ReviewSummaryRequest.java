package com.talentforge.api.summary;

import java.util.List;

/**
 * A reviewer's decision on a summary draft: {@code approve} (optionally with
 * edited {@code points}, otherwise the model's points are approved as they
 * are) or {@code reject} (a {@code note} with the reason is required).
 */
public record ReviewSummaryRequest(String decision, String note, List<Point> points) {

    public static final String APPROVE = "approve";
    public static final String REJECT = "reject";

    public record Point(String text, List<String> citations) {
    }
}
