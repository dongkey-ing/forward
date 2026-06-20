# Forward — 앱 전체 개요 문서

> AI 참조용 내부 개발 문서  
> 최종 업데이트: 2026-06-20  
> 프로젝트 경로: `c:/Users/Dongkey/Documents/project/forward`

---

## 1. 앱 개요

**앱 이름**: 자동 전달 마스터 (패키지: `com.example.forward`)  
**목적**: Android 기기로 수신되는 SMS / RCS(채팅+) 메시지를 설정된 조건(필터)에 따라 자동으로 다른 번호로 전달(포워딩)하는 앱.

**기술 스택**:
- Language: Kotlin
- UI: Jetpack Compose + Material 3
- 로컬 DB: Room (SQLite)
- 직렬화: Gson (설정 데이터 → SharedPreferences JSON 저장)
- 최소 SDK: 24 (Android 7.0), 대상 SDK: 35 (Android 15)

---

## 2. 아키텍처 (현재 v1.0)

### 메시지 감지 방식

**알림 리스너 단일 경로**로 운영. `SmsReceiver`(브로드캐스트)는 v1.0에서 제거됨.

```
SMS / RCS 수신
    └──▶ 메시지 앱(삼성/구글)이 알림 게시
              └──▶ NotificationService.onNotificationPosted()
                        ├─ 패키지 필터 (삼성/구글 메시지만)
                        ├─ isMasterSwitchOn 확인
                        ├─ active 프로필 추출
                        ├─ profile.shouldForward() 필터 검사
                        └─ sendSMS() → Room DB 로그
```

### 왜 알림 리스너 단일 경로인가

| 방식 | SMS | RCS |
|------|-----|-----|
| SMS 브로드캐스트 (`SmsReceiver`) | ✅ | ❌ (IP 통신, 브로드캐스트 없음) |
| 알림 리스너 (`NotificationService`) | ✅ | ✅ |

→ 알림 리스너 하나로 SMS / RCS 모두 커버 가능. 브로드캐스트는 제거.

---

## 3. 프로젝트 파일 구조

```
forward/
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml            # 권한 및 컴포넌트 등록
│       └── java/com/example/forward/
│           ├── MainActivity.kt            # UI 전체 (Jetpack Compose)
│           ├── DataModels.kt              # 데이터 클래스 + 필터 로직 + Room DB
│           └── NotificationService.kt     # 알림 리스너 (SMS/RCS 감지 및 전달)
└── docs/
    └── overview.md                        # 이 파일
```

> **제거된 파일 (v1.0)**:  
> - `SmsReceiver.kt` — SMS 브로드캐스트 수신기 (알림 리스너로 통합)  
> - `MessageDuplicateChecker.kt` — 중복 방지 캐시 (단일 경로로 불필요해짐)

---

## 4. 데이터 모델 (`DataModels.kt`)

### 설정 데이터 (SharedPreferences JSON으로 저장)

```
AppData
├── profiles: List<Profile>          # 전달 설정 프로필 목록
├── activeProfileId: Long            # ⚠️ 레거시 미사용 필드
├── themeMode: String                # "SYSTEM" | "LIGHT" | "DARK"
├── isMasterSwitchOn: Boolean        # 앱 전체 온/오프 스위치
├── notifyOnSuccess: Boolean         # 성공 알림 여부 (UI만 존재, 구현 미완성)
├── notifyOnFailure: Boolean         # 실패 알림 여부 (UI만 존재, 구현 미완성)
└── logRetentionDays: Int            # 로그 보관 일수 (7~90일)

Profile
├── id: Long
├── name: String
├── active: Boolean
├── isExpertMode: Boolean            # 전문가 모드 (복합 필터 그룹 UI)
├── simId: Int                       # 발신 SIM ID (-1: 기본)
├── targetNumbers: List<String>
├── filterGroups: List<FilterGroup>
└── fun shouldForward(sender, message): Boolean   # 필터 로직 (Profile 메서드)

FilterGroup
├── id: Long
├── logic: String                    # "AND" | "OR"
└── conditions: List<Condition>

Condition
├── id: Long
├── type: String
├── keyword: String
└── fun check(sender, message): Boolean           # 단일 조건 판별 (Condition 메서드)
```

**Condition.type 종류**:

| type | 설명 |
|------|------|
| `message_contains` | 메시지 본문에 keyword 포함 |
| `message_not_contains` | 메시지 본문에 keyword 미포함 |
| `sender_is` | 발신번호 끝 8자리 이상 일치 (숫자만 비교) |
| `sender_contains` | 발신번호에 keyword 숫자 포함 |

### 로그 데이터 (Room DB: `forward_db`)

```
ForwardLog (테이블: forward_logs)
├── id: Int (auto PK)
├── profileName: String
├── fromNumber: String
├── toNumber: String
├── messageBody: String
├── timestamp: Long
└── status: String    # "성공(RCS)" | "성공(SMS)" | "실패: ..."
```

---

## 5. 핵심 컴포넌트

### `NotificationService`

- **유형**: `NotificationListenerService`
- **감지 패키지** (하드코딩):
  - `com.samsung.android.messaging` (삼성 메시지)
  - `com.google.android.apps.messaging` (구글 메시지)
- **알림 데이터 추출**:
  - `android.title` → 발신자 (번호 또는 연락처 이름)
  - `android.text` → 메시지 내용
- **RCS/SMS 구분**: `android.substName` extras 유무로 단순 추정
- **TODO**: 감지 앱을 프로필별로 사용자가 선택할 수 있도록 개선

### `MainActivity`

`sealed class Screen`으로 화면 네비게이션:

| Screen | 내용 |
|--------|------|
| `ProfileList` | 프로필 목록, 마스터 스위치, 권한 경고 카드 |
| `ProfileDetail` | 프로필 상세 (이름, 대상번호, 필터, SIM, 전문가 모드) |
| `LogList` | 최근 전달 기록 100건 |
| `Settings` | 전체 설정 (테마, 마스터, 알림, 로그 보관 기간) |
| `TestSimulator` | 필터 로직 시뮬레이션 + 실제 테스트 문자 발송 |

---

## 6. 필터링 로직

`shouldForward` / `check`가 `Profile` / `Condition` 클래스 내 메서드로 구현됨:

```kotlin
// Profile.shouldForward()
if (filterGroups.isEmpty()) return true   // 필터 없으면 전부 전달
return filterGroups.any { group ->        // 그룹 간: 항상 OR
    if (group.logic == "AND")
        group.conditions.all { it.check(sender, message) }
    else
        group.conditions.any { it.check(sender, message) }
}
```

- **그룹 간**: 항상 OR
- **그룹 내**: 해당 그룹 logic 값(AND/OR)에 따라 결정

---

## 7. 권한 목록

| 권한 | 목적 |
|------|------|
| `SEND_SMS` | 전달 문자 발송 |
| `READ_PHONE_STATE` | SIM 정보 조회 |
| `READ_CONTACTS` | 연락처 선택 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 배터리 최적화 예외 요청 |
| `POST_NOTIFICATIONS` | Android 13+ 알림 |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | 알림 리스너 (시스템 부여) |

> **제거된 권한 (v1.0)**: `RECEIVE_SMS`, `BROADCAST_SMS` — SmsReceiver 제거에 따라 불필요

---

## 8. 전달 메시지 포맷

```
[전달: {발신번호}]
{메시지본문}
```

로그 status 값: `"성공(RCS)"` / `"성공(SMS)"` / `"실패: {에러메시지}"`

---

## 9. 알려진 한계 및 개선 포인트

| 항목 | 현황 | 개선 방향 |
|------|------|-----------|
| 감지 앱 고정 | 삼성/구글 메시지 하드코딩 | 프로필별 앱 선택 UI 추가 (TODO) |
| 연락처 저장 발신자 | 알림 title이 이름으로 표시 → `sender_is` 조건 부정확 | ContentResolver로 번호 역조회 |
| `notifyOnSuccess/Failure` | UI 토글만 존재, 실제 알림 미구현 | 상태바 알림 발행 코드 추가 |
| `activeProfileId` | 미사용 레거시 필드 | DataModels에서 제거 |
| 로그 삭제 스케줄러 | `deleteOldLogs()` DAO 존재하나 호출 없음 | WorkManager로 주기 실행 |
| 단위 테스트 부재 | 테스트 없음 | `shouldForward`, `check` 단위 테스트 추가 |
| 알림 리스너 생존성 | 절전 모드 시 리스너 종료 가능 | 배터리 최적화 제외 강제 안내 강화 |

---

## 10. 수정 이력

| 버전 | 날짜 | 내용 |
|------|------|------|
| v1.0 | 2026-06-20 | 최초 릴리즈. `SmsReceiver` 제거, 알림 리스너 단일 경로로 통합. `shouldForward`/`check` 로직을 DataModels로 이동. |
