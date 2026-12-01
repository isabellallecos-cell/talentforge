package com.talentforge.api.document;

/** No such application or document in the organization from the URL. */
public class DocumentNotFoundException extends RuntimeException {

    public DocumentNotFoundException() {
        super("Document not found.");
    }
}
