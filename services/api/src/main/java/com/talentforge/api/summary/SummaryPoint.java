package com.talentforge.api.summary;

import java.util.List;

/** One sentence of a draft summary and the evidence IDs it rests on. */
public record SummaryPoint(String text, List<String> citations) {
}
