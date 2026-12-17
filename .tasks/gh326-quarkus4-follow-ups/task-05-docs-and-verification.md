# Task 05 — Reconcile documentation and verify both complete builds

**Type** Documentation and final verification

## Goal

Provide reproducible evidence for every checkbox in [#326](https://github.com/edeandrea/non-deterministic-no-problem/issues/326).
Check the final tree with both Java 25 builds, including packaging.

## What to Do

### Review the documentation

- In [CLAUDE.md](../../CLAUDE.md), reconcile Testing, the zero-unrecognized-keys invariant, Configuration profiles,
  OpenShift deployment, Observability and Agentic gotchas with the results of tasks 01–04. Explain the two
  Playwright causes, the `@UiPlaywright` workaround, where the LGTM settings apply and which agentic constraints remain.
- Check [README.md](../../README.md), [docs](../../docs), configuration comments, Javadoc and build instructions.
  Update affected statements, including the cross-reference beside the OpenShift image. Leave historical
  investigation results in older task directories intact.
- Confirm the local upstream issue draft still matches the evidence. Keep any
  follow-up to #326 separate from the report to Quarkus Playwright.

### Verify the complete Maven lifecycle

Confirm `./mvnw -version` reports Java 25. Make the models from the [CI workflow](../../.github/workflows/simple-build-test.yml)
available to the appropriate Ollama provider. Use the CI placeholder keys in the verification shell so
`-Pollama-openai` can initialize the OpenAI client against local Ollama. Run from the application root in Bash or Zsh.
Use local Ollama on `localhost:11434`. Disable its Dev Service only for the native profile, as CI does.
Keep both exit statuses and collect the test reports and video evidence before the next clean build.

```bash
logs=$(mktemp -d "${TMPDIR:-/tmp}/gh326.XXXXXXXX")
export OPENAI_API_KEY=change-me COHERE_API_KEY=change-me GEMINI_API_KEY=change-me
set -o pipefail
for profile in ollama ollama-openai; do
  mkdir -p "$logs/$profile"
  if [[ "$profile" == ollama ]]; then
    export QUARKUS_LANGCHAIN4J_OLLAMA_DEVSERVICES_ENABLED=false
  else
    unset QUARKUS_LANGCHAIN4J_OLLAMA_DEVSERVICES_ENABLED
  fi
  ./mvnw -B clean verify -P"$profile" 2>&1 | tee "$logs/$profile.log"
  result=$?
  printf '%s=%s\n' "$profile" "$result" | tee -a "$logs/status"
  for folder in surefire-reports failsafe-reports playwright; do
    if [[ -d "target/$folder" ]]; then
      cp -R "target/$folder" "$logs/$profile/" || exit 2
    fi
  done
done
printf 'logs=%s\n' "$logs"
```

Inspect the full logs, including the `quarkus:build` goal. Use line numbers to retain the order of events.

```bash
grep -inE 'Unrecognized configuration (key|property)' "$logs"/*.log
grep -nE '(Running|-- in) org\.parasol\.ui\.|powered by Quarkus|parasol-app stopped|:build \(|BUILD (SUCCESS|FAILURE)' "$logs"/*.log
```

The first search should have zero matches in each complete log. The second should show both builds reaching
packaging and succeeding. Account for the previous profile shutting down as the first UI class begins.
After the UI boot, the app must stay up through all five class summaries. Check for unexpected skips, failures,
errors or extra launches outside the UI group. Investigate any warning regardless of which extension owns it.

### Record and link the evidence

Update [PLAN.md](PLAN.md#outcomes) with the revision, date, commands, test totals, boot and warning counts, LGTM
checks, external reproducer results and agentic findings. Include any limitations or failures explicitly.
Prepare a short local comment for #326 under Outcomes with links to the verification record and any matching
CI jobs. Use a commit permalink when available. Keep drafts local until publication is authorized.

## Files/Areas

The current documentation, [task checklist](PLAN.md#task-plan), full verification logs and relevant CI jobs.

## Key Points

A successful Maven exit can coexist with either regression. Retain the one-boot check and both warning
spellings. The conditional WireMock and Flow BOM work remains in [#286](https://github.com/edeandrea/non-deterministic-no-problem/issues/286).

## Done When

- [x] Both Java 25 `clean verify` commands succeed and both logs include packaging.
- [x] Both logs have zero unrecognized configuration keys or properties.
- [x] All five UI classes pass on one boot per profile, including `RoundcubeClaimIntakeE2ETests`.
- [x] The record includes dev-mode metric delivery, Flow versions and results, and agentic findings.
- [x] Current documentation is accurate and the local #326 follow-up links to the evidence.

See the [full verification record](PLAN.md#task-05--full-builds).
