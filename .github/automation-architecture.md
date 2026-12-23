# Nova automation architecture

This repository uses one primary CI contract and a set of focused automation workflows around it. The workflows are intentionally not collapsed into one giant YAML file: test execution, release signing, issue management, and branch maintenance have different permissions and trust boundaries.

## Primary test contract

`.github/workflows/ci.yml` is the single source of truth for code validation. It runs for pushes to `main`, pull requests targeting `main`, the weekly scheduled check, and manual dispatch.

The five check runs required by PR automation are:

1. `Python tests` — pytest and Python syntax compilation.
2. `Android unit tests, lint and debug APK` — the unified JVM regression suite, lint, debug build, JNI dependency collision check, and build provenance artifacts.
3. `CodeQL security analysis` — CodeQL analysis for Python.
4. `Dependency vulnerability audit` — pip-audit for test and training dependencies.
5. `build` — stable aggregate gate; succeeds only when the four checks above succeed.

Keep the `build` job name stable because branch protection may use it as a required status check. When changing a job name, update the PR auto-merge contract in the same change.

## Release contract

`.github/workflows/release.yml` starts automatic main-branch publishing from the `workflow_run` event only after the `CI` push run for that exact SHA succeeds. This avoids occupying a runner while CI is still running. Manually pushed `v*` tags retain the exact-SHA CI verification path. The workflow verifies that the target commit is reachable from `main`, then builds and publishes a signed APK and checksum. Release signing and publication stay separate from ordinary CI.

## Pull request automation

- `branch-sync.yml` updates eligible same-repository PR branches against `main`; fork and Dependabot branches are not modified.
- `pr-readiness.yml` reports drift, merge conflicts, and check status after CI completion, as well as on PR activity and its schedule. It is advisory and never merges.
- `labeler.yml` labels PRs from changed paths; `auto-assign.yml` optionally assigns the author.
- `dependabot-automerge.yml` waits for all five named CI checks on the exact PR head SHA. It stops if the head changes, a check fails, a manual-only label is present, or protected build/security/native/automation files are touched. GitHub repository rules still apply.
- `branch-hygiene.yml` only prunes branches that are proven merged and not protected or associated with an open PR.

## Diagnostics and maintenance

- `failure-triage.yml` is the central failure/recovery reporter for main-branch automation. It maintains one diagnostic issue per workflow and ignores stale run notifications.
- `ci-auto-retry.yml` retries failed CI/security/release jobs at most once; it does not check out or execute PR code.
- `actions-health.yml` provides a weekly inventory of disabled workflows and recent main-branch failures.
- `codeql.yml` and `dependency-audit.yml` retain standalone weekly/manual runs in addition to their integrated CI jobs.
- `issue-automation.yml`, `stale.yml`, and `ai-repo-manager.yml` handle issue activity and advisory triage; the AI manager does not edit source code or merge PRs.
- `screenshot.yml` is branch-specific; `train.yml` is manual-only. They are not part of the release gate.

## Change discipline

1. Keep code quality, security analysis, and dependency auditing in the primary CI contract.
2. Make release publication depend on the exact commit's green CI result.
3. Update the five-check list in PR auto-merge whenever a required CI job is renamed or added.
4. Keep fork-originated PRs read-only for automation that writes labels, assignments, or branches.
5. Keep release secrets limited to the signing job and preserve human review for sensitive paths.
6. Prefer focused workflows with least-privilege permissions over a single workflow with broad write access.
