package com.arthenica.differentic.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.trace.TraceProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Upload two documents and compare their IDs through the real servlet container, session cookie,
 * cache, matcher, diff engine, and trace writer.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CompareIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String ORIGINAL = """
            # Overview

            Differentic compares two documents section by section.

            The reviewer reads one continuous result.

            ## Budget

            The project budget is ten thousand euros for the first phase.

            ## Retired notes

            Vellum archives and quill pens are no longer used by the team.

            ## Appendix
            """;

    private static final String REVISED = """
            # Overview

            Differentic compares two documents section by section.

            The reviewer reads one unified result.

            ## Budget

            The project budget is ten thousand euros for the first phase.

            ## Glossary

            A quokka is a small marsupial found on Rottnest Island.

            ## Appendix
            """;

    @LocalServerPort
    int port;

    @Autowired
    TraceProperties traceProperties;

    @Autowired
    MeterRegistry metrics;

    @Test
    void negotiatesCompressionAndCountsUncompressedJsonAcrossSessions() throws Exception {
        String input = "# Confidential heading\n\n" + "confidential words ".repeat(300);
        for (String encoding : List.of("identity", "gzip")) {
            HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
            String a = upload(client, "private-name.md", input);
            String b = upload(client, "private-revised.md", input + "changed");
            String json = request(a, b, "MYERS", NUMBERING_ONLY);
            var size = metrics.find("differentic.response.bytes").tags("route", "/compare", "outcome", "success").summary();
            double before = size == null ? 0 : size.totalAmount();
            var response = client.send(HttpRequest.newBuilder(uri("/compare"))
                    .header("Content-Type", "application/json").header("Accept-Encoding", encoding)
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Encoding").orElse("identity")).isEqualTo(encoding);
            byte[] decoded = response.body();
            if ("gzip".equals(encoding)) {
                try (var gzip = new GZIPInputStream(new ByteArrayInputStream(decoded))) {
                    decoded = gzip.readAllBytes();
                }
                assertThat(response.body().length).isLessThan(decoded.length);
            }
            assertThat(metrics.get("differentic.response.bytes").tags("route", "/compare", "outcome", "success")
                    .summary().totalAmount() - before).isEqualTo(decoded.length);
            JsonNode result = JSON.readTree(decoded);
            JsonNode identity = JSON.readTree(compare(client, json).body());
            for (String field : List.of("sections", "ignore", "oldFileId", "newFileId", "algorithm")) {
                assertThat(result.get(field)).isEqualTo(identity.get(field));
            }
            assertThat(compare(client, "{}").statusCode()).isEqualTo(400);
        }
        for (String route : List.of("/upload", "/compare")) {
            assertThat(metrics.get("http.server.requests").tags("uri", route, "status", "200").timer().count()).isPositive();
        }
        assertThat(metrics.get("http.server.requests").tags("uri", "/compare", "status", "400").timer().count()).isPositive();
        assertThat(metrics.get("differentic.input.bytes").summary().max()).isGreaterThan(5000);
        assertThat(metrics.get("differentic.input.sections").summary().count()).isGreaterThanOrEqualTo(4);
        for (String stage : List.of("parse", "matching", "diff")) {
            assertThat(metrics.get("differentic.stage").tags("stage", stage, "outcome", "success").timer().count()).isPositive();
        }
        metrics.getMeters().stream().map(meter -> meter.getId())
                .filter(id -> id.getName().startsWith("differentic."))
                .flatMap(id -> id.getTags().stream())
                .forEach(tag -> assertThat(tag.getKey()).isIn("stage", "algorithm", "outcome", "route", "cache", "reuse"));
    }

    /** A browser: one cookie jar, so one session. */
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    @Test
    void uploadedDocumentsCompareIntoOneUnifiedResult() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String newId = upload(browser, "revised.md", REVISED);

        HttpResponse<String> response = compare(browser, "{\"oldFileId\":\"" + oldId + "\",\"newFileId\":\"" + newId + "\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        JsonNode body = JSON.readTree(response.body());
        String comparisonId = body.get("comparisonId").asString();
        assertThat(comparisonId).matches("[A-Za-z0-9_-]{22}");
        assertThat(body.get("oldFileId").asString()).isEqualTo(oldId);
        assertThat(body.get("newFileId").asString()).isEqualTo(newId);
        assertThat(body.get("algorithm").asString()).isEqualTo("MYERS");

        List<JsonNode> sections = list(body.get("sections"));
        assertThat(sections).extracting(s -> s.get("change").asString())
                .containsExactly("MODIFIED", "UNCHANGED", "REMOVED", "ADDED", "UNCHANGED");

        // Unchanged text appears once, as equal text, inside the modified section.
        JsonNode overview = sections.get(0);
        assertThat(headingText(overview)).isEqualTo("Overview");
        assertThat(segments(overview, "EQUAL")).contains("Differentic compares two documents section by section.");
        // The word edit.
        assertThat(segments(overview, "REMOVED")).containsExactly("continuous");
        assertThat(segments(overview, "ADDED")).containsExactly("unified");
        assertThat(String.join("", segments(overview, "EQUAL"))).contains("The reviewer reads one ", " result.");

        JsonNode budget = sections.get(1);
        assertThat(segments(budget, "REMOVED")).isEmpty();
        assertThat(segments(budget, "ADDED")).isEmpty();

        // The removed and added sections are whole, with no counterpart side.
        JsonNode retired = sections.get(2);
        assertThat(retired.get("diffMode").asString()).isEqualTo("WHOLE_SECTION");
        assertThat(retired.has("revisedSectionId")).isFalse();
        assertThat(headingText(retired)).isEqualTo("Retired notes");
        assertThat(segments(retired, "REMOVED"))
                .contains("Vellum archives and quill pens are no longer used by the team.");
        JsonNode glossary = sections.get(3);
        assertThat(glossary.has("originalSectionId")).isFalse();
        assertThat(segments(glossary, "ADDED")).contains("A quokka is a small marsupial found on Rottnest Island.");

        // The lifecycle trace links the comparison to both registrations and records the outcome.
        List<JsonNode> events = comparisonEvents(comparisonId);
        assertThat(events.getFirst().get("event_type").asString()).isEqualTo("comparison_started");
        assertThat(events.getFirst().get("payload").get("original_file_id").asString()).isEqualTo(oldId);
        assertThat(events.getFirst().get("payload").get("revised_file_id").asString()).isEqualTo(newId);
        assertThat(events.get(1).get("event_type").asString()).isEqualTo("sections_extracted");
        JsonNode extracted = events.get(1).get("payload");
        assertThat(extracted.get("original_section_count").asInt()).isEqualTo(4);
        assertThat(extracted.get("original_warnings").get(0).get("code").asString()).isEqualTo("EMPTY_SECTION");
        assertThat(extracted.get("warning_count").asInt()).isEqualTo(2);
        JsonNode completed = events.getLast();
        assertThat(completed.get("event_type").asString()).isEqualTo("comparison_completed");
        assertThat(completed.get("payload").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(completed.get("payload").get("duration_micros").asLong()).isPositive();
        assertThat(events).extracting(e -> e.get("event_type").asString())
                .contains("section_pair_scored", "section_match_decided", "word_diff_computed")
                .doesNotContain("comparison_failed", "file_registered");
        assertThat(events).extracting(e -> e.get("seq").asLong()).isSorted();
        assertThat(fileRegistrations(oldId)).hasSize(1);
        assertThat(fileRegistrations(newId)).hasSize(1);
        assertThat(events.toString()).doesNotContain("Differentic compares", "quokka", "Overview");
    }

    /** Two comparisons reuse one registration: one file_registered, two comparison_started joined to it. */
    @Test
    void twoComparisonsReferenceTheSameFileRegistration() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String newId = upload(browser, "revised.md", REVISED);

        String first = comparisonId(compare(browser, request(oldId, newId, "MYERS", "")));
        // A settings change reruns with the same IDs and no upload.
        String second = comparisonId(compare(browser, request(oldId, newId, "LCS", ",\"ignore\":{\"case\":true}")));

        assertThat(first).isNotEqualTo(second);
        assertThat(fileRegistrations(oldId)).hasSize(1);
        assertThat(comparisonEvents(first).getFirst().get("payload").get("original_file_id").asString()).isEqualTo(oldId);
        assertThat(comparisonEvents(second).getFirst().get("payload").get("original_file_id").asString()).isEqualTo(oldId);
        assertThat(comparisonEvents(second).getFirst().get("payload").get("algorithm").asString()).isEqualTo("LCS");

        // The agreed DuckDB join over the raw trace.
        try (Connection duckdb = DriverManager.getConnection("jdbc:duckdb:");
                PreparedStatement query = duckdb.prepareStatement("""
                        WITH events AS (
                            SELECT * FROM read_json(?, format = 'newline_delimited', ignore_errors = true,
                                columns = {event_type: 'VARCHAR', file_id: 'VARCHAR', comparison_id: 'VARCHAR', payload: 'JSON'}))
                        SELECT
                            (SELECT count(*) FROM events WHERE event_type = 'file_registered' AND file_id = ?) AS registrations,
                            (SELECT count(DISTINCT s.comparison_id)
                                FROM events s JOIN events r
                                  ON r.event_type = 'file_registered' AND r.file_id = s.payload->>'original_file_id'
                                WHERE s.event_type = 'comparison_started' AND s.payload->>'original_file_id' = ?
                                  AND s.comparison_id IN (?, ?)) AS joined
                        """)) {
            query.setString(1, traceProperties.dir().resolve("raw").toString() + "/*.jsonl*");
            query.setString(2, oldId);
            query.setString(3, oldId);
            query.setString(4, first);
            query.setString(5, second);
            try (ResultSet rows = query.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong("registrations")).isEqualTo(1);
                assertThat(rows.getLong("joined")).isEqualTo(2);
            }
        }
    }

    @Test
    void changedSettingsReuseMatchingEvidenceAndApplyTheNewDiffSettings() throws Exception {
        String a = upload(browser, "old.md", "# Title\n\nThe cat sleeps.");
        String b = upload(browser, "new.md", "# Title\n\nThe CAT sleeps.");
        JsonNode first = JSON.readTree(compare(browser, request(a, b, "MYERS", "")).body());
        var counter = metrics.counter("differentic.cache.requests", "cache", "matching", "reuse", "hit");
        double hits = counter.count();
        JsonNode second = JSON.readTree(compare(browser, request(a, b, "LCS", ",\"ignore\":{\"case\":true}")).body());
        assertThat(counter.count()).isEqualTo(hits + 1);
        assertThat(first.at("/sections/0/change").asString()).isEqualTo("MODIFIED");
        assertThat(second.at("/sections/0/change").asString()).isEqualTo("UNCHANGED");
        assertThat(second.get("algorithm").asString()).isEqualTo("LCS");
        assertThat(second.at("/ignore/case").asBoolean()).isTrue();
        String firstId = first.get("comparisonId").asString();
        String secondId = second.get("comparisonId").asString();
        assertThat(secondId).isNotEqualTo(firstId);
        for (String event : List.of("section_pair_scored", "section_match_decided")) {
            var original = comparisonEvents(firstId).stream().filter(e -> event.equals(e.get("event_type").asString()))
                    .map(e -> e.get("payload")).toList();
            assertThat(original).isNotEmpty();
            assertThat(comparisonEvents(secondId).stream().filter(e -> event.equals(e.get("event_type").asString()))
                    .map(e -> e.get("payload")).toList()).isEqualTo(original);
        }
    }

    @Test
    void anotherSessionCannotCompareTheseFiles() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String newId = upload(browser, "revised.md", REVISED);
        HttpClient otherBrowser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        upload(otherBrowser, "mine.md", ORIGINAL); // the other browser has its own session

        HttpResponse<String> response = compare(otherBrowser, request(oldId, newId, "MYERS", ""));

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        JsonNode problem = JSON.readTree(response.body());
        assertThat(problem.get("code").asString()).isEqualTo("FILE_UNAVAILABLE");
        assertThat(list(problem.get("unavailable"))).extracting(JsonNode::asString).containsExactly("oldFileId", "newFileId");
        assertThat(response.body()).doesNotContain("Differentic compares", "sections");
        // The owner can still compare them.
        assertThat(compare(browser, request(oldId, newId, "MYERS", "")).statusCode()).isEqualTo(200);
    }

    /** The recovery React performs: re-upload only the named input and retry with the retained other ID. */
    @Test
    void anUnavailableInputIsNamedAndRecoveredByReuploadingIt() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String goneId = "AAAAAAAAAAAAAAAAAAAAAA";

        HttpResponse<String> failed = compare(browser, request(oldId, goneId, "MYERS", ""));

        assertThat(failed.statusCode()).isEqualTo(404);
        assertThat(list(JSON.readTree(failed.body()).get("unavailable"))).extracting(JsonNode::asString)
                .containsExactly("newFileId");
        String replacement = upload(browser, "revised.md", REVISED);
        assertThat(compare(browser, request(oldId, replacement, "MYERS", "")).statusCode()).isEqualTo(200);
    }

    @Test
    void aComparisonWithoutASessionReportsBothInputs() throws Exception {
        HttpClient fresh = HttpClient.newHttpClient();

        HttpResponse<String> response = compare(fresh, request("F1", "F2", "MYERS", ""));

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(list(JSON.readTree(response.body()).get("unavailable"))).hasSize(2);
    }

    @Test
    void invalidRequestsAreClientErrors() throws Exception {
        HttpResponse<String> unsupported = compare(browser, "{\"oldFileId\":\"F1\",\"newFileId\":\"F2\",\"algorithm\":\"HISTOGRAM\"}");
        assertThat(unsupported.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(unsupported.body()).get("code").asString()).isEqualTo("UNSUPPORTED_ALGORITHM");

        HttpResponse<String> malformed = compare(browser, "{\"oldFileId\":");
        assertThat(malformed.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(malformed.body()).get("code").asString()).isEqualTo("INVALID_REQUEST");
    }

    /**
     * Wrong JSON types are rejected as INVALID_REQUEST whether the IDs are uploaded or unavailable: the
     * type check runs before any lookup, so no FILE_UNAVAILABLE, comparison ID, or trace event appears.
     */
    @Test
    void wrongJsonTypesBeatAvailabilityAndLeaveNoTrace() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String newId = upload(browser, "revised.md", REVISED);
        String goneId = "BBBBBBBBBBBBBBBBBBBBBB";
        long tracedBefore = comparisonTraceRecords();

        List<String> bodies = new ArrayList<>();
        for (String[] ids : List.of(new String[] {oldId, newId}, new String[] {goneId, goneId}, new String[] {oldId, goneId})) {
            String pair = "\"oldFileId\":\"" + ids[0] + "\",\"newFileId\":\"" + ids[1] + "\"";
            bodies.add("{\"oldFileId\":42,\"newFileId\":\"" + ids[1] + "\"}");
            bodies.add("{\"oldFileId\":\"" + ids[0] + "\",\"newFileId\":true}");
            for (String algorithm : List.of("1", "true", "false")) {
                bodies.add("{" + pair + ",\"algorithm\":" + algorithm + "}");
            }
            for (String ignore : List.of("true", "0", "\"true\"")) {
                bodies.add("{" + pair + ",\"ignore\":" + ignore + "}");
            }
            for (String flag : List.of("whitespace", "case", "punctuation", "numbering")) {
                for (String value : List.of("\"true\"", "\"false\"", "1", "0")) {
                    bodies.add("{" + pair + ",\"ignore\":{\"" + flag + "\":" + value + "}}");
                }
            }
            // A wrong type beats an unsupported algorithm string too.
            bodies.add("{" + pair + ",\"algorithm\":\"HISTOGRAM\",\"ignore\":{\"case\":\"true\"}}");
        }

        for (String body : bodies) {
            HttpResponse<String> response = compare(browser, body);
            assertThat(response.statusCode()).as(body).isEqualTo(400);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).as(body)
                    .startsWith("application/problem+json");
            JsonNode problem = JSON.readTree(response.body());
            assertThat(problem.get("code").asString()).as(body).isEqualTo("INVALID_REQUEST");
            assertThat(problem.has("comparisonId")).as(body).isFalse();
            assertThat(problem.has("unavailable")).as(body).isFalse();
        }
        assertThat(comparisonTraceRecords()).isEqualTo(tracedBefore);

        // The same IDs still compare once the types are right.
        assertThat(compare(browser, request(oldId, newId, "MYERS", "")).statusCode()).isEqualTo(200);
        assertThat(comparisonTraceRecords()).isGreaterThan(tracedBefore);
    }

    @Test
    void effectiveSettingsAreEchoedForOmittedNullAndExplicitValues() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String newId = upload(browser, "revised.md", REVISED);
        String pair = "\"oldFileId\":\"" + oldId + "\",\"newFileId\":\"" + newId + "\"";

        assertSettings(compare(browser, "{" + pair + "}"), "MYERS", false, false, false, false);
        assertSettings(compare(browser, "{" + pair + ",\"algorithm\":null,\"ignore\":null}"), "MYERS", false, false, false, false);
        assertSettings(compare(browser, "{" + pair + ",\"ignore\":{}}"), "MYERS", false, false, false, false);
        assertSettings(
                compare(browser, "{" + pair + ",\"algorithm\":\"LCS\",\"ignore\":{\"whitespace\":null,\"case\":true,"
                        + "\"numbering\":false},\"unknown\":{\"nested\":1}}"),
                "LCS", false, true, false, false);
        assertSettings(
                compare(browser, "{" + pair + ",\"algorithm\":\"MYERS\",\"ignore\":{\"whitespace\":true,\"case\":false,"
                        + "\"punctuation\":true,\"numbering\":true,\"extra\":\"x\"}}"),
                "MYERS", true, false, true, true);
    }

    @Test
    void otherCompareFailuresAreUnchanged() throws Exception {
        String oldId = upload(browser, "original.md", ORIGINAL);
        String newId = upload(browser, "revised.md", REVISED);
        long tracedBefore = comparisonTraceRecords();

        HttpResponse<String> unsupported = compare(browser, request(oldId, newId, "HISTOGRAM", ""));
        assertProblem(unsupported, 400, "UNSUPPORTED_ALGORITHM");
        assertThat(JSON.readTree(unsupported.body()).get("detail").asString()).isEqualTo("algorithm must be MYERS or LCS");
        assertProblem(compare(browser, request(oldId, newId, "lcs", "")), 400, "UNSUPPORTED_ALGORITHM");

        HttpResponse<String> unavailable = compare(browser, request(oldId, "CCCCCCCCCCCCCCCCCCCCCC", "LCS", ""));
        assertProblem(unavailable, 404, "FILE_UNAVAILABLE");
        assertThat(list(JSON.readTree(unavailable.body()).get("unavailable"))).extracting(JsonNode::asString)
                .containsExactly("newFileId");

        HttpResponse<String> notJson = client(browser, HttpRequest.newBuilder(uri("/compare"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(request(oldId, newId, "MYERS", "")))
                .build());
        assertProblem(notJson, 415, "NOT_JSON");

        assertThat(comparisonTraceRecords()).isEqualTo(tracedBefore);
    }

    @Test
    void parenthesizedProseStaysVisibleWithOnlyNumberingIgnored() throws Exception {
        String oldId = upload(browser, "original.md", fixture("parenthesized-prose-original.md"));
        String newId = upload(browser, "revised.md", fixture("parenthesized-prose-revised.md"));
        for (String algorithm : List.of("MYERS", "LCS")) {
            HttpResponse<String> response = compare(browser, request(oldId, newId, algorithm, NUMBERING_ONLY));
            assertSettings(response, algorithm, false, false, false, true);
            List<JsonNode> sections = list(JSON.readTree(response.body()).get("sections"));
            assertThat(sections).as(algorithm).singleElement().satisfies(section -> {
                assertThat(section.get("change").asString()).isEqualTo("MODIFIED");
                assertThat(headingText(section)).isEqualTo("Reference");
                assertThat(segments(section, "REMOVED")).containsExactly("API");
                assertThat(segments(section, "ADDED")).containsExactly("RFC");
                assertThat(String.join("", segments(section, "EQUAL")))
                        .contains("(", ") reference documentation lists stable details.")
                        .contains("Shared body text keeps both sections paired");
                assertThat(suppressedCategories(section)).doesNotContain("NUMBERING");
                JsonNode block = section.get("blocks").get(0);
                assertThat(block.get("change").asString()).isEqualTo("MODIFIED");
                assertThat(list(block.get("segments"))).noneMatch(seg -> seg.get("type").asString().equals("SUPPRESSED"));
            });
        }
    }

    @Test
    void emptyHeadingLevelEditIsReportedAsAModification() throws Exception {
        String original = fixture("heading-level-original.md");
        String revised = fixture("heading-level-revised.md");
        assertThat(original.lines().findFirst().orElseThrow()).isEqualTo("#");
        assertThat(revised.lines().findFirst().orElseThrow()).isEqualTo("##");
        String oldId = upload(browser, "original.md", original);
        String newId = upload(browser, "revised.md", revised);
        for (String algorithm : List.of("MYERS", "LCS")) {
            HttpResponse<String> response = compare(browser, request(oldId, newId, algorithm, NUMBERING_ONLY));
            assertSettings(response, algorithm, false, false, false, true);
            List<JsonNode> sections = list(JSON.readTree(response.body()).get("sections"));
            assertThat(sections).as(algorithm).singleElement().satisfies(section -> {
                assertThat(section.get("originalLevel").asInt()).isEqualTo(1);
                assertThat(section.get("revisedLevel").asInt()).isEqualTo(2);
                assertThat(section.get("change").asString()).isEqualTo("MODIFIED");
                JsonNode heading = section.get("heading");
                assertThat(heading.get("kind").asString()).isEqualTo("HEADING");
                assertThat(heading.get("change").asString()).isEqualTo("MODIFIED");
                assertThat(heading.get("segments").isArray()).isTrue();
                assertThat(heading.get("segments").size()).isZero();
                assertThat(list(section.get("blocks"))).hasSize(3)
                        .allSatisfy(block -> assertThat(block.get("change").asString()).isEqualTo("UNCHANGED"));
                assertThat(segments(section, "REMOVED")).isEmpty();
                assertThat(segments(section, "ADDED")).isEmpty();
                assertThat(suppressedCategories(section)).isEmpty();
                assertThat(segments(section, "EQUAL").getFirst()).startsWith("The heading above has a marker but no text.");
            });
        }

        // Equal empty headings stay unchanged with no heading block.
        HttpResponse<String> same = compare(browser, request(oldId, oldId, "MYERS", NUMBERING_ONLY));
        JsonNode unchanged = JSON.readTree(same.body()).get("sections").get(0);
        assertThat(unchanged.get("change").asString()).isEqualTo("UNCHANGED");
        assertThat(unchanged.has("heading")).isFalse();
    }

    private static final String NUMBERING_ONLY =
            ",\"ignore\":{\"whitespace\":false,\"case\":false,\"punctuation\":false,\"numbering\":true}";

    private static String fixture(String name) throws IOException {
        try (var in = CompareIntegrationTest.class.getResourceAsStream("/fixtures/documents/" + name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Ignored categories of every suppressed segment in a section's heading and body. */
    private static List<String> suppressedCategories(JsonNode section) {
        List<String> categories = new ArrayList<>();
        List<JsonNode> blocks = new ArrayList<>(list(section.get("blocks")));
        if (section.has("heading")) {
            blocks.add(section.get("heading"));
        }
        for (JsonNode block : blocks) {
            for (JsonNode segment : block.get("segments")) {
                if (segment.get("type").asString().equals("SUPPRESSED")) {
                    segment.get("ignored").forEach(c -> categories.add(c.asString()));
                }
            }
        }
        return categories;
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        JsonNode problem = JSON.readTree(response.body());
        assertThat(problem.get("status").asInt()).isEqualTo(status);
        assertThat(problem.get("code").asString()).isEqualTo(code);
        assertThat(problem.has("comparisonId")).isFalse();
        assertThat(problem.has("sections")).isFalse();
    }

    private static void assertSettings(
            HttpResponse<String> response, String algorithm, boolean whitespace, boolean letterCase, boolean punctuation,
            boolean numbering) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("algorithm").asString()).isEqualTo(algorithm);
        JsonNode ignore = body.get("ignore");
        assertThat(names(ignore)).containsExactlyInAnyOrder("whitespace", "case", "punctuation", "numbering");
        assertThat(ignore.get("whitespace").isBoolean()).isTrue();
        assertThat(ignore.get("whitespace").asBoolean()).isEqualTo(whitespace);
        assertThat(ignore.get("case").asBoolean()).isEqualTo(letterCase);
        assertThat(ignore.get("punctuation").asBoolean()).isEqualTo(punctuation);
        assertThat(ignore.get("numbering").asBoolean()).isEqualTo(numbering);
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.propertyNames().forEach(names::add);
        return names;
    }

    private static HttpResponse<String> client(HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** Raw trace records keyed by a comparison ID. Writes are synchronous, so the count is current. */
    private long comparisonTraceRecords() throws IOException {
        return traceRecords().stream().filter(r -> r.has("comparison_id")).count();
    }

    private static String request(String oldId, String newId, String algorithm, String extra) {
        return "{\"oldFileId\":\"" + oldId + "\",\"newFileId\":\"" + newId + "\",\"algorithm\":\"" + algorithm + "\"" + extra + "}";
    }

    private static String comparisonId(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).get("comparisonId").asString();
    }

    private static String headingText(JsonNode section) {
        StringBuilder text = new StringBuilder();
        for (JsonNode segment : section.get("heading").get("segments")) {
            text.append(segment.has("text") ? segment.get("text").asString() : segment.get("revisedText").asString());
        }
        return text.toString();
    }

    /** Texts of the given segment type across a section's body blocks, in order. */
    private static List<String> segments(JsonNode section, String type) {
        List<String> texts = new ArrayList<>();
        for (JsonNode block : section.get("blocks")) {
            for (JsonNode segment : block.get("segments")) {
                if (segment.get("type").asString().equals(type)) {
                    texts.add(segment.get("text").asString());
                }
            }
        }
        return texts;
    }

    private static List<JsonNode> list(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).toList();
    }

    private String upload(HttpClient client, String fileName, String content) throws IOException, InterruptedException {
        String boundary = "----differentic" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                        + "\"\r\nContent-Type: text/markdown\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write(content.getBytes(StandardCharsets.UTF_8));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri("/upload"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).get("fileId").asString();
    }

    private HttpResponse<String> compare(HttpClient client, String json) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri("/compare"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private List<JsonNode> traceRecords() throws IOException {
        List<JsonNode> records = new ArrayList<>();
        try (Stream<Path> files = Files.list(traceProperties.dir().resolve("raw"))) {
            for (Path file : files.sorted().toList()) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    try {
                        records.add(JSON.readTree(line));
                    } catch (RuntimeException torn) {
                        // A torn line from an earlier crashed run is not part of this test.
                    }
                }
            }
        }
        return records;
    }

    private List<JsonNode> comparisonEvents(String comparisonId) throws IOException {
        return traceRecords().stream()
                .filter(r -> r.has("comparison_id") && r.get("comparison_id").asString().equals(comparisonId))
                .toList();
    }

    private List<JsonNode> fileRegistrations(String fileId) throws IOException {
        return traceRecords().stream()
                .filter(r -> r.get("event_type").asString().equals("file_registered"))
                .filter(r -> r.has("file_id") && r.get("file_id").asString().equals(fileId))
                .toList();
    }
}
