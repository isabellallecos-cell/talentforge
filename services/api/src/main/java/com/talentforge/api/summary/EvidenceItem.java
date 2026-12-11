package com.talentforge.api.summary;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * One numbered piece of evidence the model was shown: an interviewer's
 * written summary or one criterion rating (with its notes). The text is
 * already cleaned by {@link EvidenceText}; recommendations are never evidence.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvidenceItem(String id, String kind, UUID interviewId, UUID scorecardId, String criterion,
        Integer rating, String text) {

    public static final String SCORECARD_SUMMARY = "scorecard_summary";
    public static final String RATING = "rating";
}
