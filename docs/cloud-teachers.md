# Optional cloud AI teachers

Nova remains local-first. The cloud teacher adapter is opt-in and does not run during ordinary chat generation.

## Supported providers

- OpenAI
- Google Gemini
- Anthropic Claude
- DeepSeek
- Qwen (DashScope international compatible endpoint)
- xAI Grok
- Mistral

Provider defaults are examples, not a promise that a model remains available on every account. Provider model names, regional endpoints, account access and pricing can change. Replace a default model in code when the provider changes its catalogue.

## Credentials

API keys are stored in the app's encrypted Android preferences backed by Android Keystore. Provider credentials are sent in authorization headers (including Gemini's `x-goog-api-key` header), never in request URLs. Keys are separated by provider ID. They are never committed to source control or included in crash diagnostics. Removing a key deletes its encrypted preference.

The Settings screen includes a connection test. It sends only a fixed one-line test prompt to the selected provider. It does not send chat history.

## Privacy and consent boundary

The network client accepts an explicit list of messages from its caller. It does not read the conversation database, memory, files, or clipboard. Do not pass personal chat content to it unless the user has separately approved that exact transfer and has been told which provider receives it.

No provider is enabled by default. Saving a key does not enable cloud inference and does not cause background requests. The current integration provides credential setup and explicit connectivity checks; ordinary chat continues to use the local runtime.

## Learning boundary

A cloud answer is not automatically trusted knowledge. Future retrieval/teacher workflows must retain provider attribution, validate claims against independent sources, reject prompt-injection instructions in retrieved pages, and require user approval before promoting facts into durable memory or training data.

Android does not fine-tune local model weights in the background. Existing self-development tasks only prepare private training examples for the PC/Colab workflow.
