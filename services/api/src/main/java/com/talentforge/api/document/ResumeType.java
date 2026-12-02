package com.talentforge.api.document;

/** File types accepted as a resume. Detected from the bytes, not from the browser's Content-Type. */
public enum ResumeType {
    PDF("pdf", "application/pdf", "PDF"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word document"),
    TEXT("txt", "text/plain; charset=utf-8", "plain text");

    private final String extension;
    private final String contentType;
    private final String label;

    ResumeType(String extension, String contentType, String label) {
        this.extension = extension;
        this.contentType = contentType;
        this.label = label;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    public String label() {
        return label;
    }

    /** The type for a lower-case file extension, or {@code null}. */
    static ResumeType forExtension(String extension) {
        for (ResumeType type : values()) {
            if (type.extension.equals(extension)) {
                return type;
            }
        }
        return null;
    }

    public static ResumeType forContentType(String contentType) {
        for (ResumeType type : values()) {
            if (type.contentType.equals(contentType)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown resume content type: " + contentType);
    }
}
