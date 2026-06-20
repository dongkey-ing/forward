# Forward — 앱 전체 개요 문서

> AI 참조용 내부 개발 문서  
> 최종 업데이트: 2026-06-20  
> 프로젝트 경로: `c:/Users/Dongkey/Documents/project/forward`

---

## 1. 앱 개요

**앱 이름**: 자동 전달 마스터 (패키지: `com.example.forward`)  
**목적**: Android 기기로 수신되는 SMS(일반 문자) 및 RCS(채팅+/iMessage 수신 포함) 메시지를 **설정된 조건(필터)에 따라 자동으로 다른 번호로 전달(포워딩)** 하는 앱.

**주요 사용 사례**:
- 업무용 폰에 오는 문자를 개인 폰으로 자동 중계
- 특정 키워드가 포함된 알림만 선택적으로 전달
- RCS(이모티콘·채팅+ 메시지 포함)도 포워딩

**기술 스택**:
- Language: Kotlin
- UI: Jetpack Compose + Material 3
- 로컬 DB: Room (SQLite)
- 직렬화: Gson (설정 데이터 → SharedPreferences JSON 저장)
- 최소 SDK: 24 (Android 7.0), 대상 SDK: 35 (Android 15)

---

## 2. 프로젝트 파일 구조

```
forward/
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml            # 권한 및 컴포넌트 등록
│       └── java/com/example/forward/
│           ├── MainActivity.kt            # UI 전체 (Jetpack Compose)
│           ├── DataModels.kt              # 데이터 클래스 + Room DB 정의
│           ├── SmsReceiver.kt             # 일반 SMS 브로드캐스트 수신 및 전달
│           ├── NotificationService.kt     # 알림 리스너 (RCS + SMS 알림 감지 및 전달)
│           └── MessageDuplicateChecker.kt # 중복 전달 방지 캐시 유틸
└── docs/
    ├── overview.md                        # 이 파일 — 앱 전체 구조 개요
    └── duplicate_fix.md                   # 중복 전송 버그 분석 및 수정 이력
```

---

## 3. 데이터 모델 (`DataModels.kt`)

### 설정 데이터 (SharedPreferences JSON으로 저장)

```
AppData
├── profiles: List<Profile>          # 전달 설정 프로필 목록
├── activeProfileId: Long            # ⚠️ 레거시 필드, 현재 미사용 (active 플래그로 대체됨)
├── themeMode: String                # "SYSTEM" | "LIGHT" | "DARK"
├── isMasterSwitchOn: Boolean        # 앱 전체 온/오프 스위치
├── notifyOnSuccess: Boolean         # 전달 성공 시 알림 표시 여부 (UI만 있고 구현 미완성)
├── notifyOnFailure: Boolean         # 전달 실패 시 알림 표시 여부 (UI만 있고 구현 미완성)
└── logRetentionDays: Int            # 로그 보관 일수 (7~90일)

Profile
├── id: Long                         # 고유 ID (System.currentTimeMillis()로 생성)
├── name: String                     # 프로필 이름
├── active: Boolean                  # 이 프로필 활성 여부
├── isExpertMode: Boolean            # 전문가 모드 (복합 논리 그룹 UI 사용)
├── simId: Int                       # 발신 SIM ID (-1: 기본 SIM)
├── targetNumbers: List<String>      # 전달 대상 전화번호 목록
└── filterGroups: List<FilterGroup>  # 필터 그룹 목록

FilterGroup
├── id: Long
├── logic: String                    # "AND" | "OR" (그룹 내 조건 간의 논리)
└── conditions: List<Condition>

Condition
├── id: Long
├── type: String                     # 조건 유형 (아래 표 참고)
└── keyword: String                  # 비교할 키워드/번호
```

**Condition.type 종류**:

| type | 설명 |
|------|------|
| `message_contains` | 메시지 본문에 keyword 포함 (소문자 비교) |
| `message_not_contains` | 메시지 본문에 keyword 미포함 |
| `sender_is` | 발신번호 끝 8자리 이상 일치 (숫자만 비교) |
| `sender_contains` | 발신번호에 keyword의 숫자 포함 |

### 로그 데이터 (Room DB: `forward_db`)

```
ForwardLog (테이블: forward_logs)
├── id: Int (auto-increment PK)
├── profileName: String   # 처리한 프로필 이름
├── fromNumber: String    # 수신 발신자
├── toNumber: String      # 전달 대상 번호
├── messageBody: String   # 메시지 본문
├── timestamp: Long       # 처리 시각 (ms)
└── status: String        # "성공" | "성공(RCS)" | "실패: ..." | "발송 차단됨: ..."
```

---

## 4. 핵심 컴포넌트 상세

### 4-1. `SmsReceiver` — 일반 SMS 처리

- **유형**: `BroadcastReceiver`
- **트리거**: `android.provider.Telephony.SMS_RECEIVED` 브로드캐스트
- **처리 흐름**:
  1. SharedPreferences에서 `AppData` 로드
  2. `isMasterSwitchOn` 확인
  3. `active = true`인 프로필 목록 추출
  4. 인텐트에서 SMS 파싱 (멀티파트 SMS는 `joinToString("")`으로 합산)
  5. `MessageDuplicateChecker`로 중복 검사 → 10초 이내 동일 메시지면 `return`
  6. 각 프로필의 `shouldForward()` 호출 → 조건 매칭 시 `sendSMS()` 실행
  7. 발송 결과는 `PendingIntent(SMS_SENT_ACTION)`으로 추적 → `handleSentResult()` → DB 로그 저장
- **발신 SIM 선택**: `profile.simId`에 따라 Android S 이상/미만 분기 처리

### 4-2. `NotificationService` — RCS / 알림 기반 처리

- **유형**: `NotificationListenerService`
- **트리거**: 메시지 앱이 알림을 게시할 때 `onNotificationPosted()` 콜백
- **감지 대상 패키지**:
  - `com.samsung.android.messaging` (삼성 메시지)
  - `com.google.android.apps.messaging` (구글 메시지)
- **처리 흐름**:
  1. 알림 extras에서 `android.title`(발신자), `android.text`(내용) 추출
  2. SharedPreferences에서 `AppData` 로드
  3. `isMasterSwitchOn` 확인
  4. `MessageDuplicateChecker`로 중복 검사 → SmsReceiver가 이미 처리했으면 `return`
  5. 각 프로필의 `shouldForward()` 호출 → 조건 매칭 시 `sendSMS()` 실행
  6. 발송 결과를 즉시 DB 로그 저장 (`CoroutineScope(Dispatchers.IO)`)
- **로그 status**: `"성공(RCS)"` / `"실패(RCS): ${e.message}"`

### 4-3. `MessageDuplicateChecker` — 중복 전달 방지

- **유형**: `object` (싱글톤)
- **내부 구조**: `LinkedHashMap<String, Long>` — 키 → 마지막 처리 시각(ms)
- **키 형식**: `"발신번호(숫자만)|메시지본문(trim)"`
- **동작**: 10초 이내 동일 키 재요청 → `true`(차단). 신규 → 캐시 등록 후 `false`(통과).
- **스레드 안전**: `@Synchronized` 어노테이션 적용
- **⚠️ 알려진 한계**: 발신자가 연락처에 저장된 경우 알림 title이 이름으로 표시되어 번호 기반 키와 불일치 → 중복 방지 미작동 가능

### 4-4. `MainActivity` — UI 전체

Jetpack Compose로 구성된 단일 Activity. `sealed class Screen`으로 화면 상태 관리:

| Screen | 내용 |
|--------|------|
| `ProfileList` | 프로필 목록, 활성/비활성 토글, 마스터 스위치 상태, 권한 경고 카드 |
| `ProfileDetail` | 프로필 상세 설정 (이름, 대상번호, 필터, SIM 선택, 전문가 모드) |
| `LogList` | 최근 전달 기록 100건 (Room DB 조회, 역순 정렬) |
| `Settings` | 전체 설정 (테마, 마스터 스위치, 알림, 로그 보관 기간 슬라이더) |
| `TestSimulator` | 가상 발신자/내용으로 필터 로직 시뮬레이션 + 실제 테스트 문자 발송 |

**설정 저장 방식**:  
`AppData` → Gson 직렬화 → SharedPreferences `"SmsForwarderData"` / 키 `"app_data"`에 JSON 문자열로 저장. 앱 재시작 시 역직렬화하여 복원.

---

## 5. 필터링 로직 (`shouldForward`)

```kotlin
// SmsReceiver와 NotificationService 양쪽에 동일하게 존재 (향후 통합 권장)
fun shouldForward(profile, sender, message): Boolean {
    if (profile.filterGroups.isEmpty()) return true  // 필터 없으면 무조건 전달

    return filterGroups.any { group ->   // 그룹 간 관계는 항상 OR
        if (group.logic == "AND") {
            group.conditions.all { checkCondition(it, sender, message) }
        } else {
            group.conditions.any { checkCondition(it, sender, message) }
        }
    }
}
```

- **그룹 간**: 항상 OR — 하나의 그룹이라도 매칭되면 전달
- **그룹 내**: 해당 그룹의 `logic` 값 ("AND" / "OR")에 따라 결정
- **전문가 모드 OFF**: 단일 그룹 강제, 조건만 추가/삭제
- **전문가 모드 ON**: 복수 그룹(그룹 추가/삭제 가능), 각 그룹의 논리 독립 선택

---

## 6. 권한 목록

| 권한 | 목적 | 요청 방식 |
|------|------|-----------|
| `SEND_SMS` | 전달 문자 발송 | 런타임 요청 |
| `RECEIVE_SMS` | SMS 브로드캐스트 수신 | 런타임 요청 |
| `READ_PHONE_STATE` | SIM 정보 조회 (듀얼 SIM 선택) | 런타임 요청 |
| `READ_CONTACTS` | 연락처 선택 팝업 | 런타임 요청 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 배터리 최적화 예외 요청 | 인텐트로 설정 이동 |
| `POST_NOTIFICATIONS` | Android 13+ 알림 표시 | 선언만 |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | 알림 리스너 서비스 바인딩 | 시스템 부여 |
| `BROADCAST_SMS` | SmsReceiver 보호 (시스템만 발행 허용) | 선언만 |

**별도 사용자 설정 필요**:
- **알림 접근 권한**: 설정 → 앱 → 특별 앱 권한 → 알림 접근 (앱 내 카드에서 바로가기 제공)
- **배터리 최적화 제외**: 앱 내 경고 카드 → "설정하기" 버튼

---

## 7. 전달 발송 포맷

| 발송 주체 | 전달 메시지 형식 |
|-----------|-----------------|
| `SmsReceiver` | `[전달: {발신번호}]\n{메시지본문}` |
| `NotificationService` | `[전달(RCS): {발신번호}]\n{메시지본문}` |
| `TestSimulator` | `[테스트 전달: {발신번호}]\n{메시지본문}` |

- 멀티파트 SMS: `smsManager.divideMessage()` → `sendMultipartTextMessage()`
- 발송 결과 추적: `SmsReceiver`만 `PendingIntent`로 추적 (NotificationService는 즉시 성공으로 로그)
- SIM 선택: `profile.simId == -1`이면 기본 SIM, 아니면 지정 subscriptionId

---

## 8. 데이터 흐름 다이어그램

```
[SMS 수신]
    └──▶ SmsReceiver.onReceive()
              ├─ isMasterSwitchOn 확인
              ├─ active 프로필 추출
              ├─ DuplicateChecker (중복이면 return)
              ├─ shouldForward() 필터 검사
              └─ sendSMS()
                    └──▶ PendingIntent → handleSentResult() → Room DB 로그

[RCS / 알림 수신]
    └──▶ NotificationService.onNotificationPosted()
              ├─ 패키지 필터 (삼성/구글 메시지만)
              ├─ title / text 추출
              ├─ isMasterSwitchOn 확인
              ├─ DuplicateChecker (중복이면 return)
              ├─ shouldForward() 필터 검사
              └─ sendSMS() → 즉시 Room DB 로그

[UI — AppData 변경]
    └──▶ Gson 직렬화 → SharedPreferences 저장
              └──▶ SmsReceiver / NotificationService가 매 수신 시 읽어서 사용

[UI — 로그 조회]
    └──▶ Room DB → 최근 100건 DESC 조회 → LogListScreen 표시
```

---

## 9. 알려진 한계 및 개선 포인트

| 항목 | 현황 | 개선 방향 |
|------|------|-----------|
| 연락처 저장 발신자 중복 방지 | 이름 vs 번호 키 불일치로 미작동 가능 | ContentResolver로 번호 역조회 후 키 통일 |
| `shouldForward` / `checkCondition` 코드 중복 | SmsReceiver, NotificationService에 동일 로직 각각 존재 | 공통 `MessageForwardHelper.kt`로 추출 |
| `notifyOnSuccess` / `notifyOnFailure` 미구현 | UI 토글만 있고 실제 알림 발행 없음 | 상태바 알림 발행 코드 구현 필요 |
| `activeProfileId` 필드 | AppData에 존재하나 로직에서 미사용 | 제거 또는 명시적 `@Deprecated` 처리 |
| 로그 삭제 스케줄러 미작동 | `deleteOldLogs(threshold)` DAO는 있으나 호출하는 코드 없음 | WorkManager나 앱 시작 시 트리거 필요 |
| 단위 테스트 부재 | 테스트 코드 없음 | `shouldForward`, `checkCondition`, `DuplicateChecker` 단위 테스트 추가 |

---

## 10. 수정 이력

| 날짜 | 내용 | 문서 |
|------|------|------|
| 2026-06-20 | SMS + 알림 중복 전송 버그 수정 (`MessageDuplicateChecker` 도입), `SmsReceiver` Manifest 등록 누락 보완, `RECEIVE_SMS` 권한 추가 | [duplicate_fix.md](file:///c:/Users/Dongkey/Documents/project/forward/docs/duplicate_fix.md) |
