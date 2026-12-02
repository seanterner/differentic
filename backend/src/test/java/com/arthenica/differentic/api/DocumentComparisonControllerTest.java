package com.arthenica.differentic.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.arthenica.differentic.compare.DocumentComparisonService;
import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ExtractionWarning;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.upload.DocumentUploadService;
import com.arthenica.differentic.upload.UploadErrorCode;
import com.arthenica.differentic.upload.UploadRejectedException;
import com.arthenica.differentic.upload.UploadResult;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@WebMvcTest(DocumentComparisonController.class)
class DocumentComparisonControllerTest {

    private static final byte[] BODY = "# Title\nBody\n".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DocumentUploadService uploads;

    @MockitoBean
    private DocumentComparisonService comparisons;

    @Test
    void bindsTheFilePartAndReturnsTheUploadResponse() throws Exception {
        MockHttpSession session = new MockHttpSession();
        when(uploads.upload(eq(session.getId()), eq("notes.md"), eq((long) BODY.length), any()))
                .thenReturn(new UploadResult("q2Vt3n0yQk6m8a1bXc9dEw", "notes.md", document()));

        mvc.perform(multipart("/upload").file(new MockMultipartFile("file", "notes.md", "text/markdown", BODY)).session(session))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.fileId").value("q2Vt3n0yQk6m8a1bXc9dEw"))
                .andExpect(jsonPath("$.fileName").value("notes.md"))
                .andExpect(jsonPath("$.sectionCount").value(2))
                .andExpect(jsonPath("$.warnings.length()").value(2))
                .andExpect(jsonPath("$.warnings[0].code").value("NO_HEADINGS"))
                .andExpect(jsonPath("$.warnings[0].sectionId").doesNotExist())
                .andExpect(jsonPath("$.warnings[1].code").value("EMPTY_SECTION"))
                .andExpect(jsonPath("$.warnings[1].sectionId").value("s2"));

        verify(uploads).upload(eq(session.getId()), eq("notes.md"), eq((long) BODY.length), any());
    }

    @Test
    void createsASessionWhenTheRequestHasNone() throws Exception {
        when(uploads.upload(anyString(), anyString(), anyLong(), any()))
                .thenReturn(new UploadResult("id", "a.txt", document()));

        mvc.perform(multipart("/upload").file(new MockMultipartFile("file", "a.txt", null, BODY)))
                .andExpect(status().isOk())
                .andExpect(result -> org.assertj.core.api.Assertions.assertThat(result.getRequest().getSession(false)).isNotNull());
    }

    @Test
    void noFilePartIsMissingFile() throws Exception {
        mvc.perform(multipart("/upload").param("note", "x"))
                .andExpect(problem(400, "MISSING_FILE"));
        verifyNoInteractions(uploads);
    }

    @Test
    void filePartUnderAnotherNameIsMissingFile() throws Exception {
        mvc.perform(multipart("/upload").file(new MockMultipartFile("document", "a.txt", null, BODY)))
                .andExpect(problem(400, "MISSING_FILE"));
        verifyNoInteractions(uploads);
    }

    @Test
    void emptyBrowserPlaceholderPartIsMissingFile() throws Exception {
        mvc.perform(multipart("/upload").file(new MockMultipartFile("file", "", "application/octet-stream", new byte[0])))
                .andExpect(problem(400, "MISSING_FILE"));
        verifyNoInteractions(uploads);
    }

    @Test
    void twoFilePartsAreMultipleFiles() throws Exception {
        mvc.perform(multipart("/upload")
                        .file(new MockMultipartFile("file", "a.txt", null, BODY))
                        .file(new MockMultipartFile("file", "b.txt", null, BODY)))
                .andExpect(problem(400, "MULTIPLE_FILES"));
        verifyNoInteractions(uploads);
    }

    @Test
    void fileUnderAnotherNameAlongsideFileIsMultipleFiles() throws Exception {
        mvc.perform(multipart("/upload")
                        .file(new MockMultipartFile("file", "a.txt", null, BODY))
                        .file(new MockMultipartFile("extra", "b.txt", null, BODY)))
                .andExpect(problem(400, "MULTIPLE_FILES"));
        verifyNoInteractions(uploads);
    }

    @Test
    void nonMultipartRequestIsNotMultipart() throws Exception {
        mvc.perform(post("/upload").contentType(MediaType.APPLICATION_JSON).content("{\"file\":\"x\"}"))
                .andExpect(problem(415, "NOT_MULTIPART"));
        verifyNoInteractions(uploads);
    }

    /** Service rejections map to their agreed status and code with no fileId in the body. */
    @ParameterizedTest
    @EnumSource(
            value = UploadErrorCode.class,
            names = {"FILE_TOO_LARGE", "UNSUPPORTED_FORMAT", "EMPTY_DOCUMENT", "MALFORMED_DOCUMENT"})
    void serviceRejectionsBecomeProblems(UploadErrorCode code) throws Exception {
        when(uploads.upload(anyString(), anyString(), anyLong(), any()))
                .thenThrow(new UploadRejectedException(code, "rejected"));

        mvc.perform(multipart("/upload").file(new MockMultipartFile("file", "x.txt", null, BODY)))
                .andExpect(problem(code.status().value(), code.name()))
                .andExpect(jsonPath("$.detail").value("rejected"))
                .andExpect(jsonPath("$.title").value(code.title()));
    }

    @Test
    void servletMultipartLimitIsFileTooLarge() throws Exception {
        when(uploads.upload(anyString(), anyString(), anyLong(), any()))
                .thenThrow(new MaxUploadSizeExceededException(5L * 1024 * 1024));

        mvc.perform(multipart("/upload").file(new MockMultipartFile("file", "x.txt", null, BODY)))
                .andExpect(problem(413, "FILE_TOO_LARGE"));
    }

    private static org.springframework.test.web.servlet.ResultMatcher problem(int status, String code) {
        List<org.springframework.test.web.servlet.ResultMatcher> matchers = List.of(
                status().is(status),
                content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON),
                jsonPath("$.status").value(status),
                jsonPath("$.code").value(code),
                jsonPath("$.title").isString(),
                jsonPath("$.detail").isString(),
                jsonPath("$.fileId").doesNotExist(),
                // The flat shape documented in OpenAPI: no framework type, instance, or properties bag.
                result -> org.assertj.core.api.Assertions.assertThat(
                                tools.jackson.databind.json.JsonMapper.builder().build()
                                        .readTree(result.getResponse().getContentAsString())
                                        .propertyNames())
                        .containsExactlyInAnyOrder("title", "status", "detail", "code"));
        return result -> {
            for (org.springframework.test.web.servlet.ResultMatcher matcher : matchers) {
                matcher.match(result);
            }
        };
    }

    private static ParsedDocument document() {
        return new ParsedDocument(
                DocumentFormat.MARKDOWN,
                List.of(
                        new DocumentSection("s1", 0, null, null, List.of(new DocumentParagraph("s1.p1", "Body"))),
                        new DocumentSection("s2", 1, "Title", "# Title", List.of())),
                List.of(
                        new ExtractionWarning(ExtractionWarning.Code.NO_HEADINGS, null),
                        new ExtractionWarning(ExtractionWarning.Code.EMPTY_SECTION, "s2")));
    }
}
