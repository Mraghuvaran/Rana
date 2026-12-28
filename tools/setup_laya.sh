#!/usr/bin/env bash
# ==============================================================================
# setup_laya.sh — Setup & Stage Laya Neural Model on Connected Android Device
# ==============================================================================
set -euo pipefail

PACKAGE_NAME="com.aistudio.pulseagent.plsjqv"
TARGET_DIR="/sdcard/Android/data/${PACKAGE_NAME}/files"
TARGET_FILE="${TARGET_DIR}/laya_int8.onnx"

echo "=== Pulse (Rana): Laya On-Device Model Setup ==="

# 1. Verify ADB is available
if ! command -v adb >/dev/null 2>&1; then
    echo "Error: adb is not in PATH. Please export ANDROID_HOME or install platform-tools."
    exit 1
fi

# 2. Check connected device
DEVICE=$(adb devices | grep -w "device" | head -n 1 | awk '{print $1}')
if [ -z "$DEVICE" ]; then
    echo "Error: No Android device or emulator detected. Connect a device or start an emulator."
    exit 1
fi
echo "✓ Target device: $DEVICE"

# 3. Locate local weights file
LOCAL_MODEL=""
SEARCH_PATHS=(
    "laya_int8.onnx"
    "$HOME/laya-upload/laya_int8.onnx"
    "$HOME/laya-android-phone-use/final_output/laya_android_phone_use_model/onnx/laya.encoder.int8.256.onnx"
    "$HOME/Downloads/laya_int8.onnx"
)

for p in "${SEARCH_PATHS[@]}"; do
    if [ -f "$p" ]; then
        LOCAL_MODEL="$p"
        break
    fi
done

if [ -z "$LOCAL_MODEL" ]; then
    echo "Notice: Local weights file 'laya_int8.onnx' not found in standard paths."
    echo "Please download 'laya_int8.onnx' from the project release or specify its path:"
    read -rp "Enter path to laya_int8.onnx: " USER_PATH
    if [ -f "$USER_PATH" ]; then
        LOCAL_MODEL="$USER_PATH"
    else
        echo "Error: File not found at $USER_PATH"
        exit 1
    fi
fi
echo "✓ Source weights: $LOCAL_MODEL ($(du -h "$LOCAL_MODEL" | cut -f1))"

# 4. Stage on device
echo "Creating staging directory on device..."
adb -s "$DEVICE" shell mkdir -p "$TARGET_DIR"

echo "Pushing weights to $TARGET_FILE..."
adb -s "$DEVICE" push "$LOCAL_MODEL" "$TARGET_FILE"

# 5. Enable Android Accessibility & Assistant Services
echo "Configuring permissions..."
adb -s "$DEVICE" shell settings put secure enabled_accessibility_services "${PACKAGE_NAME}/com.example.accessibility.PulseAccessibilityService"
adb -s "$DEVICE" shell settings put secure accessibility_enabled 1
adb -s "$DEVICE" shell settings put secure assistant "${PACKAGE_NAME}/com.example.assistant.AssistActivity"
adb -s "$DEVICE" shell settings put secure voice_interaction_service "${PACKAGE_NAME}/com.example.voice.PulseVoiceInteractionService"
adb -s "$DEVICE" forward tcp:8765 tcp:8765

echo ""
echo "=============================================================================="
echo "✓ Setup complete! Laya INT8 model is staged and permissions are configured."
echo "You can now launch Pulse and run 100% offline on-device actions."
echo "=============================================================================="
