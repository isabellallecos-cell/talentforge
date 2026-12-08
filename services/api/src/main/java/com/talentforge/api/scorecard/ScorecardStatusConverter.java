package com.talentforge.api.scorecard;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class ScorecardStatusConverter implements AttributeConverter<ScorecardStatus, String> {

    @Override
    public String convertToDatabaseColumn(ScorecardStatus value) {
        return value == null ? null : value.dbValue();
    }

    @Override
    public ScorecardStatus convertToEntityAttribute(String value) {
        return value == null ? null : ScorecardStatus.fromDbValue(value);
    }
}
