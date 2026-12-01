package com.arthenica.differentic.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.fixtures.DocumentFixtures;
import com.arthenica.differentic.trace.TraceProperties;
import com.arthenica.differentic.upload.ParsedDocumentCache;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Upload through the real servlet container, session cookie, cache, and trace writer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UploadIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    ParsedDocumentCache cache;

    @Autowired
    TraceProperties traceProperties;

    @Autowired
    List<HttpSessionListener> sessionListeners;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void uploadRegistersAFileScopedToTheBrowserSession() throws Exception {
        byte[] content = DocumentFixtures.resource("markdown-sections.md");
        HttpResponse<String> response = upload("file", "markdown-sections.md", content);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        String fileId = body.get("fileId").asString();
        assertThat(body.get("fileName").asString()).isEqualTo("markdown-sections.md");
        assertThat(body.get("sectionCount").asInt()).isEqualTo(6);
        assertThat(body.get("warnings")).hasSize(2);

        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).startsWith("JSESSIONID=").containsIgnoringCase("HttpOnly").containsIgnoringCase("SameSite=Lax");
        String sessionId = cookie.substring("JSESSIONID=".length(), cookie.indexOf(';'));
        // The session ID never appears in the response body.
        assertThat(response.body()).doesNotContain(sessionId);

        assertThat(cache.find(sessionId, fileId)).isPresent();
        assertThat(cache.find("another-session", fileId)).isEmpty();

        JsonNode registered = traceEventFor(fileId);
        assertThat(registered.get("event_type").asString()).isEqualTo("file_registered");
        assertThat(registered.has("comparison_id")).isFalse();
        assertThat(registered.get("payload").get("name").asString()).isEqualTo("markdown-sections.md");
        assertThat(registered.get("payload").get("content_hash").asString()).matches("[0-9a-f]{64}");
    }

    @Test
    void servletMultipartLimitReportsFileTooLarge() throws Exception {
        byte[] content = new byte[DocumentFixtures.LIMIT + 1];
        java.util.Arrays.fill(content, (byte) 'a');

        HttpResponse<String> response = upload("file", "big.txt", content);

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("FILE_TOO_LARGE");
    }

    @Test
    void exactlyTheLimitIsAccepted() throws Exception {
        byte[] content = new byte[DocumentFixtures.LIMIT];
        java.util.Arrays.fill(content, (byte) 'a');

        assertThat(upload("file", "limit.txt", content).statusCode()).isEqualTo(200);
    }

    @Test
    void rejectedUploadReturnsProblemWithoutFileId() throws Exception {
        HttpResponse<String> response = upload("file", "report.docx", "PK".getBytes(StandardCharsets.UTF_8));

        assertThat(response.statusCode()).isEqualTo(415);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("code").asString()).isEqualTo("UNSUPPORTED_FORMAT");
        assertThat(body.has("fileId")).isFalse();
    }

    @Test
    void destroyingASessionEvictsItsDocuments() throws Exception {
        HttpResponse<String> response = upload("file", "a.txt", "# A\nbody\n".getBytes(StandardCharsets.UTF_8));
        String fileId = JSON.readTree(response.body()).get("fileId").asString();
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        String sessionId = cookie.substring("JSESSIONID=".length(), cookie.indexOf(';'));
        assertThat(cache.find(sessionId, fileId)).isPresent();

        MockHttpSession session = new MockHttpSession(null, sessionId);
        sessionListeners.forEach(listener -> listener.sessionDestroyed(new HttpSessionEvent(session)));

        assertThat(cache.find(sessionId, fileId)).isEmpty();
    }

    private HttpResponse<String> upload(String partName, String fileName, byte[] content)
            throws IOException, InterruptedException {
        String boundary = "----differentic" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + partName + "\"; filename=\""
                        + fileName + "\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/upload"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode traceEventFor(String fileId) throws IOException {
        Path raw = traceProperties.dir().resolve("raw");
        try (Stream<Path> files = Files.list(raw)) {
            for (Path file : files.toList()) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (line.contains(fileId)) {
                        return JSON.readTree(line);
                    }
                }
            }
        }
        throw new AssertionError("No trace event for " + fileId);
    }
}
