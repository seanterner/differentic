package com.arthenica.differentic.api;

import com.arthenica.differentic.compare.ComparisonResult;
import com.arthenica.differentic.compare.DocumentComparisonService;
import com.arthenica.differentic.diff.IgnoreSettings;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.arthenica.differentic.upload.DocumentUploadService;
import com.arthenica.differentic.upload.UploadErrorCode;
import com.arthenica.differentic.upload.UploadRejectedException;
import com.arthenica.differentic.upload.UploadResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartRequest;

@RestController
public class DocumentComparisonController implements DocumentComparisonApi {

    private final DocumentUploadService uploads;
    private final DocumentComparisonService comparisons;

    public DocumentComparisonController(DocumentUploadService uploads, DocumentComparisonService comparisons) {
        this.uploads = uploads;
        this.comparisons = comparisons;
    }

    @Override
    public ResponseEntity<UploadResponse> upload(MultipartFile file, MultipartRequest multipartRequest, HttpSession session) {
        int fileParts = multipartRequest.getMultiFileMap().values().stream()
                .mapToInt(List::size)
                .sum();
        if (fileParts > 1) {
            throw new UploadRejectedException(UploadErrorCode.MULTIPLE_FILES, "Upload exactly one file per request");
        }
        if (file == null || isBrowserPlaceholder(file)) {
            throw new UploadRejectedException(UploadErrorCode.MISSING_FILE, "The request has no file part named 'file'");
        }
        UploadResult result = uploads.upload(session.getId(), file.getOriginalFilename(), file.getSize(), file);
        return ResponseEntity.ok(UploadResponse.from(result));
    }

    @Override
    public ResponseEntity<CompareResponse> compare(CompareRequest request, HttpServletRequest httpRequest) {
        String oldFileId = requiredId(request.oldFileId(), "oldFileId");
        String newFileId = requiredId(request.newFileId(), "newFileId");
        WordAlgorithm algorithm = algorithm(request.algorithm());
        IgnoreSettings ignore = request.ignore() == null ? IgnoreSettings.NONE : request.ignore().toSettings();
        // Never create a session here: without one, every file ID is simply unavailable.
        HttpSession session = httpRequest.getSession(false);
        ComparisonResult result =
                comparisons.compare(session == null ? null : session.getId(), oldFileId, newFileId, algorithm, ignore);
        return ResponseEntity.ok(CompareResponse.from(result));
    }

    private static String requiredId(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ComparisonRejectedException(ComparisonErrorCode.INVALID_REQUEST, field + " is required");
        }
        return value;
    }

    private static WordAlgorithm algorithm(String value) {
        if (value == null) {
            return WordAlgorithm.MYERS;
        }
        for (WordAlgorithm algorithm : WordAlgorithm.values()) {
            if (algorithm.name().equals(value)) {
                return algorithm;
            }
        }
        throw new ComparisonRejectedException(
                ComparisonErrorCode.UNSUPPORTED_ALGORITHM, "algorithm must be MYERS or LCS");
    }

    /** A form submitted with nothing selected sends a part with a blank file name and no bytes. */
    private static boolean isBrowserPlaceholder(MultipartFile file) {
        String name = file.getOriginalFilename();
        return (name == null || name.isBlank()) && file.isEmpty();
    }
}
