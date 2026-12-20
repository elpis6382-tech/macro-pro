#!/bin/bash
# 키 매크로 PRO (윈도우) 빌드 — Mono mcs, .NET Framework 4.5
set -e
cd "$(dirname "$0")"
RES=""
for f in ico/*.png; do n=$(basename "$f" .png); RES="$RES -resource:$f,ico.$n.png"; done
mcs -target:winexe -platform:anycpu -unsafe -optimize+ -sdk:4.5 -codepage:utf8 \
  -out:KeyMacroPRO.exe -win32icon:icon.ico \
  -r:System.dll -r:System.Drawing.dll -r:System.Windows.Forms.dll -r:System.Web.Extensions.dll \
  $RES src/*.cs
ls -la KeyMacroPRO.exe
