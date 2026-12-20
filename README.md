# 매크로 PRO · 키 매크로 PRO

화면에 번호 과녁을 놓고 자동으로 누르는 매크로예요. 폰 버전과 PC 버전이 같은 방식으로 움직여요.

## 다운로드

| | 받기 | 필요한 것 |
|---|---|---|
| 📱 폰 (안드로이드) | [MacroPRO.apk](https://github.com/elpis6382-tech/macro-pro/raw/main/update/MacroPRO.apk) | 안드로이드 11 이상, 접근성 권한 |
| 💻 PC (윈도우) | [KeyMacroPRO.exe](https://github.com/elpis6382-tech/macro-pro/raw/main/update/pc/KeyMacroPRO.exe) | 윈도우 10/11 (.NET Framework 4.5 이상, 기본 설치됨) |

- 두 앱 모두 앱 안에서 업데이트를 받아요 (폰: 설정 → 업데이트 확인, PC: 설정 → 업데이트 확인 / 켤 때 하루 한 번 자동 확인).
- PC 버전은 설치 없이 바로 실행돼요. 매크로는 exe 옆 `macros.json`에 저장되니, 바탕화면이나 문서 폴더에 새 폴더를 만들어 넣고 쓰세요.
- 처음 켤 때 윈도우가 「PC 보호」 창을 띄우면 「추가 정보 → 실행」을 누르세요 (서명 안 된 프로그램이라 나오는 안내예요).

## 빌드

- 폰: `bash build.sh` → `bash publish.sh` (Android SDK `platforms;android-34`, `build-tools;35.0.0`, JDK 17+)
- PC: `bash pc/build.sh` → `bash pc/publish.sh` (Mono `mcs`)
- `update/latest.json`(폰), `update/pc/latest.json`(PC)을 올리면 앱에서 새 버전이 보여요.

아이콘: [Material Design Icons](https://github.com/google/material-design-icons) (Apache-2.0)
