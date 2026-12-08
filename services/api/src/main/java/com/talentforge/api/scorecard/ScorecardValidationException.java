package com.talentforge.api.scorecard;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.List;

/** A scorecard with invalid or missing fields (422); lists every problem found. */
public class ScorecardValidationException extends RuntimeException {

    private final List<FieldIssue> fields;

    public ScorecardValidationException(List<FieldIssue> fields) {
        super("Invalid scorecard");
        this.fields = List.copyOf(fields);
    }

    public List<FieldIssue> getFields() {
        return fields;
    }
}
