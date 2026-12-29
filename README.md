# Modern QE Platform (Java)

A production-style quality engineering reference repo upgrading a classic **Java + Selenium + Rest Assured** foundation to modern QE practices: **Playwright Java**, **JSON Schema / Contract Validation**, **Parallel JUnit 5**, **Docker**, and **GitHub Actions CI**.

## Architecture

```mermaid
flowchart LR
    PR[Pull Request / Push] --> CI[GitHub Actions CI]
    CI --> API["API & Schema Tests\n(Rest Assured + JSON Schema)"]
    CI --> UI["UI Smoke Tests\n(Playwright Java + Tracing)"]
    API --> REP[Artifacts: Allure Results]
    UI --> TRC[Artifacts: Playwright Traces]
```

## Quick Start

### 1. Run API tests (fast, no browser needed)
```bash
mvn test -Dgroups=api
```

### 2. Install Playwright Chromium (one-time)
```bash
mvn exec:java -e -D exec.mainClass=com.microsoft.playwright.CLI -D exec.args="install chromium"
```

### 3. Run UI smoke tests
```bash
mvn test -Dgroups=ui -Dheadless=true
```

### 4. View a Playwright Trace
```bash
mvn exec:java -e -D exec.mainClass=com.microsoft.playwright.CLI -D exec.args="show-trace target/traces/<trace-file>.zip"
```

### 5. Run everything in Docker
```bash
docker build -t modern-qe-platform-java .
docker run --rm modern-qe-platform-java
```

## Leave Sprint Checklist (Dec 29 – Jan 3)

- [x] **Tue, Dec 29:** Scaffold repo, `pom.xml`, starter API + UI tests, `Dockerfile`, and GitHub Actions workflow
- [ ] **Wed, Dec 30:** Expand Playwright UI smoke suite to 5–8 tests (add cart & checkout flow, role locators)
- [ ] **Thu, Dec 31:** Add API-based login / `storageState` reuse + 1 API mock/interception test + parallel tuning
- [ ] **Fri, Jan 1:** Rest / light read on OpenAPI validation & Testcontainers
- [ ] **Sat, Jan 2:** Expand Rest Assured suite (auth token flow, CRUD lifecycle, schema validation) + verify Docker run
- [ ] **Sun, Jan 3:** Push to GitHub, verify green CI pipeline + trace artifacts, polish README & resume bullets

## Next Roadmap (January Weekends)
- [ ] Testcontainers (PostgreSQL integration test)
- [ ] Continuous performance check (k6 or Gatling)
- [ ] Correlation ID / OpenTelemetry tracing hook
- [ ] AI CI failure triage step
