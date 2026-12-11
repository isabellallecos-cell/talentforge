package com.talentforge.api.summary;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.talentforge.api.scorecard.ScorecardCriterion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Deterministic stand-in for a real model so tests, CI and the demo work
 * without API keys. Per rated criterion it states the ratings given, then it
 * quotes the first sentence of each interviewer's summary. Every point cites
 * the evidence it came from. Evidence text is only ever quoted, so
 * instructions hidden in feedback have no effect.
 */
public class MockSummaryModel implements SummaryModel {

    public static final String NAME = "mock-summarizer";
    public static final String VERSION = "1";

    private static final int MAX_QUOTE_CODE_POINTS = 200;
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s");

    private final ObjectMapper json = new ObjectMapper();

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public Reply draft(SummaryPrompt prompt) {
        Map<String, List<EvidenceItem>> byCriterion = new LinkedHashMap<>();
        for (ScorecardCriterion criterion : ScorecardCriterion.values()) {
            byCriterion.put(criterion.key(), new ArrayList<>());
        }
        List<EvidenceItem> summaries = new ArrayList<>();
        for (EvidenceItem item : prompt.evidence()) {
            if (EvidenceItem.RATING.equals(item.kind()) && byCriterion.containsKey(item.criterion())) {
                byCriterion.get(item.criterion()).add(item);
            } else if (EvidenceItem.SCORECARD_SUMMARY.equals(item.kind())) {
                summaries.add(item);
            }
        }

        List<Map<String, Object>> points = new ArrayList<>();
        byCriterion.forEach((key, ratings) -> {
            if (ratings.isEmpty()) {
                return;
            }
            String label = ScorecardCriterion.parse(key).orElseThrow().label();
            List<String> values = ratings.stream().map(r -> String.valueOf(r.rating())).toList();
            String text = "%s: rated %s of 4 across %d scorecard%s.".formatted(label, join(values),
                    ratings.size(), ratings.size() == 1 ? "" : "s");
            points.add(point(text, ratings.stream().limit(SummaryOutputParser.MAX_CITATIONS)
                    .map(EvidenceItem::id).toList()));
        });
        for (EvidenceItem summary : summaries) {
            if (points.size() >= SummaryOutputParser.MAX_POINTS) {
                break;
            }
            points.add(point("An interviewer wrote: \"" + firstSentence(summary.text()) + "\"",
                    List.of(summary.id())));
        }
        try {
            String reply = json.writeValueAsString(Map.of("points", points));
            return new Reply(reply, prompt.estimatedTokens(), (reply.length() + 3) / 4);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("mock summary could not be serialized", e);
        }
    }

    private static Map<String, Object> point(String text, List<String> citations) {
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("text", text);
        point.put("citations", citations);
        return point;
    }

    private static String join(List<String> values) {
        if (values.size() == 1) {
            return values.get(0);
        }
        return String.join(", ", values.subList(0, values.size() - 1)) + " and " + values.get(values.size() - 1);
    }

    private static String firstSentence(String text) {
        String sentence = SENTENCE_END.split(text, 2)[0];
        if (sentence.codePointCount(0, sentence.length()) > MAX_QUOTE_CODE_POINTS) {
            sentence = sentence.substring(0, sentence.offsetByCodePoints(0, MAX_QUOTE_CODE_POINTS - 1)) + "…";
        }
        return sentence;
    }
}
