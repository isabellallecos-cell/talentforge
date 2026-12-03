package com.talentforge.api.interview;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.List;

/** An interview request with invalid fields (422); lists every problem found. */
public class InterviewValidationException extends RuntimeException {

    private final List<FieldIssue> fields;

    public InterviewValidationException(List<FieldIssue> fields) {
        super("Invalid interview request");
        this.fields = List.copyOf(fields);
    }

    public List<FieldIssue> getFields() {
        return fields;
    }
}
