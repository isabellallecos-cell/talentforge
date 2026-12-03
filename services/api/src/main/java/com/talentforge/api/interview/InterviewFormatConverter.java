package com.talentforge.api.interview;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class InterviewFormatConverter implements AttributeConverter<InterviewFormat, String> {

    @Override
    public String convertToDatabaseColumn(InterviewFormat value) {
        return value == null ? null : value.dbValue();
    }

    @Override
    public InterviewFormat convertToEntityAttribute(String value) {
        return value == null ? null : InterviewFormat.fromDbValue(value);
    }
}
