package com.talentforge.api.summary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The versioned instructions in {@code resources/prompts/}; the version is stored with every draft. */
@Component
public class SummaryPrompts {

    public static final String VERSION = "candidate-summary.v1";

    private final String instructions;

    public SummaryPrompts() {
        try (InputStream in = new ClassPathResource("prompts/" + VERSION + ".txt").getInputStream()) {
            this.instructions = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("prompt " + VERSION + " is missing", e);
        }
    }

    public SummaryPrompt build(EvidencePack pack) {
        return new SummaryPrompt(VERSION, instructions, pack.items());
    }
}
