# Task 02 — Scope LGTM settings to development and check OTLP delivery

**Type** Configuration and runtime verification

## Goal

Keep the development LGTM image aligned with OpenShift and deliver metrics once through OTLP. Eliminate both
packaging warnings while keeping the Prometheus endpoint available.

## What to Do

1. Confirm that the two warnings occur under the Maven `quarkus:build` goal. Compare the production application
   model with the dev model for the `provided` LGTM dependency. Quarkus 4.0.2 lists both properties as build-time
   settings in the `quarkus-observability-devservices` JAR's `META-INF/quarkus-config-doc/quarkus-config-model.json`.
2. Remove just the root `quarkus.observability.lgtm.image-name` and `quarkus.observability.lgtm.force-scraping`
   settings and their now-empty parent nodes. Preserve the test, drift and deployed Langfuse overrides.
3. Use the shared `quarkus-maven-plugin` configuration for the dev process. Quarkus 4.0.2's `dev` goal accepts
   `environmentVariables` and its `build` goal does not. Merge the following into the plugin configuration,
   keeping both Maven profiles' existing `systemProperties`. Check the effective POM under both profiles.

   ```xml
   <environmentVariables>
       <QUARKUS_OBSERVABILITY_LGTM_IMAGE_NAME>docker.io/grafana/otel-lgtm:0.38.1</QUARKUS_OBSERVABILITY_LGTM_IMAGE_NAME>
       <QUARKUS_OBSERVABILITY_LGTM_FORCE_SCRAPING>false</QUARKUS_OBSERVABILITY_LGTM_FORCE_SCRAPING>
   </environmentVariables>
   ```

4. Update the comments beside both image pins to point to each other. Leave the cluster image and OTLP endpoint
   unchanged. Retain both the Micrometer OpenTelemetry bridge and Prometheus registry.
5. Start fresh dev sessions separately with `./mvnw quarkus:dev`, `./mvnw -Pollama quarkus:dev` and
   `./mvnw -Pollama-openai quarkus:dev`. Use the credentials or local models described in the README. Check the
   active profiles and confirm the container belongs to this run. A reused LGTM instance can mask a lost setting.

### Verify each dev session

- Inspect the running container with `podman ps` and `podman inspect`. Confirm the actual image tag is `0.38.1`.
- Use the logged Grafana URL. Check `/api/health`, the Prometheus datasource with UID `prometheus`, and the
  **Parasol Claim Intake** and **Parasol AI** dashboards. Confirm the datasource can answer a query.
- Generate traffic with `GET /api/db/claims` and check that `GET /q/metrics` still returns HTTP 200.
- Through Grafana's `/api/datasources/proxy/uid/prometheus/api/v1` proxy, inspect `/targets` for an app scrape
  job. Check the scrape URLs as well as job names. Other targets can legitimately exist.
- Wait for an export interval and query `jvm_memory_used_bytes{service_name="parasol-app"}` via `/query`.
  Check fresh timestamps and compare series by pool and area. Confirm traffic increases an OTLP-translated
  `http_server_requests_seconds_count` series for the app. Quarkus 4.0.2 uses seconds here, as confirmed
  [in the runtime checks](PLAN.md#task-02--lgtm-configuration-and-otlp-delivery). Check for a second copy under scrape labels.
  Record a sample and the target check together in [PLAN.md](PLAN.md#outcomes).

### Dashboard checks added during verification

Use seconds for both the metric names and the Grafana units. Check that the two dashboards' p50 and p95
queries have finite buckets to work with, including the three timers the framework registers. Cover the
queries, units and bucket defaults in tests.

## Files/Areas

- [application.yml](../../src/main/resources/application.yml), [pom.xml](../../pom.xml) and
  [dependencies.yml](../../src/main/kubernetes/dependencies.yml)
- [Previous LGTM checks](../08-gh277-claim-intake-dashboard/task-01-dev-lgtm-config.md) and
  [CLAUDE.md](../../CLAUDE.md) under Observability, Configuration profiles and OpenShift deployment

## Key Points

Dev Services follow the launch mode. The Ollama profiles use `ollama,prod` and `ollama-openai,prod`, so a
`%dev` block alone would miss both. Keep the settings out of the packaging environment and leave configuration
warnings visible. For launches that bypass Maven, document how to supply the same two environment variables.

## Done When

- [x] The packaging scope and the reason for both warnings are recorded.
- [x] Each dev mode uses the pinned image and provisions both dashboards with a working Prometheus datasource.
- [x] Fresh OTLP metrics arrive without a duplicate scrape, and `/q/metrics` still answers.
- [x] Dev logs have zero unrecognized settings. Task 05 checks the entire Maven lifecycle on both profiles.
