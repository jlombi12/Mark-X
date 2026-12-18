# Mark-X

An offline-first, zero-cloud Android personal OS running a 5-station local LiteRT-LM brigade over an Obsidian-compatible Markdown vault, governed by deterministic Kotlin state machines.

<!-- Replace with recorded demo GIF -->
![Mark-X Demo GIF](docs/media/mark-x-demo-placeholder.gif)
*(Demo GIF placeholder — replace with a capture of Today Bento, Kitchen, Health, The Desk, and Sky Vault)*

**[▶ Watch the 3-Minute Walkthrough Video (Link TBD)](#)**

---

## Architecture

Mark-X pairs local on-device inference (`litertlm-android` + `EmbeddingGemma`) with deterministic Kotlin governance so every vault mutation, route, schedule, and memory write stays inspectable, recoverable, and under strict path/network/privacy bounds.

```mermaid
flowchart TD
    subgraph Intake["1. Intake Doors"]
        IN_QN["Quick Note Picker (CaptureRouter)"]
        IN_ONB["4-Step Guided Onboarding (OnboardingModal)"]
        IN_CHAT["Station Chat & Offline Voice (StationChatDrawer / OfflineAudioRecorder / MarkVoiceEngine)"]
        IN_NOTIF["Inline Notification Direct Reply (NotificationReplyWorker)"]
        IN_EXT["Recipe URL, PDF & OCR Extractors (RecipeUrlExtractor / LocalPdfRecipeParser / RecipeMediaExtractor)"]
        IN_BRIDGE["Health Connect & 2-Way Calendar Bridges (HealthConnectBridge / AndroidCalendarBridge)"]
    end

    subgraph Runtime["2. LlmEngine Priority Queue & Runtime Hygiene"]
        QUEUE["LlmPriorityCoordinator: FOREGROUND_USER preempts BACKGROUND_MAINTENANCE"]
        LANES["Dual-Lane Gemma 4 (E4B Deep + E2B Fast) & EmbeddingGemma"]
        HYGIENE["RuntimeHygieneMonitor: API 34/35 onTrimMemory + PowerManager Thermal Backoff (0.85 / 0.95)"]
        TIER["ContextTier & PromptBudgeter (Tier 0 Kotlin / Tier 1 Workers / Tier 2 Chat <=600-char Mark_Soul.md)"]
    end

    subgraph Brigade["3. 5-Station Brigade + Librarian"]
        COS["Chief of Staff (MAIN): Today Bento, RelevanceScorer + CoS Spotlight, Intake & Ticket Dispatch"]
        OPS["Ops (OPS): Tasks, Chores, Calendar, Reminders & Shift Overrides"]
        CHEF["Sous Chef (SOUS_CHEF): Kitchen, Inventory, Store-Grouped Groceries & Meal Plan"]
        COACH["Coach (COACH): Health, Training, Habits, Sleep & Recovery"]
        ODY["Odysseus (ODYSSEUS): The Desk, Opt-In Web Search & Checkpointed Overnight Briefs"]
        LIB["Librarian (LibrarianRouter / LibrarianWorker): <0.08 Clarify Margin & >=0.78 Project Clusters"]
    end

    subgraph Guardrails["4. Deterministic Kotlin Guardrails"]
        REPO["VaultRepository (Process Singleton SSOT + awaitInitialized)"]
        JAIL["VaultFileStore.resolveWithinRoot (Root Jail + Atomic .tmp/fsync/rename + VaultFileLockManager)"]
        UNDO["ActivityLogStore (200-entry JSONL) + VaultUndoManager (.artifacts/undo/ Snapshots)"]
        SECRETS["MarkSecretStore (Android Keystore AES-256-GCM DataStore — Zero Vault Secrets)"]
        NETSEC["SSRF-Hardened WebSearchClient & Zero-Egress Artifact WebView (HTTP 403 Block)"]
    end

    subgraph Storage["5. Local-First Storage"]
        VAULT["Syncthing-Safe Obsidian Vault (/sdcard/Second Brain/ Markdown & JSON)"]
        ROOM["App-Private Room SQLite synapse_index.db (v3, @Fts4 notes_fts + EmbeddingGemma Hybrid Search)"]
    end

    Intake --> QUEUE
    QUEUE --> LANES
    HYGIENE --> QUEUE
    TIER --> LANES
    LANES --> Brigade
    IN_QN --> LIB
    Brigade --> Guardrails
    Guardrails --> VAULT
    VAULT -->|"VaultIndexer + VectorSearch"| ROOM
    ROOM -->|"Hybrid RAG Retrieval"| TIER
```

### Key Runtime Components
- **Single-Owner Inference & Preemption (`LlmEngine.kt`, `LlmPriorityCoordinator`)**: Guarantees serialized access to the LiteRT-LM engine while letting interactive `FOREGROUND_USER` requests cooperatively preempt active `BACKGROUND_MAINTENANCE` sweeps (`LibrarianWorker`, `OdysseusNightlyWorker`, `CoreMemoryManager`, `SleepTimeWorker`).
- **API 34/35 Memory & Thermal Hygiene (`RuntimeHygieneMonitor.kt`, `MarkApplication.kt`)**: Registered process-wide via `ComponentCallbacks2` and `PowerManager` thermal listeners. Responds strictly to active `TRIM_MEMORY_UI_HIDDEN` / `TRIM_MEMORY_BACKGROUND` signals and thermal headroom (`>= 0.85f` pauses background jobs & prefers Fast Lane; `>= 0.95f` defers non-interactive inference; handles `NaN` HAL readings gracefully).
- **Tiered Context Budgets (`PromptBudgeter.kt`, `StationContextBuilder.kt`)**:
  - **Tier 0 (`TIER_0_DETERMINISTIC`)**: Zero-token Kotlin fast paths (`ResponseHydrator`, 1-tap Quick Note, UI toggles).
  - **Tier 1 (`TIER_1_MECHANICAL_WORKER`)**: Lean station persona + compiled situation brief for dispatched tickets, `MarkCronScheduler`, and `NotificationReplyWorker` (excludes `Mark_Soul.md` and core memory prose).
  - **Tier 2 (`TIER_2_INTERACTIVE_CHAT`)**: Interactive chat injecting a voice-only excerpt of `Mark_Soul.md` capped at `<= 600` characters alongside `CoreMemoryManager`'s capped core memory block.
- **EmbeddingGemma Relevance & Librarian Routing (`RelevanceScorer.kt`, `LibrarianRouter.kt`)**:
  - Today's Bento board uses a 7-day exponential interaction decay (`exp(-ageDays / 7.0)`), phase scoring (`SchedulePhaseResolver`), capped EmbeddingGemma nudge (`<= 0.20`), and `>= 0.15` anti-jump hysteresis to drive the single-card Chief of Staff `✦ Spotlight`.
  - Unfiled Quick Notes are scored against 4 Star-folder centroids (`02_Ideas_Goals_Projects`, `03_Life_Admin`, `04_Library`, `05_Work`). When `top1Score - top2Score < 0.08f`, Kotlin returns `RouteDecision.Clarify` directly; when saving to `02_Ideas_Goals_Projects/` with `>= 2` notes above `0.78f` cosine similarity, a `PROJECT_CLUSTER` proposal is emitted.

---

## Vault Layout (`Stars` vs. `Satellites`)

All vault paths, Star directories, and Satellite files are defined in one Single Source of Truth: [`MarkConfig.kt`](app/src/main/java/com/example/mark2/core/MarkConfig.kt).

Root directory: `/sdcard/Second Brain/`

### Stars (`CANONICAL_STAR_DIRS`) — Human-Authored Knowledge
Rendered as stars in **Library** (Sky Vault Explorer):
- `00_Inbox/` — Quick triage & unfiled captures
- `01_Weekend_Action/` — Off-day and weekend actionables
- `02_Ideas_Goals_Projects/` — Ideas, goals, and project notes (monitored for `>= 0.78` cosine similarity clusters)
- `03_Life_Admin/` — Life administration notes and `Athletics_Log.md`
- `04_Library/` — Reference notes, Odysseus research briefs, and `04_Library/Recipes/`
- `05_Work/` — Work notes and optional `Work_Schedule.md`

**Core Living Documents & Auxiliary Folders**:
- Living docs: `User_Information.md`, `Preferences.md`, `Mark_Soul.md`, `Work_Schedule.md`
- `06_Artifacts/` — Self-contained single-file HTML/CSS/JS interactive mini-apps (rendered in a zero-egress `WebView`)
- `Models/` — Side-loaded `.litertlm` LLM/embedding weights and local TTS assets
- `sessions/` — Persisted per-station chat session histories (`chat_sessions.json`, `station_*.json`)
- `10_System/` & `99_Archive/` — System skills (`10_System/Skills/`), versioned JSON state (`10_System/state/`), and archived notes

### Satellites (`canonicalSatelliteFiles()`) — Kotlin-Owned Operational State
- **Operational Markdown**: `Grocery_List.md`, `Meal_Plan.md`, `Household_Inventory.md`, `03_Life_Admin/Athletics_Log.md`
- **Vault-Root JSON Ledgers**: `active_tasks.json`, `Recurring_Chores.json`, `Habits.json`, `calendar_events.json`, `cron_jobs.json`, `context_zones.json`, `active_memory.json`, `entity_cards.json`, `today_board_manifest.json`, `greeting_playbook.json`, `proposals.json`, `prep_artifacts.json`, `health_snapshot.json`, `coach_telemetry.json`, `station_sitreps.json`, `persistent_trackers.json`, `odysseus_profile.json`, `editorial_queue.json` (plus non-secret `mark_preferences.json`)
- **Versioned System State (`10_System/state/`)**: `wellness_checkins.json`, `workspace_ui_state.json`, `fridge_postits.json`, `activity_log.jsonl`, `relevance_state.json`, `desk_pillars.json`, `portfolio.json`, `desk_sector_reports.json`
- **Internal Artifacts (`.artifacts/` + Lock Guard)**: `.artifacts/undo/` persisted 1-Tap Undo snapshots, `tool_telemetry.jsonl`, `odysseus_audit.jsonl`, `rotation_timestamps.json`, `memory_flush_ledger.json`, eval scorecards, and `system_locked.tmp`

---

## Benchmarks & Verification

### On-Device Inference Benchmarks (`MarkEvalHarness`)
`MarkEvalHarness` executes 91 deterministic Smart-Code & guardrail checks plus 4 (Quick Mode) or 23 (Full 114-Case Mode) live on-device LLM probes, writing JSONL + Markdown scorecards to `.artifacts/`.

| Lane / Engine | Model Artifact | Decode Speed | TTFT | KV-Cache Hit Rate | Harness Score |
| :--- | :--- | :--- | :--- | :--- | :--- |
| Deep Lane | `Gemma-4-e4b-it.litertlm` | `[TBD] tok/s` | `[TBD] ms` | `[TBD]` | `[TBD] / 114` |
| Fast Lane | `Gemma-4-e2b-it.litertlm` | `[TBD] tok/s` | `[TBD] ms` | `[TBD]` | `[TBD]` |
| Vector / Embeddings | `EmbeddingGemma-2-740m.litertlm` / `EmbeddingGemma-2-mobile.litertlm` | `[TBD] ms / chunk` | `N/A` | `N/A` | `[TBD]` |

### Automated Verification Matrix (Verified Post-Pass 6)
- **JVM Unit Tests (`:app:testDebugUnitTest`)**: **24 / 24 passing** across 8 suites (`0` failures, `0` errors, `0` skipped):
  - `ManifestPrivacyTest` (1 test): enforces zero cloud analytics/telemetry SDKs in `AndroidManifest.xml`
  - `SecurityHardeningTest` (5 tests): path-traversal root jailing, zero-egress WebView rules, SSRF public-HTTPS validation, secret isolation
  - `Step1B2ConsolidationTest` (3 tests): station consolidation (`OPS`) & SSOT invariants
  - `Pass2PolishAndEmptyStatesTest` (3 tests): empty-state handling & Bento layout rules
  - `Pass3RuntimePlumbingTest` (4 tests): `LlmPriorityCoordinator` preemption, `RuntimeHygieneMonitor` policy thresholds & `NaN` handling, `DurableActivityLedger` restart-safe undo, `ContextTier` soul/memory gating
  - `Pass4RelevanceAndRoutingTest` (3 tests): 7-day decay + `0.15` hysteresis, `< 0.08f` ambiguity clarify margin, `>= 0.78f` project cluster proposals
  - `Pass5OnboardingAndIntakeTest` (2 tests): fresh-vault-only auto-trigger & SSOT schedule/secret intake
  - `Pass6HardeningTest` (3 tests): single-thread executor preemption, unloaded-embedding fallback & normalized cosine similarity, pre-mutation undo + restored file reload
- **Live Android Studio Journeys (`app/src/journeysTest/`)**: **3 / 3 passing** on physical hardware with `0` Logcat crashes or uncaught exceptions:
  - `onboarding_walkthrough.journey.xml` — 4/4 steps in non-mutating preview mode
  - `quick_note_capture.journey.xml` — Quick Note saved to `04_Library` and verified in Sky Vault Explorer
  - `smoke_workspaces.journey.xml` — Today → Kitchen → Health → The Desk → Library navigation smoke check

---

## Intentional Design Trade-Offs

1. **App-Private SQLite (`synapse_index.db`) vs. Syncthing WAL Corruption**: Putting a live SQLite database (with `-wal`/`-shm` sidecars) inside `/sdcard/Second Brain/` causes corruption when Syncthing syncs files asynchronously across devices. `SynapseDatabase` forces `synapse_index.db` into app-private internal storage and uses `.fallbackToDestructiveMigration()` (schema v3 with `@Fts4` `notes_fts`), treating SQLite purely as a disposable index rebuilt from Markdown/JSON by `VaultIndexer`.
2. **Sideload `MANAGE_EXTERNAL_STORAGE` + `minSdk = 34`**: Built as a personal sideloaded OS rather than a Play Store app so Mark can read/write an existing Obsidian + Syncthing folder directly without Storage Access Framework latency, while relying on Android 14+ thermal headroom APIs, modern `onTrimMemory` semantics, Health Connect, and Snapdragon OpenCL/NPU libraries.
3. **Pragmatic Monolithic Coordination**: Top-level coordinators (`VaultRepository`, `DashboardScreen`, `LlmEngine`, `MarkToolSets`) are intentionally colocated without multi-module Dagger/Hilt boilerplate, while pure domain logic (`RelevanceScorer`, `LibrarianRouter`, `RuntimeHygieneMonitor`, `PromptBudgeter`, `VaultFileStore`, `DurableActivityLedger`) is decoupled so JVM unit tests run in seconds without an emulator.
4. **`.collectAsState()` Roadmap**: Compose screens currently observe `StateFlow` via `.collectAsState()`. Heavy background loops, clocks (`TodayOverviewPane`), and inference are gated by lifecycle/hygiene checks, while migrating UI collectors to lifecycle-aware `collectAsStateWithLifecycle()` is queued post-release.
5. **Synchronous `@Tool` `runBlocking` Constraint**: `com.google.ai.edge.litertlm:litertlm-android:0.20.0` invokes `@Tool`-annotated methods synchronously on its inference/tool execution thread. Tools that invoke suspend repository/planner operations bridge cleanly via bounded `runBlocking(Dispatchers.IO)` calls off the UI thread.
6. **Stable Legacy WorkManager Keys**: Existing unique WorkManager names (`MarkVII_SleepTimeCompute_Periodic`, `MarkVII_SleepTimeCompute_Immediate`, `MarkVIII_CronExecutor`, `MarkIX_ForceCron_<id>`, `LibrarianBackgroundSweep`, `MarkX_OdysseusNightlyBrief`) are intentionally preserved to avoid creating orphaned duplicate schedules across upgrades.

---

## Prerequisites & Local Setup

### Prerequisites
- **Toolchain**: Android Studio, AGP `8.13.2`, Gradle `9.5.0`, Kotlin `2.4.0`, KSP `2.3.12`, JDK 17 compilation target (`compileSdk = 35`, `minSdk = 34`).
  - *Build note*: `app/build.gradle.kts` disables `AarMetadata` checks so `dev.chrisbanes.haze:2.1.0` and `androidx.health.connect:connect-client:1.1.0` build cleanly against `compileSdk = 35` / AGP `8.13.2`.
- **Target Device**: Physical Android 14+ (`API 34+`) phone or tablet (Snapdragon SoC recommended for Adreno OpenCL GPU & Qualcomm NPU acceleration via `litert-npu-runtime-qualcomm:2.4.0`).
- **On-Device Models** (not bundled in Git — place in `/sdcard/Second Brain/Models/`):
  - `Gemma-4-e4b-it.litertlm` (Deep Lane)
  - `Gemma-4-e2b-it.litertlm` (Fast Lane)
  - `EmbeddingGemma-2-740m.litertlm` or `EmbeddingGemma-2-mobile.litertlm` (Semantic Search, Relevance & Librarian Routing)
  - Optional Kokoro-82M MediaPipe TTS assets for `MarkVoiceEngine`

### Local Setup
1. **Clone & Open**: Clone this repository and open the root project in Android Studio, then run **Gradle Sync**.
2. **Verify Unit Tests**: Run `:app:testDebugUnitTest` (expects `24/24` passing tests).
3. **Deploy to Device**: Connect an Android 14+ device via USB/ADB and deploy `:app` via Android Studio Run.
4. **Grant Permissions**: Approve **All Files Access** (`MANAGE_EXTERNAL_STORAGE`) when prompted so Mark can initialize `/sdcard/Second Brain/`, and grant optional Calendar, Location, Notification, Microphone, and Health Connect permissions as needed.
5. **Place Models & Complete Onboarding**: Push `.litertlm` weights into `/sdcard/Second Brain/Models/` and step through (or skip) the 4-step `OnboardingModal` to configure your baseline `Work_Schedule.md`, optional encrypted Firecrawl/Tavily/Exa web search keys (`MarkSecretStore`), and optional starting seeds.

---

## Known Limitations
- **Model Weights Excluded**: Large `.litertlm` model binaries are not included in the repository and must be provisioned onto device storage manually.
- **Sideload Distribution Only**: Declares `MANAGE_EXTERNAL_STORAGE`, `allowBackup="false"`, and zero third-party analytics/crash-reporting SDKs; not packaged for Play Store scoped-storage distribution.
- **Release Minification Disabled**: `release` build type currently sets `isMinifyEnabled = false` while R8 keep rules are finalized.
- **Opt-In Web Grounding**: Odysseus research and URL recipe extraction require internet access and optional Firecrawl/Tavily/Exa API keys stored in `MarkSecretStore`.
- **Thermal Headroom HAL Variance**: Devices whose HAL returns `NaN` for `PowerManager.getThermalHeadroom()` fall back to discrete `PowerManager` thermal status levels.
- **Badge Label Transition**: `MarkConfig.APP_VERSION_BADGE` still reads `MK-IX ⚡` in the top bar during the Mark-X architecture transition.

---

## Roadmap
- **Two-Tier Local Brain**: Dynamically split always-warm `Gemma-4-e2b-it` Fast Lane inference (sub-second triage, slot parsing, notification replies, and thermal-backoff continuity) from `Gemma-4-e4b-it` Deep Lane inference (multi-tool orchestration and Odysseus deep synthesis).
- **Declarative Generative UI**: Evolve static Bento cards and sandboxed single-file HTML mini-apps (`06_Artifacts/`) into schema-validated, deterministic Jetpack Compose UI surfaces generated on demand under Kotlin guardrails, alongside `collectAsStateWithLifecycle()` adoption and full R8 release minification.
