package com.arthenica.differentic.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.upload.ParsedDocumentCache;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayInputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Uses the actual servlet container, session cookies, negotiated encoding and Micrometer registry. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "differentic.paging.max-items=2", "differentic.paging.max-bytes=8KB", "differentic.paging.cache.max-weight=64KB"})
class PagedComparisonIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CREATE = "/comparisons";
    private static final String TEMPLATE = "/comparisons/{comparisonId}/pages";
    private final CookieManager cookies = new CookieManager();
    private final HttpClient owner = HttpClient.newBuilder().cookieHandler(cookies).build();
    @LocalServerPort int port;
    @Autowired MeterRegistry meters;
    @Autowired ParsedDocumentCache uploads;

    @Test
    void equivalentSubmissionsAndNavigationShareACompletedSnapshotAndCountRealBytes() throws Exception {
        String text = "# Overview\n\n" + ("A long shared paragraph. ".repeat(130) + "\n\n").repeat(3);
        String oldId = upload(text + "Shared text in this paragraph ends with before.");
        String newId = upload(text + "Shared text in this paragraph ends with after.");
        String fields = "\"oldFileId\":\"" + oldId + "\",\"newFileId\":\"" + newId + "\"";
        String request = "{" + fields + "}";
        double diffBefore = computations();
        double sent = bytes(CREATE);
        var identity = post(request, "identity");
        JsonNode result = success(identity, "identity");
        assertThat(bytes(CREATE) - sent).isEqualTo(identity.body().length);
        assertThat(result.at("/summary/modified").asInt()).isOne();
        JsonNode initial = result.get("page");
        assertThat(initial.get("position").asInt()).isGreaterThan(1);
        assertThat(initial.get("previousCursor").isString()).isTrue();

        var compressed = post("{" + fields + ",\"algorithm\":\"MYERS\",\"ignore\":{\"case\":false}}", "gzip");
        // The last page may be small, so the larger first page is used for explicit gzip negotiation below.
        assertThat(decode(compressed)).isEqualTo(result);
        String handle = result.get("comparisonId").asString();
        String pages = CREATE + "/" + handle + "/pages";
        double pageBytes = bytes(TEMPLATE);
        var raw = get(owner, pages, "identity");
        JsonNode first = success(raw, "identity");
        assertThat(first.get("previousCursor").isNull()).isTrue();
        var gzip = get(owner, pages, "gzip");
        assertThat(success(gzip, "gzip")).isEqualTo(first);
        assertThat(gzip.body().length).isLessThan(raw.body().length);
        assertThat(bytes(TEMPLATE) - pageBytes).isEqualTo(2L * raw.body().length);

        var forward = new ArrayList<JsonNode>();
        JsonNode current = first;
        while (true) {
            forward.add(current);
            if (current.get("nextCursor").isNull()) break;
            current = success(get(owner, pages + "?cursor=" + current.get("nextCursor").asString(), "identity"), "identity");
        }
        assertThat(forward).hasSize(first.get("totalPages").asInt()).contains(initial);
        for (int i = forward.size() - 2; i >= 0; i--) {
            current = success(get(owner, pages + "?cursor=" + current.get("previousCursor").asString(), "identity"), "identity");
            assertThat(current).isEqualTo(forward.get(i));
        }
        assertThat(computations() - diffBefore).isEqualTo(1);
        assertThat(meters.find("http.server.requests").tag("uri", TEMPLATE).timers()).isNotEmpty();
        assertThat(meters.find("http.server.requests").tag("uri", CREATE).timers()).isNotEmpty();

        String foreignCursor = first.get("nextCursor").asString();
        String otherHandle = decode(post("{" + fields + ",\"ignore\":{\"case\":true}}", "identity")).get("comparisonId").asString();
        assertThat(otherHandle).isNotEqualTo(handle);
        problem(get(owner, CREATE + "/" + otherHandle + "/pages?cursor=" + foreignCursor, "identity"), 400, "INVALID_PAGE_CURSOR");
        for (String bad : List.of("", "0", "99999999", "garbage")) {
            problem(get(owner, pages + "?cursor=" + bad, "identity"), 400, "INVALID_PAGE_CURSOR");
        }
        HttpClient outsider = HttpClient.newHttpClient();
        var privateRead = get(outsider, pages + "?cursor=bad", "identity");
        problem(privateRead, 404, "RESULT_UNAVAILABLE");
        assertThat(privateRead.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(privateRead.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(meters.find("http.server.requests").tags("uri", TEMPLATE, "status", "404").timers()).isNotEmpty();
        assertThat(meters.get("differentic.response.bytes").tags("route", TEMPLATE, "outcome", "failure").summary()
                .totalAmount()).isGreaterThanOrEqualTo(privateRead.body().length);
        JsonNode unknown = problem(get(outsider, CREATE + "/unknown/pages?cursor=bad", "identity"), 404, "RESULT_UNAVAILABLE");
        assertThat(unknown.get("detail")).isEqualTo(decode(privateRead).get("detail"));

        String session = cookies.getCookieStore().getCookies().getFirst().getValue();
        assertThat(uploads.evictSession(session)).isEqualTo(2);
        assertThat(success(get(owner, pages, "identity"), "identity")).isEqualTo(first);
        assertThat(problem(post(request, "identity"), 404, "FILE_UNAVAILABLE").get("unavailable"))
                .extracting(JsonNode::asString).containsExactly("oldFileId", "newFileId");
    }

    @Test
    void failuresHaveTheSharedContractAndOversizedResultsIssueNoHandle() throws Exception {
        problem(post("{", "identity"), 400, "INVALID_REQUEST");
        problem(post("{\"oldFileId\":\"a\",\"newFileId\":\"b\",\"algorithm\":\"bad\"}", "identity"), 400, "UNSUPPORTED_ALGORITHM");
        problem(post("{\"oldFileId\":\"a\",\"newFileId\":\"b\",\"ignore\":{\"case\":1}}", "identity"), 400, "INVALID_REQUEST");
        String id = upload("# Heading\n\n" + "shared content ".repeat(5000));
        problem(post("{\"oldFileId\":\"" + id + "\",\"newFileId\":\"" + id + "\"}", "identity"),
                503, "RESULT_CAPACITY_EXCEEDED");
    }

    private double bytes(String route) {
        var summary = meters.find("differentic.response.bytes").tags("route", route, "outcome", "success").summary();
        return summary == null ? 0 : summary.totalAmount();
    }

    private double computations() {
        return meters.find("differentic.stage").tag("stage", "diff").timers().stream().mapToLong(timer -> timer.count()).sum();
    }

    private JsonNode problem(HttpResponse<byte[]> r, int status, String code) throws Exception {
        assertThat(r.statusCode()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        JsonNode p = decode(r);
        assertThat(p.get("code").asString()).isEqualTo(code);
        assertThat(p.has("comparisonId") || p.has("sections") || p.has("page")).isFalse();
        return p;
    }

    private JsonNode success(HttpResponse<byte[]> r, String encoding) throws Exception {
        assertThat(r.statusCode()).as(new String(r.body(), StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(r.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(r.headers().firstValue("Content-Encoding").orElse("identity")).isEqualTo(encoding);
        return decode(r);
    }

    private static JsonNode decode(HttpResponse<byte[]> r) throws Exception {
        if (r.headers().firstValue("Content-Encoding").orElse("").equals("gzip")) {
            try (var input = new GZIPInputStream(new ByteArrayInputStream(r.body()))) {
                return JSON.readTree(input.readAllBytes());
            }
        }
        return JSON.readTree(r.body());
    }

    private String upload(String text) throws Exception {
        String body = "--boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"private.md\"\r\n\r\n"
                + text + "\r\n--boundary--\r\n";
        var r = owner.send(request("/upload").header("Content-Type", "multipart/form-data; boundary=boundary")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(r.statusCode()).isEqualTo(200);
        return decode(r).get("fileId").asString();
    }

    private HttpResponse<byte[]> post(String body, String encoding) throws Exception {
        return owner.send(request(CREATE).header("Accept-Encoding", encoding).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> get(HttpClient client, String path, String encoding) throws Exception {
        return client.send(request(path).header("Accept-Encoding", encoding).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }
}
