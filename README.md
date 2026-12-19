<div align="center">

# PhoneLLMAPI

**Turn an Android phone into a private, on-device LLM API server.**

Native `llama.cpp` · Ollama-first REST API · OpenAI-compatible `/v1` · Material 3 Expressive

[![Latest release](https://img.shields.io/github/v/release/zmxnpquryet-gif/PhoneLLMAPI?style=flat-square&label=release&color=6E56CF)](https://github.com/zmxnpquryet-gif/PhoneLLMAPI/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20%28API%2026%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#requirements)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#tech-stack)
[![Material 3 Expressive](https://img.shields.io/badge/Material%203%20Expressive-1.5.0-FF6D5A?style=flat-square)](#material-3-expressive-ui)
[![llama.cpp](https://img.shields.io/badge/engine-llama.cpp%20master-111827?style=flat-square)](#native-llamacpp-engine)

</div>

**PhoneLLMAPI** (labeled **PocketLLMAPI** on the phone) turns an Android device into a self-hosted, OpenAI- and Ollama-compatible LLM server. It embeds the upstream [`llama.cpp`](https://github.com/ggml-org/llama.cpp) engine natively over JNI, streams GGUF models from Hugging Face straight onto the phone, and serves them to anything on your Wi-Fi on the standard Ollama port **`11434`** — `curl`, the `ollama` CLI, Open WebUI, or any OpenAI SDK.

No cloud. No GPU server. No PC required — just a phone on your LAN.

- **100% on-device inference** — weights, KV cache, and sampling all stay on the phone.
- **One server, two APIs** — Ollama REST/NDJSON first, plus OpenAI `/v1/*` compatibility.
- **Instant smoke test** — a built-in, zero-download diagnostic model lets you verify every endpoint before pulling a real model.
- **Built to survive Doze** — foreground service, watchdog WakeLock, low-latency Wi-Fi lock, mDNS discovery, and battery-optimization exemption.
- **Optional Shizuku Turbo** — doze whitelist, pre-load RAM cleanup (`am kill-all`), and fixed-performance mode when Shizuku is available.
- **Material 3 Expressive 1.5.0 UI** in six languages, with a LAN QR code and copyable client snippets.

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

### Ollama-first API + OpenAI compatibility

- Full Ollama-style endpoint set on port `11434` (see [API Reference](#api-reference)).
- OpenAI-compatible `/v1/models`, `/v1/chat/completions`, `/v1/completions`, and `/v1/embeddings`.
- **Thinking models handled live** — `<think>` blocks are separated from the answer in real time into `message.thinking` (Ollama) or `reasoning_content` (OpenAI).
- **SSE streaming with usage** — pass `"stream_options": {"include_usage": true}` to receive a final usage chunk.
- **Ollama `keep_alive` semantics** — preload a model, keep it loaded, or unload it (empty prompt / messages with `keep_alive: 0`).
- **Model management over HTTP** — `POST /api/pull` downloads a catalog tag or a direct `.gguf` URL; `DELETE /api/delete` removes one.
- **Optional auth & rate limiting** — constant-time comparison for `Authorization: Bearer` and `X-API-Key`, plus a per-client token-bucket limiter with `429` + `Retry-After`.
- **Device guard** — new inference is rejected with `503` when the phone is overheating (default: 45 °C / Android thermal status critical) or low on battery (default: below 15% while not charging).
- **Zero-download diagnostic engine** — `pocketllm-diagnostic:latest` is always installed. It is a deterministic, *simulated* model (not a neural network) that exercises streaming, cancellation, stop sequences, JSON mode, thinking mode, and embeddings before you download a single byte.

### Built to stay alive on Android

- Foreground service (`specialUse` + `dataSync`) with `START_STICKY` and a live status notification carrying **Stop Server** and **Free RAM** actions.
- `PARTIAL_WAKE_LOCK` renewed by a 15-minute watchdog, plus a `WIFI_MODE_FULL_LOW_LATENCY` Wi-Fi lock and a multicast lock for mDNS.
- mDNS advertisement as `_ollama._tcp` and `_pocketllm._tcp` so Ollama-aware clients can find the phone on the LAN.
- Battery-optimization exemption prompt on the Dashboard and in Settings.

### Optional Shizuku Turbo

The app is fully functional without Shizuku; everything below activates only when Shizuku is installed, running, and you grant it. Only a fixed set of shell commands is ever executed.

| Capability | What it does |
|---|---|
| Doze whitelist & Active Standby | `cmd deviceidle whitelist +<package>`, `am set-standby-bucket <package> active` |
| Background AppOps | Allows `RUN_IN_BACKGROUND`, `RUN_ANY_IN_BACKGROUND`, and `WAKE_LOCK` |
| Pre-load RAM reclaim | `am kill-all` before loading a large GGUF, or on demand from the UI / notification |
| Fixed Performance Mode *(experimental)* | `cmd power set-fixed-performance-mode-enabled true`, automatically restored when the server stops |

### Material 3 Expressive UI

- Built with **Material 3 Expressive 1.5.0**: `MaterialExpressiveTheme`, `MotionScheme.expressive()`, `ShortNavigationBar`, `MaterialShapes`, `ContainedLoadingIndicator`, and `LinearWavyProgressIndicator`.
- Android 12+ **Dynamic Color**, with a built-in Electric Cyan & Ultraviolet palette as the fallback.
- Five tabs: **Dashboard** (start/stop, LAN Quick Connect QR, client snippets, telemetry, battery exemption), **Models** (GGUF hub), **Playground** (in-app test chat), **Logs** (live HTTP request log), and **Settings** (network/API/security, tuning, WakeLock, Shizuku).
- **Six languages**: English (default), 한국어, 日本語, 简体中文, 繁體中文, and Español — with Android 13+ per-app language selection and an in-app language picker on Android 8–12.
- Adaptive and monochrome themed launcher icon plus a dedicated status-bar notification icon.

### GGUF Model Hub

- **12 curated mobile GGUF models** from Hugging Face, grouped into Flagship, Recommended, Ultra-Light, and Embedding tiers (see [Model Catalog](#model-catalog)).
- **Resumable downloads** — streams to a `.part` file and resumes with HTTP `Range`; pause, resume, or cancel and delete at any time.
- **Local import** — bring your own `.gguf` via the system file picker (validated against the `GGUF` magic header).
- **Direct URL pulls** — `POST /api/pull` also accepts a direct link to a `.gguf` file.

---

## Architecture

```text
┌──────────────────────────── Android phone ────────────────────────────┐
│  Jetpack Compose UI  ·  Material 3 Expressive  ·  6 languages         │
│                                                                       │
│  core-server    Ktor CIO HTTP server · Ollama & OpenAI routes ·       │
│                 Bearer auth · token-bucket rate limit · request logs  │
│  core-engine    ModelLifecycleManager · InferenceScheduler ·          │
│                 LlamaCppEngine · DiagnosticLocalEngine · RAM advisor  │
│  core-protocol  Ollama / OpenAI DTOs · prompt templates · SSE ·       │
│                 stop sequences · <think> parser · token estimator     │
│  app            Foreground service · WakeLock · CPU topology ·        │
│                 Shizuku Turbo · ModelRepository · Compose screens     │
│                          │ JNI  (pocketllm_jni.cpp)                   │
│          third_party/llama.cpp  (ggml-org/llama.cpp, master)          │
└───────────────────────────────────────────────────────────────────────┘
                               ▲
                  HTTP :11434  │  LAN / localhost
                               ▼
          curl · ollama CLI · OpenAI SDKs · Open WebUI · agents
```

---

## Requirements

- **Android 8.0+ (API 26)**; compiled against API 37, targeting API 36.
- **arm64-v8a** device for the prebuilt release APK. Building with `-PincludeX86=true` also bundles x86_64 (for emulators).
- A **Wi-Fi LAN** shared with your client, or bind to `127.0.0.1` in Settings if only apps on the phone should connect.
- Enough RAM and storage for the model you choose — see the [Model Catalog](#model-catalog).

---

## Quick Start

### 1. Install the app

Grab the latest APK from [**Releases**](https://github.com/zmxnpquryet-gif/PhoneLLMAPI/releases/latest) — for v1.1.1 that is `PhoneLLMAPI-v1.1.1-arm64-release.apk` — and install it on the phone, or sideload with ADB:

```bash
adb install -r PhoneLLMAPI-v1.1.1-arm64-release.apk
```

> Earlier debug builds (`v1.0.0-debug`, `v1.0.1-debug`) are also on the Releases page and ship `app-debug.apk`.

### 2. Start the server

Open **PocketLLMAPI** → **Dashboard** → **Start API Server**. The server listens on `0.0.0.0:11434` by default. The Dashboard shows the LAN URL, a QR code for quick client setup, the current model, and live telemetry.

### 3. Smoke-test from your computer

Replace `192.168.0.10` with the LAN address shown on the Dashboard:

```bash
PHONE=http://192.168.0.10:11434

curl -s "$PHONE/"          # -> Ollama is running
curl -s "$PHONE/health"    # -> JSON health snapshot
curl -s "$PHONE/api/tags"  # -> installed models
```

No model downloaded yet? The generation and embedding endpoints work immediately with the built-in diagnostic model (`stream` defaults to `true`, so pass `false` for a single JSON response):

```bash
curl -s "$PHONE/api/chat" -d '{
  "model": "pocketllm-diagnostic:latest",
  "messages": [{"role": "user", "content": "Hello!"}],
  "stream": false
}'
```

It answers deterministically with `[diagnostic-local] pocketllm-diagnostic:latest is working. You said: "Hello!"` — no GGUF required. This is a pipeline test engine, not a real language model.

### 4. Pull a real model

Pick a model in the app (**Models** tab → Download), or pull a catalog tag over HTTP:

```bash
curl -s "$PHONE/api/pull" -d '{"model": "qwen3.5:2b"}'
```

Then chat with it:

```bash
curl -s "$PHONE/api/chat" -d '{
  "model": "qwen3.5:2b",
  "messages": [{"role": "user", "content": "Explain KV caching in one sentence."}],
  "stream": false
}'
```

### 5. Connect your existing tools

**Ollama CLI**

```bash
OLLAMA_HOST=http://192.168.0.10:11434 ollama run qwen3.5:2b
```

**OpenAI-compatible `curl`** (SSE streaming with final usage chunk)

```bash
curl -s "$PHONE/v1/chat/completions" \
  -H "Content-Type: application/json" \
  -d '{
    "model": "qwen3.5:2b",
    "messages": [{"role": "user", "content": "Hello from my laptop!"}],
    "stream": true,
    "stream_options": {"include_usage": true}
  }'
```

**Python (OpenAI SDK)** — point any OpenAI-compatible client at `http://<phone-ip>:11434/v1`

```python
from openai import OpenAI

# api_key is only enforced when "Require Bearer API Key" is enabled in Settings.
client = OpenAI(base_url="http://192.168.0.10:11434/v1", api_key="sk-pocket-…")
reply = client.chat.completions.create(
    model="qwen3.5:2b",
    messages=[{"role": "user", "content": "Hello from Python!"}],
)
print(reply.choices[0].message.content)
```

### 6. Optional: require an API key

Authentication is **off by default**. Turn on **Settings → Network · API · Security → Require Bearer API Key** to protect every `/api/*` and `/v1/*` route (the `/`, `/health`, and `/v1/health` probes stay open).

A key of the form `sk-pocket-<32 hex characters>` is generated at first launch; copy it or regenerate it in the app. Send it either way:

```bash
curl -H "Authorization: Bearer sk-pocket-…" "$PHONE/api/tags"
curl -H "X-API-Key: sk-pocket-…"            "$PHONE/api/tags"
```

---

## API Reference

### Ollama-compatible endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/` | Liveness — returns `Ollama is running` |
| `HEAD` | `/` | Liveness — `200 OK` |
| `GET` | `/health`, `/v1/health` | JSON health: status, version, loaded model, KV token count, installed models, device-guard state |
| `GET` | `/api/version` | Server version string |
| `GET` | `/api/tags` | Installed models |
| `GET` | `/api/ps` | Currently loaded model, context length, expiry |
| `POST` | `/api/show` | Model metadata (architecture, parameters, context, embedding size, …) |
| `POST` | `/api/generate` | Text generation (streaming NDJSON or single JSON) |
| `POST` | `/api/chat` | Chat completions; thinking extracted to `message.thinking` |
| `POST` | `/api/embed` | Embeddings for a string or batch of strings (`input`) |
| `POST` | `/api/embeddings` | Legacy embeddings (`prompt`) |
| `POST` | `/api/pull` | Download a catalog model by tag or a direct `.gguf` URL |
| `DELETE` | `/api/delete` | Delete an installed model |

### OpenAI-compatible endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/v1/models` | List installed models |
| `GET` | `/v1/models/{id}` | Retrieve one model |
| `POST` | `/v1/chat/completions` | Chat completions; SSE streaming, `stream_options.include_usage`, `reasoning_content` |
| `POST` | `/v1/completions` | Legacy text completions |
| `POST` | `/v1/embeddings` | Embeddings |

Both APIs share the same model list, scheduler, and device guard. Error payloads follow the Ollama or OpenAI error envelope depending on whether the path starts with `/api/` or `/v1/`.

### Status codes

| Code | Meaning |
|---|---|
| `400` | Invalid JSON payload or argument |
| `401` | Missing or invalid API key (only when auth is enabled) |
| `404` | Model not found |
| `429` | Rate limit exceeded, or inference queue is full (`Retry-After` set) |
| `500` | Model failed to load, or unexpected server error |
| `501` | Operation not supported |
| `503` | Device guard active (overheat / low battery), engine busy, or native engine unavailable |
| `504` | Inference queue wait timed out |

---

## Model Catalog

Twelve mobile-ready GGUF builds curated for late 2026. Each entry is tied to a verified Hugging Face artifact and can be pulled by its Ollama-style tag.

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

Plus the always-available `pocketllm-diagnostic:latest` smoke-test engine.

Chat models are callable by tag through `/api/chat`, `/api/generate`, and `/v1/chat/completions`; embedding models through `/api/embed`, `/api/embeddings`, and `/v1/embeddings`.

---

## Configuration & Tuning

All settings live in **Settings** and persist across restarts.

### Defaults

| Setting | Default |
|---|---|
| Bind host | `0.0.0.0` (LAN); `127.0.0.1` available |
| Port | `11434` |
| Require Bearer API key | Off |
| OpenAI `/v1/*` compatibility | On |
| CORS | Allow all origins (`*`) |
| mDNS discovery | On (`_ollama._tcp`, `_pocketllm._tcp`) |
| Rate limit | 120 requests / min per client (`0` = unlimited) |
| Max inference queue | 8 waiting requests |
| Default keep-alive | 5 minutes (`-1` = forever, `0` = unload immediately) |
| Context length | 4,096 tokens |
| KV cache type | `Q8_0` |
| Flash Attention | On (auto-fallback) |
| mmap | On |
| Prefer big cores | On |
| Thermal-adaptive threads | On |
| Overheat guard | On — 45.0 °C battery temperature or Android thermal status *critical* |
| Low-battery guard | On — below 15% while not charging |
| Strong WakeLock | On (15-minute watchdog) |
| Low-latency Wi-Fi lock | On |
| Shizuku Turbo | Off |

### Optimization presets

| Preset | Context | Batch / µBatch | KV cache | Big-core pin |
|---|---|---|---|---|
| **Speed** | 2,048 | 512 / 256 | `Q4_0` | Yes |
| **Balanced** | 4,096 | 512 / 256 | `Q8_0` | Yes |
| **Low RAM** | 2,048 | 256 / 128 | `Q4_0` | No |
| **Quality** | 8,192 | 512 / 256 | `F16` | Yes |

Every preset keeps Flash Attention, mmap, and thermal-adaptive threading enabled. Decode and prefill thread counts can also be set manually.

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

# Unit tests for protocol, engine, and the Ktor integration suite
./gradlew :core-protocol:test :core-engine:test :core-server:test

# ARM64 release APK (R8 minified, resources shrunk) -> app/build/outputs/apk/release/
./gradlew :app:assembleRelease

# Optional: also bundle x86_64 for emulators
./gradlew :app:assembleRelease -PincludeX86=true

# Debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug
```

> If you cloned without submodules, run `git submodule update --init --recursive` before building — the native build reads `third_party/llama.cpp` directly.

### Release signing

Release builds are signed with your keystore when these environment variables (or Gradle properties) are present; otherwise the build falls back to the local debug keystore.

| Environment variable | Gradle property |
|---|---|
| `POCKETLLM_KEYSTORE_PATH` | `pocketllm.keystore.path` |
| `POCKETLLM_KEYSTORE_PASSWORD` | `pocketllm.keystore.password` |
| `POCKETLLM_KEY_ALIAS` | `pocketllm.key.alias` |
| `POCKETLLM_KEY_PASSWORD` | `pocketllm.key.password` |

### Native build highlights

- `BUILD_SHARED_LIBS=ON`, `GGML_BACKEND_DL=ON` — CPU backends are dynamically loaded `ggml-cpu-*.so` modules packaged next to `libpocketllm_jni.so`.
- `GGML_CPU_ALL_VARIANTS=ON`, `GGML_CPU_REPACK=ON` — multi-ISA CPU modules with runtime weight repacking.
- `GGML_OPENMP=OFF`, `GGML_NATIVE=OFF`, `GGML_CPU_KLEIDIAI=OFF`, `GGML_LLAMAFILE=OFF` — predictable NDK builds that do not tune for the build host.
- The `llama.cpp` common/tools/server/examples targets are disabled; the app talks to `llama.h` through its own JNI layer.

---

## Tech Stack

| Layer | Choice |
|---|---|
| Language | Kotlin 2.4.21, Java/Kotlin target 21 |
| UI | Jetpack Compose (BOM 2026.12.00), Material 3 `1.5.0` (Expressive), `graphics-shapes` 1.1.0 |
| HTTP server | Ktor `3.6.3` — CIO engine, ContentNegotiation, CORS, StatusPages |
| Serialization | kotlinx.serialization `1.13.0` |
| Concurrency | kotlinx.coroutines `1.11.0` |
| Networking | OkHttp `5.5.1`, ZXing `3.5.4` (QR codes) |
| Device integration | Shizuku `13.1.5` (optional) |
| Native core | `ggml-org/llama.cpp` master submodule (ggml 1.3.0), JNI + CMake 3.22.1, NDK 27.2.12479018 |
| Build | Gradle 9.3.1, Android Gradle Plugin 9.1.1 |
| Android SDK | `minSdk 26` · `targetSdk 36` · `compileSdk 37` |
| App version | `1.1.1` (versionCode 4) |

---

## Project Structure

```text
PhoneLLMAPI/
├── app/
│   └── src/main/
│       ├── cpp/                  CMakeLists.txt + pocketllm_jni.cpp (llama.cpp JNI bridge)
│       ├── aidl/                 Optional Shizuku Turbo UserService interface
│       ├── kotlin/com/pocketllm/api/
│       │   ├── data/             ModelCatalog, ModelRepository, SettingsRepository
│       │   ├── jni/              NativeLlamaBridge
│       │   ├── service/          LlmServerForegroundService
│       │   ├── shizuku/          ShizukuTurboManager, ShizukuTurboUserService
│       │   ├── system/           CpuTopologyDetector, DeviceHealthMonitor, ExtremeWakeLockManager,
│       │   │                     MdnsServiceAdvertiser, NetworkAddressResolver, SnippetAndQrGenerator
│       │   └── ui/               Compose app shell, theme, Dashboard / Models / Playground / Logs / Settings
│       └── res/                  Strings in en, ko, ja, zh-CN, zh-TW, es + icons
├── core-protocol/                Ollama & OpenAI DTOs, prompt templates, SSE formatter,
│                                 stop-sequence filter, thinking-stream parser, token estimator
├── core-engine/                  ModelLifecycleManager, InferenceScheduler, LlamaCppEngine,
│                                 DiagnosticLocalEngine, RamBudgetAdvisor
├── core-server/                  LlmApiServer, OllamaRoutes, OpenAiCompatRoutes,
│                                 ServerAuthAndRateLimit, RequestLogStore, DeviceGuardProvider
├── third_party/llama.cpp/        ggml-org/llama.cpp (git submodule, master)
└── gradle/                       Version catalog (libs.versions.toml) + wrapper
```

---

## Security Notes

- **The embedded server speaks plain HTTP** (cleartext) on your local network — there is no TLS. Use it on trusted Wi-Fi, or bind to `127.0.0.1` for on-device-only access. Do not expose port `11434` to the internet.
- **Authentication is opt-in.** Enable *Require Bearer API Key* before using the server on a shared network. Keys are compared in constant time, and a failed request gets `401` with `WWW-Authenticate: Bearer realm="pocketllm"`.
- **Inference is fully on-device.** The only outbound network requests the app makes are GGUF downloads from the curated Hugging Face catalog or a direct URL you supply.
- **The diagnostic model is not a real LLM.** It returns deterministic, simulated output and is intended only for testing the API pipeline.

---

## License

No license file is currently included in this repository.
