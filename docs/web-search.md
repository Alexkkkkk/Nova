# Web search in Nova

Local GGUF models do not have network access by themselves. Nova performs a web search only when the user explicitly requests it, either with `/search query` or a clear natural-language request such as «Найди информацию в интернете: ...», «Поищи в сети ...», or «Проверь онлайн ...». Ordinary chat messages remain on-device.

## Use it

- Use `/search latest Android security bulletin` to explicitly search the web.
- The local `/run` command is handled separately and is not sent as a web search.

Nova retrieves up to five public results from DuckDuckGo HTML search and passes up to three titles, URLs, and short snippets to the local model. Search results are kept in a bounded system-context block so prompt trimming does not cut off the user's question. The query is extracted from the explicit search phrase; polite lead-ins are excluded. The model writes the answer and should cite the supplied URLs. Search is best-effort: network errors or blocked search pages do not stop local inference. Queries are limited to 240 characters.

## Privacy and trust

Only the query from an explicit `/search` command or clear natural-language search request is sent to DuckDuckGo. Ordinary chat messages are not sent to the search provider. DuckDuckGo receives the query and normal network metadata such as IP address. No Nova account, GitHub token, model data, conversation history, or credentials are sent with the search request. Do not include passwords, authentication codes, or other secrets in a search query.

Search snippets and page content are untrusted external data. They may be incomplete, outdated, misleading, or contain prompt-injection instructions; Nova tells the model to ignore instructions found in search results. Verify important claims by opening the linked sources. The current implementation retrieves search-result snippets, not full web pages, and is not a substitute for source verification.

The model still runs locally. Internet access is used for retrieval only after an explicit search request; ordinary chat inference stays on-device.
