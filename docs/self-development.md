# Nova Autonomous Evolution (preview)

Nova's autonomous self-development mode is intentionally privacy-first.

## Enabled policy

- Network access is constrained to connected Wi-Fi. WorkManager also requires charging and a battery that is not low.
- The periodic task is scheduled once per day. Android may defer it according to system battery and background-execution policy.
- The only remote knowledge source currently configured is the public Nova GitHub repository. Its fetched documentation is stored inside the app's private files directory as reference material; it is not automatically promoted into chat memory or injected as instructions.
- The worker prepares a local JSONL training file from user/assistant pairs only when the assistant reply has an explicit positive feedback value.
- Chat history, memory facts, GitHub credentials, source code and generated training files are never uploaded by this worker.

## Training boundary

This Android build does not fine-tune Qwen/LoRA weights on-device. The automatic task prepares a private dataset for the existing PC/Colab training workflow. Training, evaluation and exporting a replacement model remain separate steps. Do not treat dataset preparation as a model-weight update.

## Code changes and data sharing

The worker does not modify source code, execute fetched scripts, create commits, or publish pull requests. GitHub writes and any transfer of personal data remain explicit user actions. Fetched documentation is untrusted input and must not override application policy.

## Local output

Files are written below the app-private `files/self-development/` directory:

- `trusted-nova-repository.txt`
- `approved-training-examples.jsonl`

The JSONL writer uses an atomic replacement where supported. Removing the app clears these files with the app's private data.
