# Mark2 Autonomous Pass Queue

- [x] Pass 1: Security Hardening, Keystore Secrets, SSOT Registry & Dispatch/Time Fixes
- [x] Pass 2: Bento Unification, Empty-Until-Earned UI, Experimental Fridge Toggle & Quick Note Picker
- [x] Pass 3: Runtime Priority Queue, Thermal/Memory Backoff, Durable Activity Log + Undo & Tiered Context
  - Added `LlmPriorityCoordinator` + idempotent `warmUpIfIdle` in `LlmEngine.kt` and `RuntimeHygieneMonitor.kt` (API 34/35 `onTrimMemory` + `PowerManager` thermal headroom backoff).
  - Created `ActivityLogStore.kt` (`10_System/state/activity_log.jsonl`, 200-entry cap, root-jailed `.artifacts/undo/` snapshots), upgraded `VaultUndoManager`, registered `ACTIVITY_LOG_JSONL` in `MarkConfig.kt`/`BrainVaultUI.kt`, and added Recent Activity + 1-Tap Undo tab in `AutomationsAndPlacesModal.kt`.
  - Formalized `ContextTier` (Tier 0/1/2) & <=600-char voice-only `Mark_Soul.md` in `PromptBudgeter.kt` and `StationContextBuilder.kt`; wired Tier 1 into `ChatViewModel` tickets, `MarkCronScheduler`, and `NotificationReplyWorker`.
  - Added `Pass3RuntimePlumbingTest.kt` (4 tests); native IDE `:app:testDebugUnitTest` & `:app:assembleDebug` passed.
  - Deployed to tablet `<connected-tablet>`, verified `smoke_workspaces` across Today/Kitchen/Health/The Desk/Library, and confirmed 0 crashes/exceptions in Logcat.
- [x] Pass 4: EmbeddingGemma Relevance Engine, Librarian Vector Routing/Clustering & CoS Spotlight
  - Created `RelevanceScorer.kt` (`10_System/state/relevance_state.json`, 7-day `exp(-ageDays/7.0)` decay, phase relevance, <=0.20 EmbeddingGemma nudge, >=0.15 anti-jump hysteresis) and registered `RELEVANCE_STATE_JSON` in `MarkConfig.kt` / `BrainVaultUI.kt`.
  - Created `LibrarianRouter.kt` (4 Star-folder EmbeddingGemma centroid routing + keyword fallback, <0.08f `RouteDecision.Clarify` margin, >=0.78f `02_Ideas_Goals_Projects/` cluster detector emitting `PROJECT_CLUSTER` `ProposalItem`) and wired into `CaptureRouter.kt`, `DashboardScreen.kt`, `LibrarianWorker.kt`, and `ProposalEngine.kt`.
  - Added single-card Chief of Staff Spotlight border + `✦ Spotlight` accent chip in `TodayOverviewPane.kt` driven by `TodayBoardSnapshot`.
  - Added `Pass4RelevanceAndRoutingTest.kt` (3 tests); native IDE `:app:testDebugUnitTest` passed in 11s.
  - Verified live on tablet `<connected-tablet>` (`✦ Spotlight` chip, `quick_note_capture`, and `smoke_workspaces` across Today/Kitchen/Health/The Desk/Library) with 0 Logcat crashes/exceptions.
- [x] Pass 5: Fresh-Vault Onboarding Walkthrough & Unified Intake Doors
  - Added `onboardingCompleted` (`onboarding_completed`) to `WorkspaceUiStateData` in `VaultModels.kt` plus upgrade-safe `resolveOnboardingAutoTrigger`, SSOT `saveWeeklyWorkSchedule` (`Work_Schedule.md`, preserving `## Overrides`), `addHabit`, `setPreferredGroceryStore`, and preview-safe `applyOnboardingIntake` in `VaultRepository.kt`.
  - Created 4-step skippable `OnboardingModal.kt` (`rememberSaveable` state, `imePadding()` + `navigationBarsPadding()`, local `.litertlm` model scan, encrypted `MarkSecretStore` key intake, 100% opt-in starting seeds, and non-mutating `PREVIEW MODE`).
  - Wired fresh-vault auto-show + **"Preview Onboarding Walkthrough"** button in `MarkVDiagnosticsModal` inside `DashboardScreen.kt`.
  - Added `Pass5OnboardingAndIntakeTest.kt` (2 test suites) and `app/src/journeysTest/onboarding_walkthrough.journey.xml`; native IDE `:app:testDebugUnitTest` (11s) and `:app:assembleDebug` passed.
  - Verified live on tablet `<connected-tablet>` (populated vault did not auto-trigger, `onboarding_walkthrough` preview 4/4 steps with zero vault mutation, `quick_note_capture` to `04_Library`, and `smoke_workspaces` across Today/Kitchen/Health/The Desk/Library) with 0 Logcat crashes/exceptions.
- [x] Pass 6: Pre-Release Hardening, Concurrency Fixes & Public-Repo Scrub
  - Milestone 6A (`VaultRepository` process singleton + `awaitInitialized()`, `MarkApplication` process-wide `RuntimeHygieneMonitor`, Room v3 `SynapseDatabase` `@Fts4` `notes_fts` + `.fallbackToDestructiveMigration()` + `VectorSearch` logging, `LlmEngine` caller-thread lane preemption + `channelFlow` streaming + background routing in `Planner`/`OdysseusEngine`, pre-mutation `VaultUndoManager` + `ActivityLogStore` + `FileObserver.MOVED_TO` / `reloadRestoredFiles`, unloaded-`EmbeddingGemma` fallbacks & normalized `cosineSimilarity`).
  - Milestone 6B (offloaded synchronous UI/settings disk I/O in `SousChefPane`, `AutomationsAndPlacesModal`, `DashboardScreen`, `BrainVaultUI` onto `Dispatchers.IO`, lifecycle-gated clock loop in `TodayOverviewPane`, `CancellationException` rethrow in `DeskMarketCollector`, pinned `mediapipe:tasks-audio:1.4.0`, removed unused deps/`libs.versions.toml`/Jetifier/dead classes/`ACCESS_BACKGROUND_LOCATION`/`MarkForegroundService`, scrubbed PII in `MarkEvalHarness`/`SituationCompiler`, cleaned `.gitignore` and `PASS_QUEUE.md`).
  - `:app:testDebugUnitTest` + `:app:assembleDebug` passed (24/24 unit tests across 8 suites including `Pass6HardeningTest`, `SecurityHardeningTest`, `ManifestPrivacyTest`; 0 failures, 0 errors, 0 skipped).
  - Verified live on `<connected-phone>` via native IDE Run (`Mark.app`), all 3 Journeys (`onboarding_walkthrough` 4/4 preview steps, `quick_note_capture` saved `Journey_Smoke_Note_20261217_145811.md` to `04_Library` verified in Sky Vault Explorer, `smoke_workspaces` across Today/Kitchen/Health/The Desk/Library), and native Logcat (0 crashes/uncaught exceptions, 0 `no such table: notes_fts` warnings).
- [ ] Pass 8: Planner Errand vs. At-Home Off-Day Clustering, Off-Day Capacity Caps & Workday Confirmation

---

## Pass 3 Spec — Runtime Queue, Thermal/Memory Backoff, Trust Ledger & Tiered Context (100% Plumbing)

### 3.1 Serialized `LlmEngine` Priority Queue & Silent Warm-Up
- Add a clean priority execution coordinator in `LlmEngine.kt` with two lanes: `FOREGROUND_USER` (interactive chat, voice, dispatched user tickets) and `BACKGROUND_MAINTENANCE` (`LibrarianWorker`, `OdysseusEngine` nightly, `CoreMemoryManager` pre-compaction flush, `SleepTimeWorker`).
- Guarantee serialized execution on the underlying LiteRT-LM engine (preventing concurrent conversation/KV-cache collisions), with strict foreground preemption: any waiting or active background job yields cooperatively when `FOREGROUND_USER` requests inference.
- Add an idempotent `warmUpIfIdle(context)` hook called after storage permission is ready so the first user message doesn't hit cold-start latency.

### 3.2 API 34/35 Memory & Thermal Hygiene
- Create `app/src/main/java/com/example/mark2/llm/RuntimeHygieneMonitor.kt` (registered via `Application`/`MainActivity` `ComponentCallbacks2` + `PowerManager`):
  - React to the active Android 14/15 `onTrimMemory` levels (`TRIM_MEMORY_UI_HIDDEN` and `TRIM_MEMORY_BACKGROUND`) — do NOT rely on deprecated `TRIM_MEMORY_RUNNING_*` or `onLowMemory()`. On `TRIM_MEMORY_UI_HIDDEN`, clear disposable caches/idle conversation handles; on `TRIM_MEMORY_BACKGROUND`, pause background workers and unload idle secondary models if `ActivityManager.MemoryInfo.lowMemory` is true or available RAM falls below threshold.
  - Wire `PowerManager.addThermalStatusListener` + `PowerManager.getThermalHeadroom(10)` (handling `NaN` gracefully when unsupported):
    - `THERMAL_STATUS_MODERATE` or headroom >= `0.85f` -> pause background LLM/embedding jobs and prefer Fast Lane (`E2B`) when available.
    - `THERMAL_STATUS_SEVERE`+ or headroom >= `0.95f` -> defer non-interactive inference and surface a clean status pill string in `LlmEngine.backendStatus`.
- Keep all decision logic pure/testable on JVM via injected state snapshots.

### 3.3 Durable Activity Log (`10_System/state/activity_log.jsonl`) + Unified Undo
- Register `ACTIVITY_LOG_JSONL = File(STATE_DIR, "activity_log.jsonl")` in `MarkConfig.kt` and include it in `canonicalSatelliteFiles()` (with short label `"ACTIVITY"` in `BrainVaultUI.kt`).
- Upgrade `VaultUndoManager` (or create `ActivityLogStore.kt`) so every mutating tool call and background Librarian/Odysseus mutation appends a compact JSONL entry (`id`, `timestamp_ms`, `station`, `action`, `summary`, `affected_files`, `undo_snapshot_id`, `undone: Boolean`) capped/pruned cleanly to the latest 200 entries.
- Persist undo snapshots under `MarkConfig.ARTIFACTS_ROOT/undo/` (strictly guarded by `VaultFileStore.resolveWithinRoot`) so 1-Tap Undo survives app restarts, and expose a compact Recent Activity viewer inside Settings/Automations with 1-Tap Undo.

### 3.4 Tiered Context Architecture (Tier 0 / Tier 1 / Tier 2) & Voice-Only `Mark_Soul.md`
- Formalize context budgets in `PromptBudgeter.kt` and `StationContextBuilder.kt`:
  - **Tier 0 (0-token Kotlin):** Deterministic fast paths (ResponseHydrator, 1-tap Quick Note, UI toggles).
  - **Tier 1 (Mechanical Workers — `launchDispatchedTickets`, `MarkCronScheduler`, `NotificationReplyWorker`):** Lean station persona + compiled situation brief + verbatim user message; NO `Mark_Soul.md`, NO `Preferences.md` prose (`includeCoreMemory = false`).
  - **Tier 2 (Interactive Chat — `MAIN`, `OPS`, `SOUS_CHEF`, `COACH`, `ODYSSEUS`):** Inject a hard-capped (<= 600 chars) **voice-only** excerpt of `MarkConfig.SOUL_FILE` (`Mark_Soul.md`) alongside `CoreMemoryManager.buildCappedCoreMemoryBlock()`, enforcing a strict total character/token ceiling via `PromptBudgeter`.

### Pass 3 Exit Criteria
- Unit tests covering: (1) foreground queue preemption over background job, (2) thermal/memory policy transitions (`TRIM_MEMORY_UI_HIDDEN`, `TRIM_MEMORY_BACKGROUND`, headroom 0.85/0.95, `NaN`), (3) durable `activity_log.jsonl` append + undo restoration surviving re-instantiation, (4) Tier 1 excludes `Mark_Soul.md` & `Preferences.md` while Tier 2 includes capped `Mark_Soul.md`.
- Native IDE Build + Unit Tests green; if tablet connected, deploy + run `smoke_workspaces.journey.xml` + verify zero crashes in Logcat.

---

## Pass 4 Spec — EmbeddingGemma Relevance Engine, Librarian Routing & CoS Spotlight

### 4.1 Decayed Relevance Scorer + Anti-Jump Hysteresis
- Create `app/src/main/java/com/example/mark2/domain/RelevanceScorer.kt` + `10_System/state/relevance_state.json` (registered in `MarkConfig.kt` + `canonicalSatelliteFiles()`):
  - Track workspace/card interaction timestamps with a 7-day exponential decay curve (`exp(-ageDays / 7.0)`).
  - Combine phase relevance (work shift vs. off-day from `SchedulePhaseResolver`), decayed recency, and a capped EmbeddingGemma similarity nudge (<= 0.20 weight) into a `TodayBoardSnapshot`.
  - Apply anti-jump hysteresis (require a >= `0.15` score margin before reordering cards) so UI order adapts smoothly without jumping between taps.

### 4.2 Deterministic Librarian Vector Routing & Project Clustering
- Create `app/src/main/java/com/example/mark2/domain/LibrarianRouter.kt`:
  - Given a raw note without a user-selected folder, compute EmbeddingGemma cosine similarity against folder centroids/examples for the 4 canonical Star folders (`02_Ideas_Goals_Projects`, `03_Life_Admin`, `04_Library`, `05_Work`), falling back cleanly to keyword scoring if embeddings are unavailable.
  - **Deterministic Ambiguity Margin:** If `top1Score - top2Score < 0.08f` (e.g., a recipe scoring close between `04_Library` and `05_Work`), return `RouteDecision.Clarify(topFolder, runnerUpFolder, prompt)` so Kotlin asks the user directly instead of letting Gemma 4B guess.
  - **Cluster Detection in `02_Ideas_Goals_Projects/`:** When saving a note to `02_Ideas_Goals_Projects/`, check cosine similarity against existing project notes; if >= 2 related notes exceed `0.78f` similarity, emit a `ProposalItem` suggesting linking/consolidating them or promoting them into a Desk Pillar for Odysseus.
- Wire `LibrarianRouter` into `CaptureRouter` / Quick Note auto-route and `LibrarianWorker`.

### 4.3 Chief of Staff Spotlight Layer (Thin UI Payoff)
- In `TodayOverviewPane.kt`, highlight the single highest-priority Bento card from `TodayBoardSnapshot` with a subtle phase-aware Spotlight border/accent chip—never hiding or scrambling the other cards.

### Pass 4 Exit Criteria
- Unit tests covering: (1) 7-day decay + anti-jump hysteresis stability, (2) `LibrarianRouter` returning `AutoRoute` on wide margin and `Clarify` when top-2 margin < `0.08f`, (3) `02_Ideas_Goals_Projects/` cluster detection emitting a consolidation proposal when similarity >= `0.78f`.
- Native IDE Build + Unit Tests green; if tablet connected, deploy + run Journeys + check Logcat.

---

## Pass 5 Spec — Fresh-Vault Onboarding & Unified Intake Doors

### 5.1 First-Launch Guided Walkthrough (Empty Vault Only)
- Create a clean, skippable `OnboardingModal.kt` triggered once when `onboardingCompleted == false` in `workspace_ui_state.json` AND the vault is freshly initialized:
  1. **Meet Your 5 Human Folders** (explaining `01_Weekend_Action`, `02_Ideas_Goals_Projects`, `03_Life_Admin`, `04_Library`, `05_Work` + Core-3 files).
  2. **Schedule & Off-Days Intake** (writes cleanly to `Work_Schedule.md` via `VaultRepository`).
  3. **Optional Models & Web Search Keys** (shows local `.litertlm` model detection status in `Models/` and lets users paste optional Firecrawl/Tavily/Exa keys straight into encrypted `MarkSecretStore.kt`).
  4. **Quick Starting Seeds (100% Opt-In):** Lets the user optionally add their first Desk Pillar, first habit, or preferred grocery store—never forced, never pre-filled with personal data.

### 5.2 "Many Input Doors, One Satellite" Verification
- Ensure every intake path (Onboarding, UI dialogs, Quick Note, Chat tools) writes strictly through the same `VaultRepository` / `MarkSecretStore` SSOT methods.

### Pass 5 Exit Criteria
- Unit tests covering: (1) onboarding triggers only when `onboardingCompleted == false` on a fresh vault and stays dismissed once completed, (2) onboarding schedule & key intake writes to `Work_Schedule.md` and `MarkSecretStore` without writing secrets to `mark_preferences.json`.
- Native IDE Build + Unit Tests green; if tablet connected, deploy + run all Journeys + verify zero Logcat crashes.

---

## Pass 8 Spec — Planner Errand vs. At-Home Off-Day Clustering, Off-Day Capacity Caps & Workday Confirmation

### 8.1 Errand (Out-of-House) vs. At-Home Task Classification
- Add deterministic task context classification (`ERRAND` vs. `AT_HOME`) in `Planner.kt` (learned preferences -> keyword heuristics -> lightweight LLM fallback when ambiguous).
- Ensure `ERRAND` tasks and anything above `medium` weight or `low-medium` priority are strictly routed toward off days (never silently dropped onto work days).

### 8.2 Off-Day Load Budgeting & Capacity Ceilings
- Enforce explicit per-off-day load budgets (combining task weights + due off-day chores + existing calendar events) so `Planner` detects when an off day is already full and spills excess tasks onto the next available off day rather than overbooking one day.

### 8.3 Context Batching Across Multiple Off Days
- When multiple off days exist in the upcoming window, cluster `ERRAND` (out-of-the-house) tasks together on one off day and `AT_HOME` medium/heavy tasks together on a separate off day whenever capacity allows.

### 8.4 Workday Suitability & Confirmation Prompts
- Identify lightweight/flexible tasks that can realistically fit on a work day (pre-shift/post-shift) and emit a user-facing confirmation proposal/follow-up (`FollowupItem` / `ProposalItem`) asking whether placing them on that work day is acceptable before finalizing, instead of silently auto-committing ambiguous placements.

### Pass 8 Exit Criteria
- New `PlannerClusteringTest.kt` covering: (1) errand vs. at-home classification, (2) errand tasks clustered onto one off day and at-home tasks onto another off day, (3) off-day capacity cap preventing overbooking, (4) workday placement emitting a confirmation prompt/proposal, (5) every scheduled task always emits a concrete ISO `scheduledDate`.
- Native IDE `:app:compileDebugKotlin` & `:app:testDebugUnitTest` green; if device connected, deploy via IDE Run + inspect Logcat for zero crashes/exceptions.
