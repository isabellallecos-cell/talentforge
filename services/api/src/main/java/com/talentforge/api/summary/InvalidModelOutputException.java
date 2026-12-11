package com.talentforge.api.summary;

import java.util.List;

/** The model answered, but not with valid, fully cited JSON (502). Codes only, never the output itself. */
public class InvalidModelOutputException extends RuntimeException {

    private final List<String> codes;

    public InvalidModelOutputException(List<String> codes) {
        super("The model output was refused: " + String.join(", ", codes));
        this.codes = List.copyOf(codes);
    }

    public List<String> getCodes() {
        return codes;
    }
}
