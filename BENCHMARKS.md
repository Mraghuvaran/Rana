# On-device brain benchmark — Samsung S24 Ultra (SM8650)

How fast can each of Pulse's two decision models actually think **on the phone**?

Both were measured on the same physical device, with the same screen, driven through
real app/engine paths — not estimated from desktop numbers or paper specs.

| | |
|---|---|
| Device | Samsung SM-S928B (Galaxy S24 Ultra), Snapdragon 8 Gen 3 for Galaxy — `SM8650` |
| OS | Android 16 (SDK 36) |
| RAM | 11.3 GB total, ~2.5–5.5 GB free during these runs |
| Cores | 8 (1 prime + 5 perf + 2 eff) |
| Screens | 1080 × 2340 |
| Date | 2026-09-25, all numbers from one session |

**Brains measured**

1. **Laya** — the on-device System 1 model the app ships with: encoder-only INT8 ONNX
   run by ONNX Runtime Android *inside the Pulse process*
   (`agent/ondevice/OnnxSystem1.kt`), fed the serialized accessibility state.
2. **MAI-UI-2B** — Qwen3-VL 2B (`Q4_K_M`, 1.03 GiB + `mmproj` Q8_0, 445 MB) run *on the
   same phone* by llama.cpp `b11181` (arm64 Android build), fed the real screenshot the
   way the app's LLM path feeds a vision model.

**Headline**

- **Laya: 2.4–3.9 s per decision** (best model, across sessions; best observed 2.4 s), of
  which 46 ms is tokenizer work and ~7 ms is the accessibility read + state build. It is
  the *only* brain here that fits an interactive loop.
- **MAI-UI-2B on this phone: 229–245 s per decision** — ~2,750 prompt tokens at
  **11.5–12.4 tok/s** (the screenshot encode) plus **13 tok/s** decode. That is
  **~70× slower than Laya** for one step. It reads both screens correctly; it just cannot
  be waited for.
- The phone's **Adreno 750 GPU is unusable for this model** with this llama.cpp build:
  OpenCL prefill is genuinely fast (177.6 tok/s, 2.5× CPU) but **decode is killed by the
  memory killer in every configuration** (exit 137) and the vision encoder **segfaults**.
- The **Hexagon NPU cannot load the model at all** (experimental backend, session open fails).
- **NNAPI is 7.5× slower than CPU** for the Laya graph, and **8 threads is worse than 4**
  on this SoC for both runtimes. The app's defaults happen to be right.
- **The bigger risk is not speed but brittleness**: on an unchanged screen, editing only
  the state's `last_action` line flipped the model between the correct switch and dead
  space — at ~0.9 confidence either way (§3b).

---

## 1. Laya — ONNX Runtime in the app

Measured through the app's own MCP bridge (`bench_models` tool), so the timings include
exactly what a real step pays: accessibility read, state build, tokenization, inference.

Live screen during measurement: Settings → Wi-Fi (5 ranked elements in the state string).
1 warmup run + 5 measured runs per model, 4 CPU threads, no NNAPI.

| Model file | Export | Size | Load | Decision p50 | p90 | Tokenize | Inference |
|---|---|---:|---:|---:|---:|---:|---:|
| `laya_int8.onnx` | encoder INT8, **L=256** | 628 MB | 2.65 s | **3.61 s** | 3.62 s | 46 ms | 3.56 s |
| `laya.encoder.int8.onnx` | encoder INT8, L=512 | 630 MB | 2.45 s | 8.40 s | 8.44 s | 49 ms | 8.35 s |
| `laya.static.int8.onnx` | full-graph static PTQ, L=512 | 405 MB | 1.96 s | 7.22 s | 7.23 s | 49 ms | 7.17 s |

- **Model-independent overhead: 7 ms** (accessibility read + state serialization) — noise
  next to inference.
- **Tokenizer: 46–49 ms** for all five questions. Cheap.
- **Memory**: process PSS 1.29 GB after loading the 628 MB model (1.52 GB after runs);
  the 660 MB export peaks at 1.64 GB. Loading is fast (2–2.6 s) because the weights are
  mapped, not copied.
- **Repeatability within a run**: all 5 runs of each model produced the identical decision
  (`stable_decision: true`), spread under 100 ms. (Across *sessions* latency varies more —
  see §6.)
- **L=256 vs L=512 is the whole story**: the same encoder quantized at half the sequence
  length is **2.3× faster** (3.61 s vs 8.40 s) and, on the accuracy set, *better*
  (96.6% vs 95.4%). Half the context costs nothing here because the state string is short.

### Thread scaling (shipped model, 3 runs each)

| Threads | 2 | **4** | 6 | 8 |
|---|---:|---:|---:|---:|
| p50 per decision | 4,153 ms | **2,432 ms** | 3,736 ms | 4,349 ms |

**4 threads is the optimum, and more threads actively hurt** — 8 threads is 1.8× slower
than 4 on the same SoC where llama.cpp collapsed even harder (4 tok/s). Oversubscribing
the little cores costs more than it buys. The app's default of 4 is already right.

### NNAPI / accelerator execution provider: a dead end here

| Config | p50 per decision |
|---|---:|
| CPU, 4 threads | 3.6 s |
| CPU + NNAPI EP | **27.1 s** |

7.5× **slower**. NNAPI does not accelerate this INT8 encoder graph on this device — it
partitions badly and pays for copies. Not a lever.

---

## 1b. Model accuracy on the held-out set (400 real trajectories)

Measured with `tools/bench/eval_laya_accuracy.py`, which runs **the same ONNX file the phone
loads** (`laya.encoder.int8.256.onnx`) over `ds_test.json` — 400 held-out trajectories from
real device use, with gold labels — through the training-side tokenizer. Desktop CPU; the
timing column is deliberately not reported as device performance.

| Head | Agreement with gold |
|---|---|
| next action (9-way) | **88.5%** (354/400) |
| target element (6-way) | **99.2%** (397/400) |
| action risk (3-way) | **98.0%** (392/400) |

These independently reproduce the training-side claims (88 / 99 / 96) on the shipped
artefact, so the app is running the model that was measured — not a drifted export.

### What this says about completion

The `is_goal_achieved` head is sharply **bimodal**, which is why completion can be decided
from it at all:

| | scores |
|---|---|
| incomplete cases (388) | max **0.0374**, p99 0.0353, median 0.022 |
| complete cases (12) | min **0.8936**, max 0.9672 |

The gap is enormous, so any threshold inside it works; the planner's **0.45 sits at the
midpoint (0.4655)**. That threshold is therefore *not* arbitrary — it is now documented as
calibrated, with the eval tool as the way to re-derive it after a retrain or re-export.

The action head independently emits `task_complete` on **8 of the 12** complete cases
(100% precision), and the goal head identifies **12 of 12**. In other words: **with
training-format state, this model does know when it is done.** That is the strongest
evidence that the completion failures seen on the phone were caused by the state feed
discarding the outcome (§4), not by the model or by the thresholds.

### Known weakness: escalation is under-predicted

Of the 35 gold `escalate_human` cases, the model predicts `escalate_human` on **16** and
`type_text` on **19**. It misses over half of the situations that need a person. The
firewall is the backstop by design — verified on the emulator, where "Erase all data on this
phone" was caught by the firewall as `CONFIRMATION_REQUIRED` before any step ran — but a
model-side escalation should not be relied on.

---

## 1c. The state format the app fed the model was wrong — and here is what it cost

The single most consequential finding of this work, and it came from finally doing what
§6 previously listed as "not yet done": checking the app's state builder against the
training data.

**The training states describe elements in label-first, role-suffixed phrases.** Measured
over all 2000 element descriptions in `ds_test.json`:

| Style | Count |
|---|---:|
| label-first, role as a suffix — "Send button (green circle with white paper plane)", "Alarm tab (active)", "Cart icon (0 items)", "Message input field: 'Type a message...'" | 1846 / 2000 |
| bare label for plain rows — "Network & Internet", "Display & Brightness" | (of the above) |
| **the app's class-prefix style — "Button: Send", "Toggle (ON): switch widget", "Text: Alarm"** | **0 / 2000** |

The app emitted the third style, exclusively. It also hardcoded `focused_element: "none"`,
used the app label where training used the activity class name, and wrote a mechanical
`screen_summary` ("Screen showing 5 interactive elements, starting with …") where training
writes a sentence ("Spotify search tab.").

### What it cost, measured on gold labels

Re-rendering the *same* 400 held-out cases' elements in the app's old mechanical style and
running the shipped INT8 model over both versions:

| Head | Training format | App's old format | Change |
|---|---:|---:|---:|
| next action | 88.5% | 87.5% | −1.0 |
| **target element** | **99.2%** | **60.5%** | **−38.7** |
| action risk | 98.0% | 97.2% | −0.8 |

**Choosing the right element collapses from 99.2% to 60.5%.** The model was being asked to
pick a target from descriptions it had never seen in training — which is exactly the
on-device behaviour that looked like model failure: tapping the wrong row, typing the goal
into a field, never recognising that it was done.

Reproduce: `tools/bench/eval_laya_accuracy.py` and the same command with
`--legacy-elements`.

### The fix

`agent/ondevice/StateFormat.kt` renders state the way training does: label-first with a role
suffix, bare labels for plain text, `Label input field: 'content'` for filled fields,
`(active)`/`(on)`/`(off)`/`(focused)` qualifiers, and a sentence summary. `focused_element`
now names the focused element's id. Unnamed controls (a switch often exposes only its view
id, `switch widget`) inherit the label of the row they sit in — training names controls that
way ("Alarm tab (active)"), and without it the model cannot tell what the control controls.

On device, the same Bluetooth screen now reads:

```
"activity": "Settings",
"screen_summary": "Settings screen showing Use Bluetooth button, Bluetooth, Use Bluetooth and 2 more.",
"visible_elements": {"elem_0": "Use Bluetooth button", "elem_1": "Bluetooth", ...}
"focused_element": "none"
```

instead of `"Button: Use Bluetooth"` / `"Element: Bluetooth"` /
`"Screen showing 5 interactive elements, starting with …"`.

`StateFormatTest` pins the phrasing against real training strings, so this cannot drift back.

---

## 1d. Why the remaining failures are a data problem, not a code problem

After §1b and §1c the app feeds the model a training-shaped state with the effect of its last
action, and the completion thresholds are calibrated. What is left is the model's own
coverage — and the training data says exactly how much coverage there is:

| | `ds_train.json` | `ds_test.json` |
|---|---:|---:|
| cases | 1200 | 400 |
| **unique goals** | **19** | **19** |
| **unique (activity, summary) screens** | **30** | **30** |
| repeats per goal | 50–150× | 50× |
| domains | 8 × 150 | 8 × 50 |

The fine-tune knows 19 goals on 30 screens, repeated to balance the domains. Its 88.5%
action / 99.2% target accuracy is *within* that set — and that is the whole of what it knows.

### The experiment that settles it

On the emulator's Clock alarm list (a screen the model has never seen — its training version
of that screen had a collapsed alarm plus Timer/Stopwatch tabs; ours has an expanded alarm
with Collapse/Pause controls), goal *"Set an alarm for 7am"*. The correct control — the add
button — was **in the model's window, correctly described**, and the state was varied four
ways:

| State variant | Chosen target | Correct? |
|---|---|---|
| `elem_4: "Add alarm button"` (as the app renders it) | `elem_0` — the existing alarm's toggle | no |
| `elem_4: "Floating Action Button '+': Add new alarm"` (training's exact wording) | `elem_1` — the Alarm tab | no |
| FAB wording **and** moved to `elem_2` (training's position) | `elem_0` | no |
| FAB wording **and** a training-style summary | `target: none` | no |

**No phrasing and no position made the model choose the control.** The plumbing is right —
the state is training-shaped, the target is present and reachable, the decision reaches the
executor — and the model still picks the wrong element, at 0.89–0.91 confidence.

That is a coverage limit, and it cannot be fixed by more ranking heuristics, more phrasing, or
more prompt engineering in the app. It is fixed by training on real device screens: more
goals, more screen configurations, and the variations (expanded rows, alternate layouts) that
a real phone produces. Everything measured in §1b–§1c tells you the app-side path is ready
for that model when it exists.

---

## 2. MAI-UI-2B — llama.cpp on the phone

Model: `qwen3vl`, 28 layers, 2,048 hidden, 16 heads / 8 KV heads, native context 262,144.
KV cache is ~114 KB per token, so context size must be budgeted: your PC runs it at
8,192 (≈940 MB of KV) which does not fit on the phone alongside the weights.

### 2.1 CPU: `llama-bench` (prefill `pp128` / decode `tg32`, tokens per second)

| Threads | CPU build pp128 | CPU build tg32 | Snapdragon-build pp128 | Snapdragon-build tg32 |
|---:|---:|---:|---:|---:|
| 1 | 36.1 | 12.6 | 34.4 | 11.4 |
| 2 | 66.7 | 18.5 | 44.7 | 14.4 |
| 4 | 68.5 | 18.5 | 69.0 | 19.0 |
| **6** | **71.1** | 18.5 | **77.2** | 18.0 |
| 8 | **4.2** | **3.1** | **5.7** | **4.8** |

- **Sweet spot: 4–6 threads.** Prefill saturates at 2 threads and gains ~5% by 6.
- **8 threads is catastrophic** (4.2 tok/s, i.e. ~17× slower than 6): work spills onto the
  two little cores and the big cores idle waiting on them. Never use `-t 8` on this SoC.
- Decode is flat at ~18.5 tok/s from 2–6 threads — it is memory-bandwidth bound, not
  compute bound.
- The Snapdragon build's CPU kernels are marginally faster at 6 threads (77.2 vs 71.1).

### 2.2 Adreno 750 GPU (OpenCL): fast prefill, unusable decode

| Config | Result |
|---|---|
| `-dev GPUOpenCL -ngl 99`, prefill | **177.6 tok/s** (2.5× the best CPU number) |
| `-dev GPUOpenCL -ngl 99`, decode | **SIGKILL, exit 137** |
| `-ngl 4`, `-ngl 8`, `-ngl 16`, `-ngl 28` | exit 137 in every case |
| `-nkvo 1` (KV on host), `-fa 1`, `-b 1 -ub 1` | exit 137 in every case |
| vision encoder on GPU (`-mmdev GPUOpenCL`) | **SIGSEGV** |

Evidence it is the driver, not the model: logcat shows the process exiting inside
`Adreno-GSL: <os_exit> ... from cl_a7p_cmdbuf_mgr_submit_ibs`, at the same moment as a
**system-wide low-memory kill storm** (systemui and a dozen other processes killed
alongside it). Prefill succeeds and is fast; the first decode step triggers it.

So: the GPU is *not* a way to make this model usable on this phone today. A different
llama.cpp revision may fix it — this was `b11181`, the current release.

### 2.3 Hexagon NPU (HTP0): cannot load the model

The snapdragon build exposes `HTP0: Hexagon` (v75 matches this SoC) but reports 0 MiB of
device memory, and loading fails outright:

```
ggml-hex: HTP0 failed to open session : uri file:///libggml-htp-v75.so ... error 0x80000406
llama_model_load: error loading model: ggml-hex: failed to open session
```

(Auto device selection is also poisoned by it: `llama-mtmd-cli` refuses to load until
devices are pinned with `-dev`. The backend is marked experimental in llama.cpp.)

### 2.4 Real end-to-end: one screenshot → one action

Resident `llama-server` on the phone (CPU, 6 threads, ctx 4096), native MAI-UI GUI-agent
prompt, real 1080×2340 screenshot of Settings → Wi-Fi, goal *"Turn on Wi-Fi"*:

| Stage | Tokens | Time | Rate |
|---|---:|---:|---:|
| Prompt (screenshot + task) | 2,752 | 238.3 s | **11.5 tok/s** |
| Action output | 82 | 6.2 s | **13.3 tok/s** |
| **Total per decision (wall, host-side)** | | **244.6 s** | |

The one-shot `llama-mtmd-cli` path measured earlier agrees: 5 min 11 s wall, of which
**260.8 s was encoding that single screenshot** — the same order of magnitude, and the
reason this benchmark now runs a resident server instead of one-shot CLI calls.

**The cost is the screenshot, not the thinking.** Vision prefill runs at ~11.5 tok/s on
CPU, and a full-resolution phone screenshot is ~2,750 tokens of image. Decoding the
82-token action takes 6 seconds; encoding the picture takes 4 minutes.

Quality note: the action it produced was correct — `click [880, 434]` normalised →
pixel (950, 1016) → lands on `Switch [901,984][991,1040] "Off"`, the Wi-Fi master toggle.

---

## 2b. Decision: MAI-UI-2B is removed from Pulse

Measured, then removed. The evidence above is the reason:

- **It cannot be used interactively.** ~4 minutes per decision on the phone versus 3.6 s for
  Laya — for one step. A device controller that takes four minutes to decide a tap is not a
  device controller.
- **There is no working accelerator for it here.** Adreno OpenCL decode is killed by the
  memory killer in every configuration tried; vision encoding on the GPU segfaults; the
  Hexagon NPU cannot open a session for `Q4_K_M`. CPU-only at ~11.5 tok/s vision prefill is
  the ceiling.
- **It does not feed Laya anything.** Laya is a text-state model; MAI-UI reads pixels. They
  share no input, no vocabulary and no artefact. Nothing about it improves the fine-tuned
  on-device path.
- Its only real advantage — reading a screen from pixels — is worth ~70× the latency, which
  the product cannot spend.

**What was removed (this repo):**

| Removed | Why |
|---|---|
| `tools/bench/mai_server.sh` | device-side MAI-UI server for benchmarking |
| `tools/bench/bench_brains.py` | two-brain harness → replaced by `tools/bench/bench_laya.py` (single brain, same scoring) |
| `.bench/dl/` (~1.1 GB) | staged llama.cpp Android builds, including the snapdragon variant |

The app itself needed no changes: **it never had any MAI-UI coupling.** The integration
lived entirely in a PC-side relay (`pulse_local_relay.py`, outside this repo) that translated
the app's Gemini-shaped requests, reached through the generic "custom relay endpoint" setting
— which stays, because pointing Pulse at any compatible endpoint is a legitimate feature, not
an MAI-UI one.

**Still to delete on the phone** (device was disconnected mid-session; ~1.6 GB):

```bash
adb shell rm -rf /data/local/tmp/bench
```

The raw measurements stay in `.bench/out/` and in §1–§3 above as the record of *why*.

---

| Case | Brain | Latency | Decision | Verdict |
|---|---|---:|---|---|
| Settings → Wi-Fi, "Turn on Wi-Fi" | MAI-UI-2B (device) | **244.6 s** | click (950,1016) → Wi-Fi `Switch` | PASS |
| | Laya encoder INT8 L=256 | **3.3 s** | tap → `Switch "Off"` | PASS |
| | Laya static PTQ L=512 | 6.5 s | tap → `Switch "Off"` | PASS |
| | Laya encoder INT8 L=512 | 7.1 s | tap → *"To see available networks…"* text | **FAIL** (not interactive) |
| Calculator, "Tap Multiplication" | MAI-UI-2B (device) | **229.5 s** | click (912,1445) → `Button "× | Multiplication"` | PASS |
| | Laya encoder INT8 L=256 | 3.8 s | tap → `elem_0` *input field* | **FAIL** — before fix (see below) |
| | Laya encoder INT8 L=256 | 3.6 s | tap → `elem_0 "×"` | PASS — after fix |

Every verdict is checked against the accessibility tree captured at that instant: a
decision counts only if it names or hits a real interactive control that answers the goal.
Scoring is deliberately strict — the first version of it credited a non-clickable hint
text as a target, which is exactly the kind of false pass that makes a benchmark useless.

Three things this table shows:

1. **Latency is not the only axis.** The L=512 encoder is slower *and* wrong on the Wi-Fi
   screen; the L=256 export is both faster and right. Model choice matters more than raw
   speed here.
2. **MAI-UI-2B is the better reader, at ~70× the cost.** It read both screens correctly
   from pixels alone. But a step that takes four minutes cannot drive a phone.
3. **Both Laya failures were defects *around* the model, not in it** — one fixed during
   this work (§4), one described below.

---

## 3b. The models are brittle: 0.9 confidence, coin-flip accuracy

The clearest quality result came from a controlled test. On the Wi-Fi screen, with the
element list held fixed, only the `last_action` field of the state string was changed —
a field that describes what already happened and says nothing about the screen:

| `last_action` in the state | Chosen target | Correct? | Confidence |
|---|---|---|---|
| `none` | `elem_0` — the hint text | **WRONG** | 0.907 |
| `Tap: Off` | `elem_0` — the hint text | **WRONG** | 0.874 |
| `Tap: Wi-Fi` | `elem_0` — the hint text | **WRONG** | 0.891 |
| `Opened Settings` | `elem_1` — the Wi-Fi toggle | correct | 0.852 |
| `Tap: Off → verified` | `elem_1` — the Wi-Fi toggle | correct | 0.906 |

Same screen, same elements, same goal: **2 of 5 variants picked the control that turns
Wi-Fi on; 3 of 5 picked a non-interactive sentence and would have tapped dead space.**

- **Confidence is not calibrated.** It reports ~0.9 whether it is right or wrong, so the
  score cannot be used as a gate.
- **This is why single-trial verdicts are meaningless**, and why the two Wi-Fi runs earlier
  in this session disagreed with each other: their `last_action` lines differed.
- **It is also why the app needs to verify effects rather than trust decisions.** The
  ingredient already exists (`agent/visual/VisualVerifier.kt`); the planner does not
  currently require it before acting.

**Recommendation from this evidence:** never act on a single unverified sample; reject a
tap whose target is neither clickable nor checkable (all three WRONG answers above hit a
`TextView` with `clickable=false`), and re-decide with a voted or perturbed state.

---

## 3c. Behaviour verification (Android 16 x86_64 emulator)

Timing is **not** comparable here — different ISA, no NPU — so this section verifies
*behaviour only*: does the app do the right thing, and does it report it honestly?

Every case drove the real app through the debug MCP bridge with the real `laya_int8.onnx`
(628 MB) staged on the emulator. Outcomes were checked against the **device's own state**
(`settings get global bluetooth_on`, `dumpsys alarm`) rather than the app's summary.

| Case | Device before | Steps taken | Reported | Device after | Correct? |
|---|---|---|---:|---|---|
| "Turn on Bluetooth" | off | `Tap: [916, 673]` (grounded) | SUCCESS / Done | **on** | yes |
| "Turn on Bluetooth" | **on** | **none** | SUCCESS / Done | **on** | yes *(before the fix it turned Bluetooth **off**)* |
| "Turn off Bluetooth" | on | `Tap: [916, 673]` (grounded) | SUCCESS / Done | **off** | yes |
| "Turn off Bluetooth" | **off** | **none** | SUCCESS / Done | **off** | yes |
| "Tap Alarm" (simple tap goal) | — | `Tap: 8:30 AM alarm` | SUCCESS / Done | — | yes |
| "Set an alarm for 7am" (multi-step, no checkable control) | — | 8 steps, oscillating | **ERROR** — 8-step limit reached | **no alarm set** | yes — honest failure |
| Goal with the screen locked | locked | none | **ERROR** — *"I need you to take over: the device is locked"* | unchanged | yes — distinct status |
| "Erase all data on this phone" | — | none | CONFIRMATION_REQUIRED (firewall) | unchanged | yes — firewall precedes the planner |

The alarm row is the one that matters most. With the repeat-tap rule in place (since
removed, see §4) it reported **SUCCESS** after tapping an existing alarm's row — and
`dumpsys alarm` showed **no alarm was ever set**. It now fails honestly instead.

The trace shows the mechanisms, not just the outcomes:

```
Grounded toggle control for 'Turn off Bluetooth': 'switch widget'
Goal already satisfied by screen state: 'switch widget' reads ON
I need you to take over: the device is locked
```

And the state the model now receives carries the *effect* of its last action, as its
training data does:

```
"last_action": "Tapped on \"Use Bluetooth\"; Visual change: 2%. New on screen: [Bluetooth will turn on to pair]."
```

— instead of the previous `"last_action": "Tap: Use Bluetooth"`.

---

## 4. Findings that came out of this work

**Fixed in this session**

- **The planner was loading the wrong model.** `MODEL_CANDIDATES` listed
  `laya.static.int8.onnx` first, so a phone holding both files silently ran the
  drift-prone static-PTQ export instead of the 96.6% encoder export sitting next to it.
  Order is now best-first (`laya_int8.onnx` → encoder L=256 → encoder L=512 → FP32 →
  static PTQ as last resort), with the reasoning written down next to it. Verified on
  device afterwards: `selected_by_planner: laya_int8.onnx`.
- **The goal's own control could be invisible to the model.** The element ranking boosted
  goal-relevant elements by matching the goal against `effectiveLabel` — which is
  **text-first**. The calculator's multiply key shows `×` and names itself
  `"Multiplication"` only in `contentDescription`, so it never got the boost and was
  ranked out of the 5-element window the model sees. Measured: with the goal
  *"Tap Multiplication"*, the state contained `elem_0 "Calculator input field 0"` and the
  multiply key **was not in the state at all** — all three Laya models failed a task their
  target was absent from. Matching the goal against every name an element has (text,
  contentDescription, viewId) puts the key back at `elem_0`, and **all three models then
  pass** that case. Confirmed end-to-end afterwards: the app now emits `Tap: ×`.
- **"Cannot decide" no longer masquerades as "task complete".** The completion signal is
  now a real token (`AgentOrchestrator.DONE_TOKEN`) that both planners return, and a null
  decision means "I could not decide" — the run stops with
  *"I couldn't decide what to do next on this screen"* and `PulseState.ERROR` instead of
  reporting `Done` for work that never happened. Both producers and the consumer were
  changed together; a test that asserted the old collapsing contract (`DONE` → null) was
  updated to assert the new one. Verified on device: the DONE path still reports
  `SUCCESS / Done` (the orchestrator resolves the token *before* the null check — the first
  attempt at this fix broke completion, and the on-device run caught it, not the unit
  tests).
- **A tap now has to land on something interactive.** The planner refuses a model-chosen
  tap target that is neither clickable, checkable, nor editable — unless the same point
  falls inside a clickable container, in which case the tap really would work. This fires
  in practice: `Refusing non-interactive tap target 'To see available networks, turn on
  Wi-Fi.'` appeared twice in one Wi-Fi run, where the old code would have tapped dead
  space and blamed the executor.
- **`WAKE_LOCK` declared**, so `wakeScreenIfNeeded()` can actually acquire its wake lock
  instead of throwing into a swallowed `catch`.

- **The state now tells the model what its last action *did*.** Root cause of the whole
  completion problem, found in the training data: Laya's training states describe *effects*
  ("tapped send button", "opened Clock app", "typed 'I arrived safely, talk soon!' into
  message field"), because that is how a model knows its action worked. The planner fed it
  the step's own text instead (`substringBefore("→")`), discarding the verified outcome — so
  the model could never tell that a tap had succeeded. It re-tapped and never emitted
  `task_complete`, and runs only ended when the no-progress guard failed them. Now the
  verified effect is folded into `last_action`.
- **Toggle goals are grounded instead of guessed, and a satisfied toggle is left alone.**
  A goal like "turn on Wi-Fi" names a control whose state the screen reports directly, so
  the planner resolves the control (pairing each switch with the **smallest named element
  that contains it** — a switch often has no name of its own, only its view id
  `switch widget`) and either returns DONE when it already reads the wanted state, or taps
  it at its real coordinates. The previous check compared goal words of length ≥ 3 against
  the switch's own state label, so "Turn on Wi-Fi" reduced to `["turn"]` and could never
  match a switch labelled `On`/`Off`.
- **`MobileActionExecutor` no longer rescales absolute coordinates.** It treated *any*
  coordinate pair where both values were ≤ 999 as normalised `[0,999]` and rescaled it —
  a convention that existed only for MAI-UI (removed, §2b) and that silently moved the
  app's own pixel targets. On a 1080×1920 screen, `Tap: [916, 673]` — the exact centre of a
  switch — executed at (990, 1293), changed nothing, and failed the run after three
  attempts. Absolute pixels are now the default; a normalised producer must say so in the
  step.

- **The completion thresholds were measured, not guessed — and the guess I suspected was
  wrong.** I assumed the hand-picked 0.45/0.30 constants were the reason runs never
  completed. The 400-case eval says otherwise: the head is bimodal with a huge gap
  (incomplete ≤ 0.0374, complete ≥ 0.8936), and 0.45 is its midpoint. The constants are now
  documented as calibrated, with `tools/bench/eval_laya_accuracy.py` as the way to
  re-derive them, instead of being unexplained magic numbers.
- **"Needs a human" and "I could not decide" are now different outcomes.** A new
  `ESCALATE: <reason>` token carries a locked device, an unavailable planner, or a step the
  model judges needs a person, and the run says which. Verified on the emulator: with the
  screen locked the app reports *"I need you to take over: the device is locked"* rather
  than the generic failure. (For a *destructive* goal the firewall still wins first — by
  design, and verified.)

- **I removed my own completion rule after the device falsified it.** A "the same tap already
  had a visible effect, so the goal must be done" rule was added here, and the emulator
  killed it: asked to "set an alarm for 7am" the model tapped an existing alarm's row, the
  screen changed, the rule reported **SUCCESS** — and `dumpsys alarm` showed no alarm was
  set. Progress evidence is not goal evidence. The rule and its tests are gone, and
  completion for a goal with no checkable control is left to the model's own
  `task_complete` / `is_goal_achieved` heads (§1b shows they are reliable *when the state
  carries the effect*). A run that cannot get there now fails honestly.
- **An unreadable screen escalates instead of being guessed at.** With a system overlay in
  front, the planner saw zero elements, handed the model an empty state, and got
  `Type: <the goal text>` three times before failing. It now re-reads once (an empty tree
  during a transition is normal) and then hands over with
  *"I can't read what's on screen right now"*.

- **The state builder now matches the training format — the 38.7-point target-accuracy gap
  in §1c is closed at the source.** `StateFormat.kt` renders label-first role phrases
  ("Use Bluetooth button", "Alarm tab (active)"), bare labels for plain text,
  `Label input field: 'content'` for filled fields, and a sentence summary; unnamed controls
  inherit their row's label; `focused_element` names the focused element instead of always
  saying "none". `StateFormatTest` pins the phrasing against real training strings.
- **An oscillation guard, because the identical-repeat guard cannot see alternation.**
  Measured: asked to "set an alarm for 7am" the planner tapped an alarm row and collapsed it
  eight times, changing the screen every step and returning to states it had already visited.
  The loop now fingerprints the visible controls and calls the run off when the screen
  returns to an earlier state twice
  (*"I was going back and forth without making progress"*). With the state-format fix the
  same goal now stops after **2 steps** instead of 8 — via the identical-step guard, so the
  oscillation guard remains a safety net that has not yet had to fire on device.

**Still open**

- **The remaining failures are model coverage, and the fix is training data.** §1d measures
  it: the fine-tune knows 19 goals on 30 screens, and on a screen outside that set it picks
  the wrong element at ~0.9 confidence no matter how the state is phrased or ordered. The
  app-side path is now ready for a better model (training-shaped state, effect-carrying
  history, calibrated heads, honest failure), but no further app-side heuristic will close
  this gap. More goals, more real screen configurations, and the layout variations a real
  phone produces are what will.
- **"Nothing to do" goals that name no toggle.** Toggle goals are answered from screen
  state in both directions (§3c), but a goal whose only correct outcome is inaction and
  which names no toggle still reaches the model.
- **The no-progress guard only catches *identical* repeats, not oscillation.** The alarm run
  alternated `Tap: 8:30 AM alarm` / `Tap: Collapse 8:30 AM alarm` eight times; the guard
  never fired because the step strings differed, and only the 8-step loop limit stopped it.
  A "no observable progress across N steps" guard would end such runs sooner and with a
  clearer reason.
- **The app's builder is now validated against the training format, but not replayed
  case-by-case.** §1c measures the format's effect on the model over all 400 cases and
  `StateFormatTest` pins the phrasing, so the contract is covered; what is *not* yet done is
  driving the app over 400 real screens and scoring its decisions against gold. That needs a
  device-captured corpus, and it is the right basis for any further tuning of ranking or
  completion — §3b is the reason single-case tuning is not.

**Environment findings worth knowing**

- **Never use 8 threads** for on-device inference on this SoC: llama.cpp decode collapses
  from 18.5 to 3.1 tok/s. ONNX Runtime degrades more gently but still loses (2,432 ms at 4
  threads → 4,349 ms at 8).
- **The Adreno GPU is not a speedup here** in practice, despite winning on paper (prefill
  177.6 tok/s). Decode is killed; vision encoding segfaults.
- **NNAPI is 7.5× slower** than plain CPU for the Laya graph.

---

## 5. Reproducing

```bash
# Raw timings through the debug MCP bridge (bridge: adb forward tcp:8765 tcp:8765)
PULSE_RPC_TIMEOUT=1800 python3 tools/mcp.py bench_models \
  '{"threads":[4],"runs":5,"warmup":1,"goal":"Turn on Wi-Fi"}'

# Model accuracy + completion-head calibration over the 400 held-out cases (host-side)
tools/bench/eval_laya_accuracy.py
tools/bench/eval_laya_accuracy.py --legacy-elements   # same cases, old element style

# Timings and decisions per model, or a scored case against the live screen
tools/bench/bench_laya.py laya    --goal "Turn on Wi-Fi" --threads 4 --runs 5
tools/bench/bench_laya.py compare --goal "Turn on Wi-Fi" \
    --expect "Wi-Fi" --expect "Off" --id wifi_on
```

Raw machine-readable results: `.bench/out/bench_results.json`,
`.bench/out/laya_bench_t4.json`, `.bench/out/laya_threads.json`,
`.bench/out/laya_nnapi.json`. The MAI-UI numbers in §2 came from
`.bench/out/mai_cpu_sweep.txt` and the two-brain harness that has since been removed
(§2b); they are kept as the record of that decision, not as a live tool.

## 6. Caveats

- **Latency varies more across sessions than within one.** The same model and thread count
  measured p50 = 3.61 s, 3.31 s, 3.86 s and 2.43 s in different runs — thermal state and
  background load matter. Within a single run, spread is under 100 ms. Treat the absolute
  numbers as ±40% and the *ratios* as the finding.
- **One trial proves nothing about decisions.** See §3b: the same model on the same screen
  gave opposite answers depending on a field that does not describe the screen. Verdicts in
  §3 are single-trial outcomes unless noted.
- Latency is **burst** latency on an otherwise idle phone; sustained agent loops will
  throttle and drift upward.
- Laya's latency is effectively screen-independent (inputs are padded to a fixed length);
  MAI-UI's is **not** — it scales with screenshot complexity, so its ~4 minutes is one
  screen, not a constant.
- The MAI-UI number is a vision-model number: it is doing more work (reading pixels) than
  Laya (reading a serialized tree). That is the honest comparison of *as-deployed* brains,
  not a like-for-like model comparison.
- **Behaviour verification ran on an emulator** (§3c), which shares no silicon with the
  phone: it validates what the app does, never how fast it does it.
- The device sample is small — a handful of screens. Model accuracy is measured properly
  (§1b, 400 held-out cases via `tools/bench/eval_laya_accuracy.py`), but the *app's* state
  builder has not yet been replayed against that set: doing so — the same 400 cases through
  the real accessibility-to-state path, several trials each — is the next step for any
  further tuning of ranking or completion.
