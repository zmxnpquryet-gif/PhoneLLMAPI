# PhoneLLMAPI (PocketLLMAPI)

스마트폰을 **온디바이스 로컬 LLM API 서버**로 만들어 주는 Kotlin Android 애플리케이션입니다.  
업스트림 **`llama.cpp` master 브랜치**를 무수정 네이티브 백엔드로 사용하고, **Ollama 호환 REST/NDJSON API** (기본 포트 `11434`) 및 **OpenAI `/v1/*` 호환 API**를 동시에 제공하며, **Material 3 Expressive (M3E `1.5.0`)** UI로 설계되었습니다.

## 주요 기능

- **업스트림 `llama.cpp` master 네이티브 JNI 백엔드 (`third_party/llama.cpp`)**
  - `GGML_BACKEND_DL=ON` + `GGML_CPU_ALL_VARIANTS=ON` + `GGML_CPU_REPACK=ON` 런타임 CPU SIMD 자동 디스패치 (ARMv8.0 ~ ARMv9.2+I8MM/DOTPROD 7종 + x86_64 14종)
  - `Q8_0` / `Q4_0` / `F16` 양자화 KV 캐시 + Flash Attention 자동 폴백
  - 멀티턴 대화 TTFT 단축을 위한 **KV-Cache Prefix Reuse** (`llama_memory_seq_rm`)
  - Big/Prime 코어 CPU 토폴로지 자동 감지(`CpuTopologyDetector`) 및 발열 연동 적응형 스레드 스케일링
  - UTF-8 멀티바이트 경계 보정 스트리밍 및 JSON 모드용 GBNF 문법 제약
  - Android 15/16/17 대응 **16 KB 페이지 크기 ELF 정렬 (`zipalign -P 16`)**
- **Ollama 우선 API + OpenAI 호환 API**
  - Ollama: `GET /`, `HEAD /`, `GET /api/version`, `GET /api/tags`, `GET /api/ps`, `POST /api/show`, `POST /api/generate`, `POST /api/chat` (`<think>` 실시간 분리 -> `message.thinking`), `POST /api/embed`, `POST /api/embeddings`, `POST /api/pull`, `DELETE /api/delete`, `keep_alive` 프리로드/언로드
  - OpenAI 호환: `GET /v1/models`, `POST /v1/chat/completions` (SSE + `stream_options.include_usage` + `reasoning_content`), `POST /v1/completions`, `POST /v1/embeddings`
  - Bearer / `X-API-Key` 상수-시간 인증, 토큰 버킷 Rate Limiter(429), 과열/저배터리 503 보호, 단일 슬롯 FIFO 추론 스케줄러
  - GGUF 다운로드 전에도 즉시 API를 검증할 수 있는 내장 진단 엔진(`pocketllm-diagnostic:latest`)
- **강력한 WakeLock & 상시 실행 생존성**
  - `PARTIAL_WAKE_LOCK` (15분 자동 갱신 워치독) + `WIFI_MODE_FULL_LOW_LATENCY` + mDNS `MulticastLock`
  - Android 14~16+ 6시간 `dataSync` 제한을 회피하는 `FOREGROUND_SERVICE_SPECIAL_USE` 포그라운드 서비스 + 실시간 알림 액션(`서버 중지` / `RAM 정리`) + 배터리 최적화 예외 설정 유도
- **조건부 Shizuku 터보 최적화 (선택 기능)**
  - Shizuku 없이도 100% 정상 동작하며, Shizuku가 준비되어 사용자가 활성화한 경우에만 Doze 화이트리스트, Active Standby 고정, AppOps 백그라운드 허용, **대형 모델 로드 전 백그라운드 RAM 정리(`am kill-all`)**, 실험적 Fixed Performance Mode를 제공합니다.
- **Material 3 Expressive (`1.5.0`) 5탭 UI & 2026 모바일 GGUF 카탈로그**
  - `MaterialExpressiveTheme`, `MotionScheme.expressive()`, `ShortNavigationBar`, `MaterialShapes`, `ContainedLoadingIndicator`, `LinearWavyProgressIndicator`, Android 12+ Dynamic Color
  - 대시보드(QR 연결 & 스니펫 복사) · 모델 허브(2026 Hugging Face GGUF 이어받기 + SAF `.gguf` 가져오기) · 테스트 플레이그라운드 · 실시간 HTTP 로그 · 극한 최적화 설정

## 프로젝트 구조

```text
PhoneLLMAPI/
├── core-protocol/          # Ollama & OpenAI DTO, KeepAlive 파서, 프롬프트 템플릿, Stop/Thinking 스트림 파서
├── core-engine/            # LlamaCppEngine, DiagnosticLocalEngine, InferenceScheduler, ModelLifecycleManager, RamBudgetAdvisor
├── core-server/            # Ktor CIO 임베디드 서버, Ollama/OpenAI 라우트, Bearer 인증, Rate Limiter, 요청 로그 스토어
├── app/
│   ├── src/main/cpp/       # CMakeLists.txt + pocketllm_jni.cpp (llama.cpp 1.2.0-dev JNI 브리지)
│   ├── src/main/aidl/      # 선택형 Shizuku Turbo UserService AIDL
│   └── src/main/kotlin/    # ForegroundService, ExtremeWakeLock, CpuTopology, Shizuku, ModelRepository, M3E Compose UI
└── third_party/llama.cpp/  # 업스트림 ggml-org/llama.cpp master 서브모듈
```

## 빌드 방법 (2026-12 기준 스택)

- JDK 21 / Gradle 9.3.1 / AGP 9.1.1 / Kotlin 2.4.21
- Android SDK `compileSdk 37` (`targetSdk 36`, `minSdk 26`), NDK `27.2.12479018`, CMake `3.22.1`

```bash
git clone --recurse-submodules https://github.com/zmxnpquryet-gif/PhoneLLMAPI.git
cd PhoneLLMAPI

# 전체 단위 및 Ktor CIO 통합 테스트 실행
./gradlew :core-protocol:test :core-engine:test :core-server:test

# ARM64 네이티브 llama.cpp 포함 R8 최적화 Release APK 빌드
./gradlew :app:assembleRelease

# 에뮬레이터용 x86_64까지 함께 빌드하려면
./gradlew :app:assembleRelease -PincludeX86=true
```

## 빠른 사용 예시

```bash
# 스마트폰에 설치
adb install -r app/build/outputs/apk/debug/app-debug.apk

# PC에서 같은 Wi-Fi 스마트폰을 Ollama 서버로 호출
OLLAMA_HOST=http://<스마트폰_IP>:11434 ollama run qwen3.5:4b

# cURL 테스트 (GGUF 다운로드 전에도 내장 진단 모델로 즉시 테스트 가능)
curl http://<스마트폰_IP>:11434/api/chat \
  -d '{"model":"pocketllm-diagnostic:latest","messages":[{"role":"user","content":"안녕하세요!"}]}'

# OpenAI 호환 엔드포인트 테스트
curl http://<스마트폰_IP>:11434/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"pocketllm-diagnostic:latest","messages":[{"role":"user","content":"Hello from laptop!"}],"stream":true}'
```
