package com.talentforge.api.application;

import static com.talentforge.api.application.ApplicationStage.HIRED;
import static com.talentforge.api.application.ApplicationStage.INTERVIEW;
import static com.talentforge.api.application.ApplicationStage.OFFER;
import static com.talentforge.api.application.ApplicationStage.REJECTED;
import static com.talentforge.api.application.ApplicationStage.SCREENING;
import static com.talentforge.api.application.ApplicationStage.SUBMITTED;
import static com.talentforge.api.application.ApplicationStage.WITHDRAWN;
import static org.assertj.core.api.Assertions.assertThat;

import com.talentforge.api.identity.Role;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class ApplicationPipelineTest {

    @Test
    void movesForwardOneStageAtATime() {
        assertThat(ApplicationPipeline.canMove(SUBMITTED, SCREENING)).isTrue();
        assertThat(ApplicationPipeline.canMove(SCREENING, INTERVIEW)).isTrue();
        assertThat(ApplicationPipeline.canMove(INTERVIEW, OFFER)).isTrue();
        assertThat(ApplicationPipeline.canMove(OFFER, HIRED)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"submitted,interview", "submitted,offer", "submitted,hired", "screening,offer", "screening,hired",
            "interview,hired", "screening,submitted", "offer,screening", "rejected,interview", "rejected,submitted"})
    void cannotSkipStagesOrJumpBackTooFar(String from, String to) {
        assertThat(ApplicationPipeline.canMove(ApplicationStage.fromDbValue(from), ApplicationStage.fromDbValue(to)))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = ApplicationStage.class, names = {"SUBMITTED", "SCREENING", "INTERVIEW", "OFFER"})
    void everyActiveStageCanBeRejectedOrWithdrawn(ApplicationStage from) {
        assertThat(ApplicationPipeline.targets(from)).contains(REJECTED, WITHDRAWN);
    }

    @Test
    void hiredAndWithdrawnAreFinalAndRejectedCanOnlyBeReconsidered() {
        assertThat(ApplicationPipeline.targets(HIRED)).isEmpty();
        assertThat(ApplicationPipeline.targets(WITHDRAWN)).isEmpty();
        assertThat(ApplicationPipeline.targets(REJECTED)).containsExactly(SCREENING);
    }

    @ParameterizedTest
    @EnumSource(ApplicationStage.class)
    void noStageMovesToItself(ApplicationStage stage) {
        assertThat(ApplicationPipeline.canMove(stage, stage)).isFalse();
    }

    @Test
    void closedStagesAreTheTerminalOutcomes() {
        assertThat(EnumSet.allOf(ApplicationStage.class).stream().filter(ApplicationStage::isClosed))
                .containsExactlyInAnyOrder(HIRED, REJECTED, WITHDRAWN);
    }

    @ParameterizedTest
    @CsvSource({"submitted,screening,false", "screening,interview,false", "interview,offer,false",
            "offer,hired,false", "interview,screening,true", "offer,interview,true", "submitted,rejected,true",
            "offer,withdrawn,true", "rejected,screening,true"})
    void reasonIsRequiredForAnythingButAStepForward(String from, String to, boolean required) {
        assertThat(ApplicationPipeline.requiresReason(ApplicationStage.fromDbValue(from),
                ApplicationStage.fromDbValue(to))).isEqualTo(required);
    }

    @Test
    void onlyRolesThatManageCandidatesSeeMoves() {
        assertThat(ApplicationPipeline.allowedTargets(SCREENING, Role.RECRUITER))
                .containsExactlyInAnyOrder(INTERVIEW, REJECTED, WITHDRAWN);
        assertThat(ApplicationPipeline.allowedTargets(SCREENING, Role.ADMIN)).hasSize(3);
        assertThat(ApplicationPipeline.allowedTargets(SCREENING, Role.HIRING_MANAGER)).isEqualTo(Set.of());
        assertThat(ApplicationPipeline.allowedTargets(SCREENING, Role.INTERVIEWER)).isEqualTo(Set.of());
    }

    @Test
    void stageNamesRoundTrip() {
        for (ApplicationStage stage : ApplicationStage.values()) {
            assertThat(ApplicationStage.fromDbValue(stage.dbValue())).isEqualTo(stage);
        }
        assertThat(ApplicationStage.parse("Screening")).isEmpty();
        assertThat(ApplicationStage.parse(null)).isEmpty();
    }
}
