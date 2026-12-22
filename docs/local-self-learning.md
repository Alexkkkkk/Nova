# Nova local self-learning and memory

## What "learning" means in the Android app

Nova has two deliberately separate mechanisms:

1. **Persistent memory (on device):** approved facts are stored in the Room database `nova.db` and retrieved into a bounded system-context block for relevant questions. This changes future responses without modifying model weights.
2. **Weight adaptation (offline LoRA):** the app can export only explicitly liked user/assistant pairs. Fine-tuning runs on a PC or Colab GPU, never silently or continuously on the phone. The resulting model is validated, converted to GGUF, quantized, and imported as a new model.

A memory write is not a neural-network weight update. The UI and diagnostics must preserve this distinction.

## Hybrid memory policy

- `Запомни: ...` / `Remember: ...` is an explicit command and stores a fact immediately after basic safety checks.
- High-confidence preference/goal/project phrases can create a **pending suggestion** (for example, "Я предпочитаю короткие ответы"). A pending suggestion is not included in prompts.
- The user approves or rejects suggestions in Settings -> Самообучение.
- Passwords, API keys, access tokens, private keys, card security data and similar credential-like text are rejected by deterministic filters.
- Exact normalized duplicates are suppressed.
- The user can delete individual facts or clear both approved memory and pending suggestions.
- All memory data remains in the app's local Room database. No memory synchronization or network upload is performed.

The extractor is intentionally conservative and rule-based. It does not claim to understand every sentence and must not silently turn arbitrary chat text into durable facts.

## Retrieval

At generation time, the latest user message is compared with approved memory facts. The retriever selects at most six relevant facts and caps their approximate prompt cost at 180 tokens. Unrelated memories are not injected. Token counts are estimates, not the model tokenizer's exact counts.

## Preparing an approved LoRA dataset

1. In chat, use the thumbs-up action only for answers that are genuinely good training examples.
2. Open Settings -> Самообучение -> Экспорт в Colab.
3. Inspect the exported JSONL before moving it off-device. It contains only user/assistant pairs whose assistant answer has explicit positive feedback.
4. Remove personal, confidential, copyrighted, or otherwise unsuitable content. Approval for a chat response is not a blanket grant to publish its contents.
5. Validate the corpus and run a dry run before training:

   ```bash
   python -m training.validate_corpus approved.jsonl
   python -m training.finetune_qwen --data approved.jsonl \
     --model-dir models/qwen2.5-0.5b --dry-run
   ```

6. Train on a PC/Colab GPU using `training/finetune_qwen.py`, evaluate against a held-out set, and compare quality with the original model. Do not train on the phone or replace the production model automatically.
7. Convert the merged checkpoint to GGUF using the matching llama.cpp conversion tools, quantize it, verify the GGUF metadata and SHA-256, then import it in Nova as a separate model.
8. Keep the original model available for rollback. Promote the adapted model only after human review and regression tests.

## Acceptance checks

- Room migration 4 -> 5 preserves existing conversations, messages and approved memories while adding the pending-candidate table.
- Pending suggestions never enter prompt context before approval.
- Approval writes a durable fact; rejection removes only the candidate.
- Duplicate facts are not added repeatedly.
- Retrieval is relevance-ranked and bounded.
- Export includes only explicitly liked answers.
- Android CI and a manual on-device persistence check pass before release.

## Current limitations

This release implements durable memory and prepares a safer offline fine-tuning path. It does **not** run continuous online gradient updates, does not alter model weights during chat, and does not guarantee that a generated response is factually correct. Human approval and evaluation remain required.
