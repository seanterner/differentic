# Large-file review performance

The baseline used the jar from commit `8816703a`, built with `./gradlew :backend:bootJar` before any application changes. Run `node e2e/review-benchmark.mts full` against that jar or `node e2e/review-benchmark.mts paged` against the updated jar. Set `DIFFERENTIC_JAR` to select a packaged jar. The runner generates all inputs deterministically. Each shape uses five fresh browser sessions, each with two completed uploads, a first Compare, and an immediate identical Compare. The JVM stays running across samples. All comparisons use MYERS with Ignore off. Cold here refers to the input pair and result caches.

Both runs used the same Apple M4 Pro with 64 GiB RAM and macOS 15.7.7. The runner used Temurin 21.0.8, Node 26.13.1, Playwright 1.63.0 and headless Chromium revision 1243 at 1280 × 800 over localhost. Spring defaults include the 5 MiB per-file upload limit and normal trace writing. Server time is the Tomcat access-log request duration in milliseconds. Browser time runs from activating Compare through a rendered result and the following animation frame. The baseline app opens at the document start, so its browser timing excludes any manual scrolling to the first edit. Upload time is excluded in both runs. Chromium Resource Timing reports decoded body, encoded body and transfer size, including its standardized 300-byte header allowance. All timing pairs below are median / nearest-rank p95, in ms. With five samples, p95 is the slowest observation.

## Pre-change packaged app

| Fixture | Bytes per input | Sections / blocks incl. headings | First server | Repeat server | First browser | Repeat browser | Decoded / transferred bytes | Mounted blocks |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Sparse, final paragraph edited | 5,159,861 | 1 / 1,025 | 325 / 540 | 195 / 388 | 611 / 864 | 234 / 427 | 5,340,439 / 5,340,739 | 1,025 |
| Dense, all paragraphs edited | 5,159,861 | 1 / 2,049 | 303 / 562 | 362 / 425 | 942 / 1,214 | 401 / 464 | 10,610,832 / 10,611,132 | 2,049 |
| Headings, final section edited | 3,818 | 48 / 96 | 14 / 41 | 12 / 21 | 44 / 64 | 32 / 48 | 27,547 / 27,847 | 96 |
| Oversized paragraph, final word edited | 352,032 | 1 / 2 | 351 / 357 | 345 / 422 | 384 / 389 | 373 / 453 | 352,805 / 353,105 | 2 |

The baseline sent the full identity-encoded JSON and mounted every logical block. Each repeat reused the upload IDs and produced a fresh comparison ID. The trace recorded median first-run word diff times of 267 ms (sparse), 245 ms (dense), 0.3 ms (headings), and 347 ms (oversized paragraph). The heading pair produced 2,304 scored candidates per computed run.

## Paged workspace

The same runner submitted the same four document pairs with the default 100-item and 128 KiB page limits. The matching cache allowed 128 MiB and the result cache allowed 256 MiB, each with a 30-minute idle timeout. Input sizes and logical section/block counts are in the baseline table. The packaged integration suite also compared the reassembled pages of all four fixtures with their full JSON diffs.

| Fixture | First server | Repeat server | First browser | Repeat browser | First anchored page | Mounted blocks / parts |
|---|---:|---:|---:|---:|---:|---:|
| Sparse | 281 / 498 | 1 / 2 | 349 / 567 | 63 / 64 | 43 of 43 | 1 |
| Dense | 395 / 482 | 1 / 1 | 455 / 544 | 64 / 64 | 1 of 82 | 2 |
| Headings | 19 / 36 | 1 / 1 | 78 / 93 | 64 / 64 | 1 of 1 | 10 |
| Oversized paragraph | 383 / 397 | 1 / 1 | 442 / 462 | 64 / 64 | 4 of 4 | 1 |

The workspace also emits `differentic.review` once it has positioned and painted the anchor. The external browser measurement above observes that completion and waits for the next frame. The table below reports the native measure and body sizes for the initial POST. Decoded sizes were constant per fixture. Gzip and transfer sizes are medians. The transfer column excludes the optional next-page prefetch, which produced 10 additional GETs across the 10 dense submissions.

| Fixture | Native first review, ms | Native repeat review, ms | Decoded JSON bytes | Gzip body bytes | Transferred bytes |
|---|---:|---:|---:|---:|---:|
| Sparse | 316 / 533 | 30 / 31 | 84,964 | 1,183 | 1,483 |
| Dense | 422 / 511 | 30 / 32 | 131,381 | 1,375 | 1,675 |
| Headings | 45 / 59 | 31 / 31 | 34,360 | 2,375 | 2,675 |
| Oversized paragraph | 409 / 429 | 30 / 31 | 92,126 | 877 | 1,177 |

The browser confirmed that the first changed text was visible in all 40 submissions. All 20 repeats reused the first result ID. The trace recorded 20 comparison starts and 20 completions. Separate integration tests changed the algorithm and Ignore settings and verified a fresh redline, a matching-cache hit, and matching evidence under the new comparison ID.

## Remaining costs

- Median first-browser time fell 43% for sparse edits and 52% for dense edits. The dense server median rose from 303 to 395 ms. It still computed the entire diff before publishing its 82-page snapshot. The dense POST includes a small envelope around the bounded page.
- The heading-heavy fixture mounted 10 of 96 blocks and transferred 2,675 bytes. Its first-browser median rose from 44 to 78 ms. A cold comparison still scored and traced all 2,304 section pairs, and the single-page result gained metadata for each section and item.
- The oversized paragraph opened on the fourth page with the final word visible. Its first-browser median rose from 384 to 442 ms. Word diff alone took a median of 373 ms on that input. Splitting the result reduces transfer and rendering work after the diff is complete.
- The repeated synthetic prose compresses particularly well. The decoded body sizes show the reduction from pagination independently of gzip. The timings are local observations from five independent pairs per fixture and cache state.
