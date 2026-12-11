package com.talentforge.api.privacy;

import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.List;

/** A privacy request with invalid or missing fields (422); lists every problem found. */
public class PrivacyValidationException extends RuntimeException {

    private final List<FieldIssue> fields;

    public PrivacyValidationException(List<FieldIssue> fields) {
        super("Invalid privacy request");
        this.fields = List.copyOf(fields);
    }

    public List<FieldIssue> getFields() {
        return fields;
    }
}
