<div align="center">

# PhoneLLMAPI

**안드로이드 폰을 사적인 온디바이스 LLM API 서버로.**

네이티브 `llama.cpp` · Ollama 우선 REST API · OpenAI 호환 `/v1` · System One 결정 API · Vulkan GPU · Material 3 Expressive

[![Latest release](https://img.shields.io/github/v/release/zmxnpquryet-gif/PhoneLLMAPI?style=flat-square&label=release&color=6E56CF)](https://github.com/zmxnpquryet-gif/PhoneLLMAPI/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20%28API%2026%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#요구-사항)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#기술-스택)
[![Material 3 Expressive](https://img.shields.io/badge/Material%203%20Expressive-1.5.0-FF6D5A?style=flat-square)](#ui)
[![llama.cpp](https://img.shields.io/badge/engine-llama.cpp%20master-111827?style=flat-square)](#네이티브-llamacpp-엔진)
[![Vulkan](https://img.shields.io/badge/GPU-Vulkan%20with%20CPU%20fallback-AC162C?style=flat-square&logo=vulkan&logoColor=white)](#vulkan-gpu-가속)
[![Patreon](https://img.shields.io/badge/Patreon-Support-F96854?style=flat-square&logo=patreon&logoColor=white)](https://www.patreon.com/zmxnpquryet)

<sub><a href="README.md">English</a> · <b>한국어</b></sub>

</div>

**PhoneLLMAPI**는 안드로이드 폰을 자체 호스팅 Ollama·OpenAI 호환 LLM 서버로 바꿔 주는 Kotlin 앱입니다. 업스트림 [`llama.cpp`](https://github.com/ggml-org/llama.cpp) master를 JNI로 직접 품고, Hugging Face의 GGUF 모델을 폰에 바로 내려받아 표준 Ollama 포트 **`11434`** 로 서빙합니다. 원격 클라이언트에는 인증된 암호화 터널이 필요합니다.

<div align="center">
  <img src="docs/dashboard.jpg" alt="PhoneLLMAPI 가로 대시보드 모드 — 로드된 모델, 실시간 시스템 지표, 실시간 요청 로그" width="100%" />
  <br/>
  <sub><b>가로 고정 대시보드 모드</b> — 로드된 모델, 실시간 시스템 지표, HTTP 요청 로그를 한눈에.</sub>
</div>

- **100% 온디바이스 추론** — 가중치, KV 캐시, 샘플링 모두 폰 안에 머뭅니다.
- **서버 하나, API 셋** — Ollama REST/NDJSON, OpenAI `/v1/*`, 그리고 한 번의 포워드 패스로 답하는 **System One** 결정 API.
- **GPU가 되면 GPU로, 안 되면 CPU로** — Vulkan 오프로드가 64 → 32 → 16 → 8 → CPU 레이어 순으로 자동 강하합니다.
- **즉시 스모크 테스트** — 다운로드 없이 모든 엔드포인트를 시험하는 내장 진단 엔진.
- **Doze에서 살아남기** — 포그라운드 서비스, 워치독 WakeLock, 저지연 Wi-Fi 락, HTTP 포트 워치독, 배터리 최적화 예외.
- **선택형 Shizuku Turbo** — Doze 화이트리스트, 로드 전 RAM 정리(`am kill-all`), 고정 성능 모드.
- **Material 3 Expressive와 Miuix를 적용한 UI** — 6개 언어, 로컬 URL QR 코드와 스니펫 복사, 가로 고정 대시보드 모드.

---

## 최근 변경 사항

| 버전 | 핵심 |
|---|---|
| **v2.5.2** | 루프백과 인증을 기본으로 적용하고 API 키 교체 · 요청 및 모델 다운로드 용량 제한 · 클립보드 키 복사 제거 |
| **v2.5.1** | **설정 → 테마**에서 기본 Material과 Miuix 중 선택 · 설정 화면에 별도 테마 적용 · 앱을 다시 열어도 선택 유지 |
| **v1.2.5** | Material 3 Expressive와 Miuix로 5개 탭 개편 · 넓은 화면에서 왼쪽 탐색 메뉴 지원 · 탭 이동 시 입력 초안과 스크롤 위치 유지 · 테스트 채팅과 모델 다운로드 중 화면 갱신 횟수 감소 |
| **v1.2.4** | HTTP **포트 워치독**(5초 상태 점검 · 15초 TCP 프로브 · 15초 쿨다운 · 로드된 모델 유지한 채 재바인딩) · 엄격한 모델 ID 해석(접두사/패밀리 폴백 제거, 없으면 404) · Vulkan 64 → 32 → 16 → 8 → CPU 점진 오프로드(`GPU ALL` / `GPU 32L` / `CPU` 표시) · Ktor 유휴 타임아웃 3,600초 |
| **v1.2.3** | System One 요청도 대시보드·요청 로그·알림에 실제 tok/s 표시(질문 수 ÷ 추론 시간) |
| **v1.2.2** | 태블릿·폴더블용 가로 대시보드 레이아웃(상단 한 줄 모델+지표, 아래 전체 너비 로그) |
| **v1.2.1** | **Vulkan GPU 백엔드**(`libggml-vulkan.so`)와 설정 토글·CPU 자동 폴백 · System One 모델의 채팅/생성 엔드포인트 호출 거절(`400`, `decision_model_chat_unsupported`) · CONTROL 토큰 `</think>` 보존 · 가로 모드 잘림 수정 |
| **v1.2.0** | **System One 결정 API**(`/v1/systemone`, `/api/systemone`)와 결정 모델 5종 · **Thinking** 제어(Ollama `think`, OpenAI `reasoning_effort`, 토큰 예산) · **Tailscale/VPN** 감지와 IPv6 듀얼스택 바인드 · **컨텍스트** 직접 조절 · **가로 고정 대시보드** · PhoneLLMAPI 브랜드 · `am kill-all` 경고 |
| **v1.1.1** | 6개 언어 UI, 적응형·모노크롬 아이콘, 문구 정리 |

---

## 주요 기능

### 네이티브 llama.cpp 엔진

- 업스트림 **`ggml-org/llama.cpp` master**를 git 서브모듈(`third_party/llama.cpp`)로 고정하고 전용 JNI 브리지(`pocketllm_jni.cpp`)로 구동합니다.
- **런타임 CPU 디스패치** — `GGML_BACKEND_DL` · `GGML_CPU_ALL_VARIANTS` · `GGML_CPU_REPACK` 빌드로 ARM64 ISA 단계별(ARMv8.0 ~ ARMv9.x dotprod/i8mm) 및 x86_64(`-PincludeX86=true`) `ggml-cpu` 모듈을 만들어 두고 기기 SoC에 맞는 모듈을 런타임에 고릅니다.
- **KV 캐시** — `Q8_0` / `Q4_0` / `F16`, Flash Attention 자동 폴백.
- **KV 캐시 프리픽스 재사용**(`llama_memory_seq_rm`)으로 멀티턴 TTFT 절감.
- **이기종 CPU 인식** — prime/performance/efficiency 클러스터를 감지해 decode·prefill 스레드 예산을 따로 두고 온도 여유에 맞춰 조절합니다.
- **스트리밍 정확성** — UTF-8 경계 보정, stop 시퀀스 필터, JSON 모드용 GBNF 문법.
- **16 KB 페이지 크기 대응** — `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES`, Android 15+용 16 KB 정렬 릴리스 ELF.

### Vulkan GPU 가속

- ggml Vulkan 백엔드를 동적 모듈(`libggml-vulkan.so`)로 동봉하며, Khronos Vulkan-Headers `v1.3.275`(SHA-256 고정)로 빌드합니다.
- **Settings → GPU Acceleration (Vulkan)** 토글, **기본값 켜짐**, 다음 모델 로드부터 적용.
- **점진 오프로드** — 전체 레이어가 GPU에 안 들어가면 `64 → 32 → 16 → 8 → CPU` 순으로 재시도하고, 실제 유효 레이어 수를 `GPU ALL`, `GPU 32L`, `CPU`처럼 표시합니다.
- Vulkan 1.1(API 29+)이 없거나 로드에 실패하면 자동으로 CPU로 폴백합니다(API 26–28 기기 포함).

### Ollama 우선 API + OpenAI 호환

- 포트 `11434`에서 Ollama 방식 엔드포인트 전체 제공(아래 [API 요약](#api-요약)).
- OpenAI 호환 `/v1/models`, `/v1/chat/completions`, `/v1/completions`, `/v1/embeddings`.
- **Thinking 실시간 분리** — `<think>` 블록을 실시간으로 `message.thinking`(Ollama) 또는 `reasoning_content`(OpenAI)로 분리합니다.
- **SSE 스트리밍 + usage** — `"stream_options": {"include_usage": true}`로 마지막 usage 청크 수신.
- **Ollama `keep_alive` 의미론** — 모델 프리로드·유지·언로드(`keep_alive: 0`).
- **HTTP 모델 관리** — `POST /api/pull`로 카탈로그 태그나 Hugging Face HTTPS `resolve` 링크 다운로드, `DELETE /api/delete` 삭제.
- **엄격한 모델 해석** — 정확한 ID, `:latest` 별칭, 대소문자 무시 정확 일치, 정확한 표시 이름만 허용. `qwen3.5:0.8b`가 없으면 `qwen3.5:2b`를 몰래 로드하지 않고 `404`를 돌려줍니다.
- **API 키 인증·속도 제한** — `Authorization: Bearer` / `X-API-Key` 상수-시간 비교, 토큰 버킷 Rate Limiter(`429` + `Retry-After`).
- **기기 가드** — 과열(기본 45 °C 또는 Android thermal *critical*)이나 배터리 부족(기본 충전 중이 아닐 때 15% 미만)이면 새 추론을 `503`으로 거절합니다.
- **다운로드 없는 진단 엔진** — `pocketllm-diagnostic:latest`가 항상 설치되어 있습니다. 스트리밍, 취소, stop 시퀀스, JSON 모드, Thinking, 임베딩, System One을 결정적이고 *모의된* 응답으로 미리 시험할 수 있습니다(실제 신경망 아님).

### System One 결정 API

System One은 `choice`, `score`, `noul`(보정된 예/아니오 확률) 질문을 질문당 **한 번의 포워드 패스**로 답합니다 — 자기회귀 텍스트 생성 없음.

- 엔드포인트: `POST /v1/systemone`, `POST /api/systemone`
- 카탈로그의 결정 모델 5종: `d1:3b`(LiquidAI, 16개 언어), `julia-1`(144M 인코더, 50+ 언어), `vllm-d3-lite`(1B, 262K 컨텍스트), `laya`(421M ModernBERT-large), `lev:4b`(4B, 루브릭 채점과 보정된 예/아니오 확률)
- JNI 네이티브 스코어링: Laya/Julia-1 마커 임베딩, LFM2-D1/vLLM-D3/lev 다음 토큰 로짓. 일반 채팅 GGUF도 글자/예·아니오 로짓 폴백으로 동작합니다.
- 결정 모델은 채팅 경로에서 거절됩니다: `d1:3b`, `julia-1`, `laya`, `vllm-d3-lite`, `lev:4b`를 `/api/chat`, `/api/generate`, `/v1/chat/completions`, `/v1/completions`로 부르면 `400`(OpenAI 형식은 `decision_model_chat_unsupported`).
- 질문 수를 실제 추론 시간으로 나눠 요청 로그와 대시보드에 tok/s를 기록합니다.

### Thinking 제어

| 표면 | 필드 |
|---|---|
| Ollama | `think`: `true`/`false`, `"low"`/`"medium"`/`"high"`/`"max"`/`"off"`, 또는 정수 토큰 예산 · `options.thinking_budget` |
| OpenAI | `reasoning_effort`, `enable_thinking`, `think`, `thinking_budget` |
| 앱 | Settings의 기본 Thinking 스위치·강도 칩·슬라이더·직접 입력, 테스트 탭 강도 칩 |

토큰 예산은 네이티브 디코드 루프에서 강제됩니다. Thinking을 끄면 빈 `<think>​</think>` 블록(Gemma 4 `<|channel>thought` 포함)을 프리필해 추론을 건너뜁니다. 모델이 `num_predict` 안에 thinking을 닫지 못하면 `num_predict` 또는 `thinking_budget`을 늘리세요.

### 상시 실행 생존성

- 포그라운드 서비스(`specialUse` + `dataSync`), `START_STICKY`, **서버 중지**·**RAM 정리** 액션 알림.
- 15분 워치독이 갱신하는 `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_LOW_LATENCY` Wi-Fi 락.
- **HTTP 포트 워치독** — 5초마다 서버 상태, 15초마다 실제 TCP 포트(`127.0.0.1`/`::1`/바인드 호스트) 연결을 검사합니다. 리스너가 죽으면 로드된 모델과 스케줄러는 그대로 둔 채 Ktor 서버만 다시 바인딩합니다(15초 쿨다운).
- Ktor CIO 유휴 연결 타임아웃 3,600초.
- 대시보드·Settings의 배터리 최적화 예외 안내.

### 선택형 Shizuku Turbo

Shizuku 없이도 100% 정상 동작하며, Shizuku가 준비된 상태에서 사용자가 켰을 때만 아래 기능이 켜집니다. 실행하는 셸 명령은 고정된 집합뿐입니다.

| 기능 | 하는 일 |
|---|---|
| Doze 화이트리스트·Active Standby | `cmd deviceidle whitelist +<package>`, `am set-standby-bucket <package> active` |
| 백그라운드 AppOps | `RUN_IN_BACKGROUND`, `RUN_ANY_IN_BACKGROUND`, `WAKE_LOCK` 허용 |
| 로드 전 RAM 정리 | 큰 GGUF 로드 전 또는 UI/알림에서 `am kill-all` — **다른 앱의 백그라운드 프로세스가 종료될 수 있어** Settings·대시보드에 경고 배너가 뜨고 수동 실행 전 확인 대화상자를 띄웁니다 |
| 고정 성능 모드 *(실험적)* | `cmd power set-fixed-performance-mode-enabled true`, 서버 중지 시 자동 복구 |

### 네트워크 및 업그레이드 안내

- HTTP는 `127.0.0.1`에서만 동작합니다. 원격 연결에는 양쪽 끝이 루프백에 바인딩되고 휴대폰에서 종료되는 인증된 암호화 터널을 사용하세요. HTTP 포트를 LAN이나 인터넷에 공개하지 마세요.
- 이 버전을 처음 실행하면 기존 키를 교체하고 LAN, mDNS, 전체 출처 CORS 설정을 초기화합니다. **설정**에서 새 키를 확인한 뒤 클라이언트에 반영하세요. 복사한 예제에는 키가 포함되지 않습니다.
- 이 변경 사항은 이 소스로 빌드한 버전에 적용됩니다. 이전에 배포한 APK에는 기존 네트워크 설정이 유지됩니다.

### UI

- **Material 3 Expressive 1.5.0**: `MaterialExpressiveTheme`, `MotionScheme.expressive()`, `ShortNavigationBar`, `MaterialShapes`, `ContainedLoadingIndicator`, `LinearWavyProgressIndicator`.
- Android 12+ **Dynamic Color**, 기본 대체 팔레트는 Electric Cyan & Ultraviolet.
- **대시보드**에서 서버를 제어하고 연결 주소와 상태를 확인합니다. **모델**에서 GGUF 파일을 관리하고 **테스트**에서 채팅을 실행합니다. **로그**에서 HTTP 요청을 확인하고 **설정**에서 서버와 추론 옵션을 조정합니다.
- 화면 너비가 700dp 이상이면 탐색 메뉴가 왼쪽으로 이동합니다. 탭을 옮겨도 목록 위치와 작성 중인 테스트 메시지가 유지됩니다.
- **설정 → 테마**에서 앱 테마를 선택하세요. 기본값은 **Material**입니다. 대시보드를 Material로 두고 설정에만 **Miuix**를 적용하려면 **설정 화면**에서 **Miuix**를 고르세요. **앱과 동일**을 선택하면 다시 앱 테마를 따릅니다. 변경 사항은 즉시 적용되고 앱을 다시 열어도 유지됩니다.
- 숫자 입력은 체크 버튼이나 키보드 완료를 누르면 적용됩니다. 슬라이더는 손을 뗄 때 적용됩니다.
- 테스트 채팅은 첫 토큰을 바로 표시한 뒤 빠르게 들어오는 응답을 50ms 단위로 모아 표시합니다. 다운로드 중에는 약 100ms 간격으로 진행률을 갱신합니다. 외부 API의 응답 주기는 그대로입니다.
- **가로 고정 대시보드 모드** — 모델·시스템 지표·실시간 로그만 남긴 모니터 뷰. 시스템 바 숨김, 화면 켜짐 유지, 종료 버튼·뒤로 가기 복귀. 폰은 2열, 태블릿·폴더블(약 760 dp × 520 dp 이상)은 상단 한 줄 모델+지표와 전체 너비 로그.
- **6개 언어**: English, 한국어, 日本語, 简体中文, 繁體中文, Español — Android 13+ 앱별 언어 설정, Android 8–12는 앱 내 언어 선택.
- 적응형·모노크롬 런처 아이콘, 전용 상태 알림 아이콘.

### GGUF 모델 허브

- Hugging Face의 검증된 **모바일 GGUF 17종**(Flagship / Recommended / Ultra-Light / Embedding / System One 등급).
- **이어받기 다운로드** — `.part` 파일 + HTTP `Range` 재개, 일시정지·재개·취소·삭제.
- **로컬 가져오기** — 시스템 파일 선택기로 `.gguf` 가져오기(`GGUF` 매직 헤더 검증).
- **직접 URL 풀** — `POST /api/pull`에 Hugging Face HTTPS `resolve` 링크 전달 가능.
- **컨텍스트 조절** — Settings에서 1K–32K 프리셋, 512–32768 슬라이더(256 스냅), 256–131072 숫자 입력 + 적용.

---

## 요구 사항

- **Android 8.0+ (API 26)** — API 37 컴파일, API 36 타깃.
- 사전 빌드 릴리스 APK는 **arm64-v8a**용. `-PincludeX86=true` 빌드는 x86_64(에뮬레이터)도 포함.
- GPU 가속은 **Vulkan 1.1(Android 10 / API 29+)** 필요 — 선택 사항이며 없으면 CPU로 동작.
- 원격 연결 시 인증된 암호화 터널이 필요합니다.
- 모델에 맞는 RAM·저장 공간 — 아래 [모델 카탈로그](#모델-카탈로그) 참고.

---

## 빠른 시작

### 1. 설치

처음 설치하거나 기존 정식 서명 버전을 업데이트하려면 [**Releases**](https://github.com/zmxnpquryet-gif/PhoneLLMAPI/releases)에서 `PhoneLLMAPI-v<version>-arm64-release.apk`를 받으세요. 휴대폰에서 파일을 열거나 선택한 APK만 들어 있는 폴더에서 ADB로 설치할 수 있습니다.

```bash
adb install -r PhoneLLMAPI-v*-arm64-release.apk
```

> **v2.5.1 이하에서 v2.5.2로 옮기시나요?** v2.5.2부터 새 서명 키를 사용합니다. 앱 밖에 있는 원본 GGUF 파일을 따로 보관하고, 앱에서 다운로드한 모델 이름을 기록해 두세요. 기존 앱을 삭제하면 설정, API 키, 앱에 저장된 모델이 지워집니다. v2.5.2를 설치한 뒤 모델을 다시 가져오거나 다운로드하세요. 이후 버전은 새 키를 이어서 사용합니다.

### 2. 서버 시작

**PhoneLLMAPI** → **대시보드** → **API 서버 시작**을 선택하세요. 기본 주소는 `127.0.0.1:11434`입니다.

### 3. 연결 테스트

휴대폰 또는 휴대폰의 루프백 포트까지 보안 터널을 설정한 클라이언트에서 실행하세요. 입력 프롬프트가 나타나면 설정에 표시된 키를 입력하세요.

```bash
PHONE=http://127.0.0.1:11434
read -rs -p "API key: " PHONE_LLM_API_KEY
export PHONE_LLM_API_KEY

curl -s "$PHONE/"          # -> Ollama is running
curl -s "$PHONE/health"    # -> JSON 상태
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/tags"  # -> 설치된 모델

# 모델을 아직 안 받았어도 진단 엔진으로 바로 테스트 가능
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/chat" -d '{
  "model": "pocketllm-diagnostic:latest",
  "messages": [{"role": "user", "content": "안녕하세요!"}],
  "stream": false
}'
```

`stream` 기본값은 `true`라 단일 JSON 응답에는 `false`를 넘기세요. 진단 엔진은 `[diagnostic-local] pocketllm-diagnostic:latest is working. You said: "…"` 형태의 결정적 모의 응답을 돌려줍니다.

### 4. 실제 모델 받기

```bash
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/pull" -d '{"model": "qwen3.5:2b"}'

curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/chat" -d '{
  "model": "qwen3.5:2b",
  "messages": [{"role": "user", "content": "KV 캐시를 한 문장으로 설명해 줘."}],
  "stream": false
}'
```

### 5. 기존 도구 연결

```bash
# OpenAI 호환 (SSE + usage 청크)
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/v1/chat/completions" -H "Content-Type: application/json" -d '{
  "model": "qwen3.5:2b",
  "messages": [{"role": "user", "content": "Hello from my laptop!"}],
  "stream": true,
  "stream_options": {"include_usage": true}
}'

# Thinking 강도 지정
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/api/chat" -d '{
  "model": "qwen3.5:2b",
  "think": "low",
  "messages": [{"role": "user", "content": "91은 소수야? 짧게 생각해."}],
  "stream": false
}'

# System One 단일 패스 결정
curl -s -H "Authorization: Bearer $PHONE_LLM_API_KEY" "$PHONE/v1/systemone" -H "Content-Type: application/json" -d '{
  "model": "julia-1",
  "state": "배터리가 12%이고 충전 중이 아니다.",
  "questions": {
    "pause": {
      "type": "noul",
      "instructions": "배터리 보호를 위해 추론을 잠시 멈춰야 하나?",
      "criteria": {"true": "지금 멈춘다", "false": "계속 서빙한다"}
    }
  }
}'
```

### 6. 인증 및 사용 한도

- `Authorization: Bearer <키>` 또는 `X-API-Key: <키>`를 사용하세요. 인증 없이 조회할 수 있는 정보는 서버 실행 여부뿐입니다. 설정에서 키를 다시 생성하면 기존 키는 즉시 무효화됩니다.
- 요청 본문은 생성 및 결정 256 KiB, 임베딩 64 KiB, 모델 메타데이터·다운로드 요청·삭제 8 KiB까지 허용됩니다. 초과하면 HTTP 413을 반환합니다.
- 임베딩은 요청당 1~32개 항목, 개별 8 KiB, 합계 32 KiB, 결과 값 최대 65,536개까지 허용됩니다.
- `num_ctx`와 `num_batch`는 휴대폰에서 설정하세요. 설정과 다른 값이 지정되면 모델을 변경하기 전에 HTTP 400을 반환합니다.
- 모델 전송은 한 번에 하나씩 진행합니다. 기본 한도는 모델당 8 GiB, 합계 24 GiB이며 여유 공간 1 GiB를 확보합니다. 일시정지를 선택한 경우에만 부분 파일을 보관합니다. 카탈로그 태그 또는 Hugging Face HTTPS `resolve` URL을 사용하세요.

---

## API 요약

### Ollama 호환

| 메서드 | 경로 | 용도 |
|---|---|---|
| `GET` / `HEAD` | `/` | 생존 확인 (`Ollama is running`) |
| `GET` | `/health`, `/v1/health` | 공개 정보는 실행 여부로 제한되며 상세 상태는 API 키가 필요합니다. |
| `GET` | `/api/version` | 서버 버전 |
| `GET` | `/api/tags` | 설치된 모델 |
| `GET` | `/api/ps` | 로드된 모델, 컨텍스트, 만료 |
| `POST` | `/api/show` | 모델 메타데이터 |
| `POST` | `/api/generate` | 텍스트 생성(NDJSON 스트림 또는 단일 JSON) |
| `POST` | `/api/chat` | 채팅, thinking은 `message.thinking`으로 분리 |
| `POST` | `/api/systemone` | System One 결정(`/v1/systemone` 별칭) |
| `POST` | `/api/embed`, `/api/embeddings` | 임베딩 |
| `POST` | `/api/pull` | 카탈로그 태그 또는 Hugging Face HTTPS `resolve` URL 다운로드 |
| `DELETE` | `/api/delete` | 설치된 모델 삭제 |

### OpenAI 호환

| 메서드 | 경로 | 용도 |
|---|---|---|
| `GET` | `/v1/models`, `/v1/models/{id}` | 모델 목록·단건 |
| `POST` | `/v1/chat/completions` | 채팅(SSE, `stream_options.include_usage`, `reasoning_content`) |
| `POST` | `/v1/completions` | 레거시 텍스트 완성 |
| `POST` | `/v1/embeddings` | 임베딩 |
| `POST` | `/v1/systemone` | System One 결정 |

상태 코드: `400` 잘못된 요청/결정 모델의 채팅 호출 · `401` 인증 실패 · `404` 모델 없음(엄격 매칭) · `429` 속도 제한/큐 가득 참 · `503` 기기 가드(과열/저배터리)·엔진 사용 중 · `504` 큐 대기 시간 초과.

### System One 요청·응답 형태

`questions`는 `id → 질문` 맵이며 `type`은 `choice`(옵션 객체 또는 문자열 배열), `score`(2–10단계, 응답은 0-기반 기대 인덱스 `score`와 `legend`), `noul`(`true`/`false` 또는 `yes`/`no`, 응답은 0.0–1.0 확률 `noul`) 중 하나입니다. 응답의 `answers.<id>`에는 `choice`/`score`/`noul`과 `probabilities`·`confidence`(choice·score)가 담기고, `usage`에 질문 수(`output_tokens`)가 기록됩니다. `state`는 임의의 JSON 값, `keep_alive`도 그대로 지원합니다.

---

## 모델 카탈로그

### 채팅·추론·임베딩 (12종)

| 태그 | 모델 | 양자화 | 크기 | 최소 RAM | 컨텍스트 | 유형 |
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

### System One 결정 모델 (5종)

| 태그 | 모델 | 양자화 | 크기 | 최소 RAM | 컨텍스트 | 스코어링 |
|---|---|---|---|---|---|---|
| `d1:3b` | [LiquidAI d1-3B](https://huggingface.co/LiquidAI/d1-3B-GGUF) | Q4_K_M | 1.67 GB | 2.8 GB | 32,768 | LFM2-D1 네이티브 로짓 · 16개 언어 · choice/score/noul |
| `julia-1` | [Julia-1 144M](https://huggingface.co/ggml-org/Julia-1-GGUF) | Q8_0 | 0.17 GB | 0.5 GB | 8,192 | 마커 임베딩 · 50+ 언어 · 초저지연 |
| `vllm-d3-lite` | [vLLM d3-lite 1B](https://huggingface.co/ggml-org/vllm-d3-lite-GGUF) | Q8_0 | 1.08 GB | 2.0 GB | 262,144 | vLLM-D3 네이티브 로짓 · 보정 확률 |
| `laya` | [Laya 421M](https://huggingface.co/ggml-org/Laya-GGUF) | Q8_0 | 0.45 GB | 0.9 GB | 8,192 | 마커 임베딩 · ModernBERT-large + 온도 스케일링 |
| `lev:4b` | [lev 4B](https://huggingface.co/ggml-org/lev-GGUF) | Q4_K_M | 3.03 GB | 4.5 GB | 262,144 | lev 로짓 · choice/루브릭 score/noul |

항상 설치된 `pocketllm-diagnostic:latest`(생성·임베딩·System One 진단) 포함.

---

## 빌드

- **JDK 21**, **Android SDK Platform 37**, **NDK 27.2.12479018**, **CMake 3.22.1**, 서브모듈 지원 Git
- Gradle wrapper **9.3.1**, AGP **9.1.1**, Kotlin **2.4.21**

```bash
git clone --recurse-submodules https://github.com/zmxnpquryet-gif/PhoneLLMAPI.git
cd PhoneLLMAPI

# 단위·Ktor 통합 테스트
./gradlew :app:testDebugUnitTest :core-protocol:test :core-engine:test :core-server:test

# ARM64 R8 릴리스 APK
./gradlew :app:assembleRelease

# x86_64 에뮬레이터용 포함
./gradlew :app:assembleRelease -PincludeX86=true

# 디버그 APK
./gradlew :app:assembleDebug
```

> 서브모듈 없이 클론했다면 `git submodule update --init --recursive`를 먼저 실행하세요. 첫 Vulkan 빌드는 Khronos Vulkan-Headers `v1.3.275`(SHA-256 고정)를 CMake 빌드 디렉터리로 내려받습니다.

릴리스 서명은 환경 변수 `POCKETLLM_KEYSTORE_PATH`, `POCKETLLM_KEYSTORE_PASSWORD`, `POCKETLLM_KEY_ALIAS`, `POCKETLLM_KEY_PASSWORD`(또는 같은 이름의 Gradle 프로퍼티 `pocketllm.*`)가 모두 설정되어 있을 때 적용됩니다. 서명 설정 없이 빌드하면 서명되지 않은 APK가 생성됩니다. 기존 앱을 업데이트하려면 동일한 키로 서명해야 합니다.

v2.5.2부터 사용하는 공식 Android 서명 인증서의 SHA-256 지문은 `bb392b32f956823af0e364be362d6f2e03dd3f0503762e8869939b021a8e2bc7`입니다. 키스토어와 비밀번호는 각각 비공개로 백업하세요.

---

## 기술 스택

| 레이어 | 선택 |
|---|---|
| 언어 | Kotlin 2.4.21, Java/Kotlin 타깃 21 |
| UI | Jetpack Compose(BOM 2026.12.00), Material 3 `1.5.0`(Expressive), Miuix `0.9.4`, `graphics-shapes` 1.1.0 |
| HTTP 서버 | Ktor `3.6.3` — CIO, ContentNegotiation, CORS, StatusPages |
| 직렬화·동시성 | kotlinx.serialization `1.13.0`, kotlinx.coroutines `1.11.0` |
| 네트워킹 | OkHttp `5.5.1`, ZXing `3.5.4`(QR) |
| 기기 연동 | Shizuku `13.1.5`(선택) |
| 네이티브 코어 | `ggml-org/llama.cpp` master 서브모듈(1.2.0-dev / ggml 1.3.0), JNI + CMake 3.22.1, NDK 27.2.12479018, Vulkan-Headers 1.3.275 |
| 빌드 | Gradle 9.3.1, AGP 9.1.1 |
| Android SDK | `minSdk 26` · `targetSdk 36` · `compileSdk 37` |
| 앱 버전 | `2.5.2` (versionCode 13) |

---

## 프로젝트 구조

```text
PhoneLLMAPI/
├── app/src/main/
│   ├── cpp/        CMakeLists.txt + pocketllm_jni.cpp (JNI 브리지, Vulkan 로더)
│   ├── aidl/       선택형 Shizuku Turbo UserService
│   ├── kotlin/     data · jni · service(포트 워치독) · shizuku · system · ui
│   └── res/        en, ko, ja, zh-CN, zh-TW, es 문자열 + 아이콘
├── core-protocol/  Ollama / OpenAI / System One DTO, 프롬프트, SSE, stop·thinking 파서
├── core-engine/    ModelLifecycleManager, InferenceScheduler, LlamaCppEngine,
│                   DiagnosticLocalEngine, SystemOneDecisionEvaluator, RamBudgetAdvisor
├── core-server/    LlmApiServer, OllamaRoutes, OpenAiCompatRoutes, DecisionModelGuard,
│                   인증·속도 제한, 요청 로그, 기기 가드
├── third_party/llama.cpp/   ggml-org/llama.cpp (서브모듈, master)
└── gradle/         버전 카탈로그 + wrapper
```

---

## 보안 노트

- 내장 HTTP 서버는 루프백 전용입니다. 원격 클라이언트에는 인증된 암호화 터널을 사용하고 모든 브라우저 출처를 신뢰하는 경우에만 전체 출처 CORS를 켜세요.
- **추론은 전부 온디바이스**입니다. 앱이 밖으로 내는 요청은 카탈로그의 Hugging Face GGUF 다운로드나 허용된 Hugging Face 링크뿐입니다.
- **Shizuku `am kill-all`은 강력한 명령**입니다. 큰 모델을 위해 다른 앱의 백그라운드 프로세스를 종료하므로, 켜거나 실행하기 전에 경고를 띄웁니다.
- **진단 모델은 실제 LLM이 아닙니다.** 결정적 모의 출력이며 API 파이프라인 테스트용입니다.

---

## 후원

PhoneLLMAPI는 무료 오픈 소스입니다. 남는 폰이 쓸모 있게 됐다면 [Patreon](https://www.patreon.com/zmxnpquryet)에서 개발을 후원할 수 있습니다.

[![Patreon으로 후원](https://img.shields.io/badge/Patreon-Support-F96854?style=flat-square&logo=patreon&logoColor=white)](https://www.patreon.com/zmxnpquryet)

---

## 라이선스

현재 이 저장소에는 라이선스 파일이 포함되어 있지 않습니다.
