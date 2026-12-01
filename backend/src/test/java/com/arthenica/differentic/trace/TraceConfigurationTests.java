package com.arthenica.differentic.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "differentic.trace.dir=${java.io.tmpdir}/differentic-trace-config-test-${random.uuid}")
class TraceConfigurationTests {

    record Registered(String name, String contentHash) implements TracePayload {}

    @Autowired
    private TraceRecorder recorder;

    @Autowired
    private JsonlTraceWriter writer;

    @Autowired
    private TraceProperties properties;

    @Test
    void recorderWritesVersionedEventsUnderTheConfiguredRoot() throws IOException {
        recorder.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F1"), new Registered("a.txt", "ab"));
        writer.close();

        List<Path> segments;
        try (Stream<Path> files = Files.list(properties.dir().resolve("raw"))) {
            segments = files.filter(path -> path.toString().endsWith(".jsonl")).toList();
        }
        assertThat(segments).hasSize(1);
        JsonNode record = JsonMapper.builder().build().readTree(Files.readString(segments.getFirst()));
        assertThat(record.get("engine_version").asString()).isEqualTo("0.1.0-SNAPSHOT");
        assertThat(record.get("config_version").asString()).matches("cfg-[0-9a-f]{16}");
        assertThat(record.get("file_id").asString()).isEqualTo("F1");
    }
}
