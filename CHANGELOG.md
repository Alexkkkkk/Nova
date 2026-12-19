# Changelog

## v0.8.4 — 2026-12-19

### App diagnostics and UX

- Added an in-app Debug / diagnostics panel with runtime, backend, model, memory and process-PSS information.
- Added a copy-to-clipboard action for reproducible bug reports.
- Added a visible blinking cursor while the assistant response is streaming, including the first empty chunk.
- Clarified that LocalAiEngine is a rule-based fallback stub, not a language model.

### Validation

- Python tests: 81 passed, 4 skipped.
- Python syntax compilation and diff checks passed.
- Android verification runs in GitHub Actions because the release sandbox has no Android SDK.

## v0.8.3 — 2026-12-18

### AI memory research and planning

- Added a budget-aware mixed-precision KV planner with deterministic JSON export and CLI.
- Added asymmetric K/V precision profiles, including KIVI-style configurations where K and V use different bit widths.
- Added head-wise adaptive KV token budgets for calibration-driven eviction planning.
- Added conservative tests for hard memory budgets, precision allocation, token caps, and invalid inputs.
- Documented the research boundary: these are reference policies until native Android kernels and real-device RSS/TTFT/tokens-per-second benchmarks are available.

### Validation

- Python tests: 81 passed, 4 skipped.
- Python syntax compilation passed.
- Android release verification is performed by the tag-triggered GitHub Actions workflow.
