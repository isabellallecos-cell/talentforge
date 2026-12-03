package com.talentforge.api.interview;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class InterviewStatusConverter implements AttributeConverter<InterviewStatus, String> {

    @Override
    public String convertToDatabaseColumn(InterviewStatus value) {
        return value == null ? null : value.dbValue();
    }

    @Override
    public InterviewStatus convertToEntityAttribute(String value) {
        return value == null ? null : InterviewStatus.fromDbValue(value);
    }
}
