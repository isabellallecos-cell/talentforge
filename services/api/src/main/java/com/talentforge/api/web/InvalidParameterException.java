package com.talentforge.api.web;

/** A query parameter with a well-formed but unacceptable value; answered with 400 {@code invalid_parameter}. */
public class InvalidParameterException extends RuntimeException {

    private final String parameter;

    public InvalidParameterException(String parameter, String message) {
        super(message);
        this.parameter = parameter;
    }

    public String getParameter() {
        return parameter;
    }
}
