# Pulse user journeys — personal device controller

How a spoken or typed request travels through the app today, end to end.
Each journey names the exact code path and what the user sees and hears.
Read with `AGENTS.md` (build/run instructions live there).

## The shared skeleton

Every request follows the same spine (`AgentOrchestrator.processPrompt`):

1. **Hear** — orb tap / mic FAB / power-button assist → `speechEngine.listen()`
   returns a transcript (platform SpeechRecognizer first, Live socket transcript
   as backup, 30s timeout so it can never hang).
2. **Plan** — `TaskPlanner.planAsync()`: Gemini LLM when a key is configured,
   otherwise the on-device rule engine.
3. **Answer or act** — questions about the device (`readBackFacts`) are answered
   straight from sensors. Everything else goes to the `ActionFirewall`, then to
   `MobilerunExecutionEngine`, which runs each planned step through
   `MobileActionExecutor` (intents first, accessibility-tree interaction second).
4. **Report** — the headline (`statusMessage`), the per-step timeline, and a
   spoken line. All three only ever state what actually happened: a step that
   did not happen is marked FAILED and the run reports the reason aloud.

Entry points: orb/mic FAB (`PulseScreen` → `onMicClicked`), text field
(`submitPrompt`), power-button assist (`PulseVoiceSession` → `MainActivity`
with `EXTRA_AUTO_LISTEN`). Hold-to-confirm (2s) gates anything the firewall
flags; a spoken "yes/confirm" or "no/cancel" while confirmation is pending
resolves it.

---

## Journey 1 — "What time is it?"

- **Plan:** rule engine matches a time question → `AgentTask(targetApp="Device",
  readBackFacts=[TIME], confirmationPolicy=AUTONOMOUS)`. The LLM is never asked:
  a model cannot know the time, it can only guess it.
- **Firewall:** skipped — reading a sensor has no side effects.
- **Execute:** skipped — nothing to do on the device.
- **Report:** `DeviceStateReader` formats the real wall-clock time
  ("It's 10:24 PM."). The headline shows it, the voice speaks it.
- Same shape: "what's the date", "check my battery" (real `BatteryManager`
  percent + charging state), "am I online" (real `ConnectivityManager` +
  transport type), "how much storage is free" (real `StatFs`), "is bluetooth on".
- Combined questions work: "what's the time and battery" answers both in one reply.
- Guard: action verbs win. "Turn off bluetooth" contains an action verb, so it is
  *not* treated as a question — the read-back path stands aside.

## Journey 2 — "Call Akka"

- **Plan:** rule engine extracts the callee ("Akka") → `AgentTask(
  targetApp="Phone", payloadPreview="Akka", riskLevel=SENSITIVE,
  steps=["Looking up Akka and opening the dialer"])`. If no name is given, no
  task is built — the agent asks rather than dialing a guess.
- **Firewall:** SENSITIVE → hold-to-confirm sheet (or spoken "yes").
- **Execute:** `placeCall()` looks "Akka" up in the real contact list
  (`ContactsContract`, exact display-name match preferred, else first partial
  match) → opens `ACTION_CALL` with `tel:<number>` when `CALL_PHONE` is granted,
  otherwise `ACTION_DIAL` with the number filled so one tap connects.
- **Report:** "Calling Akka", or the dialer-open variant. If no contact matches,
  or contact access is denied, the step FAILS honestly ("no contact named Akka
  was found on this device") and the user hears the reason — no silent dialer.
- Needs at runtime: `READ_CONTACTS` (declared in manifest; requested before the
  branch runs) and ideally `CALL_PHONE`.

## Journey 3 — "Play a song on YouTube"

- **Plan:** the YouTube branch is checked *before* the Spotify branch (a request
  containing both "play" and "YouTube" previously fell into Spotify). The song
  title is preserved verbatim: `AgentTask(targetApp="YouTube",
  payloadPreview="<song>", steps=["Opening YouTube and searching for …"])`.
  A bare "open YouTube" with no title just opens the app.
- **Firewall:** SAFE → runs autonomously.
- **Execute:** `youtubeIntent()` fires `vnd.youtube://results?search_query=<song>`
  when the YouTube app is installed (stays in-app), else the browser results URL.
- **Report:** timeline shows the search step DONE; voice confirms briefly.
- "Play some music" (no platform, no title) still routes to Spotify as before.

## Journey 4 — "Message Rahul on WhatsApp …"

- **Plan:** messaging branch → `targetApp="WhatsApp"`, recipient extracted
  (capitalised proper noun after the verb — "WhatsApp saying …" no longer yields
  a recipient called "saying", and no default person is ever invented),
  `riskLevel=SENSITIVE` with a `FIREWALL CHECK` step baked into the plan.
- **Firewall:** hold-to-confirm manifest showing the exact message text.
- **Execute:** launches the real WhatsApp package (not the old `api.whatsapp.com`
  browser URL), finds the genuinely editable field, focuses, types, submits.
- **Report:** speaks only the planner's summary or a plain "Done." — never a
  hardcoded "Rahul has been notified" for a message that may not have sent.

## Journey 5 — "Turn on the flashlight" / "Set a timer for 30 seconds"

- **Plan:** device-settings branch → `targetApp="System Settings"`, SAFE.
- **Execute:** flashlight via `CameraManager.setTorchMode` (reports ON vs OFF,
  fails honestly when no torch camera exists); timer via `ACTION_SET_TIMER`
  with parsed seconds (minutes/hours understood).
- **Report:** "Toggled hardware flashlight ON" / "Armed system countdown timer
  for 30 seconds".

## Journey 6 — "Open Firefox" (any app by name)

- **Plan:** falls to the generic branch with `targetApp` from the request.
- **Execute:** `findLaunchIntentByLabel()` — alias map first (phone, youtube,
  maps, gmail, camera, clock…), then the launcher list matched against the
  app's own display label (exact → starts-with → contains). "Firefox" opens
  Firefox; nothing like it → FAILED with `no installed app matched "…"`.
- Needs: the manifest `<queries>` block, or API 30+ package visibility hides
  the launcher list.

## When things go wrong (by design)

- **Unknown request** ("do the thing"): generic plan whose steps match no
  capability → steps FAIL with plain reasons ("nothing on screen matched this
  step"), headline shows the reason, voice speaks it. The old behaviour —
  four rows flipping to DONE while nothing happened — is gone.
- **Missing grants**: no contacts access → call fails with the reason; no
  accessibility service → in-app typing/tapping fails with "screen control is
  not enabled", while intent actions (call, launch, timer, torch) still work.
- **No network / no API key**: LLM planning is skipped, the rule engine plans
  locally, read-back still works (sensors need no network), REST TTS degrades
  to silent orb animation rather than crashing.
- **User interrupts speech**: hard cut on both the WebSocket AudioTrack and the
  `MediaPlayer` path — no overlap, no fade.

## Deliberately out of scope (not yet built)

- Reading email ("latest mail today") — no Gmail/notification-reader code exists.
- Screenshots, scrolling automation, alarm-clock (timers only) intents.
- `AndroidSpeechEngine` offline fallback is present but unreachable; runtime
  always uses `GeminiLiveSpeechEngine`.
