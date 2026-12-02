# Differentic

Single-screen document comparison. One Gradle build holds a Spring Boot backend (`backend/`) and a React frontend (`frontend/`).

Requirements: JDK 21. Gradle downloads its own Node.js. Running `npm` directly in `frontend/` requires Node 26 or newer.

| Task | Command |
| --- | --- |
| Build and test everything | `./gradlew build` |
| Package the single executable jar | `./gradlew :backend:bootJar` |
| Run the packaged app on port 8080 | `java -jar backend/build/libs/differentic-0.1.0-SNAPSHOT.jar` |
| Run the backend for development on port 8080 | `./gradlew :backend:bootRun` |
| Run the frontend dev server on port 5173, proxying API calls to 8080 | `cd frontend && npm ci && npm run dev` |
| Compact sealed trace segments to Parquet on demand (add `-Pforce` to rebuild) | `./gradlew :backend:compactTrace -PtraceDir=trace` |
| Compact with the packaged jar | `java -cp backend/build/libs/differentic-0.1.0-SNAPSHOT.jar -Dloader.main=com.arthenica.differentic.trace.TraceCompactionMain org.springframework.boot.loader.launch.PropertiesLauncher trace` |
| Run the forced-rebuild retry regression against the packaged compaction CLI | `./gradlew :backend:packagedCompactionTest` |

The packaged jar serves the React build at `/` and the API on the same origin. It runs as one instance with no application database.

## Review API and measurements

`POST /compare` returns the full diff. The workspace uses `POST /comparisons` and reads retained pages using the cursors in its response. See the [paged response example](docs/paged-comparison.md) and the [packaged benchmark](docs/large-file-review-performance.md).

Actuator records request duration in `http.server.requests`. The `differentic.stage` timer covers parsing, section matching and word diff. Size distributions cover uploaded bytes, parsed section counts and uncompressed comparison response bytes. Cache counters distinguish matching reuse and completed-result reuse. To inspect the registry on a private management listener, run the packaged jar with `--management.server.port=8081 --management.server.address=127.0.0.1 --management.endpoints.web.exposure.include=health,metrics` and open `/actuator/metrics` on port 8081.

## Trace

The backend appends events to `trace/raw/*.jsonl` under its working directory (`differentic.trace.dir`). It compacts each sealed segment to `trace/parquet/<segment>.parquet` at startup and after rotation. Raw JSONL is never deleted. Query the Parquet output with DuckDB:

```sql
SELECT event_type, count(*) FROM read_parquet('trace/parquet/*.parquet') GROUP BY ALL;
```

A forced rebuild of a segment that already has Parquet first writes `trace/compaction-pending/<segment>.rebuild`. If the rebuild fails, the last good Parquet and the raw JSONL stay as they were and the marker remains, so the next ordinary run (startup, rotation, or the CLI without `--force`) retries the segment and replaces its Parquet atomically. The marker is removed after the replacement is published.
