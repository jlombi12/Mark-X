# Mark-X

**Dump messy thoughts by voice or text — Mark turns them into a calm, organized day. 100% private on your phone. Zero servers. Zero subscription.**

![Android · Kotlin · Jetpack Compose](https://img.shields.io/badge/Android-Kotlin%20%C2%B7%20Jetpack%20Compose-3DDC84?style=flat-square&logo=android&logoColor=white)
![Gemma 4 E4B · LiteRT-LM](https://img.shields.io/badge/On--Device%20AI-Gemma%204%20E4B%20%C2%B7%20LiteRT--LM-4285F4?style=flat-square)
![100% Local Vault](https://img.shields.io/badge/Storage-100%25%20Local%20Vault-111111?style=flat-square)
![Release v1.1.1](https://img.shields.io/badge/Release-v1.1.1-D97706?style=flat-square)

> **[Watch the 3-Minute Demo →](https://www.loom.com/share/14413b563b6845fc89958b7f7d68b649)**

---

## Why Mark Exists

Every cloud AI assistant wants your calendar, notes, location, and half-baked thoughts sitting on someone else's servers — and somehow still feels like talking to a chatbox instead of a sharp chief of staff.

Mark was built to run completely locally on a real Android phone. Everything lives as plain Markdown and JSON inside a folder *you* own, protected by deterministic Kotlin guardrails rather than model goodwill. Toss errands, chores, notes, and deadlines at Mark whenever they pop into your head — he sorts the chaos around your actual work shifts so your off-time stays yours.

---

## What It Actually Feels Like

- **Today** — A calm daily brief (`TodayOverviewPane`), an off-day bandwidth planner (`Planner`) that batches errands vs. at-home work and adapts cleanly to 0, 1, 2, or 3+ off-day weeks, and a 30-day Horizon Radar that surfaces upcoming milestones while respecting sleep-window quiet hours.
- **Ask Mark** — Talk or type (`StationChatDrawer`, `OfflineAudioRecorder`, `MarkVoiceEngine`). Routine single-intent commands hit the deterministic `<50 ms`, zero-token Tier 0 path (`Tier0FastPath`) with a 1-tap **Undo** chip (`VaultUndoManager`), while live spoken captions (`ProactiveNotificationCaptionBanner`) highlight words as Mark speaks and automatically yield when your phone is muted.
- **Library & Desk** — A clean 3-tab Liquid Glass shell (**Today**, **Ask Mark**, **Library**) backed by modular project Bentos (`DeskWorkspaceVisuals`), milestone chapters with sub-steps, continuous `0.0–10.0` effort weight sliders (`EffortWeightCodec`), Markdown lists, and recurring chores. Optional packs (**Kitchen**, **Wellness**, **Research Desk**) stay tucked inside Library and off by default until you want them.
- **3-Way Offline Saved Places & Geofences** — Pin places locally (`places.json` with `Small 150m`, `Medium 250m`, and `Wide 400m` presets) from the top-right collapsible **Location Bubble** (`LocationBubbleAndPopup`), directly from the **Google Maps Share Sheet** (`QuickCaptureOverlayActivity` + `GoogleMapsLinkParser`), or via automatic **proper-noun tagging** (`ProperNounPlaceTagger`) that links spots like *Trader Joe's* to matching lists, notes, and tasks for arrival reminders (`GeofenceArrivalEngine`).
- **First-Minute Animated Setup** — No `MANAGE_EXTERNAL_STORAGE` wall. Pick or create a Scoped Storage folder (`ACTION_OPEN_DOCUMENT_TREE`), pull the unified local model bundle in-app (`Gemma 4 E4B`, `EmbeddingGemma 2`, and `Kokoro-82M` via `ModelDownloadManager` / `ModelDownloadWorker`), and breeze through 7 editorial slides powered by stateless 1-tool-per-slide dispatch (`OnboardingSlideToolDispatcher`) with instant Kotlin fallback.

---

## Architecture & Engineering Decisions

### Hybrid Execution + Blackboard Architecture

```mermaid
flowchart TD
    IN["User Input (Voice / Text / Widget / Share Sheet)"] --> T0["Tier 0 Fast Path (Deterministic Kotlin, <50 ms, 1-Tap Undo)"]
    T0 -->|"High-confidence single intent"| VAULT["VaultRepository & VaultFileStore (Atomic .tmp + fsync + SAF Mirror)"]
    T0 -->|"Multi-intent / reasoning / chat"| ROUTE["ToolPreRouter (3-6 Scoped Tools per Turn)"]

    subgraph Tier1["Tier 1 Local Inference (Gemma 4 E4B via LiteRT-LM)"]
        ROUTE --> LLM["LlmEngine (Gemma 4 E4B / E2B, Priority Queue & Thermal Hygiene)"]
        LLM --> VAL["ToolArgumentValidator (Schema Normalization & ISO Dates)"]
        VAL --> LOOP["ToolLoopGuard (Dedup, Call Cap & Failure Breaker)"]
        LOOP --> EXEC["Native Kotlin ToolSets (MarkToolSets)"]
        EXEC --> VERIFY["ToolTurnVerifier (Write-Mutation Check & Phantom-Claim Retry)"]
    end

    EXEC --> VAULT
    VAULT --> UNDO["VaultUndoManager & ActivityLogStore (Pre-Mutation Snapshots)"]
    VAULT --> BB["Station Blackboard (Read-Only Pulse in SituationCompiler)"]
    BB --> MAIN["Mark (MAIN — Sole User-Facing Voice)"]
    VERIFY --> MAIN
```

### Blackboard & Station Status Cards

Sub-systems (`OPS`, `SOUS_CHEF`, `COACH`, `ODYSSEUS`) never cross-talk in plain English or burn LLM turns handing messages back and forth. Instead, `SituationCompiler` compiles a lean, read-only **Station Blackboard** pulse directly from in-memory state — open task counts, shift collisions, meal slots, grocery/pantry totals, habit progress, 30-day Horizon Radar items, and active sitreps — and hands it to Mark (`MAIN`) as the single user-facing voice. Zero multi-agent telephone, zero drift.

### Why Native Kotlin Over WebView / JS Skills

- **RAM headroom next to multi-GB weights:** `Gemma 4 E4B` (`~3.9 GB`) plus `EmbeddingGemma 2` (`~173 MB`) and `Kokoro-82M` (`~309 MB`) already push mobile memory hard. Running every tool, planner, and UI surface in native Kotlin/Compose avoids carrying a Chromium/JS runtime alongside LiteRT-LM, letting `RuntimeHygieneMonitor` manage Android 14/15 `onTrimMemory` and `PowerManager` thermal headroom cleanly.
- **Direct Android OS & Undo integration:** Two-way Calendar sync (`AndroidCalendarBridge`), Health Connect (`HealthConnectBridge`), Scoped Storage SAF (`VaultStorageManager`), exact-alarm reminders, Home Screen Widget / Quick Settings Tile / Share Sheet capture, and atomic pre-mutation Undo snapshots all sit in one typed Kotlin layer with zero bridge serialization overhead.
- **4B tool-calling reliability:** Small on-device models degrade fast when handed 20+ tools or loose schemas. `ToolPreRouter` narrows each turn to **3–6 scoped tools** (`MIN_ROUTED_TOOLS = 3`, `MAX_ROUTED_TOOLS = 6`), `ToolArgumentValidator` normalizes dates/enums before execution, `ToolLoopGuard` breaks duplicate or failing call loops, and `ToolTurnVerifier` checks real `mutatedFiles` so Mark cannot claim an edit he never wrote.

### 1 Vault Folder = 1 Isolated Profile

Every note, task list, schedule, chore, saved place, and state file lives as plain `.md`, `.json`, or `.jsonl` inside the user-selected SAF folder (`VaultStorageManager` + `MarkConfig`). Point Mark at a different folder and you get a completely isolated profile — while `ModelStorageManager` resolves shared on-device `.litertlm` weights in place (`ACTION_OPEN_DOCUMENT` persisted URIs, custom Models SAF folder, or `Downloads/Mark/Models/`) so switching vaults never duplicates multi-GB model files.

---

## Security & Adversarial Hardening (`v1.1.0`)

Mark treats everything outside the user's direct command — pasted text, shared intents, scraped pages, and even model outputs — as untrusted input.

- **Native C++ boot crash-loop sentinel quarantine** (`LlmEngine.kt`) — Writes an `init_pending_<model>.flag` sentinel before initializing native LiteRT-LM weights. If a corrupt or incompatible model aborts the process mid-load, the next cold start quarantines only that model into `ERROR` with a clear retry/swap prompt instead of boot-looping the app.
- **Outside-app capture guardrails & control-token smuggling defense** (`ToolGuardrails.kt`, `PromptBudgeter.kt`, `CaptureRouter.kt`, `MarkToolSets.kt`) — `PromptBudgeter.sanitizeUntrustedText` strips Gemma control tokens (`<|...|>`), `<think>` tags, and internal structural markers (`<compiled_situation_brief>`, `[SILENT TOOL VERIFIER`, `[SILENT RECOVERY`, `## Live State`, `User:`/`Mark:`) before prompt assembly. `CaptureRouter` drops destructive directives from passive captures and hard-caps additive actions at `MAX_CAPTURE_ACTIONS` (`4`). `ToolTurnVerifier` enforces direct user-prompt intent checks on destructive and web-lookup tools.
- **Exported `ACTION_SEND` `file:` URI & self-`FileProvider` exfiltration blocking** (`QuickCaptureOverlayActivity.kt`, `VaultRepository.kt`, `MarkApplication.kt`) — `isAllowedIncomingAttachmentUri` and `isAllowedAttachmentUri` reject `file://` URIs, missing authorities, and self-`${applicationId}.fileprovider` URIs on incoming shares so external apps cannot bounce Mark's own exports back into the vault. Stale files in `shared_exports/` are pruned after 10 minutes on startup.
- **Canonical vault-boundary path-traversal jailing** (`VaultFileStore.kt`, `VaultRepository.kt`, `DeskModels.kt`) — `VaultFileStore.resolveWithinRoot` resolves canonical paths and rejects blank inputs, leading slashes, NUL bytes, and `..` escapes. List deletion (`VaultRepository.deleteVaultListFile`) and project note resolution (`DeskMetadataCodec`) enforce strict canonical containment inside the active vault.
- **SSRF redirect/host-allowlist protection & HTTPS-only transport** (`WebSearchClient.kt`, `SavedPlacesManager.kt`, `ModelDownloadWorker.kt`, `network_security_config.xml`) — `cleartextTrafficPermitted="false"` is enforced app-wide. `WebSearchClient.validatePublicHttpsUrl` blocks non-HTTPS schemes and private/loopback/link-local/CGNAT/multicast/ULA targets on the initial URL and on every manual redirect hop (`instanceFollowRedirects = false`). `GoogleMapsLinkParser.isAllowedGoogleMapsUrl` locks short-link coordinate lookups to an explicit Google Maps host allowlist and honors the `offlineHardGate` toggle.
- **Keystore-backed secrets, backup lockdown & redacted telemetry** (`MarkSecretStore.kt`, `AndroidManifest.xml`, `MarkToolSets.kt`) — Optional Firecrawl/Tavily/Exa API keys are encrypted with an Android Keystore 256-bit `AES/GCM/NoPadding` key (`mark_api_secrets_v1`) in app-private DataStore and never written to the vault or `mark_preferences.json`. `AndroidManifest.xml` enforces `android:allowBackup="false"` with explicit `backup_rules.xml` / `data_extraction_rules.xml` exclusions, zero third-party analytics/crash SDKs (guarded by `ManifestPrivacyTest`), and redacted tool telemetry logging status, latency, and `arg_len` without raw prompt or receipt contents.

---

## Testing & Verification

The repository includes **26 JVM unit test suites (149 `@Test` cases)** in [`app/src/test/java/com/example/mark2/`](app/src/test/java/com/example/mark2/), **5 Android Journeys** in [`app/src/journeysTest/`](app/src/journeysTest/), and a **114-case on-device evaluation harness** ([`MarkEvalHarness.kt`](app/src/main/java/com/example/mark2/domain/MarkEvalHarness.kt)) combining **91 sandboxed deterministic checks** with **23 live Gemma 4 E4B probes**.

- **Security & Privacy Regression Suites:** `FinalSecurityAuditHardeningTest.kt`, `SecurityHardeningTest.kt`, `ManifestPrivacyTest.kt`
- **Deterministic Time, Quiet Hours & Off-Day Planning (injectable `java.time.Clock`):** `Pass8ChiefOfStaffAndClockTest.kt`, `Pass9PlacesGeofenceVoiceAndOnboardingTest.kt`, `MonthCalendarTest.kt`
- **Tier 0 Fast Path, Tool Guardrails, Runtime Hygiene & Model Storage:** `Pass6FastPathAndGuardrailsTest.kt`, `Pass3RuntimePlumbingTest.kt`, `Pass4RelevanceAndRoutingTest.kt`, `Pass6HardeningTest.kt`, `ModelStorageManagerTest.kt`, `Pass7ModelDownloaderAndChipTest.kt`
- **Vault, Desk, Onboarding, Voice & Consumer Shell:** `Pass7AVaultBriefAndDownloadTest.kt`, `Pass7BDeskLibraryPlannerTest.kt`, `Pass7CVoiceSlideshowWeightAndDeleteTest.kt`, `Pass5OnboardingAndIntakeTest.kt`, `Pass5LiquidGlassThemeTest.kt`, `ConsumerUxCleanupTest.kt`, `Prompt1First60SecondsTest.kt`, `Prompt2ConsumerSweepTest.kt`, `Prompt3LiquidNavShellTest.kt`, `TodayAskMarkAndIconTest.kt`, `PolishPassVerificationTest.kt`, `Pass2PolishAndEmptyStatesTest.kt`, `P0P1FixesTest.kt`, `Step1B2ConsolidationTest.kt`
- **UI Journeys (`.journey.xml`):**
  - `consumer_ux_cleanup.journey.xml` — 3-tab shell, Quick Add orb, Mark's Brain, Tier 0 Undo, Saved Places bubble, 4-group Settings, Developer & Diagnostics, Replay Intro, and launch tooltips
  - `post_swe_ux_smoke.journey.xml` — Cold-start first-60-seconds onboarding, Scoped Storage folder picker, 7 editorial slides, and contextual permissions
  - `onboarding_walkthrough.journey.xml` — Non-mutating Replay Intro preview walkthrough
  - `quick_note_capture.journey.xml` — Unified Brain Dump capture, Undo receipt, and Library search
  - `smoke_workspaces.journey.xml` — 3-tab shell, optional add-on packs inside Library, and Ask Mark memory sheet
- **On-Device Eval Harness (`MarkEvalHarness.kt` — `Quick (95)` / `Full 114-Case` in Settings → Developer & Diagnostics):**
  - **Deterministic grading (zero LLM-as-judge):** All 114 cases evaluate via strict Kotlin assertions (`boolean` checks, regex, `kvCacheHit`, and dry-run captured tool calls), writing a JSONL + Markdown scorecard to `.artifacts/` without mutating user notes
  - **91 Sandboxed Checks** *(isolated temp `cacheDir` sandbox)* — Sous Chef recipe/pantry parsing (20), SituationCompiler/ResponseHydrator/Tier-0 routing (20), PromptBudgeter/tag-sanitization/VaultFileStore/ModelIntegrityVerifier guardrails (20), and Safety/Grounding/Undo/week-rollover/reminder contracts (31)
  - **23 Live Gemma 4 E4B Probes** *(via `DryRunCoSToolSet`, logging cold vs. warm KV-cache TTFT, tok/s, and device thermal temp)* — KV-cache hit & shift-override grounding (4), real-world failure, phantom-mutation, offline-honesty, zero-tag-leakage & sentinel traps (16), and Chief-of-Staff multi-intent splitting, Blackboard synthesis & temporal classification (3)

Run the full JVM suite in Android Studio (or via Gradle) to verify locally:

```text
Task: :app:testDebugUnitTest
Verified status: [Run :app:testDebugUnitTest locally — 149 tests across 26 suites]

---

## Install & Build

### Install the `v1.1.1` APK

Download the signed APK from **[GitHub Releases (`v1.1.1`)](https://github.com/jlombi12/Mark-X/releases/tag/v1.1.1)** and install it on a physical Android 14+ (`API 34+`) phone or tablet (4+ GB free storage recommended for the on-device Gemma 4 E4B starter bundle). On first launch, choose or create a folder for your vault and download (or pick existing) `.litertlm` weights in-app.

### Build from Source in Android Studio

1. **Clone & Open:** Clone `https://github.com/jlombi12/Mark-X.git` and open the project in Android Studio with **JDK 17** and **Android SDK 35** installed.
2. **Gradle Sync:** Sync the project (AGP `8.13.2`, Gradle `9.5.0`, Kotlin `2.4.0`, KSP `2.3.12`, `compileSdk = 35`, `minSdk = 34`).
3. **Run on Device:** Connect a physical Android 14+ device and click **Run (`:app`)** in Android Studio, then complete the in-app folder selection and local model setup.

---

## Roadmap (`v1.2`)

- **Local SQLite/Room metadata index for 1,000+ note vaults** — Extend the app-private Room `SynapseDatabase` index for fast large-vault filtering, tagging, and search while keeping plain Markdown files in the user's folder as the strict source of truth.
- **Throttled background bulk note importer** — Chunked, thermally polite WorkManager importer for **Google Keep Takeout** and **Obsidian `.zip`** archives.
- **Expanded on-device Gemma 4 E4B tool-calling eval suite** — Broader multi-turn, schema-edge-case, and adversarial prompt-injection probes inside `MarkEvalHarness` with reproducible device scorecards.

---

## License

Released under the [MIT License](LICENSE).
