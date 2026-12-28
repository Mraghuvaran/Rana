# Privacy Policy — Pulse (Rana)

**Last updated:** December 2026

Pulse (Rana) is an air-gapped, on-device voice assistant and device controller for Android.

## Data Collection & Sharing

- **Zero data is collected by the developer.**
- **Air-Gap Mode is enabled by default**, blocking outbound network traffic at the socket level.
- Voice recognition (`EXTRA_PREFER_OFFLINE = true`), screen accessibility analysis, and neural planning (`laya_int8.onnx` via ONNX Runtime) execute on-device.

## Permissions Used

| Permission | Purpose |
| :--- | :--- |
| **Accessibility Service** | Core feature: inspects the visible UI tree and performs user-requested taps, scrolls, and text input on-device. |
| **Microphone** | Captures spoken commands using on-device speech recognition. |
| **Phone / Alarms / System Intents** | Executes explicit user commands (e.g., placing a call, setting an alarm, toggling flashlight). |

## Safety Controls

All planned actions pass through the deterministic `ActionFirewall`. Irreversible or high-risk actions pause and require explicit user confirmation before executing.

## Data Deletion

Pulse stores preferences locally on your device. Uninstalling the app or clearing app storage permanently removes all local data.

## Contact

For questions or privacy concerns, please open an issue in this repository.
