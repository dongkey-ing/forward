# Forward — 자동 문자 전달 앱

수신된 SMS / RCS(채팅+) 메시지를 설정한 조건에 따라 자동으로 다른 번호로 전달하는 Android 앱입니다.

> **⚠️ 지원 범위**: 현재 **삼성 메시지(`com.samsung.android.messaging`)** 및 **구글 메시지(`com.google.android.apps.messaging`)**
> 앱의 알림을 감지하여 전달합니다. 카카오톡 등 다른 메신저 앱은 향후 지원 예정입니다.

---

## 개발 환경 구축

### 필요 사항

| 항목 | 버전 | 다운로드 |
|------|------|----------|
| JDK | 17 이상 | https://adoptium.net |
| Android SDK (커맨드라인 툴) | — | https://developer.android.com/studio#command-tools |

> Android Studio를 설치해도 됩니다. SDK가 자동으로 함께 설치됩니다.  
> https://developer.android.com/studio

---

### 1. 저장소 클론

```bash
git clone https://github.com/<your-username>/forward.git
cd forward
```

---

### 2. Android SDK 경로 설정

프로젝트 루트에 `local.properties` 파일을 직접 생성합니다.

**Windows:**
```
sdk.dir=C\:\\Users\\<사용자이름>\\AppData\\Local\\Android\\Sdk
```

**macOS / Linux:**
```
sdk.dir=/Users/<사용자이름>/Library/Android/sdk
```

> Android Studio를 설치한 경우 SDK 경로는 Android Studio → Settings → Android SDK에서 확인할 수 있습니다.

---

### 3. 빌드

```bash
# Windows
.\gradlew.bat assembleDebug

# macOS / Linux
./gradlew assembleDebug
```

빌드 완료 후 APK 위치:
```
app/build/outputs/apk/debug/app-debug.apk
```

---

### 4. 기기에 설치

USB 디버깅을 활성화한 Android 기기를 연결한 후:

```bash
# Windows
.\gradlew.bat installDebug

# 또는 ADB로 직접 설치
adb install app\build\outputs\apk\debug\app-debug.apk
```

> ADB는 Android SDK의 `platform-tools` 폴더에 포함되어 있습니다.

---

## 앱 실행 후 필요한 권한

앱 설치 후 아래 권한을 직접 허용해야 정상 작동합니다.

| 권한 | 허용 방법 |
|------|-----------|
| SMS 발신 | 앱 실행 시 자동 팝업 |
| **알림 접근** | 앱 내 카드 → "권한 허용하러 가기" 버튼 |
| **배터리 최적화 제외** | 앱 내 카드 → "설정하기" 버튼 |

---

## 알려진 제한사항

- 감지 가능 앱: **삼성 메시지**, **구글 메시지** (알림 리스너 방식)
- 기기 절전 모드에 따라 알림 리스너가 종료될 수 있으므로 배터리 최적화 제외를 권장합니다.
- 연락처에 저장된 번호의 경우 알림 title이 이름으로 표시되어 `sender_is` 조건이 정확히 동작하지 않을 수 있습니다.

---

## TODO

- [ ] 감지 대상 앱을 프로필별로 사용자가 직접 선택할 수 있는 기능 추가
