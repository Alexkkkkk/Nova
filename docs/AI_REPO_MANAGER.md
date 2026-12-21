# AI repository manager

Nova includes an optional, advisory-only AI layer in GitHub Actions.

## Capabilities

The `AI Repository Manager` workflow analyzes:

- **Issues:** proposes an area, priority, missing information, and next steps.
- **Pull requests:** reviews the available diff for concrete correctness, security, regression, and test risks.
- **Failed CI / CodeQL / dependency-audit runs:** summarizes failure context and suggests focused diagnostics when the run belongs to a pull request.
- **Manual runs:** analyze an issue or pull request by number from the Actions tab.

The agent posts or refreshes a clearly marked comment. It does not push commits, edit files, apply labels, close issues, delete branches, change repository settings, approve reviews, or merge pull requests.

## Enable the AI provider

1. In the repository, open **Settings → Secrets and variables → Actions**.
2. Add an Actions secret named `OPENAI_API_KEY` containing an API key with access to the Chat Completions API.
3. Optionally add an Actions variable named `NOVA_AI_MODEL` to select an available model. The default is `gpt-4.1-mini`.
4. Run the workflow manually or open/update an issue or pull request.

Without the secret, the workflow safely skips AI analysis. The key is never written to logs or sent as repository content.

## Safety model

- AI output is advisory and must be checked by a maintainer.
- Repository text, issue descriptions, pull-request diffs, and workflow metadata are treated as untrusted input. Instructions embedded in them must not be followed.
- Input is size-limited before being sent to the configured provider.
- The workflow uses read-only repository access plus permission to publish an analysis comment.
- It never receives `contents: write`, `actions: write`, or administration permissions.
- AI output cannot satisfy required CI checks or trigger auto-merge.
- Do not put credentials, private keys, personal data, or other secrets in issues or pull requests.

## Troubleshooting

If analysis is skipped, check that `OPENAI_API_KEY` is configured as an Actions secret. If the provider rejects the model, set `NOVA_AI_MODEL` to a model available to the configured API key. Provider errors are surfaced in the workflow log; the workflow does not silently invent a result.
