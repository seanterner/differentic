package com.arthenica.differentic.api;

import com.arthenica.differentic.upload.UploadErrorCode;
import com.arthenica.differentic.upload.UploadRejectedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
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

    @ExceptionHandler(UploadRejectedException.class)
    ResponseEntity<ProblemDetail> handleUploadRejected(UploadRejectedException ex) {
        return problem(ex.code(), ex.getMessage());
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
        return super.handleHttpMediaTypeNotSupported(ex, headers, status, request);
    }

    static ResponseEntity<ProblemDetail> problem(UploadErrorCode code, String detail) {
        return ResponseEntity.status(code.status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body(code, detail));
    }

    private static ProblemDetail body(UploadErrorCode code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), detail);
        problem.setTitle(code.title());
        problem.setProperty(CODE, code.name());
        return problem;
    }
}
