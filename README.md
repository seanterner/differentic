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

## Design decisions

### Section matching

Sections are paired by body content first. A similar heading adds a small bonus (0.1 by default), because headings change often. The default is a configured setting: `differentic.matching.heading-bonus` sets how much weight a heading gets compared with the body, so a higher value makes headings count for more. For each original and revised pair, the matcher scores the overlap of distinct words (Jaccard). If that score is below 0.5, it also scores TF-IDF cosine and keeps the higher of the two. A pair needs a body score of at least 0.35 to be a candidate.

Original sections claim targets in order of their best score, and each revised section is used once. Candidates within 0.02 of the best are separated by word-trigram overlap, then by document order. Matching never reads the Ignore settings, so toggling them cannot change which sections pair up. The thresholds live under `differentic.matching.*`.

### Word diff

Each matched section is diffed as one stream of tokens: words, whitespace, punctuation and numbering markers. Joining the tokens gives back the exact source text. Myers is the default and LCS is available. Both run under a work and memory budget, so one very large paragraph cannot stall the server.

If the section-wide diff goes over budget, Histogram aligns the paragraphs and the chosen algorithm runs again on each changed block. A block that still goes over budget shows as one removal and one addition, marked `coarsened`. The comparison always finishes, with less detail only where the input was too big. Ignore options (whitespace, case, punctuation, numbering) mark a change as suppressed instead of dropping it, so the reviewer can see what was hidden.

### API design

Upload and compare are separate steps. A client uploads each file once, then compares by file ID. Changing the algorithm or Ignore settings does not re-upload anything. IDs belong to the browser session that uploaded them.

`POST /compare` returns the whole diff and suits scripts and small files. `POST /comparisons` computes the same result once, keeps it in memory, and returns a summary with the page holding the first change. The client reads other pages through opaque cursors. Paging cut the first-render time by 43% on sparse edits and 52% on dense edits in the [packaged benchmark](docs/large-file-review-performance.md). An identical repeat request reuses the stored result.

Errors use `application/problem+json` (RFC 9457) with a stable `code`, so clients can branch on the code instead of parsing messages.

## Review API and measurements

`POST /compare` returns the full diff. The workspace uses `POST /comparisons` and reads retained pages using the cursors in its response. See the [paged response example](docs/paged-comparison.md) and the [packaged benchmark](docs/large-file-review-performance.md).

Actuator records request duration in `http.server.requests`. The `differentic.stage` timer covers parsing, section matching and word diff. Size distributions cover uploaded bytes, parsed section counts and uncompressed comparison response bytes. Cache counters distinguish matching reuse and completed-result reuse. To inspect the registry on a private management listener, run the packaged jar with `--management.server.port=8081 --management.server.address=127.0.0.1 --management.endpoints.web.exposure.include=health,metrics` and open `/actuator/metrics` on port 8081.

## Trace

The backend appends events to `trace/raw/*.jsonl` under its working directory (`differentic.trace.dir`). It compacts each sealed segment to `trace/parquet/<segment>.parquet` at startup and after rotation. Raw JSONL is never deleted. Query the Parquet output with DuckDB:

```sql
SELECT event_type, count(*) FROM read_parquet('trace/parquet/*.parquet') GROUP BY ALL;
```

A forced rebuild of a segment that already has Parquet first writes `trace/compaction-pending/<segment>.rebuild`. If the rebuild fails, the last good Parquet and the raw JSONL stay as they were and the marker remains, so the next ordinary run (startup, rotation, or the CLI without `--force`) retries the segment and replaces its Parquet atomically. The marker is removed after the replacement is published.
