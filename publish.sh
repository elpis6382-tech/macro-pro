#!/bin/bash
# 빌드한 APK를 update/ 에 넣고 latest.json 갱신 → 커밋·푸시하면 앱에서 업데이트됨
set -e
cd "$(dirname "$0")"
V=$(grep -o 'versionName="[^"]*"' AndroidManifest.xml | cut -d'"' -f2)
mkdir -p update
cp out/MacroPRO.apk update/MacroPRO.apk
python3 - "$V" <<'PY'
import json, os, sys
v = sys.argv[1]
n = open(f"notes/v{v}.md").read().strip() if os.path.exists(f"notes/v{v}.md") else "새 버전"
json.dump({"version": v, "notes": n, "apk": "update/MacroPRO.apk", "size": os.path.getsize("update/MacroPRO.apk")},
          open("update/latest.json", "w"), ensure_ascii=False, indent=1)
PY
echo "update/latest.json → $V"
