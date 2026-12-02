package com.arthenica.differentic.api;

import com.arthenica.differentic.diff.IgnoreSettings;
import com.arthenica.differentic.diff.WordAlgorithm;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/** Canonical settings and owner shared by both comparison contracts. */
public record ValidatedComparison(
        String sessionId, String oldFileId, String newFileId, WordAlgorithm algorithm, IgnoreSettings ignore) {
    public static ValidatedComparison from(CompareRequest request, HttpServletRequest httpRequest) {
        String oldFileId = requiredId(request.oldFileId(), "oldFileId");
        String newFileId = requiredId(request.newFileId(), "newFileId");
        WordAlgorithm algorithm = algorithm(request.algorithm());
        IgnoreSettings ignore = request.ignore() == null ? IgnoreSettings.NONE : request.ignore().toSettings();
        HttpSession session = httpRequest.getSession(false);
        return new ValidatedComparison(session == null ? null : session.getId(), oldFileId, newFileId, algorithm, ignore);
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
}
