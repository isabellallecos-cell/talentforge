package com.talentforge.api.scorecard;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class RecommendationConverter implements AttributeConverter<Recommendation, String> {

    @Override
    public String convertToDatabaseColumn(Recommendation value) {
        return value == null ? null : value.key();
    }

    @Override
    public Recommendation convertToEntityAttribute(String value) {
        return value == null ? null : Recommendation.parse(value)
                .orElseThrow(() -> new IllegalArgumentException("Unknown recommendation: " + value));
    }
}
