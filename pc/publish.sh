#!/bin/bash
# 빌드한 exe를 update/pc/ 에 넣고 latest.json 갱신 → 커밋·푸시하면 PC 앱에서 업데이트됨
set -e
cd "$(dirname "$0")"
./build.sh
V=$(grep -o 'AssemblyVersion("[0-9.]*")' src/Program.cs | grep -o '[0-9]*\.[0-9]*\.[0-9]*' | head -1)
mkdir -p ../update/pc
cp KeyMacroPRO.exe ../update/pc/KeyMacroPRO.exe
python3 - "$V" <<'PY'
import json, os, sys
v = sys.argv[1]
n = open(f"notes/v{v}.md").read().strip() if os.path.exists(f"notes/v{v}.md") else "새 버전"
json.dump({"version": v, "notes": n, "exe": "update/pc/KeyMacroPRO.exe", "size": os.path.getsize("../update/pc/KeyMacroPRO.exe")},
          open("../update/pc/latest.json", "w"), ensure_ascii=False, indent=1)
PY
echo "update/pc/latest.json → $V"
