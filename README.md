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

The packaged jar serves the React build at `/` and the API on the same origin. It runs as one instance with no application database.
