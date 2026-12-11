package com.talentforge.api.summary;

/** Used when summaries are switched off ({@code talentforge.ai.summary-model=off}): every request gets a 503. */
public class DisabledSummaryModel implements SummaryModel {

    @Override
    public String name() {
        return "off";
    }

    @Override
    public String version() {
        return "0";
    }

    @Override
    public Reply draft(SummaryPrompt prompt) {
        throw new ModelUnavailableException("Candidate summaries are switched off.");
    }
}
