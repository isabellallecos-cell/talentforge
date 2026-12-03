package com.talentforge.api.application;

import com.talentforge.api.requisition.PersonRef;
import java.time.OffsetDateTime;
import java.util.UUID;

public record StageTransitionResponse(UUID id, String fromStage, String toStage, PersonRef actor, String reason,
        long version, OffsetDateTime at) {
}
