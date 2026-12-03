package com.talentforge.api.application;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.List;

/** A stage change request with invalid fields (422). */
public class ApplicationValidationException extends RuntimeException {

    private final List<FieldIssue> fields;

    public ApplicationValidationException(FieldIssue issue) {
        super("Invalid application request");
        this.fields = List.of(issue);
    }

    public List<FieldIssue> getFields() {
        return fields;
    }
}
