# AGENTS.md — Pulse (Rana)

Pulse is an Android agentic voice assistant: a **personal device controller**.
The user asks for anything to be done on their Android device ("check my battery",
"call Akka", "play a song on YouTube", "what time is it"), the agent plans the
task and performs it on-device. This file is the operating manual for any agent
working in this repo.

## What this app is

- Package `com.example`, applicationId `com.aistudio.pulseagent.plsjqv`.
- Kotlin + Jetpack Compose (Material 3) + coroutines/Flow. No navigation-compose.
- Single-activity (`MainActivity`), single-screen console UI (Pulse Aurora theme).
- Plan → firewall → execute pipeline in `com.example.agent` + `com.example.mobilerun`.
- Voice in `com.example.speech` (Gemini Live WebSocket + REST TTS + platform
  SpeechRecognizer). Device control via intents + `PulseAccessibilityService`.

## Build, test, run

There is **no `gradlew` wrapper** in the repo. Use the cached distribution:

```bash
export ANDROID_HOME=$HOME/Android/Sdk
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64   # build JDK; tests use 21 (below)
GRADLE=~/.gradle/wrapper/dists/gradle-9.3.1-bin/23ovyewtku6u96viwx3xl3oks/gradle-9.3.1/bin/gradle
$GRADLE :app:compileDebugKotlin --no-configuration-cache --console=plain
$GRADLE :app:testDebugUnitTest --no-configuration-cache --console=plain
$GRADLE :app:assembleDebug --no-configuration-cache --console=plain
```

- Always pass `--no-configuration-cache` (KSP + serialization breaks with the cache).
- `local.properties` (`sdk.dir`) and `debug.keystore` already exist; do not recreate.
- The `.env` file (gitignored) holds the test API key; never print or commit it.

### Java versioning (read carefully)

- Build with **Java 17**. App bytecode target is Java 11 (`compileOptions`).
- Unit tests must run on **Java 21**: Robolectric 4.16's SDK 36 runtime requires it
  ("Android SDK 36 requires Java 21"). `app/build.gradle.kts` pins the `Test`
  JVM to a Java 21 toolchain; Gradle auto-detects it from `~/.jdks/`.
- Plain JUnit (non-Robolectric) tests need `isReturnDefaultValues = true`
  (already set) or `android.util.Log` throws "not mocked".
- There is no sudo on this machine. The Temurin JDK 21 tarball came from
  Adoptium (`https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse`)
  unpacked to `~/.jdks/`. If it goes missing, re-download — do not touch `/usr/lib/jvm`.

### Emulator

- KVM works via a `/dev/kvm` ACL (user is not in `kvm` but has `rw` via ACL).
- AVDs present: check `emulator -list-avds`. System images for API 35/36 exist.
- Preferred loop: boot emulator → `assembleDebug` → `installDebug` → drive via
  `adb` (`input tap`, `screencap`, `am start`). The model cannot view images, so
  verify visually via pixel probes + RapidOCR on `screencap` output, as done before.

## Architecture (do not restructure without asking)

```
user input (voice orb / mic FAB / text field)
  → AgentOrchestrator.processPrompt()
      → TaskPlanner.planAsync()            # Read-backs: answered from sensors via DeviceStateReader.
                                           # Actions: Gemini LLM planning first; if offline,
                                           # network down, or quota depleted (HTTP 402), falls
                                           # back to on-device rule engine (plan()).
      → AgentTask (plannedSteps: List<String>, readBackFacts)
      → ActionFirewall.evaluate()          # RequiresConfirmation / Blocked / Allowed
      → runAgentLoop()                     # decide → act → observe:
          → GeminiAgentPlanner.decideNextStep(goal, history, deviceSummary)
          → on null/offline: executes static plan via MobilerunExecutionEngine.start()
          → per-step firewall gate → MobilerunExecutionEngine.executeSingleStep()
          → result appended to history; FAILED: results stay failed
      → statusMessage + speechEngine.speak()
```

- Steps are **untyped strings** — the only special token is `FIREWALL CHECK`.
- `ExecutionStep.detail` renders as muted per-step text; `statusMessage` is the
  headline; both plus TTS must stay honest (see rules below).

## Product rules (non-negotiable)

1. **No model names anywhere in the UI.** Capability, never model identity.
   Status strings describe what the system does ("Neural planning active"), never
   which model runs. This includes logs-as-UI and settings screens.
2. **Never fabricate results.** A step that did not happen must return
   `MobileActionExecutor.FAILURE_PREFIX` (`"FAILED: "`), which the engine turns
   into `StepState.FAILED` + run-level `ExecutionStatus.FAILED`. Do not invent
   prices, contacts, connection states, or success lines. The old hardcoded
   narrations ("Order placed successfully", per-app success strings) were deleted
   deliberately — do not reintroduce them.
3. **Read-back questions are answered from sensors, never from the LLM.**
   `AgentTask.readBackFacts` + `DeviceStateReader` own this. A language model
   cannot know the battery level; asking it produces confident fiction.
   `DeviceContext` defaults must stay *unset* (e.g. `batteryPercent = -1`),
   never plausible-looking constants.
4. **Risk states must never bounce.** The firewall confirmation is paperwork, not
   a toy — no overshoot/spring animations on `CONFIRMATION_REQUIRED`.
5. **Barge-in is a hard cut, never a crossfade.** `handleInterruption()` +
   MediaPlayer stop, no gain ramps.
6. **Keep the pipeline intact.** State machine, firewall, execution engine are
   architecture. Presentation changes stay in `ui/`; capability changes stay in
   `agent/` + `mobilerun/`.
7. **No new dependencies** without asking. Fonts stay platform (`FontFamily.Serif`
   for display, JetBrains Mono + Plus Jakarta Sans bundled in `res/font`).

## Key files

| Area | Files |
|---|---|
| Plan | `agent/TaskPlanner.kt`, `gemini/GeminiAgentPlanner.kt`, `gemini/GeminiTools.kt` |
| Truth | `agent/DeviceStateReader.kt`, `agent/DeviceContext.kt`, `agent/AgentTask.kt` |
| Safety | `agent/ActionFirewall.kt`, `agent/ConfirmationPolicy.kt`, `agent/RiskLevel.kt` |
| Run | `agent/AgentOrchestrator.kt`, `mcp/AgentRuntime.kt`, `mobilerun/MobilerunExecutionEngine.kt`, `mobilerun/MobileActionExecutor.kt` |
| Voice | `speech/GeminiLiveSpeechEngine.kt`, `speech/GeminiMultimodalLiveClient.kt` (`AndroidSpeechEngine` is currently unreachable dead code) |
| Control | `accessibility/PulseAccessibilityService.kt`, `res/xml/pulse_accessibility_service_config.xml` |
| UI | `ui/PulseScreen.kt`, `ui/AssistOverlay.kt`, `ui/AuroraOrb.kt`, `ui/ExecutionTimeline.kt`, `ui/ConfirmationSheet.kt`, `ui/theme/Aurora.kt` |
| Entry | `MainActivity.kt`, `assistant/AssistActivity.kt`, `voice/PulseVoice*.kt` |
| Tests | `app/src/test/java/com/example/` (`PulseAgentTest`, `MobilerunExecutionEngineTest`, `GeminiAgentPlannerTest`, + Robolectric) |

## Device bridge (MCP, debug builds only)

An MCP server runs *inside the app* so an external MCP client can drive the phone
without simulated touches. Started by `PulseApplication.onCreate()` (process-scoped,
idempotent, `BuildConfig.DEBUG` only, no-op under Robolectric).

```bash
adb forward tcp:8765 tcp:8765      # host → device. NOT `adb reverse`: this side
                                   # listens on the device, so the host forwards to it.
python3 tools/mcp.py <tool> [args] # JSON-RPC helper; sets up the forward itself
tools/agent_status.py --watch      # records state transitions with timestamps
tools/e2e_case.sh "<prompt>" [ms]  # run a prompt to a terminal state
tools/uishot.sh /tmp/out.xml       # uiautomator dump (the model cannot see images)
```

Tools: `device_state`, `ui_tree`, `ui_tap`, `ui_swipe`, `ui_type`, `ui_action`,
`app_launch`, `agent_run`, `agent_status`, `agent_confirm`, `agent_cancel`.
There is deliberately no screenshot tool — capturing other apps needs MediaProjection;
use `adb exec-out screencap -p` and a vision-capable subagent instead.

## Gotchas already learned (do not re-learn)

- The planner's `modelChain` walks `gemini-3.x-flash` variants top-down on 503
  ("high demand") and falls back to the on-device rule engine when models fail or
  return 402/offline — verified live 2026-09-21 (`3.8`→`3.7`→`3.6` 503, `3.5` answered).
  Native-audio / `*-live` models reject `generateContent` (WebSocket-only); check before changing.
- OkHttp logging must never print `?key=`. `GeminiApiClient` wraps the
  `HttpLoggingInterceptor` logger with a `([?&]key=)` redactor for exactly this.
- `queryIntentActivities` on API 30+ needs the `<queries>` block in the manifest
  or app-by-label lookup silently returns nothing.
- Matching human app names against `packageName` does not work ("phone" is in no
  dialer package). `findLaunchIntentByLabel()` matches display labels + aliases.
- An empty search box has no text/hint in the accessibility tree — field discovery
  must walk for editable nodes (`findEditableNode()`), not match literals.
- `MobilerunExecutionEngine` is constructed with a nullable `Context`; if null,
  all intent paths degrade. `MainActivity` passes `this` — keep it that way.
- The Live WebSocket is used for speech synthesis only; the agent turn goes
  through `GeminiAgentPlanner` REST (`planWithLLM`, `decideNextStep`,
  `classifyReadBackFacts`). Live tool callbacks
  (`onToolCallReceived` etc.) are declared but unwired.
- `Greeting(name)` in `MainActivity.kt` is retained for test compatibility.
- Setting a timer needs the `com.android.alarm.permission.SET_ALARM` (normal)
  permission. Without it `ACTION_SET_TIMER` throws `Permission Denial ... requires
  com.android.alarm.permission.SET_ALARM` and every timer request "failed" even
  though the Clock app handled the intent fine.
- **Planner steps are dispatched on their literal text.** A step that only narrates
  ("Understanding request", "Checking availability", "Verifying the change") has no
  handler — `sanitizeSteps`/`isExecutableStep` drop it before it can halt a run.
  The Gemini system prompts (turn planning AND `decideNextStep`) spell out the
  executable vocabulary with MANDATORY colon payloads (`Call: <name>`,
  `Navigate to: <destination>`, `Search for: <query>`, `Type: <text>`,
  `Tap: <label>`, `Open <app>`, `Set volume/brightness to <n>%`, `Take a photo`,
  `Take a selfie`, `FIREWALL CHECK: …`). The executor parses ONLY those colon
  payloads — it never NLP-parses user text (no verb lists, no regex intent
  extraction; user intent is the agent's job). Keep prompts, sanitize prefix
  list, and `MobileActionExecutor` in step when adding a capability.
- Whatever follows a colon in a `Search`/`Type` step is what gets typed; without a
  colon the step inherits `payloadPreview`. That is what lets
  `"Search for contact: Rahul"` type the contact instead of the message body.
- `String.substringAfter` has **no** `ignoreCase` overload in this stdlib, and a
  case-sensitive `"tap "` match against `"Tap Create"` returned the whole line,
  matched nothing, and fell through to a guess that tapped **Search**. Label
  extraction is index-based for this reason — do not "simplify" it back.
- The bridge must be `adb forward`, never `adb reverse` (see the section above).
  Getting the direction wrong shows up as `Address already in use` / connection
  refused and wastes a lot of time.
- `am force-stop` clears `enabled_accessibility_services`. Re-`settings put` it
  after every force-stop or install, or screen control silently degrades.
- `adb install -r` / package reinstallation clears Android's `secure assistant` and
  `secure voice_interaction_service`. When testing hardware assist keys (`KEYCODE_ASSIST` 219)
  or side-key long-press, re-set both:
  `adb shell settings put secure assistant com.aistudio.pulseagent.plsjqv/com.example.assistant.AssistActivity`
  `adb shell settings put secure voice_interaction_service com.aistudio.pulseagent.plsjqv/com.example.voice.PulseVoiceInteractionService`
- `AssistActivity` must retain `android:taskAffinity=""`, `android:excludeFromRecents="true"`,
  and `android:launchMode="singleInstance"` with `@style/Theme.Pulse.AssistOverlay`.
  Without task isolation, dismissing the floating assistant brings `MainActivity` to the
  foreground instead of returning the user to whatever third-party app they were on.
- Global navigation actions (`notifications`, `quick settings`, `home`, `back`, `recents`,
  `screenshot`) must be excluded from `isLaunchStep()` in `MobileActionExecutor`, or the executor
  attempts to resolve them as application package labels instead of dispatching the accessibility
  service's `performGlobalAction()`.
- WhatsApp is not installed on the emulator, so messaging flows legitimately end
  in `FAILED:` — that is honest behaviour, not a regression.
- `design/` (spec HTML + screenshots) is untracked working material. Do not commit
  unless asked. Nothing in this repo gets committed without an explicit request.

