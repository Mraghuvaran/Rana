# Pulse (Rana) — Air-Gapped On-Device Android OS Agent

[![Android](https://img.shields.io/badge/Platform-Android%2014%2B%20(API%2034--36)-green.svg)](https://developer.android.com)
[![Runtime](https://img.shields.io/badge/ONNX%20Runtime-Mobile%20INT8-blue.svg)](https://onnxruntime.ai/)
[![Privacy](https://img.shields.io/badge/Privacy-100%25%20Offline%20Air--Gapped-success.svg)](#zero-data-air-gap-guarantee)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

**Pulse** (internal codename *Rana*) is an autonomous, voice-first **personal device controller** for Android. It operates smartphones hands-free by turning natural-language voice instructions into direct, on-device actions.

Ask your phone to *"Turn on Bluetooth"*, *"Call Mom"*, *"Check my battery level"*, *"Set an alarm for 7:30 AM"*, or *"Turn on Dark theme"* — Pulse inspects the screen, plans the action sequence, verifies safety, and drives the operating system natively.

---

## 🌟 Key Capabilities

### 1. 🛡️ Zero-Data Air-Gap Guarantee
Pulse is designed to be **completely air-gapped**:
- **Zero Cloud Streaming**: Outbound network traffic is intercepted and blocked at the socket level when Air-Gap Mode is enabled (default).
- **Zero Audio & Frame Uploads**: Voice recognition runs via on-device speech engines (`EXTRA_PREFER_OFFLINE = true`); screen analysis is executed inside the app's process memory without transmitting bitmaps or accessibility trees over the internet.
- **Sensor Truth Over Hallucination**: Queries about device state (battery percentage, storage space, current time, call logs) are queried directly from Android hardware sensors via `DeviceStateReader`, preventing language model confabulation.

### 2. ⚡ Sub-35ms On-Device Neural Planning (Laya)
Mobile device automation cannot tolerate 4-minute vision-model reasoning latencies. Pulse implements a **Two-Speed Architecture**:
- **System 1 (Laya ONNX Runtime)**: An INT8 quantized Transformer encoder (ModernBERT-large base, $L=256$, 628 MB) executed by ONNX Runtime Android on device CPU cores. Evaluates accessibility trees, user goals, and action histories in **2.4s – 3.6s per decision** on a Snapdragon 8 Gen 3 (SM8650).
- **Accurate Action Routing**: Achieves **96.6% target element accuracy** and **88.5% next-action agreement** on held-out device trajectories.
- **Calibrated Completion Head**: The `is_goal_achieved` head is sharply bimodal (incomplete $\le 0.037$, complete $\ge 0.894$), reliably terminating tasks without endless repeat taps.

### 3. 🚦 Deterministic Action Firewall
Before any physical touch or intent executes, every planned step passes through the `ActionFirewall`:
- **Risk Categorization**: Actions are classified into `SAFE_READ`, `REVERSIBLE_EDIT`, and `HIGH_RISK`.
- **Pre-Execution Gate**: Irreversible actions (financial transactions, data deletion, device resets, permission grants) pause execution and require explicit user voice or touch confirmation.

### 4. 📲 Physical Execution & Grounding
- **PulseAccessibilityService**: Directly taps, scrolls, types, and inspects nodes in third-party applications.
- **Hardware & System Intents**: Native acceleration for core OS capabilities:
  - Phone calls & contact book resolution
  - Clock alarms & countdown timers
  - Camera & selfie capture
  - Flashlight/torch hardware toggles
  - Global navigation (Home, Back, Recents, Notifications, Quick Settings, Screenshot)

### 5. 🗣️ Full Local Voice Loop
- **Offline STT**: Android `SpeechRecognizer` configured for hardware/offline recognition packs.
- **Offline TTS**: Android `TextToSpeech` with automatic selection of installed neural voice packs.
- **Hard-Cut Barge-In**: Instant playback termination the millisecond speech or user input is detected.

### 6. 🌉 Embedded Model Context Protocol (MCP) Bridge
In debug builds, Pulse hosts an internal JSON-RPC MCP server on `tcp:8765`, enabling external agents and developer tooling to inspect UI hierarchies, drive actions, and run automated end-to-end evaluations without simulated touch peripherals.

---

## 📊 Real-Device Hardware Benchmarks

Measured on physical hardware (**Samsung Galaxy S24 Ultra / SM8650, Android 16 / SDK 36**):

| Brain | Architecture | Latency (p50) | Target Element Accuracy | Interactive Usability |
|---|---|---:|---:|:---:|
| **Laya INT8 ($L=256$)** | On-Device INT8 Encoder (CPU 4T) | **3.61 s** (best 2.43 s) | **96.6%** (99.2% gold) | **Ready (< 4s/step)** |
| **Laya Static PTQ ($L=512$)** | Full-Graph Static Quant | 7.22 s | 60.5% (drifted) | Fallback Only |
| **MAI-UI-2B (Qwen3-VL)** | llama.cpp ARM64 Vision Model | 244.6 s (~4 mins) | ~90% | Unusable (~70× slower) |

> **Key takeaway:** Vision language models spend over 230 seconds encoding a 1080×2340 screenshot on mobile CPU, while Adreno GPU OpenCL decodes trigger OS low-memory killstorms. Laya's structured accessibility state representation enables real-time device control on consumer hardware today.

---

## 🏗️ Architecture

```
User Voice / Text
       │
       ▼
[ SpeechRecognizer (Offline) ]
       │
       ▼
[ AgentOrchestrator ]
       │
   ┌───┴──────────────────────────────┐
   ▼                                  ▼
[ Sensor Query? ]             [ Device Action? ]
   │ (Battery, Time, Storage)         │
   ▼                                  ▼
DeviceStateReader             [ TaskPlanner / OnDeviceSystem1Planner ]
   │ (0ms local sensor)               │ (Laya INT8 ONNX forward pass)
   │                                  ▼
   │                          [ ActionFirewall ]
   │                                  │ (Blocked / Confirmation / Allowed)
   │                                  ▼
   │                          [ MobilerunExecutionEngine ]
   │                                  ├── Native Intents (Alarm, Call, Camera, Settings)
   │                                  └── PulseAccessibilityService (Tap, Type, Gesture)
   │                                  │
   └──────────────────────────────────┘
                   │
                   ▼
       [ TextToSpeech (Local Neural Engine) ]
                   │
                   ▼
              User Hears Outcome
```

---

## 🚀 Quickstart & Setup

### Prerequisites
- Android device or emulator running **Android 14+ (API 34–36)**.
- JDK 17 for building; Android SDK command-line tools.
- `adb` configured in your `$PATH`.

### 1. Build & Install Debug APK

Pulse uses Gradle with configuration cache disabled:

```bash
export ANDROID_HOME=$HOME/Android/Sdk
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64

# Build debug APK
./gradlew :app:assembleDebug --no-configuration-cache --console=plain

# Install on connected device or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 2. Stage Laya Neural Weights

The Laya INT8 model weights (`laya_int8.onnx`, ~628 MB) are staged in the application's external storage directory on the device:

```bash
# Run the automated staging script
chmod +x tools/setup_laya.sh
./tools/setup_laya.sh
```

The script will:
1. Locate the local `laya_int8.onnx` file (or prompt for its path / download).
2. Push the weights to `/sdcard/Android/data/com.aistudio.pulseagent.plsjqv/files/laya_int8.onnx`.
3. Configure `PulseAccessibilityService` and default Assistant bindings.
4. Establish port forwarding for the developer MCP bridge (`tcp:8765`).

### 3. Grant Permissions

Ensure the Accessibility Service is active on your device:
```bash
adb shell settings put secure enabled_accessibility_services "com.aistudio.pulseagent.plsjqv/com.example.accessibility.PulseAccessibilityService"
adb shell settings put secure accessibility_enabled 1
```

To configure Pulse as the default device assistant (optional):
```bash
adb shell settings put secure assistant "com.aistudio.pulseagent.plsjqv/com.example.assistant.AssistActivity"
adb shell settings put secure voice_interaction_service "com.aistudio.pulseagent.plsjqv/com.example.voice.PulseVoiceInteractionService"
```

---

## 📁 Repository Structure

```
.
├── app/
│   ├── src/main/java/com/example/
│   │   ├── accessibility/         # PulseAccessibilityService (UI tree, touches, gestures)
│   │   ├── agent/                 # AgentOrchestrator, TaskPlanner, ActionFirewall, DeviceStateReader
│   │   │   ├── ondevice/          # Laya ONNX runtime (OnnxSystem1, StateFormat, Tokenizer)
│   │   │   └── visual/            # VisualVerifier (screen state comparison)
│   │   ├── mobilerun/             # ExecutionEngine, MobileActionExecutor (intent/touch dispatch)
│   │   ├── speech/                # GeminiLiveSpeechEngine (Offline STT/TTS + Live API)
│   │   ├── mcp/                   # In-app JSON-RPC Model Context Protocol server
│   │   └── ui/                    # Pulse Aurora console UI (Jetpack Compose, AuroraOrb)
│   └── src/test/java/com/example/ # Robolectric & Unit test suites
├── tools/
│   ├── setup_laya.sh              # Device staging & permission setup script
│   ├── mcp.py                     # Host-side MCP client helper
│   ├── agent_status.py            # Live state transition observer
│   └── bench/                     # Model benchmarking and calibration tools
├── BENCHMARKS.md                  # Comprehensive hardware performance report
└── LICENSE                        # Apache 2.0 License
```

---

## 🧪 Testing

Run the test suite (uses Robolectric SDK 36 on Java 21):

```bash
./gradlew :app:testDebugUnitTest --no-configuration-cache --console=plain
```

### Inspecting via MCP Bridge
When the app is running in debug mode:
```bash
adb forward tcp:8765 tcp:8765

# Query live device state
python3 tools/mcp.py device_state

# Dump visible UI elements
python3 tools/mcp.py ui_tree

# Execute a prompt through the agent loop
python3 tools/mcp.py agent_run '{"prompt": "Turn on Bluetooth"}'
```

---

## 🔒 Publishing Notes & Weight Distribution

The 628 MB `laya_int8.onnx` model file exceeds GitHub's standard 100 MB file limit. When publishing Pulse as a public repository:
1. Host the model weights on [Hugging Face Hub](https://huggingface.co/) or attach them as assets on GitHub Releases.
2. Direct users to run `tools/setup_laya.sh`, which automatically places the weights in the app's sandboxed storage directory.
3. Keep `PulsePreferences.isAirgapMode` enabled by default to ensure privacy out of the box.

---

## Support

Pulse (Rana) is free and open-source. If it helps you, optional donations are welcome via UPI: `raghuvaranchowdary1@ybl`

## 📄 License

Pulse is licensed under the [Apache License, Version 2.0](LICENSE).
