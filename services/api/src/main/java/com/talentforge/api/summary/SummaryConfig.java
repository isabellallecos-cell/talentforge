package com.talentforge.api.summary;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Picks the summary model: {@code mock} (default, deterministic) or {@code off}. */
@Configuration
public class SummaryConfig {

    @Bean
    SummaryModel summaryModel(@Value("${talentforge.ai.summary-model:mock}") String model) {
        return switch (model) {
            case "mock" -> new MockSummaryModel();
            case "off" -> new DisabledSummaryModel();
            default -> throw new IllegalStateException(
                    "talentforge.ai.summary-model must be 'mock' or 'off', not '" + model + "'");
        };
    }
}
