# Mark2 Agent Rules

## 1. IDE Tools First
- Always use Android Studio's native IDE actions for Gradle Sync, Build, Unit Tests, Run/Deploy, Logcat inspection, and Journey execution instead of running `./gradlew` or `adb` in the terminal.

## 2. Atomic Shell Rule
- Use the terminal ONLY when no native IDE action exists.
- NEVER chain commands with `&&`, `||`, `;`, pipes (`|`), subshells, or inline `if`/`for` scripts.
- Run one short, single command per approval.

## 3. Architecture Guardrails
- `MarkConfig.kt` is the Single Source of Truth (SSOT) for all vault paths, Star directories, and Satellite files.
- Never write API keys or secrets to `/sdcard/Second Brain/` or `mark_preferences.json`; always use `MarkSecretStore.kt`.
- Never weaken `AndroidManifest.xml` lockdowns, `SecurityHardeningTest`, or `ManifestPrivacyTest`.

## 4. Autonomous Checkpoint Loop
- Work through passes in `PASS_QUEUE.md` sequentially.
- After completing each pass:
  1. Run native IDE Build and Unit Tests.
  2. If a device is connected, deploy via IDE Run, run the relevant Journey(s), and inspect Logcat for crashes or unhandled exceptions.
- **Stop-on-Blocker Rule:** If the exact same failure persists after 2 fix attempts, STOP immediately, leave the pass unchecked in `PASS_QUEUE.md`, and report the exact blocker.
