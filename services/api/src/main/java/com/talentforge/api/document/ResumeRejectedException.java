package com.talentforge.api.document;

/** The uploaded resume is refused; answered as 422 with the message on the {@code resume} field. */
public class ResumeRejectedException extends RuntimeException {

    public ResumeRejectedException(String message) {
        super(message);
    }
}
