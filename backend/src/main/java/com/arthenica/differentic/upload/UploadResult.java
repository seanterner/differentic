package com.arthenica.differentic.upload;

import com.arthenica.differentic.document.ParsedDocument;

/** A registered upload. */
public record UploadResult(String fileId, String fileName, ParsedDocument document) {}
