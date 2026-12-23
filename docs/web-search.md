# Web search in Nova

Local GGUF models do not have network access by themselves. Nova automatically performs a web search before every ordinary chat response and passes a small set of results into the local model's prompt.

## Use it

- Just send a normal message. Web search runs automatically; `/search query` remains available as an explicit prefix.
- The local `/run` command is handled separately and is not sent as a web search.

Nova retrieves up to five public results from DuckDuckGo HTML search and passes up to three titles, URLs, and short snippets to the local model. The model writes the answer and should cite the supplied URLs. Search is best-effort: network errors or blocked search pages do not stop local inference. Queries are limited to 240 characters.

## Privacy and trust

Every ordinary chat message is sent as a search query to DuckDuckGo automatically. The provider receives the query and normal network metadata such as IP address. No Nova account, GitHub token, model data, conversation history, or credentials are sent with the search request. Do not send passwords, authentication codes, or other secrets in chat messages.

Search snippets and page content are untrusted external data. They may be incomplete, outdated, misleading, or contain prompt-injection instructions; Nova tells the model to ignore instructions found in search results. Verify important claims by opening the linked sources. The current implementation retrieves search-result snippets, not full web pages, and is not a substitute for source verification.

The model still runs locally. Internet access is used for retrieval before every ordinary chat response; model inference remains on-device.
