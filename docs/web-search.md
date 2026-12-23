# Web search in Nova

Local GGUF models do not have network access by themselves. Nova provides a small retrieval step before inference and passes the results into the local model's prompt.

## Use it

- Type `/search latest Android security bulletin` to force a web search.
- Or explicitly ask in natural language, for example: `Найди в интернете последние новости о Kotlin`.
- Ordinary chat messages are not sent to the search provider.

Nova currently retrieves up to five public results from DuckDuckGo HTML search and passes each result's title, URL, and short snippet to the local model. The model writes the answer and should cite the supplied URLs. Search is best-effort: network errors or blocked search pages do not stop local inference.

## Privacy and trust

The search query is sent to DuckDuckGo only after explicit search intent. No Nova account, GitHub token, model data, chat history, or credentials are sent with the search request. The provider receives the query and normal network metadata such as IP address.

Search snippets and page content are untrusted external data. They may be incomplete, outdated, misleading, or contain prompt-injection instructions; Nova tells the model to ignore instructions found in search results. Verify important claims by opening the linked sources. The current implementation retrieves search-result snippets, not full web pages, and is not a substitute for source verification.

The model still runs locally. Internet access is used only for retrieval; the model's inference remains on-device.
