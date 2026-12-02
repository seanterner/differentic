package com.arthenica.differentic.api;

import com.arthenica.differentic.compare.ComparisonFailedException;
import com.arthenica.differentic.compare.ComparisonInput;
import com.arthenica.differentic.compare.InputsUnavailableException;
import com.arthenica.differentic.upload.UploadErrorCode;
import com.arthenica.differentic.upload.UploadRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Renders API failures as RFC 9457 problems carrying a {@code code} extension. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    static final String CODE = "code";
    static final String UNAVAILABLE = "unavailable";
    static final String COMPARISON_ID = "comparisonId";

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(UploadRejectedException.class)
    ResponseEntity<ProblemDetail> handleUploadRejected(UploadRejectedException ex) {
        return problem(body(ex.code(), ex.getMessage()));
    }

    @ExceptionHandler(ComparisonRejectedException.class)
    ResponseEntity<ProblemDetail> handleComparisonRejected(ComparisonRejectedException ex) {
        return problem(body(ex.code(), ex.getMessage()));
    }

    @ExceptionHandler(InputsUnavailableException.class)
    ResponseEntity<ProblemDetail> handleInputsUnavailable(InputsUnavailableException ex) {
        ProblemDetail body = body(ComparisonErrorCode.FILE_UNAVAILABLE, ex.getMessage());
        body.setProperty(UNAVAILABLE, ex.unavailable().stream().map(ComparisonInput::requestField).toList());
        return problem(body);
    }

    @ExceptionHandler(ComparisonFailedException.class)
    ResponseEntity<ProblemDetail> handleComparisonFailed(ComparisonFailedException ex) {
        log.error("Comparison {} failed during {}", ex.comparisonId(), ex.stage(), ex.getCause());
        ProblemDetail body = body(ComparisonErrorCode.COMPARISON_FAILED, "The comparison could not be completed");
        body.setProperty(COMPARISON_ID, ex.comparisonId());
        return problem(body);
    }

    /** The servlet multipart limit rejected the request before it reached the controller. */
    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = body(UploadErrorCode.FILE_TOO_LARGE, "The upload exceeds the size limit");
        return handleExceptionInternal(ex, body, headers, UploadErrorCode.FILE_TOO_LARGE.status(), request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex.getSupportedMediaTypes().contains(MediaType.MULTIPART_FORM_DATA)) {
            ProblemDetail body = body(UploadErrorCode.NOT_MULTIPART, "Send the file as multipart/form-data");
            return handleExceptionInternal(ex, body, headers, status, request);
        }
        if (ex.getSupportedMediaTypes().contains(MediaType.APPLICATION_JSON)) {
            ProblemDetail body = body(ComparisonErrorCode.NOT_JSON, "Send the request as application/json");
            return handleExceptionInternal(ex, body, headers, status, request);
        }
        return super.handleHttpMediaTypeNotSupported(ex, headers, status, request);
    }

    /** A missing body, invalid JSON, or a field of the wrong JSON type. The parser message is not echoed. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = body(ComparisonErrorCode.INVALID_REQUEST, "The request body is missing or is not valid JSON");
        return handleExceptionInternal(ex, body, headers, ComparisonErrorCode.INVALID_REQUEST.status(), request);
    }

    private static ResponseEntity<ProblemDetail> problem(ProblemDetail body) {
        return ResponseEntity.status(body.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    private static ProblemDetail body(UploadErrorCode code, String detail) {
        return body(code.status(), code.title(), code.name(), detail);
    }

    private static ProblemDetail body(ComparisonErrorCode code, String detail) {
        return body(code.status(), code.title(), code.name(), detail);
    }

    private static ProblemDetail body(HttpStatus status, String title, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty(CODE, code);
        return problem;
    }
}
