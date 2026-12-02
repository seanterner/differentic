package com.arthenica.differentic.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.arthenica.differentic.compare.ComparisonFailedException;
import com.arthenica.differentic.compare.ComparisonInput;
import com.arthenica.differentic.compare.ComparisonResult;
import com.arthenica.differentic.compare.ComparisonStage;
import com.arthenica.differentic.compare.DocumentComparisonService;
import com.arthenica.differentic.compare.InputsUnavailableException;
import com.arthenica.differentic.diff.ChangeType;
import com.arthenica.differentic.diff.IgnoreCategory;
import com.arthenica.differentic.diff.IgnoreSettings;
import com.arthenica.differentic.diff.Segment;
import com.arthenica.differentic.diff.UnifiedBlock;
import com.arthenica.differentic.diff.UnifiedDiff;
import com.arthenica.differentic.diff.UnifiedSection;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.arthenica.differentic.upload.DocumentUploadService;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** JSON binding, validation, statuses, and the React-consumed fields of {@code POST /compare}. */
@WebMvcTest(DocumentComparisonController.class)
class CompareControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DocumentUploadService uploads;

    @MockitoBean
    private DocumentComparisonService comparisons;

    private final MockHttpSession session = new MockHttpSession();

    @Test
    void omittedSettingsDefaultToMyersWithNothingIgnored() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any())).thenReturn(result(WordAlgorithm.MYERS, List.of()));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\"}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.algorithm").value("MYERS"))
                .andExpect(jsonPath("$.ignore.whitespace").value(false))
                .andExpect(jsonPath("$.ignore.case").value(false))
                .andExpect(jsonPath("$.ignore.punctuation").value(false))
                .andExpect(jsonPath("$.ignore.numbering").value(false));

        verify(comparisons).compare(session.getId(), "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE);
    }

    @Test
    void nullSettingsAlsoDefault() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any())).thenReturn(result(WordAlgorithm.MYERS, List.of()));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":null,"
                        + "\"ignore\":{\"whitespace\":null,\"case\":true},\"extra\":1}"))
                .andExpect(status().isOk());

        verify(comparisons).compare(
                session.getId(), "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.of(IgnoreCategory.CASE));
    }

    @Test
    void bindsTheAlgorithmAndEachIgnoreSetting() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any()))
                .thenReturn(result(WordAlgorithm.LCS, List.of(IgnoreCategory.WHITESPACE, IgnoreCategory.PUNCTUATION, IgnoreCategory.NUMBERING)));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"LCS\",\"ignore\":"
                        + "{\"whitespace\":true,\"case\":false,\"punctuation\":true,\"numbering\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.algorithm").value("LCS"))
                .andExpect(jsonPath("$.ignore.whitespace").value(true))
                .andExpect(jsonPath("$.ignore.case").value(false))
                .andExpect(jsonPath("$.ignore.punctuation").value(true))
                .andExpect(jsonPath("$.ignore.numbering").value(true));

        verify(comparisons).compare(session.getId(), "F1", "F2", WordAlgorithm.LCS,
                IgnoreSettings.of(IgnoreCategory.WHITESPACE, IgnoreCategory.PUNCTUATION, IgnoreCategory.NUMBERING));
    }

    /** Every field the React workspace renders, with absent optional fields omitted rather than null. */
    @Test
    void rendersTheUnifiedResultForTheClient() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any())).thenReturn(result(WordAlgorithm.MYERS, List.of(IgnoreCategory.CASE)));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"ignore\":{\"case\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.comparisonId").value("C1"))
                .andExpect(jsonPath("$.oldFileId").value("F1"))
                .andExpect(jsonPath("$.newFileId").value("F2"))
                .andExpect(jsonPath("$.sections.length()").value(3))
                // A matched, modified section with a word edit and a suppressed case change.
                .andExpect(jsonPath("$.sections[0].id").value("u1"))
                .andExpect(jsonPath("$.sections[0].change").value("MODIFIED"))
                .andExpect(jsonPath("$.sections[0].moved").value(true))
                .andExpect(jsonPath("$.sections[0].diffMode").value("WORD"))
                .andExpect(jsonPath("$.sections[0].originalSectionId").value("s1"))
                .andExpect(jsonPath("$.sections[0].originalIndex").value(0))
                .andExpect(jsonPath("$.sections[0].originalLevel").value(2))
                .andExpect(jsonPath("$.sections[0].revisedSectionId").value("s2"))
                .andExpect(jsonPath("$.sections[0].revisedIndex").value(1))
                .andExpect(jsonPath("$.sections[0].revisedLevel").value(3))
                .andExpect(jsonPath("$.sections[0].heading.id").value("u1.h"))
                .andExpect(jsonPath("$.sections[0].heading.kind").value("HEADING"))
                .andExpect(jsonPath("$.sections[0].heading.change").value("UNCHANGED"))
                .andExpect(jsonPath("$.sections[0].heading.segments[0].type").value("EQUAL"))
                .andExpect(jsonPath("$.sections[0].heading.segments[0].text").value("Scope"))
                .andExpect(jsonPath("$.sections[0].heading.originalParagraphId").doesNotExist())
                .andExpect(jsonPath("$.sections[0].blocks[0].id").value("u1.b1"))
                .andExpect(jsonPath("$.sections[0].blocks[0].kind").value("PARAGRAPH"))
                .andExpect(jsonPath("$.sections[0].blocks[0].change").value("MODIFIED"))
                .andExpect(jsonPath("$.sections[0].blocks[0].originalParagraphId").value("s1.p1"))
                .andExpect(jsonPath("$.sections[0].blocks[0].revisedParagraphId").value("s2.p1"))
                .andExpect(jsonPath("$.sections[0].blocks[0].coarsened").value(false))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[0].type").value("EQUAL"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[0].text").value("Ships leave at "))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[0].ignored").doesNotExist())
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[1].type").value("REMOVED"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[1].text").value("noon"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[2].type").value("ADDED"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[2].text").value("dawn"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[3].type").value("SUPPRESSED"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[3].text").doesNotExist())
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[3].originalText").value(" Daily"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[3].revisedText").value(" daily"))
                .andExpect(jsonPath("$.sections[0].blocks[0].segments[3].ignored[0]").value("CASE"))
                // A removed section has no revised side and no heading when it has no heading text.
                .andExpect(jsonPath("$.sections[1].change").value("REMOVED"))
                .andExpect(jsonPath("$.sections[1].diffMode").value("WHOLE_SECTION"))
                .andExpect(jsonPath("$.sections[1].revisedSectionId").doesNotExist())
                .andExpect(jsonPath("$.sections[1].revisedIndex").doesNotExist())
                .andExpect(jsonPath("$.sections[1].revisedLevel").doesNotExist())
                .andExpect(jsonPath("$.sections[1].originalLevel").value(0))
                .andExpect(jsonPath("$.sections[1].heading").doesNotExist())
                .andExpect(jsonPath("$.sections[1].blocks[0].revisedParagraphId").doesNotExist())
                .andExpect(jsonPath("$.sections[1].blocks[0].segments[0].type").value("REMOVED"))
                // An added section has no original side; an empty body is an empty array.
                .andExpect(jsonPath("$.sections[2].change").value("ADDED"))
                .andExpect(jsonPath("$.sections[2].originalSectionId").doesNotExist())
                .andExpect(jsonPath("$.sections[2].originalIndex").doesNotExist())
                .andExpect(jsonPath("$.sections[2].blocks.length()").value(0))
                .andExpect(jsonPath("$.sections[2].heading.segments[0].type").value("ADDED"));
    }

    @Test
    void comparingNeverCreatesASession() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any()))
                .thenThrow(new InputsUnavailableException(List.of(ComparisonInput.ORIGINAL, ComparisonInput.REVISED)));

        mvc.perform(post("/compare").contentType(MediaType.APPLICATION_JSON).content("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\"}"))
                .andExpect(problem(404, "FILE_UNAVAILABLE"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());

        verify(comparisons).compare(isNull(), eq("F1"), eq("F2"), eq(WordAlgorithm.MYERS), eq(IgnoreSettings.NONE));
    }

    @Test
    void oneUnavailableInputIsNamedByItsRequestField() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any()))
                .thenThrow(new InputsUnavailableException(List.of(ComparisonInput.ORIGINAL)));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\"}"))
                .andExpect(problem(404, "FILE_UNAVAILABLE"))
                .andExpect(jsonPath("$.title").value("File unavailable"))
                .andExpect(jsonPath("$.unavailable.length()").value(1))
                .andExpect(jsonPath("$.unavailable[0]").value("oldFileId"));
    }

    @Test
    void bothUnavailableInputsAreNamedInRequestOrder() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any()))
                .thenThrow(new InputsUnavailableException(List.of(ComparisonInput.ORIGINAL, ComparisonInput.REVISED)));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\"}"))
                .andExpect(problem(404, "FILE_UNAVAILABLE"))
                .andExpect(jsonPath("$.unavailable[0]").value("oldFileId"))
                .andExpect(jsonPath("$.unavailable[1]").value("newFileId"));
    }

    @Test
    void aFailedComparisonReportsItsIdWithoutDocumentText() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any())).thenThrow(new ComparisonFailedException(
                "C7", ComparisonStage.DIFF, new IllegalStateException("secret paragraph text")));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\"}"))
                .andExpect(problem(500, "COMPARISON_FAILED"))
                .andExpect(jsonPath("$.comparisonId").value("C7"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("secret"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"newFileId\":\"F2\"}",
        "{\"oldFileId\":\"F1\"}",
        "{\"oldFileId\":\" \",\"newFileId\":\"F2\"}",
        "{\"oldFileId\":\"F1\",\"newFileId\":\"\"}",
        "{\"oldFileId\":null,\"newFileId\":\"F2\"}",
        "{}",
        "{\"oldFileId\":\"F1\",",
        "not json",
        "[\"F1\",\"F2\"]",
        "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"ignore\":{\"case\":\"maybe\"}}",
        "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"ignore\":[\"CASE\"]}",
        "{\"oldFileId\":{\"id\":\"F1\"},\"newFileId\":\"F2\"}"
    })
    void invalidRequestsAreRejectedBeforeAnyLookup(String body) throws Exception {
        mvc.perform(compare(body)).andExpect(problem(400, "INVALID_REQUEST"));
        verifyNoInteractions(comparisons);
    }

    /**
     * Wrong JSON token types for every recognised field. Ordinary binding would coerce most of these
     * (a number to a String ID, {@code "true"} or {@code 1} to a Boolean), so each must be rejected by
     * the compare-scoped strict binding before the comparison service is touched.
     */
    static Stream<String> wrongJsonTypes() {
        Stream<String> ids = Stream.of(
                "{\"oldFileId\":123,\"newFileId\":\"F2\"}",
                "{\"oldFileId\":1.5,\"newFileId\":\"F2\"}",
                "{\"oldFileId\":true,\"newFileId\":\"F2\"}",
                "{\"oldFileId\":false,\"newFileId\":\"F2\"}",
                "{\"oldFileId\":[\"F1\"],\"newFileId\":\"F2\"}",
                "{\"oldFileId\":\"F1\",\"newFileId\":456}",
                "{\"oldFileId\":\"F1\",\"newFileId\":true}",
                "{\"oldFileId\":\"F1\",\"newFileId\":{\"id\":\"F2\"}}");
        Stream<String> algorithms = Stream.of("1", "0", "true", "false", "[\"LCS\"]", "{\"name\":\"LCS\"}")
                .map(value -> "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":" + value + "}");
        Stream<String> ignores = Stream.of("true", "false", "1", "0", "\"true\"", "\"\"", "\"CASE\"")
                .map(value -> "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"ignore\":" + value + "}");
        Stream<String> flags = Stream.of("whitespace", "case", "punctuation", "numbering")
                .flatMap(flag -> Stream.of("\"true\"", "\"false\"", "1", "0", "\"\"", "[true]", "{}")
                        .map(value -> "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"ignore\":{\"" + flag + "\":" + value + "}}"));
        // A wrong type elsewhere wins over an unsupported algorithm string.
        Stream<String> precedence = Stream.of(
                "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"HISTOGRAM\",\"ignore\":{\"case\":1}}",
                "{\"oldFileId\":7,\"newFileId\":\"F2\",\"algorithm\":\"HISTOGRAM\"}");
        return Stream.of(ids, algorithms, ignores, flags, precedence).flatMap(s -> s);
    }

    @ParameterizedTest
    @MethodSource("wrongJsonTypes")
    void wrongJsonTypesAreRejectedBeforeAnyLookup(String body) throws Exception {
        mvc.perform(compare(body))
                .andExpect(problem(400, "INVALID_REQUEST"))
                .andExpect(jsonPath("$.comparisonId").doesNotExist());
        verifyNoInteractions(comparisons);
    }

    @Test
    void explicitFalseAndNullFlagsAreKeptApart() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any())).thenReturn(result(WordAlgorithm.MYERS, List.of()));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"MYERS\",\"ignore\":"
                        + "{\"whitespace\":false,\"case\":null,\"numbering\":true,\"extra\":\"x\"},\"other\":[1]}"))
                .andExpect(status().isOk());

        verify(comparisons).compare(
                session.getId(), "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.of(IgnoreCategory.NUMBERING));
    }

    @Test
    void anEmptyIgnoreObjectAndANullIgnoreBothMeanNothingIgnored() throws Exception {
        when(comparisons.compare(any(), any(), any(), any(), any())).thenReturn(result(WordAlgorithm.LCS, List.of()));

        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"LCS\",\"ignore\":{}}"))
                .andExpect(status().isOk());
        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"LCS\",\"ignore\":null}"))
                .andExpect(status().isOk());

        verify(comparisons, times(2)).compare(session.getId(), "F1", "F2", WordAlgorithm.LCS, IgnoreSettings.NONE);
    }

    @Test
    void anEmptyBodyIsInvalid() throws Exception {
        mvc.perform(post("/compare").session(session).contentType(MediaType.APPLICATION_JSON))
                .andExpect(problem(400, "INVALID_REQUEST"));
        verifyNoInteractions(comparisons);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HISTOGRAM", "myers", "Lcs", ""})
    void unsupportedAlgorithmsAreRejected(String algorithm) throws Exception {
        mvc.perform(compare("{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"" + algorithm + "\"}"))
                .andExpect(problem(400, "UNSUPPORTED_ALGORITHM"))
                .andExpect(jsonPath("$.detail").value("algorithm must be MYERS or LCS"));
        verifyNoInteractions(comparisons);
    }

    @Test
    void aNonJsonRequestIsNotJson() throws Exception {
        mvc.perform(post("/compare").session(session).contentType(MediaType.TEXT_PLAIN).content("F1 F2"))
                .andExpect(problem(415, "NOT_JSON"));
        verifyNoInteractions(comparisons);
    }

    private MockHttpServletRequestBuilder compare(String json) {
        return post("/compare").session(session).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static ResultMatcher problem(int status, String code) {
        List<ResultMatcher> matchers = List.of(
                status().is(status),
                content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON),
                jsonPath("$.status").value(status),
                jsonPath("$.code").value(code),
                jsonPath("$.type").doesNotExist(),
                jsonPath("$.sections").doesNotExist());
        return result -> {
            for (ResultMatcher matcher : matchers) {
                matcher.match(result);
            }
        };
    }

    private static ComparisonResult result(WordAlgorithm algorithm, List<IgnoreCategory> ignore) {
        UnifiedSection modified = new UnifiedSection(
                "u1", ChangeType.MODIFIED, "s1", 0, "s2", 1, true, 2, 3, UnifiedSection.DiffMode.WORD,
                new UnifiedBlock("u1.h", UnifiedBlock.Kind.HEADING, ChangeType.UNCHANGED, null, null, false,
                        List.of(Segment.equal("Scope"))),
                List.of(new UnifiedBlock("u1.b1", UnifiedBlock.Kind.PARAGRAPH, ChangeType.MODIFIED, "s1.p1", "s2.p1", false,
                        List.of(
                                Segment.equal("Ships leave at "),
                                Segment.removed("noon"),
                                Segment.added("dawn"),
                                Segment.suppressed(" Daily", " daily", List.of(IgnoreCategory.CASE))))));
        UnifiedSection removed = new UnifiedSection(
                "u2", ChangeType.REMOVED, "s2", 1, null, null, false, 0, null, UnifiedSection.DiffMode.WHOLE_SECTION,
                null,
                List.of(new UnifiedBlock("u2.b1", UnifiedBlock.Kind.PARAGRAPH, ChangeType.REMOVED, "s2.p1", null, false,
                        List.of(Segment.removed("Old text")))));
        UnifiedSection added = new UnifiedSection(
                "u3", ChangeType.ADDED, null, null, "s1", 0, false, null, 1, UnifiedSection.DiffMode.WHOLE_SECTION,
                new UnifiedBlock("u3.h", UnifiedBlock.Kind.HEADING, ChangeType.ADDED, null, null, false,
                        List.of(Segment.added("Glossary"))),
                List.of());
        return new ComparisonResult("C1", "F1", "F2", new UnifiedDiff(algorithm, ignore, List.of(modified, removed, added)));
    }
}
