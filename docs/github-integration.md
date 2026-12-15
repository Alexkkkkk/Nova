# GitHub integration in Nova

Nova can connect to a GitHub account with a user-provided fine-grained personal access token and create or update one file per commit. The app calls `api.github.com` directly; the token and code are not sent to Nova's LLM provider or an intermediary service.

## Create a least-privilege token

1. In GitHub, create a **fine-grained personal access token**.
2. Restrict repository access to only the repository Nova should write to.
3. Grant repository permission **Contents: Read and write** — write is required because Nova creates commits on your behalf. Do not grant administration, workflow, or organization permissions for this feature.
4. Set an expiration date where practical. If using an organization repository, complete any required organization approval.
5. In Nova open **Settings (gear) → GitHub · подключить и отправить код**, paste the token, and choose **Проверить и подключить**. Nova verifies it with `GET /user` and saves it only after successful validation.

The token is stored using Android `EncryptedSharedPreferences` backed by an Android Keystore master key. It is never written into source files, chat messages, commit contents, or logs. Use **Отключить и удалить токен с устройства** to remove it from Nova. Revoking a token on GitHub also invalidates Nova's saved copy.

## Create or update a file

Enter:

- repository in `owner/repo` form;
- optional branch (if blank, the repository's default branch is used);
- relative file path such as `src/Main.kt`;
- commit message;
- complete file contents.

The editor also offers **Вставить последний ответ Nova в редактор**. If that answer contains exactly one fenced Markdown code block, Nova extracts its contents; otherwise it inserts the full answer. Review and edit the resulting file before committing.

Nova shows a confirmation summary before sending. It creates the file if absent or uses its current blob SHA when updating an existing file, then submits a single commit through GitHub's **Create or update file contents** API. File content is UTF-8, with a Nova-side limit of 1 MiB. GitHub may apply additional repository or branch protection rules, and the user must have write access.

This feature does not create repositories, open pull requests, browse or download repository files, or push multi-file commits. It sends the complete contents of one path. The user should review repository, branch, path, commit message, and code before confirming. Branch protections may reject direct writes; use an allowed branch or an external review workflow in that case.
