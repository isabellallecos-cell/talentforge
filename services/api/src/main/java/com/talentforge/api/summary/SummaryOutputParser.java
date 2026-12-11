package com.talentforge.api.summary;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Checks model output against the summary schema before anything is stored:
 * one JSON object with only {@code points}; 1-12 points, each with only
 * {@code text} (1-500 characters, no control characters) and
 * {@code citations} (1-6 distinct IDs from the evidence pack). Anything else
 * is refused as a whole with stable codes; nothing is repaired.
 */
@Component
public class SummaryOutputParser {

    static final int MAX_OUTPUT_CHARS = 20_000;
    static final int MAX_POINTS = 12;
    static final int MAX_TEXT_CODE_POINTS = 500;
    static final int MAX_CITATIONS = 6;

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    public SummaryOutputParser() {
        json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).build());
    }

    public List<SummaryPoint> parse(String raw, Set<String> evidenceIds) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidModelOutputException(List.of("empty"));
        }
        if (raw.length() > MAX_OUTPUT_CHARS) {
            throw new InvalidModelOutputException(List.of("too_large"));
        }
        JsonNode root;
        try {
            root = json.readTree(raw);
        } catch (JsonProcessingException e) {
            throw new InvalidModelOutputException(List.of("not_json"));
        }
        if (root == null || !root.isObject()) {
            throw new InvalidModelOutputException(List.of("not_object"));
        }
        Set<String> codes = new TreeSet<>();
        if (hasOtherFields(root, Set.of("points"))) {
            codes.add("unexpected_field");
        }
        JsonNode points = root.get("points");
        if (points == null || !points.isArray()) {
            codes.add("points_missing");
            throw new InvalidModelOutputException(List.copyOf(codes));
        }
        if (points.isEmpty() || points.size() > MAX_POINTS) {
            codes.add("points_count");
        }
        List<SummaryPoint> parsed = new ArrayList<>();
        for (JsonNode point : points) {
            if (!point.isObject()) {
                codes.add("point_shape");
                continue;
            }
            if (hasOtherFields(point, Set.of("text", "citations"))) {
                codes.add("unexpected_field");
            }
            String text = text(point.get("text"), codes);
            List<String> citations = citations(point.get("citations"), evidenceIds, codes);
            if (text != null && citations != null) {
                parsed.add(new SummaryPoint(text, citations));
            }
        }
        if (!codes.isEmpty()) {
            throw new InvalidModelOutputException(List.copyOf(codes));
        }
        return List.copyOf(parsed);
    }

    private static String text(JsonNode node, Set<String> codes) {
        if (node == null || !node.isTextual()) {
            codes.add("text_invalid");
            return null;
        }
        String text = node.asText().strip();
        int length = text.codePointCount(0, text.length());
        if (length == 0 || length > MAX_TEXT_CODE_POINTS || CONTROL.matcher(text).find()) {
            codes.add("text_invalid");
            return null;
        }
        return text;
    }

    private static List<String> citations(JsonNode node, Set<String> evidenceIds, Set<String> codes) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            codes.add("citations_missing");
            return null;
        }
        if (node.size() > MAX_CITATIONS) {
            codes.add("citations_count");
            return null;
        }
        List<String> ids = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean valid = true;
        for (JsonNode id : node) {
            if (!id.isTextual()) {
                codes.add("citations_missing");
                valid = false;
            } else if (!evidenceIds.contains(id.asText())) {
                codes.add("unknown_citation");
                valid = false;
            } else if (!seen.add(id.asText())) {
                codes.add("duplicate_citation");
                valid = false;
            } else {
                ids.add(id.asText());
            }
        }
        return valid ? List.copyOf(ids) : null;
    }

    private static boolean hasOtherFields(JsonNode node, Set<String> allowed) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                return true;
            }
        }
        return false;
    }
}
