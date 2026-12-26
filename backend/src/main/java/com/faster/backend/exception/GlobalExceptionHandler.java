package com.faster.backend.exception;

import com.faster.backend.util.Mask;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // ─── Validation errors (@Valid on DTOs) ──────────
    // Returns 400 with a map of field → error message
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationErrors(
            MethodArgumentNotValidException ex) {

        Map<String, String> fieldErrors = new HashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(error.getField(),
                    error.getDefaultMessage());
        }

        // FIX: "message" used to be the hardcoded literal "Validation
        // failed" — the real per-field reason only ever reached the
        // "errors" map, which the Flutter frontend's ApiService
        // .getErrorMessage() never reads (only "message"), so every
        // validation failure showed the user that one generic string
        // with no field name or reason. Surface the first concrete
        // field error here instead; "errors" still carries the full
        // per-field map for a client that wants it.
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .orElse("Validation failed");

        return ResponseEntity.badRequest().body(Map.of(
                "status", "error",
                "message", message,
                "errors", fieldErrors,
                "timestamp", LocalDateTime.now()));
    }

    // ─── Not Found ────────────────────────────────────
    // Throw this when an entity cannot be found by ID
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(
            NotFoundException ex) {

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "status", "error",
                "message", ex.getMessage(),
                "timestamp", LocalDateTime.now()));
    }

    // ─── Forbidden / Access Denied ───────────────────
    // Throw this when a user tries to access something
    // they are not authorized to touch
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<Map<String, Object>> handleForbidden(
            ForbiddenException ex) {

        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                "status", "error",
                "message", ex.getMessage(),
                "timestamp", LocalDateTime.now()));
    }

    // ─── Business Rule Violation ─────────────────────
    // Throw this for business logic errors
    // e.g. "Order is no longer available"
    //      "Driver must be APPROVED to go online"
    //      "Account is blocked"
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> handleBusinessException(
            BusinessException ex) {

        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(Map.of(
                        "status", "error",
                        "message", ex.getMessage(),
                        "timestamp", LocalDateTime.now()));
    }

    // ─── Bad input that never reached a DTO ──────────
    // Unreadable JSON, a wrong type ("abc" for a number), an unknown enum
    // value, or a missing parameter: the caller's mistake, so 400 with a
    // plain message, never the parser's internal text.
    @ExceptionHandler({
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.bind.MissingPathVariableException.class,
            org.springframework.web.multipart.MultipartException.class })
    public ResponseEntity<Map<String, Object>> handleUnreadableRequest(Exception ex) {
        log.debug("Rejected request: {}", ex.getMessage());
        return error(HttpStatus.BAD_REQUEST, "Some of the information sent is not valid.");
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(Exception ex) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "The file is too large.");
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleWrongMethod(Exception ex) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "This action is not supported.");
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResource(Exception ex) {
        return error(HttpStatus.NOT_FOUND, "Not found.");
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(
            org.springframework.web.server.ResponseStatusException ex) {
        return error(HttpStatus.valueOf(ex.getStatusCode().value()),
                ex.getReason() != null ? ex.getReason() : "Request failed.");
    }

    // ─── A database rule was broken ──────────────────
    // e.g. a value too long for its column, or a duplicate. The database's
    // own message names tables and columns, so it stays in the log.
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrity(Exception ex) {
        log.warn("Data integrity violation: {}", Mask.text(ex.getMessage()));
        return error(HttpStatus.CONFLICT,
                "This could not be saved. Please check what you entered and try again.");
    }

    // ─── Messages written for users ──────────────────
    // Code in this project throws IllegalArgumentException with a message
    // meant for the user (e.g. "Only image files are allowed").
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(
            IllegalArgumentException ex) {
        return error(HttpStatus.BAD_REQUEST,
                ex.getMessage() != null ? ex.getMessage() : "Bad request");
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of(
                "status", "error",
                "message", message,
                "timestamp", LocalDateTime.now()));
    }

    // ─── Unexpected server errors ─────────────────────
    // 500 — never expose internal details to client
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGenericException(
            Exception ex) {

        // Log it internally but don't expose to client
        log.error("Unexpected error: {}", ex.getMessage(), ex);

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of(
                        "status", "error",
                        "message", "Something went wrong. Please try again.",
                        "timestamp", LocalDateTime.now()));
    }
}