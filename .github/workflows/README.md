# GitHub Actions catalogue

This directory contains focused workflows governed by the repository-wide contract in [automation-architecture.md](../automation-architecture.md).

## Core delivery

| Workflow | Trigger | Responsibility | Writes |
|---|---|---|---|
| `ci.yml` | main push, PR to main, weekly, manual | Python, Android, CodeQL, dependency audit, aggregate `build` gate | No |
| `release.yml` | main push, `v*` tag | Verify exact-SHA CI, sign and publish APK | Release assets |
| `codeql.yml` | weekly, manual | Standalone CodeQL scan | Security events |
| `dependency-audit.yml` | weekly, manual | Standalone Python dependency audit | No |

## Pull request operations

| Workflow | Trigger | Responsibility | Writes |
|---|---|---|---|
| `branch-sync.yml` | main push, PR events, every 6h, manual | Safely update same-repository PR branches; never force-push forks | PR branches |
| `pr-readiness.yml` | main push, PR events, every 6h, manual | Advisory readiness and drift report; never merges | PR comments |
| `dependabot-automerge.yml` | PR events | Merge eligible same-repository dependency PRs only after all five exact-SHA CI checks; sensitive paths require human review | PR merge |
| `labeler.yml` | PR events | Add/remove managed labels from changed paths | Labels |
| `auto-assign.yml` | PR opened | Assign same-repository PR author when permitted | Assignees |

## Repository care

| Workflow | Trigger | Responsibility | Writes |
|---|---|---|---|
| `issue-automation.yml` | Issue activity and comments | Issue triage and stale-issue reopening on human activity | Issue comments/state |
| `ai-repo-manager.yml` | Issue/PR events, manual | Optional AI advisory only; no code edits or merges | Advisory comments |
| `stale.yml` | Daily, manual | Mark and close long-inactive issues/PRs | Labels/state |
| `branch-hygiene.yml` | Weekly, closed PR, manual | Audit and prune only proven merged, unprotected branches | Branch deletion |
| `actions-health.yml` | Weekly, manual | Report disabled workflows and latest main failures | Health issue |

## Diagnostics and specialist jobs

| Workflow | Trigger | Responsibility | Writes |
|---|---|---|---|
| `failure-triage.yml` | Completion of tracked workflows | One diagnostic issue per main-branch workflow; closes it after recovery | Issues |
| `ci-auto-retry.yml` | CI/security/release completion | Retry failed jobs once; never checks out PR code | Actions retry |
| `screenshot.yml` | `screenshot/nova-version` push | Build app in emulator and upload screenshots | Artifacts |
| `train.yml` | Manual only | Train model and sync metrics to `live` | `live` branch, artifacts |

## Operating rules

- Every workflow must declare least-privilege top-level `permissions`.
- Every non-trivial job must have a finite `timeout-minutes`.
- Workflows that can overlap must use a meaningful `concurrency.group`; use cancellation only for replaceable work.
- Do not use `pull_request_target` to execute or check out untrusted PR code. PR metadata writers must explicitly skip fork PRs.
- Never put signing credentials in CI, PR, issue, training, or diagnostic jobs. Release secrets belong only in the signing job.
- The required aggregate status check is named exactly `build`. Keep this name stable unless branch protection is updated in coordination.
- PR auto-merge must wait for exactly these five check runs on the current PR head SHA: `Python tests`, `Android unit tests, lint and debug APK`, `CodeQL security analysis`, `Dependency vulnerability audit`, and `build`.
- Keep operational documentation outside `docs/`: that directory is an input to the SFT corpus builder and changes there require regenerating `docs/sft-corpus-manifest.json`.
- Avoid duplicate push/PR validation workflows. New code checks belong in `ci.yml`; specialized workflows should run only for their specific operational purpose.
