#!/usr/bin/env bash
# Dump the on-screen UI hierarchy and print every visible text string.
# Usage: tools/uishot.sh [outfile.xml]
set -euo pipefail
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"
OUT="${1:-/tmp/opencode/ui.xml}"
mkdir -p "$(dirname "$OUT")"

$ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
$ADB pull /sdcard/ui.xml "$OUT" >/dev/null 2>&1 || true

if [ ! -s "$OUT" ]; then
  echo "(uiautomator dump failed — no hierarchy)"
  exit 0
fi

python3 - "$OUT" <<'PY'
import re, sys, html
raw = open(sys.argv[1], encoding='utf-8', errors='replace').read()
seen = []
for m in re.finditer(r'<node\b[^>]*>', raw):
    tag = m.group(0)
    def a(name):
        mm = re.search(name + r'="([^"]*)"', tag)
        return html.unescape(mm.group(1)) if mm else ''
    text, desc, cid = a('text'), a('content-desc'), a('resource-id')
    cls = a('class').split('.')[-1]
    bounds = a('bounds')
    clickable = a('clickable')
    label = ' | '.join(x for x in (text, desc) if x)
    if label or cid:
        line = f"[{cls}] {label}" + (f"  <{cid}>" if cid else "") + (f"  {bounds}" if clickable == 'true' else "")
        if line not in seen:
            seen.append(line)
print("\n".join(seen) if seen else "(no text nodes)")
PY
