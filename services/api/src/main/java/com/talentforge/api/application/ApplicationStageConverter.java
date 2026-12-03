package com.talentforge.api.application;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class ApplicationStageConverter implements AttributeConverter<ApplicationStage, String> {

    @Override
    public String convertToDatabaseColumn(ApplicationStage value) {
        return value == null ? null : value.dbValue();
    }

    @Override
    public ApplicationStage convertToEntityAttribute(String value) {
        return value == null ? null : ApplicationStage.fromDbValue(value);
    }
}
