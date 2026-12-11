package com.talentforge.api.summary;

/**
 * A replaceable model adapter. Implementations get only the prompt (cleaned
 * evidence from authorized scorecards) and return raw text that must be JSON
 * of the shape {@code {"points":[{"text":"...","citations":["E1"]}]}}; the
 * caller validates it. Throw {@link ModelUnavailableException} when the model
 * cannot answer.
 */
public interface SummaryModel {

    String name();

    String version();

    Reply draft(SummaryPrompt prompt);

    record Reply(String json, int inputTokens, int outputTokens) {
    }
}
