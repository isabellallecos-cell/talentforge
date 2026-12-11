package com.talentforge.api.web;

import com.talentforge.api.access.OrganizationNotFoundException;
import com.talentforge.api.application.ApplicationNotFoundException;
import com.talentforge.api.application.ApplicationValidationException;
import com.talentforge.api.application.StageChangeException;
import com.talentforge.api.careers.PublicJobNotFoundException;
import com.talentforge.api.document.DocumentNotFoundException;
import com.talentforge.api.document.ResumeRejectedException;
import com.talentforge.api.interview.InterviewConflictException;
import com.talentforge.api.interview.InterviewNotFoundException;
import com.talentforge.api.interview.InterviewValidationException;
import com.talentforge.api.interview.SchedulingConflictException;
import com.talentforge.api.access.PermissionDeniedException;
import com.talentforge.api.posting.PostingConflictException;
import com.talentforge.api.privacy.PrivacyRequestException;
import com.talentforge.api.privacy.PrivacyValidationException;
import com.talentforge.api.posting.PostingNotFoundException;
import com.talentforge.api.requisition.ActionNotAllowedException;
import com.talentforge.api.requisition.InvalidTransitionException;
import com.talentforge.api.requisition.RequisitionController.InvalidStatusFilterException;
import com.talentforge.api.requisition.RequisitionController.UnknownActionException;
import com.talentforge.api.requisition.RequisitionNotFoundException;
import com.talentforge.api.requisition.RequisitionValidationException;
import com.talentforge.api.requisition.StaleVersionException;
import com.talentforge.api.scorecard.ScorecardConflictException;
import com.talentforge.api.scorecard.ScorecardValidationException;
import com.talentforge.api.summary.InvalidModelOutputException;
import com.talentforge.api.summary.ModelUnavailableException;
import com.talentforge.api.summary.SummaryNotFoundException;
import com.talentforge.api.summary.SummaryRequestException;
import com.talentforge.api.summary.SummaryValidationException;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> invalidFields(MethodArgumentNotValidException ex) {
        List<ApiError.FieldIssue> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new ApiError.FieldIssue(error.getField(), error.getDefaultMessage()))
                .sorted(Comparator.comparing(ApiError.FieldIssue::field))
                .toList();
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", fields));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> unreadableBody() {
        return ResponseEntity.badRequest().body(new ApiError("malformed_request", "Request body is not valid JSON."));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> invalidParameter(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest().body(new ApiError("invalid_parameter",
                "Parameter '" + ex.getName() + "' has an invalid format."));
    }

    @ExceptionHandler(InvalidParameterException.class)
    ResponseEntity<ApiError> invalidParameterValue(InvalidParameterException ex) {
        return ResponseEntity.badRequest().body(new ApiError("invalid_parameter", ex.getMessage()));
    }

    @ExceptionHandler(OrganizationNotFoundException.class)
    ResponseEntity<ApiError> organizationNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "Organization not found."));
    }

    @ExceptionHandler(PermissionDeniedException.class)
    ResponseEntity<ApiError> permissionDenied() {
        // Same body as Spring Security's 403 so clients handle one shape.
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new ApiError("forbidden", "You do not have permission for this action."));
    }

    @ExceptionHandler(RequisitionValidationException.class)
    ResponseEntity<ApiError> invalidRequisition(RequisitionValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", ex.getFields()));
    }

    @ExceptionHandler({RequisitionNotFoundException.class, UnknownActionException.class})
    ResponseEntity<ApiError> requisitionNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "Requisition not found."));
    }

    @ExceptionHandler(InvalidStatusFilterException.class)
    ResponseEntity<ApiError> invalidStatusFilter() {
        return ResponseEntity.badRequest().body(new ApiError("invalid_parameter",
                "Parameter 'status' must be one of draft, pending_approval, approved, rejected."));
    }

    @ExceptionHandler(InvalidTransitionException.class)
    ResponseEntity<ApiError> invalidTransition(InvalidTransitionException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("invalid_transition", ex.getMessage()));
    }

    @ExceptionHandler({StaleVersionException.class, ObjectOptimisticLockingFailureException.class})
    ResponseEntity<ApiError> staleVersion() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("stale_version",
                "Someone else changed this requisition. Reload it and try again."));
    }

    @ExceptionHandler(ActionNotAllowedException.class)
    ResponseEntity<ApiError> actionNotAllowed(ActionNotAllowedException ex) {
        // The caller can already see the requisition, so the reason reveals nothing new.
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("not_allowed", ex.getMessage()));
    }

    @ExceptionHandler(PostingNotFoundException.class)
    ResponseEntity<ApiError> postingNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "Job posting not found."));
    }

    @ExceptionHandler(PostingConflictException.class)
    ResponseEntity<ApiError> postingConflict(PostingConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(PublicJobNotFoundException.class)
    ResponseEntity<ApiError> publicJobNotFound() {
        // Same answer for an unknown organization, an unknown job and a closed job.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "This job is not open for applications."));
    }

    @ExceptionHandler(ResumeRejectedException.class)
    ResponseEntity<ApiError> resumeRejected(ResumeRejectedException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(new ApiError("validation_failed",
                "Some fields are invalid.", List.of(new ApiError.FieldIssue("resume", ex.getMessage()))));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiError> uploadTooLarge() {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(new ApiError("file_too_large", "The upload is larger than 5 MB."));
    }

    @ExceptionHandler({MissingServletRequestPartException.class, MultipartException.class})
    ResponseEntity<ApiError> malformedMultipart() {
        return ResponseEntity.badRequest().body(new ApiError("malformed_request",
                "Send an 'application' JSON part and an optional 'resume' file part."));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> unsupportedMediaType() {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(new ApiError("unsupported_media_type",
                "Send application/json or multipart/form-data."));
    }

    @ExceptionHandler(DocumentNotFoundException.class)
    ResponseEntity<ApiError> documentNotFound() {
        // Unknown application, unknown document and another organization's document look the same.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "Document not found."));
    }

    @ExceptionHandler(ApplicationNotFoundException.class)
    ResponseEntity<ApiError> applicationNotFound() {
        // Unknown application and another organization's application look the same.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "Application not found."));
    }

    @ExceptionHandler(StageChangeException.class)
    ResponseEntity<ApiError> stageChangeConflict(StageChangeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(ApplicationValidationException.class)
    ResponseEntity<ApiError> invalidApplicationRequest(ApplicationValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", ex.getFields()));
    }

    @ExceptionHandler(InterviewNotFoundException.class)
    ResponseEntity<ApiError> interviewNotFound() {
        // Unknown, another organization's, and not assigned to an interviewer all look the same.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("not_found", "Interview not found."));
    }

    @ExceptionHandler(InterviewConflictException.class)
    ResponseEntity<ApiError> interviewConflict(InterviewConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(InterviewValidationException.class)
    ResponseEntity<ApiError> invalidInterviewRequest(InterviewValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", ex.getFields()));
    }

    @ExceptionHandler(SchedulingConflictException.class)
    ResponseEntity<SchedulingConflictException.Body> schedulingConflict(SchedulingConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new SchedulingConflictException.Body(
                "scheduling_conflict", ex.getMessage(), ex.getConflicts()));
    }

    @ExceptionHandler(ScorecardConflictException.class)
    ResponseEntity<ApiError> scorecardConflict(ScorecardConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(ScorecardValidationException.class)
    ResponseEntity<ApiError> invalidScorecard(ScorecardValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", ex.getFields()));
    }

    @ExceptionHandler(SummaryNotFoundException.class)
    ResponseEntity<ApiError> summaryNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("not_found", "Summary not found."));
    }

    @ExceptionHandler(SummaryRequestException.class)
    ResponseEntity<ApiError> summaryRequest(SummaryRequestException ex) {
        return ResponseEntity.status(ex.getStatus()).body(new ApiError(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(PrivacyRequestException.class)
    ResponseEntity<ApiError> privacyRequest(PrivacyRequestException ex) {
        return ResponseEntity.status(ex.getStatus()).body(new ApiError(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(PrivacyValidationException.class)
    ResponseEntity<ApiError> invalidPrivacyRequest(PrivacyValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", ex.getFields()));
    }

    @ExceptionHandler(SummaryValidationException.class)
    ResponseEntity<ApiError> invalidSummaryReview(SummaryValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ApiError("validation_failed", "Some fields are invalid.", ex.getFields()));
    }

    @ExceptionHandler(ModelUnavailableException.class)
    ResponseEntity<ApiError> modelUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ApiError("model_unavailable",
                "The summary model is not available right now. Nothing was saved; try again later."));
    }

    @ExceptionHandler(InvalidModelOutputException.class)
    ResponseEntity<ApiError> invalidModelOutput() {
        // The refusal codes are logged; the output itself is neither stored nor returned.
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(new ApiError("model_output_invalid",
                "The summary model returned an answer without valid citations. Nothing was saved; try again."));
    }
}
