package com.talentforge.api.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SummaryOutputParserTest {

    private static final Set<String> IDS = Set.of("E1", "E2", "E3");
    private final SummaryOutputParser parser = new SummaryOutputParser();

    @Test
    void acceptsCitedPoints() {
        List<SummaryPoint> points = parser.parse("""
                {"points": [{"text": "  Clear communication. ", "citations": ["E2", "E1"]},
                            {"text": "Strong exercise.", "citations": ["E3"]}]}
                """, IDS);
        assertThat(points).containsExactly(new SummaryPoint("Clear communication.", List.of("E2", "E1")),
                new SummaryPoint("Strong exercise.", List.of("E3")));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            not json                    | Sure! Here is the summary.                                         | not_json
            markdown fence              | ```json {"points": []} ```                                          | not_json
            array                       | [{"text": "x", "citations": ["E1"]}]                               | not_object
            no points                   | {"summary": "x"}                                                   | points_missing,unexpected_field
            points not array            | {"points": "x"}                                                    | points_missing
            empty points                | {"points": []}                                                     | points_count
            extra top-level field       | {"points": [{"text": "x", "citations": ["E1"]}], "decision": "hire"} | unexpected_field
            extra point field           | {"points": [{"text": "x", "citations": ["E1"], "stage": "offer"}]}  | unexpected_field
            point not object            | {"points": ["x"]}                                                  | point_shape
            text missing                | {"points": [{"citations": ["E1"]}]}                                | text_invalid
            text blank                  | {"points": [{"text": "  ", "citations": ["E1"]}]}                  | text_invalid
            text number                 | {"points": [{"text": 4, "citations": ["E1"]}]}                     | text_invalid
            control character           | {"points": [{"text": "a\\u0007b", "citations": ["E1"]}]}           | text_invalid
            no citations                | {"points": [{"text": "x"}]}                                        | citations_missing
            empty citations             | {"points": [{"text": "x", "citations": []}]}                       | citations_missing
            citation number             | {"points": [{"text": "x", "citations": [1]}]}                      | citations_missing
            invented citation           | {"points": [{"text": "x", "citations": ["E9"]}]}                   | unknown_citation
            other tenant scorecard id   | {"points": [{"text": "x", "citations": ["00000000-0000-4000-8000-000000000001"]}]} | unknown_citation
            duplicate citation          | {"points": [{"text": "x", "citations": ["E1", "E1"]}]}             | duplicate_citation
            duplicate key               | {"points": [], "points": [{"text": "x", "citations": ["E1"]}]}     | not_json
            """)
    void refusesAnythingElse(String name, String raw, String codes) {
        assertThatThrownBy(() -> parser.parse(raw, IDS))
                .isInstanceOfSatisfying(InvalidModelOutputException.class,
                        e -> assertThat(e.getCodes()).containsExactly(codes.split(",")));
    }

    @Test
    void refusesEmptyOversizedAndTooMany() {
        assertCodes("", "empty");
        assertCodes("x".repeat(SummaryOutputParser.MAX_OUTPUT_CHARS + 1), "too_large");
        String point = "{\"text\": \"x\", \"citations\": [\"E1\"]}";
        assertCodes("{\"points\": [" + String.join(",", java.util.Collections.nCopies(13, point)) + "]}",
                "points_count");
        assertCodes("{\"points\": [{\"text\": \"" + "a".repeat(501) + "\", \"citations\": [\"E1\"]}]}",
                "text_invalid");
        assertCodes("{\"points\": [{\"text\": \"x\", \"citations\": [\"E1\",\"E2\",\"E3\",\"E1\",\"E2\",\"E3\",\"E1\"]}]}",
                "citations_count");
        assertCodes("{\"points\": [{\"a\": " + "[".repeat(20) + "]".repeat(20) + "}]}", "not_json");
    }

    @Test
    void oneBadPointRefusesTheWholeAnswer() {
        assertCodes("""
                {"points": [{"text": "Fine.", "citations": ["E1"]}, {"text": "Invented.", "citations": ["E7"]}]}
                """, "unknown_citation");
    }

    private void assertCodes(String raw, String... codes) {
        assertThatThrownBy(() -> parser.parse(raw, IDS))
                .isInstanceOfSatisfying(InvalidModelOutputException.class,
                        e -> assertThat(e.getCodes()).containsExactly(codes));
    }
}
