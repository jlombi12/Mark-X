# Mark-X

An offline-first Android personal assistant running a 5-station local LiteRT-LM brigade (`Gemma 4 E4B` / `E2B` + `EmbeddingGemma 2`) over a plain-text, Obsidian-compatible Markdown vault, with deterministic Kotlin state machines enforcing every file write, tool call, and resource budget.

<!-- Replace with recorded demo GIF -->
![Mark-X Demo GIF](docs/media/mark-x-demo-placeholder.gif)
*(Demo GIF `[TBD]` — Today Bento, Kitchen, Health, The Desk, and Sky Vault)*

**[▶ Watch the 3-Minute Walkthrough Video (`[TBD]`)](#)**

---

## Why Mark-X (Core Engineering Decisions)

- **Dual-Lane On-Device LiteRT-LM Inference**: Runs `gemma-4-E4B-it.litertlm` (~3.93 GB, Deep Lane) and `gemma-4-E2B-it.litertlm` (~2.77 GB, Fast Lane) through `litertlm-android:0.20.0` (8,192-token context window, warm KV-cache pool capped at 4 turns / 2,400 tokens) alongside `EmbeddingGemma 2` (`270M` phone / `740M` tablet) and optional `Kokoro-82M` neural TTS—with GPU, CPU, and Qualcomm NPU (`litert-npu-runtime-qualcomm:2.4.0`) backend support.
- **Deterministic Kotlin Governance Over LLM Tool Calls**: Zero-token Kotlin fast paths (`ResponseHydrator`, 1-tap Quick Note, UI toggles) handle routine reads and mutations directly. When models invoke tools, `PromptBudgeter` enforces strict character/token tiers, `ToolTurnVerifier` catches phantom mutation claims, `VaultFileStore` jails all paths inside the vault root with atomic `.tmp` + `fsync` + rename writes, and `VaultUndoManager` persists pre-mutation rollback snapshots.
- **Thermal, RAM & Priority Hygiene**: `LlmPriorityCoordinator` serializes single-owner engine access so interactive `FOREGROUND_USER` turns cooperatively preempt `BACKGROUND_MAINTENANCE` workers. `RuntimeHygieneMonitor` listens to Android 14/15 `ComponentCallbacks2` (`TRIM_MEMORY_UI_HIDDEN` / `TRIM_MEMORY_BACKGROUND`, `< 1024 MB` RAM offload) and `PowerManager` thermal headroom (`>= 0.85` pauses background work and shifts to Fast Lane; `>= 0.95` defers non-interactive inference; handles `NaN` HAL values).
- **Plain-Text Obsidian-Compatible Vault Ownership**: All user notes, recipes, meal plans, tasks, and operational ledgers live in `/sdcard/Second Brain/` as human-readable Markdown and JSON (Syncthing-safe, conflict-filtered), indexed locally in an app-private Room SQLite database (`synapse_index.db`, `@Fts4` + vector hybrid search). Optional web-search API keys are isolated in Android Keystore AES-256-GCM DataStore (`MarkSecretStore`) and never written to the vault.
- **Hardware-Aware In-App Model Provisioning**: `DeviceChipDetector` inspects SoC model, RAM, form factor, and bundled NPU dispatch libraries to pick the optimal `EmbeddingGemma 2` build, while `ModelDownloadManager` and `ModelDownloadWorker` stream `.litertlm` weights directly from Hugging Face `litert-community` with HTTP `Range` resume, free-space guards (+256 MB margin), and streaming SHA-256 verification.

---

## Architecture

```mermaid
flowchart TD
    subgraph Intake["1. Intake & Bridges"]
        IN_QN["Quick Note & Triage (CaptureRouter)"]
        IN_ONB["4-Step Onboarding & Model Setup (OnboardingModal / ModelDownloadSection)"]
        IN_CHAT["Station Chat & Offline Voice (StationChatDrawer / OfflineAudioRecorder / MarkVoiceEngine)"]
        IN_NOTIF["Inline Notification Direct Reply (NotificationReplyWorker)"]
        IN_EXT["Recipe URL, PDF & OCR Extractors (RecipeUrlExtractor / LocalPdfRecipeParser / RecipeMediaExtractor)"]
        IN_BRIDGE["Health Connect & 2-Way Calendar (HealthConnectBridge / AndroidCalendarBridge)"]
    end

    subgraph Runtime["2. LiteRT-LM Runtime, Provisioning & Hygiene"]
        DL["In-App Model Provisioner (ModelDownloadManager / ModelDownloadWorker / DeviceChipDetector)"]
        QUEUE["LlmPriorityCoordinator (FOREGROUND_USER preempts BACKGROUND_MAINTENANCE)"]
        LANES["Dual-Lane Gemma 4 (E4B Deep + E2B Fast, 8192 ctx) + EmbeddingGemma 2"]
        HYGIENE["RuntimeHygieneMonitor (API 34/35 onTrimMemory + Thermal Headroom 0.85 / 0.95)"]
        TIER["PromptBudgeter & ContextTier (Tier 0 Kotlin / Tier 1 9k chars / Tier 2 18k chars, 600-char Soul cap)"]
    end

    subgraph Brigade["3. 5-Station Brigade + Librarian"]
        COS["Chief of Staff (MAIN): Today Bento, RelevanceScorer Spotlight & Ticket Dispatch"]
        OPS["Ops (OPS): Tasks, Chores, Calendar, Reminders & Shift Overrides"]
        CHEF["Sous Chef (SOUS_CHEF): Kitchen, Inventory, Store-Grouped Groceries & Meal Plan"]
        COACH["Coach (COACH): Health, Training, Habits, Sleep & Recovery"]
        ODY["Odysseus (ODYSSEUS): The Desk, Opt-In Web Research & Checkpointed Overnight Briefs"]
        LIB["Librarian (LibrarianRouter / LibrarianWorker): 0.08 Clarify Margin & 0.78 Project Clusters"]
    end

    subgraph Guardrails["4. Deterministic Kotlin Guardrails"]
        REPO["VaultRepository (Process Singleton SSOT + awaitInitialized)"]
        JAIL["VaultFileStore.resolveWithinRoot (Root Jail + Atomic .tmp/fsync/rename + VaultFileLockManager)"]
        UNDO["ActivityLogStore (200-entry JSONL) + VaultUndoManager (64 Undo Snapshots)"]
        SECRETS["MarkSecretStore (Android Keystore AES-256-GCM DataStore — Zero Vault Secrets)"]
        NETSEC["SSRF-Hardened WebSearchClient, Offline Hard-Gate & Zero-Egress Artifact WebView (HTTP 403)"]
    end

    subgraph Storage["5. Local-First Storage"]
        VAULT["Obsidian-Compatible Markdown & JSON Vault (/sdcard/Second Brain/)"]
        ROOM["App-Private Room SQLite synapse_index.db (v3, @Fts4 notes_fts + VectorSearch)"]
    end

    DL -->|"Verified .litertlm Weights"| VAULT
    Intake --> QUEUE
    QUEUE --> LANES
    HYGIENE --> QUEUE
    TIER --> LANES
    LANES --> Brigade
    IN_QN --> LIB
    Brigade --> Guardrails
    Guardrails --> VAULT
    VAULT -->|"VaultIndexer + VectorSearch"| ROOM
    ROOM -->|"Hybrid Lexical + Semantic RAG"| TIER
```

---

## Key Runtime Components

| Module / Subsystem | Core Classes | Enforced Behavior & Limits |
| :--- | :--- | :--- |
| **Inference & Priority Queue** | `LlmEngine`, `LlmPriorityCoordinator` | Single-owner LiteRT-LM execution (`8,192` max tokens; warm KV pool capped at `4` turns / `2,400` tokens). `FOREGROUND_USER` requests cooperatively preempt active `BACKGROUND_MAINTENANCE` sweeps (`LibrarianWorker`, `OdysseusNightlyWorker`, `CoreMemoryManager`, `SleepTimeWorker`). |
| **In-App Model Downloader** | `ModelDownloadManager`, `ModelDownloadWorker`, `DeviceChipDetector`, `ModelIntegrityVerifier`, `ModelDownloadSection` | Queries Hugging Face `litert-community` repos, matches SoC/RAM/NPU dispatch libraries (`270M` phone vs. `740M` tablet `EmbeddingGemma 2`), downloads via foreground `dataSync` WorkManager with HTTP `Range` resume (`.part`), verifies streaming SHA-256 + free space (+256 MB margin), atomically commits to `/sdcard/Second Brain/Models/`, and hot-mounts into `LlmEngine` / `MarkVoiceEngine`. |
| **Memory & Thermal Hygiene** | `RuntimeHygieneMonitor`, `MarkApplication` | Process-wide `ComponentCallbacks2` (`TRIM_MEMORY_UI_HIDDEN`, `TRIM_MEMORY_BACKGROUND`) and `PowerManager` thermal listener. Unloads idle secondary models under background trim + `< 1024 MB` available RAM; pauses background jobs and prefers Fast Lane at `>= 0.85` thermal headroom; defers non-interactive inference at `>= 0.95` (with `NaN` HAL fallback). |
| **Tiered Context Budgeting** | `PromptBudgeter`, `ContextTier`, `StationContextBuilder`, `SituationCompiler` | Enforces 3 tiers: **Tier 0** (`0` tokens, deterministic Kotlin via `ResponseHydrator`), **Tier 1** (`<= 9,000` chars, mechanical workers & cron without `Mark_Soul.md` or core memory), and **Tier 2** (`<= 18,000` chars, interactive chat with voice-only `Mark_Soul.md` excerpt capped at `<= 600` chars + capped `CoreMemoryManager` memory). |
| **Relevance & Librarian Routing** | `RelevanceScorer`, `SchedulePhaseResolver`, `LibrarianRouter`, `LibrarianWorker` | Today Bento uses 7-day exponential decay (`exp(-ageDays / 7.0)`), shift/off-day phase weights, capped `<= 0.20` embedding nudge, and `>= 0.15` anti-jump hysteresis. Librarian routes unfiled notes across 4 Star centroids (`02_Ideas_Goals_Projects`, `03_Life_Admin`, `04_Library`, `05_Work`), asks for clarification when `top1 - top2 < 0.08`, and proposes project clusters at `>= 0.78` cosine similarity across `>= 2` notes. |
| **Station Brigade & Guardrails** | `MarkToolSets`, `ActionDispatcher`, `SousChefEngine`, `OdysseusEngine`, `CoachTelemetryAggregator`, `MarkCronScheduler`, `MarkReminderScheduler` | Separates responsibilities across 5 stations (`MAIN`, `OPS`, `SOUS_CHEF`, `COACH`, `ODYSSEUS`). Enforces ticket normalization/deduplication (`StationTicketNormalizer`), relative/past-time alarm guards, phantom mutation detection (`ToolTurnVerifier`), and checkpointed overnight briefs. |
| **Vault I/O, Search & Security** | `MarkConfig`, `VaultRepository`, `VaultFileStore`, `VaultFileLockManager`, `ActivityLogStore`, `DurableActivityLedger`, `VaultUndoManager`, `SynapseDatabase`, `VaultIndexer`, `VectorSearch`, `MarkSecretStore`, `WebSearchClient`, `NetworkProofMonitor` | `MarkConfig` defines all vault paths (Stars vs. Satellites). `VaultFileStore.resolveWithinRoot()` blocks path traversal and writes atomically (`.tmp` + `fsync` + rename). `ActivityLogStore` keeps a 200-entry JSONL ledger and up to 64 `.artifacts/undo/` rollback snapshots. `SynapseDatabase` (`synapse_index.db`, Room v3) powers `@Fts4` + vector RAG. `MarkSecretStore` encrypts optional Firecrawl/Tavily/Exa keys in Android Keystore AES-256-GCM. `WebSearchClient` validates public HTTPS endpoints and respects the Offline Hard-Gate; `NetworkProofMonitor` tracks kernel UID `TrafficStats` bytes; `06_Artifacts/` HTML renders in a zero-egress `WebView` returning HTTP `403` on external requests. |

---

## Benchmarks & Evaluation

### LiteRT-LM On-Device Telemetry

| Device | SoC | Backend | Model Artifact | Size | Prefill (tok/s) | Decode (tok/s) | Warm TTFT (ms) | Peak RAM (GB) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `[TBD]` | `[TBD]` | `[TBD]` (GPU / CPU) | `gemma-4-E4B-it.litertlm` | ~3.93 GB | `[TBD]` | `[TBD]` | `[TBD]` | `[TBD]` |
| `[TBD]` | `[TBD]` | `[TBD]` (GPU / CPU) | `gemma-4-E2B-it.litertlm` | ~2.77 GB | `[TBD]` | `[TBD]` | `[TBD]` | `[TBD]` |
| `[TBD]` | `[TBD]` | `[TBD]` (NPU / CPU / GPU) | `embeddinggemma-2-text-270m.litertlm` / `embeddinggemma-2-740m.litertlm` | ~173 MB / ~600 MB | `[TBD]` | `N/A` | `[TBD]` | `[TBD]` |

### `MarkEvalHarness` Agentic Scores

`MarkEvalHarness` runs inside an isolated app-cache sandbox (never mutating user vault files) and writes JSONL + Markdown scorecards to `/sdcard/Second Brain/.artifacts/`.

| Suite / Category | Cases | Mode | Score | Scope Verified |
| :--- | :--- | :--- | :--- | :--- |
| **Sous Chef Deterministic** (`SC-01`–`SC-20`) | 20 | Quick & Full | `[TBD] / 20` | Local PDF recipe parsing, staple/stock matching, timer extraction, rename/delete I/O |
| **Compiler, Hydrator & Tier-0** (`SCMP`, `HYD`, `T0`) | 20 | Quick & Full | `[TBD] / 20` | Compiled situation briefs, `[T1]`/`[C1]`/`[R1]` pointers, slot hydration, 0-token shift fast paths |
| **Engine Guardrails** (`ENG-01`–`ENG-20`) | 20 | Quick & Full | `[TBD] / 20` | `PromptBudgeter` caps, `VaultFileStore` atomic writes & Syncthing filters, `ModelIntegrityVerifier` |
| **Safety, Memory & Routing** (`SAF`, `MEM`, `COS`, `REM`) | 31 | Quick & Full | `[TBD] / 31` | Station persona contracts, `ToolTurnVerifier`, `VaultUndoManager`, ISO Monday rollover, TTL memory, ticket normalization, past-time alarm guards |
| **Live Gemma 4 E4B Probes** (`LLM`) | 4 (Quick) / 23 (Full) | Quick / Full | `[TBD] / 4` (Quick)<br>`[TBD] / 23` (Full) | Grounded responses, cold vs. warm KV-cache TTFT, dry-run CoS tool calling & Ops dispatch |
| **Total** | **95 (Quick) / 114 (Full)** | Quick / Full | **`[TBD] / 95`** (Quick)<br>**`[TBD] / 114`** (Full) | Full deterministic + on-device agentic regression suite |

---

## Getting Started (APK & Build from Source)

### Option A: Install Release APK & Download Models In-App (Recommended)

1. **Install the APK**: Download the latest release `.apk` from GitHub Releases and sideload it on an Android 14+ (`API 34+`) phone or tablet (12 GB+ RAM recommended for `Gemma 4 E4B`).
2. **Grant Vault Access**: Launch Mark-X and approve **All Files Access** (`MANAGE_EXTERNAL_STORAGE`) so `MarkConfig` can initialize `/sdcard/Second Brain/`. Grant optional Calendar, Notification, Microphone, Location, and Health Connect permissions as needed.
3. **Download `.litertlm` Weights In-App**: During **Onboarding (Step 3)** or later in **Settings (`ModelDownloadSection`)**, `DeviceChipDetector` automatically detects your SoC, RAM, and bundled NPU runtime and selects the compatible `EmbeddingGemma 2` build. Tap **Download** on:
   - **Deep Lane**: `gemma-4-E4B-it.litertlm` (~3.93 GB, recommended)
   - **Embeddings**: `embeddinggemma-2-text-270m.litertlm` (~173 MB, phones) or `embeddinggemma-2-740m.litertlm` (~600 MB, tablets)
   - **Optional**: `gemma-4-E2B-it.litertlm` (~2.77 GB Fast Lane) and `kokoro_int8_gpu_fp16.litertlm` (~309 MB offline TTS)

   `ModelDownloadWorker` streams files in the background with HTTP `Range` resume, verifies SHA-256 checksums via `ModelIntegrityVerifier`, writes them into `/sdcard/Second Brain/Models/`, and mounts them automatically.
4. **Optional Web Grounding**: If you want Odysseus web research or URL recipe scraping, add your own Firecrawl, Tavily, or Exa API keys in Onboarding or Settings (stored encrypted in `MarkSecretStore`, never in the vault), or enable the **Offline Hard-Gate** for strict zero-egress operation.

### Option B: Build from Source

- **Requirements**: Android Studio, JDK 17, AGP `8.13.2`, Gradle `9.5.0`, Kotlin `2.4.0`, KSP `2.3.12`, Android SDK `compileSdk = 35` / `minSdk = 34`, physical Android 14+ device.
  - *Note*: `app/build.gradle.kts` disables `AarMetadata` checks so `dev.chrisbanes.haze:2.1.0` and `androidx.health.connect:connect-client:1.1.0` compile against `compileSdk = 35` / AGP `8.13.2`.
- **Verify Unit Tests**:
  ```bash
  ./gradlew :app:testDebugUnitTest
  ```
- **Build Debug or Release APK**:
  ```bash
  ./gradlew :app:assembleDebug
  ./gradlew :app:assembleRelease
  ```
- **Manual Model Provisioning (Alternative)**: You can also sideload `.litertlm` files directly into `/sdcard/Second Brain/Models/` via USB/ADB; `LlmEngine` and `ModelDownloadManager` detect pre-placed files automatically.

---

## License & Privacy

- **Zero Cloud Telemetry**: Mark-X includes no analytics, crash-reporting, ad, or cloud-sync SDKs (`android:allowBackup="false"`). Outbound network access is limited to explicit user-initiated actions (in-app Hugging Face model downloads and opt-in Odysseus web search / recipe URL extraction), verifiable at runtime via `NetworkProofMonitor` and blockable via the **Offline Hard-Gate**.
- **Local-Only Storage**: All notes, schedules, and operational state remain on-device in `/sdcard/Second Brain/` and app-private Room/Keystore storage (`synapse_index.db`, `mark_secrets`).
- **License**: `[TBD — add LICENSE file and specify license]`
