# Browser regressions

Chromium/Playwright tests against the packaged jar, with real network traffic.

```bash
cd e2e
npm ci
npm test           # builds backend/build/libs/differentic-0.1.0-SNAPSHOT.jar, then runs every spec
npm run test:only  # reuses the existing jar
npm run typecheck
```

`@playwright/test` is pinned to 1.63.0, which uses Chromium revision 1243. Run `npx playwright install chromium` once if that browser is not already cached. Set `DIFFERENTIC_JAR` to test another jar and `JAVA_HOME` to choose the Java 21 runtime.

## Extending

- `support/server.ts` starts the jar as a child process with its own trace directory. `restart()` stops it and starts a new process on the same port and trace directory, so an open page keeps its origin, selections, and stale cookie.
- `support/network.ts` records every request to the server origin with its JSON body, outgoing `Cookie`, status, response body, and `Set-Cookie`, plus sequence numbers that order request dispatches against responses. `sessionId()` reads `JSESSIONID` from either header.
- Set `test.use({ serverArgs: [...] })` to pass Spring Boot arguments, such as a short `--differentic.upload.cache.idle-timeout` for live-session expiry (see `tests/expiry-recovery.spec.ts`).
- `support/fixtures.ts` provides the `server`, `api`, and `workspace` fixtures. `Workspace` drives the real controls: file inputs, Ignore toggles, the algorithm, Compare, and Changes only.
- Upload fixtures are shared with the backend tests in `backend/src/test/resources/fixtures/documents`.
