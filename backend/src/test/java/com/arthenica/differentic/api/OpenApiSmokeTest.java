package com.arthenica.differentic.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import com.arthenica.differentic.upload.UploadErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The generated OpenAPI document describes the routes and the schemas the browser client uses. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiSmokeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SCHEMAS = "#/components/schemas/";

    @LocalServerPort
    int port;

    private JsonNode api;

    @BeforeEach
    void fetch() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        api = JSON.readTree(response.body());
    }

    @Test
    void documentsUploadFullAndPagedRoutes() {
        assertThat(api.get("openapi").asString()).startsWith("3.");
        assertThat(names(api.get("paths"))).containsExactlyInAnyOrder("/upload", "/compare", "/comparisons", "/comparisons/{comparisonId}/pages");
        assertThat(names(api.get("paths").get("/upload"))).containsExactly("post");
        assertThat(names(api.get("paths").get("/compare"))).containsExactly("post");
    }

    @Test
    void uploadTakesOneMultipartFile() {
        JsonNode upload = api.get("paths").get("/upload").get("post");
        JsonNode body = upload.get("requestBody");
        assertThat(body.get("required")).as("requestBody.required").isNotNull();
        assertThat(body.get("required").asBoolean()).isTrue();
        assertThat(names(body.get("content"))).containsExactly("multipart/form-data");
        JsonNode form = resolve(body.get("content").get("multipart/form-data").get("schema"));
        assertThat(form.get("type").asString()).isEqualTo("object");
        assertThat(names(form.get("properties"))).containsExactly("file");
        assertThat(form.get("required")).as("multipart required list").isNotNull();
        assertThat(texts(form.get("required"))).containsExactly("file");
        JsonNode file = resolve(form.get("properties").get("file"));
        assertThat(file.get("type").asString()).isEqualTo("string");
        assertThat(file.get("format").asString()).isEqualTo("binary");
        // The file is not also documented as a query or form parameter.
        assertThat(upload.has("parameters")).isFalse();

        assertThat(names(upload.get("responses"))).containsExactlyInAnyOrder("200", "400", "413", "415", "422");
        assertThat(names(upload.get("responses").get("200").get("content"))).containsExactly("application/json");
        assertThat(ref(upload.get("responses").get("200").get("content").get("application/json")))
                .isEqualTo(SCHEMAS + "UploadResponse");
        assertThat(names(schema("UploadResponse").get("properties")))
                .containsExactlyInAnyOrder("fileId", "fileName", "sectionCount", "warnings");
    }

    /** Each upload error status documents the flat runtime problem and exactly the codes it can carry. */
    @Test
    void uploadProblemsMirrorTheLiveErrors() {
        JsonNode responses = api.get("paths").get("/upload").get("post").get("responses");
        Map<String, Set<String>> documented = new TreeMap<>();
        for (String status : List.of("400", "413", "415", "422")) {
            JsonNode content = responses.get(status).get("content");
            assertThat(names(content)).as(status).containsExactly("application/problem+json");
            JsonNode problem = resolve(content.get("application/problem+json").get("schema"));
            assertThat(problem.get("type").asString()).as(status).isEqualTo("object");
            assertThat(names(problem.get("properties"))).as(status)
                    .containsExactlyInAnyOrder("title", "status", "detail", "code");
            assertThat(texts(problem.get("required"))).as(status)
                    .containsExactlyInAnyOrder("title", "status", "detail", "code");
            JsonNode properties = problem.get("properties");
            assertThat(resolve(properties.get("title")).get("type").asString()).as(status).isEqualTo("string");
            assertThat(resolve(properties.get("status")).get("type").asString()).as(status).isEqualTo("integer");
            assertThat(resolve(properties.get("detail")).get("type").asString()).as(status).isEqualTo("string");
            JsonNode code = resolve(properties.get("code"));
            assertThat(code.get("type").asString()).as(status).isEqualTo("string");
            documented.put(status, new TreeSet<>(texts(code.get("enum"))));
        }

        Map<String, Set<String>> expected = new TreeMap<>();
        for (UploadErrorCode code : UploadErrorCode.values()) {
            expected.computeIfAbsent(String.valueOf(code.status().value()), s -> new TreeSet<>()).add(code.name());
        }
        assertThat(expected).isEqualTo(Map.of(
                "400", Set.of("MISSING_FILE", "MULTIPLE_FILES"),
                "413", Set.of("FILE_TOO_LARGE"),
                "415", Set.of("NOT_MULTIPART", "UNSUPPORTED_FORMAT"),
                "422", Set.of("EMPTY_DOCUMENT", "MALFORMED_DOCUMENT")));
        assertThat(documented).isEqualTo(expected);
        // The framework ProblemDetail (with its type, instance, and properties bag) is not documented.
        assertThat(api.get("components").get("schemas").has("ProblemDetail")).isFalse();
    }

    @Test
    void compareTakesJsonAndReturnsTheUnifiedDiff() {
        JsonNode compare = api.get("paths").get("/compare").get("post");
        assertThat(compare.get("requestBody").get("required").asBoolean()).isTrue();
        assertThat(names(compare.get("requestBody").get("content"))).containsExactly("application/json");
        assertThat(ref(compare.get("requestBody").get("content").get("application/json")))
                .isEqualTo(SCHEMAS + "CompareRequest");

        JsonNode responses = compare.get("responses");
        assertThat(names(responses)).containsExactlyInAnyOrder("200", "400", "404", "415", "500");
        assertThat(ref(responses.get("200").get("content").get("application/json"))).isEqualTo(SCHEMAS + "CompareResponse");
        for (String status : List.of("400", "404", "415", "500")) {
            assertThat(ref(responses.get(status).get("content").get("application/problem+json")))
                    .isEqualTo(SCHEMAS + "ApiProblem");
        }
    }

    @Test
    void pagedResultSchemasAndProblems() {
        JsonNode create = api.at("/paths/~1comparisons/post");
        assertThat(ref(create.at("/requestBody/content/application~1json"))).isEqualTo(SCHEMAS + "CompareRequest");
        JsonNode responses = create.get("responses");
        assertThat(names(responses)).containsExactlyInAnyOrder("200", "400", "404", "415", "500", "503");
        assertThat(ref(responses.at("/200/content/application~1json"))).isEqualTo(SCHEMAS + "PagedComparison");
        for (String status : List.of("400", "404", "415", "500")) {
            assertThat(ref(responses.get(status).at("/content/application~1problem+json"))).isEqualTo(SCHEMAS + "ApiProblem");
        }
        assertThat(responses.at("/503/description").asString()).contains("RESULT_CAPACITY_EXCEEDED");
        assertThat(ref(responses.at("/503/content/application~1problem+json"))).isEqualTo(SCHEMAS + "PageProblem");
        assertThat(names(schema("PagedComparison").get("properties"))).containsExactlyInAnyOrder(
                "comparisonId", "oldFileId", "newFileId", "algorithm", "ignore", "summary", "firstChange", "page");
        assertThat(names(schema("ReviewSummary").get("properties"))).containsExactlyInAnyOrder(
                "modified", "added", "removed", "moved", "ignored", "coarsened");
        assertThat(names(schema("ReviewAnchor").get("properties"))).containsExactlyInAnyOrder("sectionId", "blockId", "partIndex");

        JsonNode read = api.at("/paths/~1comparisons~1{comparisonId}~1pages/get");
        assertThat(read.get("parameters")).anyMatch(p -> p.get("name").asString().equals("cursor")
                && p.get("in").asString().equals("query") && !p.path("required").asBoolean(false));
        assertThat(ref(read.at("/responses/200/content/application~1json"))).isEqualTo(SCHEMAS + "ComparisonPage");
        assertThat(names(read.get("responses"))).containsExactlyInAnyOrder("200", "400", "404");
        assertThat(read.at("/responses/400/description").asString()).contains("INVALID_PAGE_CURSOR");
        assertThat(read.at("/responses/404/description").asString()).contains("RESULT_UNAVAILABLE");
        assertThat(texts(schema("PageProblem").at("/properties/code/enum"))).containsExactlyInAnyOrder(
                "INVALID_PAGE_CURSOR", "RESULT_UNAVAILABLE", "RESULT_CAPACITY_EXCEEDED");
        assertThat(texts(schema("ComparisonPage").get("required"))).containsExactlyInAnyOrder(
                "position", "totalPages", "previousCursor", "nextCursor", "sections");
        assertThat(names(schema("ComparisonPage").get("properties"))).containsExactlyInAnyOrder(
                "position", "totalPages", "previousCursor", "nextCursor", "sections");
        assertThat(names(schema("PageSection").get("properties"))).contains(
                "continuedBefore", "continuedAfter", "items", "label", "id", "change");
        assertThat(names(schema("PageItem").get("properties"))).contains("id", "partIndex", "lastPart", "segments");
        assertThat(names(schema("PageSegment").get("properties"))).containsExactlyInAnyOrder(
                "index", "type", "text", "originalText", "revisedText", "ignored");
    }

    @Test
    void compareRequestSchema() {
        JsonNode request = schema("CompareRequest");
        assertThat(names(request.get("properties")))
                .containsExactlyInAnyOrder("oldFileId", "newFileId", "algorithm", "ignore");
        assertThat(texts(request.get("required"))).containsExactlyInAnyOrder("oldFileId", "newFileId");
        assertThat(texts(request.get("properties").get("algorithm").get("enum"))).containsExactly("MYERS", "LCS");
        assertThat(request.get("properties").get("algorithm").get("default").asString()).isEqualTo("MYERS");
        assertThat(ref(request.get("properties").get("ignore"))).isEqualTo(SCHEMAS + "IgnoreOptions");
        assertThat(request.get("properties").get("ignore").has("type")).isFalse();

        JsonNode ignore = schema("IgnoreOptions");
        assertThat(names(ignore.get("properties")))
                .containsExactlyInAnyOrder("whitespace", "case", "punctuation", "numbering");
        ignore.get("properties").forEach(p -> assertThat(p.get("type").asString()).isEqualTo("boolean"));
    }

    @Test
    void unifiedResultSchemas() {
        JsonNode response = schema("CompareResponse");
        assertThat(names(response.get("properties")))
                .containsExactlyInAnyOrder("comparisonId", "oldFileId", "newFileId", "algorithm", "ignore", "sections");
        assertThat(texts(response.get("required")))
                .containsExactlyInAnyOrder("comparisonId", "oldFileId", "newFileId", "algorithm", "ignore", "sections");
        assertThat(ref(response.get("properties").get("sections").get("items"))).isEqualTo(SCHEMAS + "UnifiedSection");

        JsonNode section = schema("UnifiedSection");
        assertThat(names(section.get("properties"))).containsExactlyInAnyOrder(
                "id", "change", "moved", "diffMode",
                "originalSectionId", "originalIndex", "originalLevel",
                "revisedSectionId", "revisedIndex", "revisedLevel",
                "heading", "blocks");
        assertThat(texts(section.get("properties").get("change").get("enum")))
                .containsExactly("UNCHANGED", "MODIFIED", "ADDED", "REMOVED");
        assertThat(texts(section.get("properties").get("diffMode").get("enum")))
                .containsExactly("WORD", "PARAGRAPH_ALIGNED", "WHOLE_SECTION");
        assertThat(ref(section.get("properties").get("heading"))).isEqualTo(SCHEMAS + "UnifiedBlock");
        assertThat(ref(section.get("properties").get("blocks").get("items"))).isEqualTo(SCHEMAS + "UnifiedBlock");

        JsonNode block = schema("UnifiedBlock");
        assertThat(names(block.get("properties"))).containsExactlyInAnyOrder(
                "id", "kind", "change", "originalParagraphId", "revisedParagraphId", "coarsened", "segments");
        assertThat(ref(block.get("properties").get("segments").get("items"))).isEqualTo(SCHEMAS + "DiffSegment");

        JsonNode segment = schema("DiffSegment");
        assertThat(names(segment.get("properties")))
                .containsExactlyInAnyOrder("type", "text", "originalText", "revisedText", "ignored");
        assertThat(texts(segment.get("properties").get("type").get("enum")))
                .containsExactly("EQUAL", "REMOVED", "ADDED", "SUPPRESSED");
        assertThat(texts(segment.get("properties").get("ignored").get("items").get("enum")))
                .containsExactly("WHITESPACE", "CASE", "PUNCTUATION", "NUMBERING");
    }

    @Test
    void problemSchemaCarriesTheRecoveryFields() {
        JsonNode problem = schema("ApiProblem");
        assertThat(names(problem.get("properties")))
                .contains("title", "status", "detail", "code", "unavailable", "comparisonId");
        assertThat(texts(problem.get("properties").get("unavailable").get("items").get("enum")))
                .containsExactly("oldFileId", "newFileId");
        assertThat(texts(problem.get("properties").get("code").get("enum"))).containsExactlyInAnyOrder(
                "INVALID_REQUEST", "UNSUPPORTED_ALGORITHM", "FILE_UNAVAILABLE", "NOT_JSON", "COMPARISON_FAILED");
    }

    private JsonNode schema(String name) {
        JsonNode schema = api.get("components").get("schemas").get(name);
        assertThat(schema).as("schema %s", name).isNotNull();
        return schema;
    }

    /** Follows a local {@code $ref} to its component schema; any other node is returned as is. */
    private JsonNode resolve(JsonNode node) {
        assertThat(node).isNotNull();
        if (!node.has("$ref")) {
            return node;
        }
        String ref = node.get("$ref").asString();
        assertThat(ref).startsWith(SCHEMAS);
        return resolve(schema(ref.substring(SCHEMAS.length())));
    }

    private static String ref(JsonNode node) {
        JsonNode target = node.has("schema") ? node.get("schema") : node;
        return target.get("$ref").asString();
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.propertyNames().forEach(names::add);
        return names;
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asString()));
        return values;
    }
}
