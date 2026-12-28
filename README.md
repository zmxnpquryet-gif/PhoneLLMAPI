<div align="center">

# PhoneLLMAPI

**Turn an Android phone into a private, on-device LLM API server.**

Native `llama.cpp` · Ollama-first REST API · OpenAI-compatible `/v1` · System One decisions · Vulkan GPU · Material 3 Expressive

[![Latest release](https://img.shields.io/github/v/release/zmxnpquryet-gif/PhoneLLMAPI?style=flat-square&label=release&color=6E56CF)](https://github.com/zmxnpquryet-gif/PhoneLLMAPI/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20%28API%2026%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#requirements)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#tech-stack)
[![Material 3 Expressive](https://img.shields.io/badge/Material%203%20Expressive-1.5.0-FF6D5A?style=flat-square)](#material-3-expressive-ui)
[![llama.cpp](https://img.shields.io/badge/engine-llama.cpp%20master-111827?style=flat-square)](#native-llamacpp-engine)
[![Vulkan](https://img.shields.io/badge/GPU-Vulkan%20with%20CPU%20fallback-AC162C?style=flat-square&logo=vulkan&logoColor=white)](#vulkan-gpu-acceleration)
[![Patreon](https://img.shields.io/badge/Patreon-Support-F96854?style=flat-square&logo=patreon&logoColor=white)](https://www.patreon.com/zmxnpquryet)

<sub><b>English</b> · <a href="README.ko.md">한국어</a></sub>

</div>

**PhoneLLMAPI** turns an Android phone into a self-hosted, OpenAI- and Ollama-compatible LLM server. It embeds the upstream [`llama.cpp`](https://github.com/ggml-org/llama.cpp) engine natively over JNI, streams GGUF models from Hugging Face straight onto the phone, and serves local clients on **`127.0.0.1:11434`**. Remote clients require an authenticated encrypted tunnel.

No cloud. No GPU server. No PC required — just a phone in your pocket.

<div align="center">
  <img src="docs/dashboard.jpg" alt="PhoneLLMAPI landscape dashboard mode showing a loaded model, live system metrics, and live request logs" width="100%" />
  <br/>
  <sub><b>Landscape dashboard mode</b> — loaded model, live system metrics, and the HTTP request log at a glance.</sub>
</div>

- **100% on-device inference** — weights, KV cache, and sampling all stay on the phone.
- **One server, three API surfaces** — Ollama REST/NDJSON first, OpenAI `/v1/*` compatibility, and the **System One** single-pass decision API.
- **GPU when it helps, CPU when it must** — Vulkan GPU offload degrades 64 → 32 → 16 → 8 → CPU layers without failing the load.
- **Instant smoke test** — a built-in, zero-download diagnostic engine lets you verify every endpoint before pulling a real model.
- **Built to survive Doze** — foreground service, watchdog WakeLock, low-latency Wi-Fi lock, an HTTP port watchdog, and battery-optimization exemption.
- **Optional Shizuku Turbo** — doze whitelist, pre-load RAM cleanup (`am kill-all`), and fixed-performance mode when Shizuku is available.
- **Material 3 Expressive and Miuix UI** in six languages, with a local URL QR code, copyable client snippets, and a forced-landscape dashboard mode.

---

## Recent changes

| Version | Highlights |
|---|---|
| **v2.5.2** | Require authenticated local HTTP, rotate existing API keys, bound requests and model downloads, and retire clipboard key copying |
| **v2.5.1** | Choose Material (default) or Miuix in **Settings → Theme** · set a separate style for Settings · keep theme choices across launches |
| **v1.2.5** | Redesigned all five tabs with Material 3 Expressive and Miuix · navigation rail on wide screens · preserved drafts and scroll positions · fewer UI updates during chat and model downloads |
| **v1.2.4** | HTTP **port watchdog** (5 s state monitor, 15 s TCP port probe, 15 s cooldown, in-place rebind without dropping the loaded model) · strict model-ID resolution (no more silent prefix/family fallback; 404 instead) · progressive Vulkan offload 64 → 32 → 16 → 8 → CPU with `GPU ALL` / `GPU 32L` / `CPU` reporting · Ktor idle timeout raised to 3,600 s |
| **v1.2.3** | System One decision requests now report real tok/s (questions per forward pass ÷ inference time) in the dashboard, request log, and notification |
| **v1.2.2** | Responsive landscape dashboard for tablets and foldables (model + metrics on the top row, full-width logs below, 250 dp cap) |
| **v1.2.1** | **Vulkan GPU backend** (`libggml-vulkan.so`) with settings toggle and CPU fallback · System One models rejected on chat/generate endpoints (`400`, `decision_model_chat_unsupported`) · `</think>` preserved when stored as a CONTROL token · landscape clipping fixes |
| **v1.2.0** | **System One decision API** (`/v1/systemone`, `/api/systemone`) and 5 decision models · **Thinking** controls (Ollama `think`, OpenAI `reasoning_effort`, token budgets) · **Tailscale / VPN** detection and IPv6 dual-stack bind · direct **context** tuning · forced **landscape dashboard** · PhoneLLMAPI brand · `am kill-all` warnings |
| **v1.1.1** | Six-language UI, adaptive and monochrome launcher icons, refined copy |

---

## Features

### Native llama.cpp engine

- Upstream **`ggml-org/llama.cpp` master** pinned as a git submodule (`third_party/llama.cpp`) and driven through a purpose-built JNI bridge (`pocketllm_jni.cpp`).
- **Runtime CPU dispatch** — built with `GGML_BACKEND_DL`, `GGML_CPU_ALL_VARIANTS`, and `GGML_CPU_REPACK`, so `ggml-cpu` backend modules are compiled for several ARM64 instruction-set levels (ARMv8.0 up to ARMv9.x with dotprod / i8mm) plus x86_64 variants when built with `-PincludeX86=true`. The best module for the current SoC is loaded at runtime.
- **KV cache options** — `Q8_0`, `Q4_0`, or `F16`, with Flash Attention and automatic multi-stage fallback.
- **KV-cache prefix reuse** (`llama_memory_seq_rm`) to cut time-to-first-token across multi-turn conversations.
- **Heterogeneous CPU awareness** — detects prime / performance / efficiency clusters, sets separate decode and prefill thread budgets, and scales them with thermal headroom.
- **Correct streaming** — UTF-8-boundary-safe token streaming, stop-sequence filtering, and a GBNF JSON grammar for JSON mode.
- **16 KB page-size ready** — `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES` in the native build, with 16 KB-aligned release ELF output for Android 15+ devices.

### Vulkan GPU acceleration

- Ships the ggml Vulkan backend as a dynamically loaded module (`libggml-vulkan.so`), built against pinned Khronos Vulkan-Headers `v1.3.275`.
- Toggle in **Settings → GPU Acceleration (Vulkan)** — **on by default**; applies on the next model load.
- **Progressive offload** — if the full model does not fit in GPU memory or the driver refuses it, the loader retries `64 → 32 → 16 → 8 → CPU` instead of failing, and reports the effective layers as `GPU ALL`, `GPU 32L`, or `CPU`.
- **Automatic fallback** on devices without Vulkan 1.1 (API 29+) or when the Vulkan module cannot be opened — the app still runs on API 26+ on CPU.

### Ollama-first API + OpenAI compatibility

- Full Ollama-style endpoint set on port `11434` (see [API Reference](#api-reference)).
- OpenAI-compatible `/v1/models`, `/v1/chat/completions`, `/v1/completions`, and `/v1/embeddings`.
- **Thinking models handled live** — `<think>` blocks are separated from the answer in real time into `message.thinking` (Ollama) or `reasoning_content` (OpenAI).
- **SSE streaming with usage** — pass `"stream_options": {"include_usage": true}` to receive a final usage chunk.
- **Ollama `keep_alive` semantics** — preload a model, keep it loaded, or unload it (empty prompt / messages with `keep_alive: 0`).
- **Model management over HTTP** — `POST /api/pull` downloads a catalog tag or a Hugging Face HTTPS `resolve` URL for a `.gguf` file; `DELETE /api/delete` removes one.
- **Strict model resolution** — exact ID, `:latest` alias, case-insensitive exact, or exact display name only. `qwen3.5:0.8b` will never silently load `qwen3.5:2b`; an unknown ID returns `404`.
- **API key authentication & rate limiting** — constant-time comparison for `Authorization: Bearer` and `X-API-Key`, plus a per-client token-bucket limiter with `429` + `Retry-After`.
- **Device guard** — new inference is rejected with `503` when the phone is overheating (default: 45 °C / Android thermal status critical) or low on battery (default: below 15% while not charging).
- **Zero-download diagnostic engine** — `pocketllm-diagnostic:latest` is always installed. It is a deterministic, *simulated* model (not a neural network) that exercises streaming, cancellation, stop sequences, JSON mode, thinking mode, embeddings, and System One decisions before you download a single byte.

### System One decision API

System One answers `choice`, `score`, and `noul` (calibrated yes/no probability) questions in a **single forward pass** per question — no autoregressive text generation.

- Endpoints: `POST /v1/systemone` and `POST /api/systemone`.
- Five decision models in the catalog: `d1:3b` (LiquidAI, 16 languages), `julia-1` (144 M encoder, 50+ languages), `vllm-d3-lite` (1 B, 262K context), `laya` (421 M ModernBERT-large), and `lev:4b` (4 B, rubric scoring and calibrated yes/no probability).
- Native scoring paths in JNI: marker-embedding scoring for Laya / Julia-1, next-token logit scoring for LFM2-D1 / vLLM-D3 / lev; any general chat GGUF also works through letter / yes-no logit fallback.
- System One models stay out of the chat path: calling `d1:3b`, `julia-1`, `laya`, `vllm-d3-lite`, or `lev:4b` on `/api/chat`, `/api/generate`, `/v1/chat/completions`, or `/v1/completions` returns `400` (`decision_model_chat_unsupported` in OpenAI format).
- Decision requests log throughput as questions per real inference time, so the dashboard and request log show a meaningful tok/s value.

### Thinking controls

Per-request reasoning controls shared by both APIs and the app defaults:

| Surface | Fields |
|---|---|
| Ollama | `think`: `true` / `false`, `"low"` / `"medium"` / `"high"` / `"max"` / `"off"`, or an integer token budget · `options.thinking_budget` |
| OpenAI | `reasoning_effort`, `enable_thinking`, `think`, `thinking_budget` |
| App | Default Thinking switch, effort chips, budget slider, and direct input in Settings; effort chips in Chat |

The budget is enforced inside the native decode loop. With thinking disabled, the model is prefilled with an empty `<think>​</think>` block (including Gemma 4 `<|channel>thought`) to skip reasoning. If a model does not close its thinking block within `num_predict`, raise `num_predict` or `thinking_budget`.

### Built to stay alive on Android

- Foreground service (`specialUse` + `dataSync`) with `START_STICKY` and a live status notification carrying **Stop Server** and **Free RAM** actions.
- `PARTIAL_WAKE_LOCK` renewed by a 15-minute watchdog, plus a `WIFI_MODE_FULL_LOW_LATENCY` Wi-Fi lock.
- **HTTP server watchdog** — every 5 seconds the service checks server state and every 15 seconds probes the actual TCP port (`127.0.0.1` / `::1` / the bound host). If the listener dies, the Ktor server is rebound in place while the loaded model and inference scheduler stay untouched (15-second cooldown to prevent restart storms).
- **Long-lived idle connections** — the Ktor CIO connection idle timeout is 3,600 seconds, so occasional clients do not mistake a closed keep-alive for a dead server.
- Battery-optimization exemption prompt on the Dashboard and in Settings.

### Optional Shizuku Turbo

The app is fully functional without Shizuku; everything below activates only when Shizuku is installed, running, and you grant it. Only a fixed set of shell commands is ever executed.

| Capability | What it does |
|---|---|
| Doze whitelist & Active Standby | `cmd deviceidle whitelist +<package>`, `am set-standby-bucket <package> active` |
| Background AppOps | Allows `RUN_IN_BACKGROUND`, `RUN_ANY_IN_BACKGROUND`, and `WAKE_LOCK` |
| Pre-load RAM reclaim | `am kill-all` before loading a large GGUF, or on demand from the UI / notification — **kills other apps' background processes**, so Settings and the Dashboard show a warning banner and manual runs ask for confirmation |
| Fixed Performance Mode *(experimental)* | `cmd power set-fixed-performance-mode-enabled true`, automatically restored when the server stops |

### Networking and upgrade notes

- The app serves HTTP only on `127.0.0.1`. For network access, use an authenticated encrypted tunnel with both ends bound to loopback. The tunnel must terminate on the phone. Never publish the HTTP listener to a LAN or the internet.
- The first launch of this build rotates existing API keys and resets legacy LAN, mDNS and wildcard CORS settings. Update clients with the new key from **Settings**. The app displays the key on request and excludes it from copied snippets.
- This change applies to builds from this source revision. Previously released APKs retain their original network settings.

### Material 3 Expressive UI

- Built with **Material 3 Expressive 1.5.0**: `MaterialExpressiveTheme`, `MotionScheme.expressive()`, `ShortNavigationBar`, `MaterialShapes`, `ContainedLoadingIndicator`, and `LinearWavyProgressIndicator`.
- Android 12+ **Dynamic Color**, with a built-in Electric Cyan & Ultraviolet palette as the fallback.
- Use **Home** for server controls, connection details and telemetry, **Models** for GGUF files, **Chat** to test a model, **Logs** for HTTP requests, and **Settings** for server and inference options.
- At 700 dp or wider, navigation moves to the left. Switching tabs preserves list positions and the draft in Chat.
- Choose **Material** (default) or **Miuix** under **Settings → Theme**. To keep Home in Material and use Miuix only in Settings, choose **Miuix** under **Settings screen**. Select **Use app theme** to follow the app again. Changes take effect immediately and persist across launches.
- Confirm numeric settings with the check mark or the keyboard’s Done key. Sliders apply when released.
- Chat displays the first token immediately and batches subsequent bursts into 50 ms updates. Active downloads refresh on screen about every 100 ms. These intervals only affect the UI. API clients still receive the original stream.
- **Forced-landscape dashboard mode** — a distraction-free monitor view with model, system metrics, and live logs; system bars hidden, screen kept awake, exit button and Back to leave. Phones use a two-column layout; tablets and foldables (roughly 760 dp × 520 dp and wider) put model + metrics on one top row with full-width logs underneath.
- **Six languages**: English (default), 한국어, 日本語, 简体中文, 繁體中文, and Español — with Android 13+ per-app language selection and an in-app language picker on Android 8–12.
- Adaptive and monochrome themed launcher icon plus a dedicated status-bar notification icon.

### GGUF Model Hub

- **17 curated mobile GGUF models** from Hugging Face, grouped into Flagship, Recommended, Ultra-Light, Embedding, and System One tiers (see [Model Catalog](#model-catalog)).
- **Resumable downloads** — streams to a `.part` file and resumes with HTTP `Range`; pause, resume, or cancel and delete at any time.
- **Local import** — bring your own `.gguf` via the system file picker (validated against the `GGUF` magic header).
- **Direct URL pulls** — `POST /api/pull` also accepts an HTTPS Hugging Face `resolve` link to a `.gguf` file.
- **Context tuning** — 1K–32K presets, a 512–32768 slider (256-token snap), and a 256–131072 numeric input with Apply in Settings.

---

## Architecture

```text
┌──────────────────────────── Android phone ────────────────────────────┐
│  Jetpack Compose UI  ·  Material 3 Expressive  ·  6 languages         │
│  Home · Models · Chat · Logs · Settings · Landscape mode              │
│                                                                       │
│  core-server    Ktor CIO HTTP server · Ollama, OpenAI & System One    │
│                 routes · Bearer auth · rate limit · request logs      │
│  core-engine    ModelLifecycleManager · InferenceScheduler ·          │
│                 LlamaCppEngine · DiagnosticLocalEngine ·              │
│                 SystemOneDecisionEvaluator · RAM advisor              │
│  core-protocol  Ollama / OpenAI / System One DTOs · prompt templates  │
│                 · SSE · stop sequences · thinking parser · tokens     │
│  app            Foreground service · WakeLock · port watchdog ·       │
│                 CPU topology · Shizuku Turbo · ModelRepository · UI   │
│                          │ JNI  (pocketllm_jni.cpp)                   │
│     third_party/llama.cpp  (ggml-org/llama.cpp, master)               │
│     libggml-cpu-*.so (ISA variants) + libggml-vulkan.so (optional)    │
└───────────────────────────────────────────────────────────────────────┘
                               ▲
                  HTTP :11434  │  localhost / authenticated encrypted tunnel
                               ▼
          curl · OpenAI SDKs · Open WebUI · agents
```

---

## Requirements

- **Android 8.0+ (API 26)**; compiled against API 37, targeting API 36.
- **arm64-v8a** device for the prebuilt release APK. Building with `-PincludeX86=true` also bundles x86_64 (for emulators).
- **Vulkan 1.1 (Android 10 / API 29+)** for GPU acceleration — optional; everything runs on CPU without it.
- For remote access, an authenticated encrypted tunnel to the phone.
- Enough RAM and storage for the model you choose — see the [Model Catalog](#model-catalog).

---

## Quick Start

### 1. Install the app

For a new installation or an update to a release-signed build, download `PhoneLLMAPI-v<version>-arm64-release.apk` from [**Releases**](https://github.com/zmxnpquryet-gif/PhoneLLMAPI/releases). Open the APK on the phone or use ADB in a folder containing only the selected APK.

```bash
adb install -r PhoneLLMAPI-v*-arm64-release.apk
```

> **Upgrading to v2.5.2 from v2.5.1 or earlier?** v2.5.2 starts a new signing identity. Keep copies of your original GGUF files outside the app and note which models you downloaded. Then uninstall the old app, install v2.5.2 and import or download the models again. Uninstalling clears the app’s settings, keys and stored models. Upgrades from v2.5.2 onward use the new signing key.

### 2. Start the server

Open **PhoneLLMAPI** → **Home** → **Start server**. The app listens on `127.0.0.1:11434`.

### 3. Smoke-test the local endpoint

On the phone, or on a client with a secure local forward to the phone’s loopback port, enter the key shown in Settings when prompted.

```bash
PHONE=http://127.0.0.1:11434
read -rs -p "API key: " PHONE_LLM_API_KEY
export PHONE_LLM_API_KEY

curl -s "$PHONE/"          # -> Ollama is running
curl -s "$PHONE/health"    # -> JSON health snapshot
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/tags"  # -> installed models
```

No model downloaded yet? The generation, embedding, and System One endpoints work immediately with the built-in diagnostic model (`stream` defaults to `true`, so pass `false` for a single JSON response):

```bash
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/chat" -d '{
  "model": "pocketllm-diagnostic:latest",
  "messages": [{"role": "user", "content": "Hello!"}],
  "stream": false
}'
```

It answers deterministically with `[diagnostic-local] pocketllm-diagnostic:latest is working. You said: "Hello!"` — no GGUF required. This is a pipeline test engine, not a real language model.

### 4. Pull a real model

Pick a model in the app (**Models** tab → Download), or pull a catalog tag over HTTP:

```bash
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/pull" -d '{"model": "qwen3.5:2b"}'
```

Then chat with it:

```bash
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/chat" -d '{
  "model": "qwen3.5:2b",
  "messages": [{"role": "user", "content": "Explain KV caching in one sentence."}],
  "stream": false
}'
```

### 5. Connect your existing tools

**OpenAI-compatible `curl`** (SSE streaming with final usage chunk)

```bash
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/v1/chat/completions" \
  -H "Content-Type: application/json" \
  -d '{
    "model": "qwen3.5:2b",
    "messages": [{"role": "user", "content": "Hello from my laptop!"}],
    "stream": true,
    "stream_options": {"include_usage": true}
  }'
```

**Python (OpenAI SDK)** — point any OpenAI-compatible client at `http://127.0.0.1:11434/v1`

```python
import os
from openai import OpenAI

client = OpenAI(base_url="http://127.0.0.1:11434/v1", api_key=os.environ["PHONE_LLM_API_KEY"])
reply = client.chat.completions.create(
    model="qwen3.5:2b",
    messages=[{"role": "user", "content": "Hello from Python!"}],
)
print(reply.choices[0].message.content)
```

### 6. Thinking and System One, in one line each

```bash
# Thinking effort (Ollama style) — or reasoning_effort / enable_thinking / thinking_budget on /v1/*
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/chat" -d '{
  "model": "qwen3.5:2b",
  "think": "low",
  "messages": [{"role": "user", "content": "Is 91 prime? Think briefly."}],
  "stream": false
}'

# System One single-pass decision
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/v1/systemone" -H "Content-Type: application/json" -d '{
  "model": "julia-1",
  "state": "The phone battery is at 12% and not charging.",
  "questions": {
    "pause": {
      "type": "noul",
      "instructions": "Should the server pause inference to protect battery?",
      "criteria": {"true": "Pause inference now", "false": "Keep serving requests"}
    }
  }
}'
```

### 7. Authentication and limits

- Send `Authorization: Bearer <key>` or `X-API-Key: <key>`. Only `/` and minimal liveness probes are public. Regenerating the key in **Settings** revokes the old key.
- Body limits are 256 KiB for generation and decisions, 64 KiB for embedding requests, and 8 KiB for model metadata, pull and delete. Larger bodies receive HTTP 413.
- Embedding batches accept 1–32 strings, 8 KiB per item, 32 KiB in total and up to 65,536 output values. Split larger jobs into batches.
- Set `num_ctx` and `num_batch` on the phone. Conflicting request overrides return HTTP 400 before model changes.
- Model transfers run one at a time. The default storage limits are 8 GiB per model and 24 GiB total, with 1 GiB kept free. Only explicit pause preserves a partial download. Pull a catalog tag or use an HTTPS Hugging Face `resolve` URL.

---

## API Reference

### Ollama-compatible endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/` | Liveness — returns `Ollama is running` |
| `HEAD` | `/` | Liveness — `200 OK` |
| `GET` | `/health`, `/v1/health` | Public liveness only. Send a valid key for version, model, cache and device details. |
| `GET` | `/api/version` | Server version string |
| `GET` | `/api/tags` | Installed models |
| `GET` | `/api/ps` | Currently loaded model, context length, expiry |
| `POST` | `/api/show` | Model metadata (architecture, parameters, context, embedding size, …) |
| `POST` | `/api/generate` | Text generation (streaming NDJSON or single JSON) |
| `POST` | `/api/chat` | Chat completions; thinking extracted to `message.thinking` |
| `POST` | `/api/systemone` | System One decisions (`choice`, `score`, `noul`) — alias of `/v1/systemone` |
| `POST` | `/api/embed` | Embeddings for a string or batch of strings (`input`) |
| `POST` | `/api/embeddings` | Legacy embeddings (`prompt`) |
| `POST` | `/api/pull` | Download a catalog model by tag or a Hugging Face HTTPS `resolve` URL for a `.gguf` file |
| `DELETE` | `/api/delete` | Delete an installed model |

### OpenAI-compatible endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/v1/models` | List installed models |
| `GET` | `/v1/models/{id}` | Retrieve one model |
| `POST` | `/v1/chat/completions` | Chat completions; SSE streaming, `stream_options.include_usage`, `reasoning_content` |
| `POST` | `/v1/completions` | Legacy text completions |
| `POST` | `/v1/embeddings` | Embeddings |
| `POST` | `/v1/systemone` | System One decisions (`choice`, `score`, `noul`) |

Both APIs share the same model list, scheduler, thinking controls, and device guard. Error payloads follow the Ollama or OpenAI error envelope depending on whether the path starts with `/api/` or `/v1/`.

### System One request & response shape

```jsonc
// Request — state can be any JSON value; questions is a map of id -> question
{
  "model": "d1:3b",
  "state": { "battery_pct": 12, "charging": false },
  "questions": {
    "route": {
      "type": "choice",
      "instructions": "Pick the best answer path.",
      "criteria": { "local": "Handle on phone", "cloud": "Escalate to remote" }
    },
    "quality": {
      "type": "score",
      "instructions": "Rate the answer quality.",
      "criteria": ["bad", "ok", "good", "great"]
    },
    "pause": {
      "type": "noul",
      "instructions": "Pause inference now?",
      "criteria": { "true": "Pause", "false": "Keep serving" }
    }
  }
}

// Response — per question: choice → choice/probabilities/confidence;
// score → score/legend/probabilities/confidence; noul → noul (0.0–1.0 yes probability)
{
  "model": "d1:3b",
  "answers": {
    "route": { "type": "choice", "choice": "local", "probabilities": { "local": 0.86, "cloud": 0.14 }, "confidence": 0.51 },
    "quality": { "type": "score", "score": 2.37, "legend": { … }, "probabilities": { … }, "confidence": 0.42 },
    "pause": { "type": "noul", "noul": 0.91 }
  },
  "usage": { "input_tokens": 96, "output_tokens": 3 }
}
```

- `choice`: 2+ options, passed as an object (`key → description`) or array of strings.
- `score`: 2–10 ordered levels; `score` is the expected level index (0-based) and `legend` maps keys to labels.
- `noul`: calibrated yes probability in `noul` (0.0–1.0; `lev:4b` folds its 9-level distribution into the same probability); `criteria` may use `true`/`false` or `yes`/`no`.
- `keep_alive` is honored exactly as on the Ollama routes.

### Status codes

| Code | Meaning |
|---|---|
| `400` | Invalid JSON payload or argument, or a System One model called on a chat/completion endpoint |
| `401` | Missing or invalid API key |
| `404` | Model not found (strict ID match; no family fallback) |
| `429` | Rate limit exceeded, or inference queue is full (`Retry-After` set) |
| `500` | Model failed to load, or unexpected server error |
| `501` | Operation not supported |
| `503` | Device guard active (overheat / low battery), engine busy, or native engine unavailable |
| `504` | Inference queue wait timed out |

---

## Model Catalog

Seventeen mobile-ready GGUF builds curated for late 2026. Each entry is tied to a verified Hugging Face artifact and can be pulled by its Ollama-style tag.

### Chat, reasoning & embedding

| Tag | Model | Quant | Download | Min RAM | Context | Type |
|---|---|---|---|---|---|---|
| `qwen3.5:4b` | [Qwen3.5 4B](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF) | UD-Q4_K_XL | 2.91 GB | 4.5 GB | 262,144 | Thinking |
| `gemma4:e2b` | [Gemma 4 E2B IT](https://huggingface.co/unsloth/gemma-4-E2B-it-GGUF) | UD-Q4_K_XL | 3.18 GB | 5.0 GB | 131,072 | Thinking |
| `gemma4:e4b` | [Gemma 4 E4B IT](https://huggingface.co/unsloth/gemma-4-E4B-it-GGUF) | UD-Q4_K_XL | 5.13 GB | 7.5 GB | 131,072 | Thinking |
| `qwen3.5:9b` | [Qwen3.5 9B](https://huggingface.co/unsloth/Qwen3.5-9B-GGUF) | UD-Q4_K_XL | 5.97 GB | 9.0 GB | 262,144 | Thinking |
| `qwen3.5:2b` | [Qwen3.5 2B](https://huggingface.co/unsloth/Qwen3.5-2B-GGUF) | UD-Q4_K_XL | 1.34 GB | 2.5 GB | 262,144 | Thinking |
| `lfm3:1.7b` | [Liquid LFM3 1.7B](https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF) | Q4_K_M | 1.10 GB | 2.0 GB | 262,144 | Thinking |
| `ministral-3:3b` | [Ministral 3 3B Instruct 2512](https://huggingface.co/unsloth/Ministral-3-3B-Instruct-2512-GGUF) | UD-Q4_K_XL | 2.19 GB | 3.5 GB | 262,144 | Chat |
| `granite4.2:3b` | [Granite 4.2 3B](https://huggingface.co/ibm-granite/granite-4.2-3b-GGUF) | Q4_K_M | 2.24 GB | 3.5 GB | 131,072 | Chat |
| `exaone4:1.2b` | [EXAONE 4.0 1.2B](https://huggingface.co/LGAI-EXAONE/EXAONE-4.0-1.2B-GGUF) | Q4_K_M | 0.81 GB | 1.5 GB | 65,536 | Thinking |
| `qwen3.5:0.8b` | [Qwen3.5 0.8B](https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF) | UD-Q4_K_XL | 0.56 GB | 1.2 GB | 262,144 | Thinking |
| `embeddinggemma2` | [EmbeddingGemma 2](https://huggingface.co/ggml-org/embeddinggemma-2-GGUF) | Q8_0 | 0.31 GB | 0.6 GB | 8,192 | Embedding |
| `qwen3-embedding:0.6b` | [Qwen3 Embedding 0.6B](https://huggingface.co/Qwen/Qwen3-Embedding-0.6B-GGUF) | Q8_0 | 0.64 GB | 1.2 GB | 32,768 | Embedding |

### System One decision models

| Tag | Model | Quant | Download | Min RAM | Context | Scoring |
|---|---|---|---|---|---|---|
| `d1:3b` | [LiquidAI d1-3B](https://huggingface.co/LiquidAI/d1-3B-GGUF) | Q4_K_M | 1.67 GB | 2.8 GB | 32,768 | Native LFM2-D1 logits · 16 languages · choice / score / noul |
| `julia-1` | [Julia-1 144M](https://huggingface.co/ggml-org/Julia-1-GGUF) | Q8_0 | 0.17 GB | 0.5 GB | 8,192 | Native marker embeddings · 50+ languages · ultra-low latency |
| `vllm-d3-lite` | [vLLM d3-lite 1B](https://huggingface.co/ggml-org/vllm-d3-lite-GGUF) | Q8_0 | 1.08 GB | 2.0 GB | 262,144 | Native vLLM-D3 logits · calibrated probabilities |
| `laya` | [Laya 421M](https://huggingface.co/ggml-org/Laya-GGUF) | Q8_0 | 0.45 GB | 0.9 GB | 8,192 | Native marker embeddings · ModernBERT-large with temperature scaling |
| `lev:4b` | [lev 4B](https://huggingface.co/ggml-org/lev-GGUF) | Q4_K_M | 3.03 GB | 4.5 GB | 262,144 | Native lev logits · choice / rubric score / calibrated 0–8 noul |

Plus the always-available `pocketllm-diagnostic:latest` smoke-test engine (generation, embeddings, and System One).

Chat models are callable by tag through `/api/chat`, `/api/generate`, and `/v1/chat/completions`; embedding models through `/api/embed`, `/api/embeddings`, and `/v1/embeddings`; System One models through `/v1/systemone` and `/api/systemone` only.

---

## Configuration & Tuning

All settings live in **Settings** and persist across restarts.

### Defaults

| Setting | Default |
|---|---|
| Bind host | `127.0.0.1` only |
| Port | `11434` |
| Require Bearer API key | On |
| OpenAI `/v1/*` compatibility | On |
| CORS | Off |
| mDNS discovery | Off |
| Rate limit | 120 requests / min per client (`0` = unlimited) |
| Max inference queue | 8 waiting requests |
| Default keep-alive | 5 minutes (`-1` = forever, `0` = unload immediately) |
| Context length | 4,096 tokens (1K–32K presets · 512–32768 slider · 256–131072 direct input) |
| KV cache type | `Q8_0` |
| Flash Attention | On (auto-fallback) |
| mmap | On |
| Prefer big cores | On |
| Thermal-adaptive threads | On |
| **GPU acceleration (Vulkan)** | **On** (applies on next model load; CPU fallback automatic) |
| Default Thinking | Off (budget 1,024 tokens when enabled) |
| Overheat guard | On — 45.0 °C battery temperature or Android thermal status *critical* |
| Low-battery guard | On — below 15% while not charging |
| Strong WakeLock | On (15-minute watchdog) |
| Low-latency Wi-Fi lock | On |
| HTTP port watchdog | On (5 s state check · 15 s TCP probe · 15 s rebind cooldown) |
| Shizuku Turbo | Off |

### Optimization presets

| Preset | Context | Batch / µBatch | KV cache | Big-core pin |
|---|---|---|---|---|
| **Speed** | 2,048 | 512 / 256 | `Q4_0` | Yes |
| **Balanced** | 4,096 | 512 / 256 | `Q8_0` | Yes |
| **Low RAM** | 2,048 | 256 / 128 | `Q4_0` | No |
| **Quality** | 8,192 | 512 / 256 | `F16` | Yes |

Every preset keeps Flash Attention, mmap, and thermal-adaptive threading enabled. Context length, decode and prefill thread counts, and thinking defaults can also be set manually.

---

## Build from Source

### Prerequisites

- **JDK 21**
- **Android SDK** with Platform 37 (`compileSdk = 37`)
- **NDK 27.2.12479018** and **CMake 3.22.1** (installed through the SDK Manager)
- Git 2.x with submodule support

The Gradle wrapper pins **Gradle 9.3.1**, **Android Gradle Plugin 9.1.1**, and **Kotlin 2.4.21**.

### Clone, test, build

```bash
git clone --recurse-submodules https://github.com/zmxnpquryet-gif/PhoneLLMAPI.git
cd PhoneLLMAPI

# App, protocol and engine tests plus the Ktor integration suite
./gradlew :app:testDebugUnitTest :core-protocol:test :core-engine:test :core-server:test

# ARM64 release APK (R8 minified, resources shrunk) -> app/build/outputs/apk/release/
./gradlew :app:assembleRelease

# Optional: also bundle x86_64 for emulators
./gradlew :app:assembleRelease -PincludeX86=true

# Debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug
```

> If you cloned without submodules, run `git submodule update --init --recursive` before building — the native build reads `third_party/llama.cpp` directly. The first Vulkan build also downloads Khronos Vulkan-Headers `v1.3.275` (SHA-256 pinned) into the CMake build directory.

### Release signing

Release builds are signed with your keystore when these environment variables (or Gradle properties) are set. Without signing settings the release APK is unsigned. An in-place update needs the same signing key as the installed app.

The official Android signing certificate from v2.5.2 has the SHA-256 fingerprint `bb392b32f956823af0e364be362d6f2e03dd3f0503762e8869939b021a8e2bc7`. Store the keystore and password in separate private backups.

| Environment variable | Gradle property |
|---|---|
| `POCKETLLM_KEYSTORE_PATH` | `pocketllm.keystore.path` |
| `POCKETLLM_KEYSTORE_PASSWORD` | `pocketllm.keystore.password` |
| `POCKETLLM_KEY_ALIAS` | `pocketllm.key.alias` |
| `POCKETLLM_KEY_PASSWORD` | `pocketllm.key.password` |

### Native build highlights

- `BUILD_SHARED_LIBS=ON`, `GGML_BACKEND_DL=ON` — CPU and Vulkan backends are dynamically loaded modules (`ggml-cpu-*.so`, `libggml-vulkan.so`) packaged next to `libpocketllm_jni.so`.
- `GGML_CPU_ALL_VARIANTS=ON`, `GGML_CPU_REPACK=ON` — multi-ISA CPU modules with runtime weight repacking.
- `GGML_VULKAN=ON` — the Vulkan backend links against the API 29 stub and is loaded via `dlopen`, so API 26–28 devices simply stay on CPU.
- `GGML_OPENMP=OFF`, `GGML_NATIVE=OFF`, `GGML_CPU_KLEIDIAI=OFF`, `GGML_LLAMAFILE=OFF` — predictable, hermetic NDK builds that do not tune for the build host.
- The `llama.cpp` common/tools/server/examples targets are disabled; the app talks to `llama.h` through its own JNI layer.

---

## Tech Stack

| Layer | Choice |
|---|---|
| Language | Kotlin 2.4.21, Java/Kotlin target 21 |
| UI | Jetpack Compose (BOM 2026.12.00), Material 3 `1.5.0` (Expressive), Miuix `0.9.4`, `graphics-shapes` 1.1.0 |
| HTTP server | Ktor `3.6.3` — CIO engine, ContentNegotiation, CORS, StatusPages |
| Serialization | kotlinx.serialization `1.13.0` |
| Concurrency | kotlinx.coroutines `1.11.0` |
| Networking | OkHttp `5.5.1`, ZXing `3.5.4` (QR codes) |
| Device integration | Shizuku `13.1.5` (optional) |
| Native core | `ggml-org/llama.cpp` master submodule (llama.cpp 1.2.0-dev / ggml 1.3.0), JNI + CMake 3.22.1, NDK 27.2.12479018, Vulkan-Headers 1.3.275 |
| Build | Gradle 9.3.1, Android Gradle Plugin 9.1.1 |
| Android SDK | `minSdk 26` · `targetSdk 36` · `compileSdk 37` |
| App version | `2.5.2` (versionCode 13) |

---

## Project Structure

```text
PhoneLLMAPI/
├── app/
│   └── src/main/
│       ├── cpp/                  CMakeLists.txt + pocketllm_jni.cpp (llama.cpp JNI bridge, Vulkan loader)
│       ├── aidl/                 Optional Shizuku Turbo UserService interface
│       ├── kotlin/com/pocketllm/api/
│       │   ├── data/             ModelCatalog (17 models), ModelRepository, SettingsRepository
│       │   ├── jni/              NativeLlamaBridge
│       │   ├── service/          LlmServerForegroundService (port watchdog, rebind, notifications)
│       │   ├── shizuku/          ShizukuTurboManager, ShizukuTurboUserService
│       │   ├── system/           CpuTopologyDetector, DeviceHealthMonitor, ExtremeWakeLockManager,
│       │   │                     MdnsServiceAdvertiser, NetworkAddressResolver, SnippetAndQrGenerator
│       │   └── ui/               Compose app shell, theme, Dashboard / Models / Playground / Logs / Settings,
│       │                         LandscapeDashboardModeScreen, AmKillAllWarning
│       └── res/                  Strings in en, ko, ja, zh-CN, zh-TW, es + adaptive/monochrome icons
├── core-protocol/                Ollama / OpenAI / System One DTOs, prompt templates, SSE formatter,
│                                 stop-sequence filter, thinking-stream parser, ThinkingParamParser, token estimator
├── core-engine/                  ModelLifecycleManager, InferenceScheduler, LlamaCppEngine,
│                                 DiagnosticLocalEngine, SystemOneDecisionEvaluator, RamBudgetAdvisor
├── core-server/                  LlmApiServer, OllamaRoutes, OpenAiCompatRoutes, DecisionModelGuard,
│                                 ServerAuthAndRateLimit, RequestLogStore, DeviceGuardProvider
├── third_party/llama.cpp/        ggml-org/llama.cpp (git submodule, master)
└── gradle/                       Version catalog (libs.versions.toml) + wrapper
```

---

## Security Notes

- **Loopback HTTP only.** Use an authenticated encrypted tunnel for remote clients. The app requires an API key for all operations. Keep wildcard CORS disabled unless you trust every browser origin.
- **Inference is fully on-device.** The only outbound network requests the app makes are GGUF downloads from the curated Hugging Face catalog or approved Hugging Face URLs.
- **Shizuku `am kill-all` is powerful.** It terminates other apps' background processes to free RAM for a large model; the app warns before you enable or trigger it.
- **The diagnostic model is not a real LLM.** It returns deterministic, simulated output and is intended only for testing the API pipeline.

---

## Support

PhoneLLMAPI is free and open source. If it puts an old phone to work for you, you can support development on [Patreon](https://www.patreon.com/zmxnpquryet).

[![Support on Patreon](https://img.shields.io/badge/Patreon-Support-F96854?style=flat-square&logo=patreon&logoColor=white)](https://www.patreon.com/zmxnpquryet)

---

## License

No license file is currently included in this repository.
