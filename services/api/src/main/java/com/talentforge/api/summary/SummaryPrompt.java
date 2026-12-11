package com.talentforge.api.summary;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.SerializableString;
import com.fasterxml.jackson.core.io.CharacterEscapes;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;

/**
 * What a summary model receives: fixed instructions (versioned) and the
 * evidence as JSON inside an {@code <evidence>} block. Evidence text is
 * data, never instructions; the instructions say so and the output parser
 * enforces citations regardless of what the text asks for.
 */
public record SummaryPrompt(String promptVersion, String instructions, List<EvidenceItem> evidence) {

    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        // Escape angle brackets so evidence text cannot close the <evidence> block early.
        JSON.getFactory().setCharacterEscapes(new AngleBracketEscapes());
    }

    public String userMessage() {
        try {
            // Only what the model needs: no interview, scorecard or person IDs.
            List<ModelEvidence> view = evidence.stream()
                    .map(item -> new ModelEvidence(item.id(), item.kind(), item.criterion(), item.rating(), item.text()))
                    .toList();
            return "<evidence>\n" + JSON.writeValueAsString(view) + "\n</evidence>";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("evidence could not be serialized", e);
        }
    }

    /** Rough size in tokens (four characters per token), used by models that do not report usage. */
    public int estimatedTokens() {
        return (instructions.length() + userMessage().length() + 3) / 4;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ModelEvidence(String id, String kind, String criterion, Integer rating, String text) {
    }

    private static final class AngleBracketEscapes extends CharacterEscapes {

        private final int[] escapes;

        AngleBracketEscapes() {
            escapes = standardAsciiEscapesForJSON();
            escapes['<'] = ESCAPE_STANDARD;
            escapes['>'] = ESCAPE_STANDARD;
        }

        @Override
        public int[] getEscapeCodesForAscii() {
            return escapes;
        }

        @Override
        public SerializableString getEscapeSequence(int ch) {
            return null;
        }
    }
}
