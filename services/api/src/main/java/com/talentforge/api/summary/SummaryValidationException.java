package com.talentforge.api.summary;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.List;

/** A review request with invalid or missing fields (422); lists every problem found. */
public class SummaryValidationException extends RuntimeException {

    private final List<FieldIssue> fields;

    public SummaryValidationException(List<FieldIssue> fields) {
        super("Invalid summary review");
        this.fields = List.copyOf(fields);
    }

    public List<FieldIssue> getFields() {
        return fields;
    }
}
