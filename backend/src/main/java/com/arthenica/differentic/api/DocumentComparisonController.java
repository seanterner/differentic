package com.arthenica.differentic.api;

import com.arthenica.differentic.upload.DocumentUploadService;
import com.arthenica.differentic.upload.UploadErrorCode;
import com.arthenica.differentic.upload.UploadRejectedException;
import com.arthenica.differentic.upload.UploadResult;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartRequest;

@RestController
public class DocumentComparisonController implements DocumentComparisonApi {

    private final DocumentUploadService uploads;

    public DocumentComparisonController(DocumentUploadService uploads) {
        this.uploads = uploads;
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

    /** A form submitted with nothing selected sends a part with a blank file name and no bytes. */
    private static boolean isBrowserPlaceholder(MultipartFile file) {
        String name = file.getOriginalFilename();
        return (name == null || name.isBlank()) && file.isEmpty();
    }
}
