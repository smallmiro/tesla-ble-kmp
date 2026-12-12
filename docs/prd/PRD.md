# PRD — tesla-ble-kmp (`{{LIB_NAME}}`)

| 항목 | 내용 |
|---|---|
| 상태 | **v1.0 승인** (2026-09-26, D13 개정 포함). NFR-012 타임아웃 문구는 SDD D29에 맞춰 갱신. 주행·미디어·목적지 조사 결과 반영(2026-11-01, §3.2, FR-033, FR-091, §8, §9). `getState` 구현에 맞춘 문구 정정(2026-11-01, FR-033, FR-101). 연결 스캔 관찰 추가(2026-11-01, FR-038, #134). 연결 시간 초과 오류 구분(2026-11-01, FR-004, #140). 시간 초과의 "전송" 정의를 첫 BLE 쓰기 호출로 정정(2026-11-07, NFR-012, ADR-0010 H1). 쓰기 실패 뒤 새 사본 재인가 금지(2026-11-08, FR-101 예외, NFR-007, ADR-0010 개정). 공조·충전 명령의 공개 시그니처 확정(2026-11-08, FR-052, FR-061~083, M5 PR A, ADR-0002 개정). `ping`과 차체·보안·미디어·SW 업데이트 명령의 공개 시그니처 확정(2026-11-08, FR-034, FR-051, FR-084~085, FR-090, FR-092, M5 PR B). 세션 캐시 counter 선예약(2026-11-14, FR-017, ADR-0016, H17). 배포 채널 개정: iOS SPM 먼저(1.0.0), Android Maven Central은 2단계, GitHub Packages·CocoaPods 미사용(2026-11-14, D13, §3.2, §9 M6, §10, ADR-0017) |
| 저장소 | `{{REPO_URL}}` (공개, Apache-2.0) |
| 상위 문서 | `{{HANDOFF_FILE}}` §1~§5, §8, §10~§13 |
| 정답 기준 | `{{REF_REPO_DIR}}` @ `{{REF_REPO_COMMIT}}` + `pkg/protocol/protocol.md` |
| 1차 가이드 | `{{MANUAL_DIR}}` (각 요구사항의 "근거" 열에 문서와 절을 표기) |
| 다음 문서 | `{{SDD_FILE}}` (Phase 2) |

경로는 모두 `{{PATHS_FILE}}` 의 키로 참조한다. 근거 열의 `NN-xxx §n` 은 `{{MANUAL_DIR}}NN-xxx.md` 의 n절을 뜻한다.

---

## 0. Phase 1에서 결정한 사항 (HANDOFF D1~D8에 이어 번호 부여)

| # | 질문 (HANDOFF §10) | 결정 | 근거·영향 |
|---|---|---|---|
| D9 | 최소 지원 버전 | **Android API 31+ / iOS 16+** | Keystore ECDH(`PURPOSE_AGREE_KEY`)와 BLE 권한 모델(`BLUETOOTH_SCAN/CONNECT`)이 API 31에서 단일 경로. 소프트웨어 키 대체 경로 없음. `10-porting-guide §12` |
| D10 | 개인키 보관 | **하드웨어 기본 + 소프트웨어 대체 허용.** 실제 보관 수준(`HARDWARE` / `STRONGBOX` / `SOFTWARE`)을 조회하는 API 제공 | 에뮬레이터·시뮬레이터·CI에서도 동작. ECDH 공유 비밀과 세션 키 K는 프로토콜 구조상 앱 메모리에 존재함을 문서화. `00-agent-guide §3.3-21`, `10-porting-guide §12` |
| D11 | 키 등록 기본 역할 | **Owner.** 역할 지정 오버로드 제공 | Go `SendAddKeyRequest`와 동일 기본값. `03-protocol §3`, `05-command-catalog B` |
| D12 | 공개 API 스타일 | **commonMain은 `suspend` + `Flow`. iOS는 SKIE로 Swift async/await, AsyncSequence, enum 변환** | SKIE(Apache-2.0) 도입은 SDD에서 ADR로 기록. `04-go-api-reference pkg/vehicle` |
| D13 | 공개·배포 | **저장소는 처음부터 공개(오픈소스, Apache-2.0).** **2026-11-14 개정(ADR-0017):** 배포는 두 단계. **1단계 iOS는 SPM**(`{{SPM_PACKAGE_URL}}`, 저장소 루트 `Package.swift`의 `binaryTarget`이 GitHub Release의 static `Teslable.xcframework` zip을 가리킴), 첫 버전 `1.0.0`. **2단계 Android/JVM은 Maven Central**(`dev.mirolab` 네임스페이스, 별도 계획). GitHub Packages, GitHub Pages Maven 저장소, CocoaPods는 쓰지 않음. 배포 파이프라인 구축은 **M6의 마지막 과제**이며, 2단계 전까지 Android는 소스 빌드, 샘플 앱은 계속 소스 빌드의 로컬 프레임워크 | 원안(2026-09-26)은 GitHub Packages + SPM이었으나, GitHub Packages Maven은 공개 패키지도 소비자 PAT(`read:packages`)가 필요하고 CocoaPods trunk는 2026-12-02부터 읽기 전용이라 개정(사용자 결정 2026-11-14). iOS 소비자는 토큰 없이 Xcode에서 추가한다. 릴리스는 두 단계 로컬 스크립트(`{{RELEASE_TOOLS_DIR}}`, ADR-0012). 실차 확인 대기 항목(#118, Android 실기기)은 릴리스 노트와 문서에 적는다. `LICENSE`·`NOTICE`는 저장소 생성 시(Phase 1) 커밋됨 |
| D14 | 패키지 루트 | **`dev.mirolab.teslable`** (`{{PATHS_FILE}}` `BASE_PACKAGE`에 기록됨) | 프로젝트 도메인 `mirolab.dev` 의 역도메인 규칙. 처음에는 `io.github.smallmiro.teslable` 이었으나 2026-10-17에 변경 (ADR-0013) |
| D15 | 샘플 앱 UI | **Android Jetpack Compose + iOS SwiftUI** (각각 네이티브) | 실제 소비자 앱과 같은 구성. SKIE가 만든 Swift 표면을 검증 |
| D16 | 동시 연결 차량 수 | **설계는 차량 단위 객체(연결마다 독립 인스턴스). v1 검증은 1대.** 다중 연결은 막지 않되 "미검증"으로 문서화 | Go와 동일 (연결 1 = Vehicle 1). `01-architecture §5`, `02-ble-transport §11` |
| D17 | v1 기능 범위 | **P0 + P1을 v1에 포함. P2는 v1.1** (§5 표 참조) | `{{HANDOFF_FILE}}` §12 M5 완료 기준 = P0/P1 |
| D18 | 세션 캐시 | **`SessionCache` 포트 + 플랫폼 기본 구현(Android 앱 전용 파일, iOS Keychain ThisDeviceOnly). 추가 암호화 없음.** 메모리 전용 구현도 제공(테스트용) | 캐시 내용은 비밀이 아님(개인키 없이는 사용 불가). OS 샌드박스로 충분. `10-porting-guide §9`, `00-agent-guide §3.2-17` |
| D19 | i18n | **에러 메시지·로그는 영어 + 구조화된 에러 코드.** 현지화는 앱 책임. 문서는 한국어 | Go 원본과 대조 용이. `08-errors §1` |

---

## 1. 배경과 목표, 성공 지표

### 1.1 배경
Tesla 공식 Go SDK `vehicle-command`는 BLE로 차량과 직접 통신하는 유일한 공개 레퍼런스이지만 Go 전용이며 데스크톱/Linux를 전제로 한다. 스마트폰 앱이 **서버 없이** 차량을 제어하려면 같은 프로토콜을 모바일 런타임(Android, iOS)에서 구현해야 한다. 기존 KMP 구현체는 없고(HANDOFF D3), 유일한 모바일 구현 후보는 AGPL이라 열람할 수 없다(D8).

### 1.2 목표
1. `vehicle-command`의 **BLE 경로**(스캔 → 연결 → 핸드셰이크 → 명령 → 응답)를 Kotlin Multiplatform으로 **바이트 단위로 동일하게** 포팅한다.
2. 앱 개발자가 **키 등록, 조회, 제어**를 `suspend` 함수 몇 개로 호출할 수 있는 공개 API를 제공한다.
3. 실제 차량 없이도 **FakeVehicle**로 전체 흐름을 테스트할 수 있게 한다.

### 1.3 성공 지표 (DoD, `{{HANDOFF_FILE}}` §14)
| 지표 | 목표 | 측정 |
|---|---|---|
| `protocol.md` 테스트 벡터 | 100% PASS (JVM + iOS 시뮬레이터) | `./gradlew jvmTest iosSimulatorArm64Test` |
| 골든 픽스처 (TX/RX 헥사) | 100% PASS | commonTest |
| FakeVehicle 통합 시나리오 | 핸드셰이크, 매칭, VCSEC 다중 응답, 재전송 방지, 세션 복구 전부 PASS | commonTest |
| 샘플 앱 | Android, iOS 각 1개 빌드 성공 | 로컬 게이트 |
| 실차 체크리스트 (`{{WORKFLOW_FILE}}` §8.4) | 9개 시나리오 사용자 확인 | 사용자 수행 |
| 라이브러리 사용 문서 | `{{LIB_DOCS_DIR}}` 9개 페이지, 링크 검증 통과 | 링크 검사 |

---

## 2. 대상 사용자

| 사용자 | 필요 | 성공 조건 |
|---|---|---|
| **앱 개발자** (라이브러리 사용자, Android/iOS 네이티브) | 프로토콜을 몰라도 페어링·조회·제어를 호출. 결과가 확실/불확실/실패로 구분되어 UI에 반영 가능 | `getting-started.md`만 읽고 30분 안에 샘플 수준 앱 작성 |
| **최종 사용자** (차주) | 폰이 차 근처에서 잠금 해제·공조·충전 조작. 서버·계정·인터넷 없음 | 첫 페어링은 차 안에서 NFC 카드 한 번. 이후 앱 실행 후 1~2초 안에 잠금/해제 |
| **기여자** | 원본 Go와 대응 관계를 보고 수정·확장 | 파일 헤더의 원본 경로, `architecture.md` |

---

## 3. 범위 / 비범위

### 3.1 In scope (HANDOFF §3 + Phase 1 결정)
- BLE 전송: 스캔(광고 이름 매칭), 연결, MTU 협상, 청크 분할·재조립, indication 구독, 연결 해제
- 프로토콜: RoutableMessage, 도메인별 핸드셰이크, 세션 키 유도, AES-GCM 명령 암호화, 응답 복호화, 세션정보 HMAC 검증, 재전송 방지 윈도우, 세션 캐시(D18), 세션 복구
- 키 관리: 키쌍 생성·보관(D10), add-key-request(D11), 인증된 add-key, 키 목록 조회, 키 삭제, 등록 확인, iOS 키 접근성 선택(잠긴 휴대폰에서 키 사용, FR-037)
- 조회: VCSEC `VehicleStatus`, Whitelist, Infotainment `GetState` 12개 카테고리, 차량이 요청 없이 보내는 평문 VCSEC 브로드캐스트(`Vehicle.events`, FR-035)
- 제어: `pkg/vehicle` 공개 API 중 **BLE로 전송 가능한 전부** (§5, P0/P1은 v1, P2는 v1.1)
- 에러 모델: 성공 / 실패 / 결과 불확실(PossibleSuccess), 재시도 정책
- 샘플 앱 2종(D15), 라이브러리 사용 문서 `{{LIB_DOCS_DIR}}`
- iOS Swift 표면(D12)

### 3.2 Out of scope
- Fleet API, OAuth, Fleet Telemetry, HTTP 프록시, JWS/Schnorr (`internal/schnorr`, `pkg/account`, `pkg/proxy`, `pkg/cli`, `pkg/sign`)
- **`SetPINToDrive`**: Go 원본이 BLE(비-FleetAPIConnector)에서 `ErrRequiresEncryption`을 반환하므로 BLE로는 불가능. `ClearPINToDrive`만 포함. (HANDOFF §5.2에는 포함되어 있으나 원본 기준으로 제외. 근거: `05-command-catalog H`, `04-go-api-reference security.go`)
- **`rename-key`**: Fleet API 전용
- 차량 측 검증 코드(`authentication/verifier.go`). FakeVehicle 구현 시 참고만
- 2021년 이전 Model S/X
- 백그라운드 자동 잠금 해제(Phone-as-Key). **v2 후보**
- 다중 차량 동시 연결의 검증(D16). 설계상 허용, 테스트·실차 확인은 v1 범위 밖
- 배포 파이프라인 구축은 M6 마지막 과제(D13, ADR-0017): 1단계 iOS SPM, 2단계 Android/JVM Maven Central(별도 계획). GitHub Packages·GitHub Pages·CocoaPods 배포는 범위 밖. 그 전 마일스톤의 DoD에는 포함하지 않음
- 소프트웨어 키 전용 경로(API 31 미만)(D9)
- 에러 메시지 현지화(D19)
- **목적지 설정**(`navigation*` 명령): 공식 Go에 없고 `pkg/proxy/command.go`의 `navigation_request`는 REST로 넘긴다. `car_server.proto`의 관련 항목은 `TESLEMETRY-EXT`라 ADR-0002 결정 3에 따라 공개 API에 연결하지 않는다. BLE 가능 여부는 PoC(#119)로 확인하고, 지원으로 올리려면 ADR·PRD 개정과 사용자 승인이 필요하다. 현재 목적지 **조회**는 `getState(Drive)`로 범위 안이다(FR-033)
- 미디어의 곡 검색·선택, 재생과 정지를 따로 지정하는 명령: 공식 Go에 없다. `toggleMediaPlayback()`만 제공(FR-091)
- 차량 속도 제어: 공식 Go에 없다. 속도 제한만 있다(FR-087, FR-088). 스키마의 `drivingSetCruiseSpeedLimitAction`은 `TESLEMETRY-EXT UNCONFIRMED`라 ADR-0002 결정 3에 따라 연결하지 않는다

---

## 4. 사용자 시나리오

각 시나리오는 최종 사용자 관점이며, 괄호 안은 라이브러리가 수행하는 동작과 근거 매뉴얼이다.

### S1. 최초 페어링
1. 사용자가 차 안에서 앱의 "차량 등록"을 누르고 VIN을 입력한다.
2. 앱은 키쌍을 만들고(FR-020) 차량을 스캔·연결한 뒤(FR-001~003) `addKeyRequest(role = OWNER)`를 보낸다(FR-022). (`10-porting-guide §10`: `ToVCSECMessage{PRESENT_KEY}` 직접 전송, 인증 없음)
3. 차량 화면에 승인 요청이 뜨고 사용자가 NFC 키카드를 센터 콘솔에 태그한 뒤 확인한다.
4. 앱은 `confirmKeyRegistered()`(FR-024)로 VCSEC와 Infotainment 세션이 열리는지 확인한다. Infotainment 동기화는 수십 초 걸릴 수 있으므로 진행 상태를 표시한다. (`10-porting-guide §10`, `08-errors §8` "페어링 직후")
5. 실패 시 `KeychainError` 코드(예: `WHITELIST_FULL`, `TIMED_OUT_WAITING_FOR_TAP`)를 사용자에게 안내한다. (`08-errors §3.7`)

### S2. 근접 잠금 해제 (수동)
1. 사용자가 앱을 열고 "잠금 해제"를 누른다.
2. 라이브러리는 세션 캐시로 핸드셰이크를 생략하고(FR-017) VCSEC에 `RKE_ACTION_UNLOCK`을 보낸다(FR-041). Infotainment가 잠들어 있어도 동작한다. (`02-ble-transport §11`, `05-command-catalog A`)
3. 응답이 1초 안팎에 오면 성공을 표시한다. 응답 없이 타임아웃되면 **결과 불확실**로 표시하고 `vehicleStatus()`로 잠금 상태를 재조회한다(FR-100~102). (`08-errors §7`)

### S3. 상태 확인
1. 사용자가 "상태" 탭을 연다.
2. 잠금·도어·트렁크·수면 상태는 인증 없이 `vehicleStatus()`(FR-031)로 즉시 표시한다.
3. 배터리·공조·타이어 등은 Infotainment 세션이 필요하므로, 차량이 잠들어 있으면 `wakeUp()`(FR-042) 후 `getState(category)`(FR-033)를 호출한다. (`05-command-catalog I`, `00-agent-guide §5` "StartSession이 Infotainment를 깨운다")

### S4. 원격 공조
1. 사용자가 "공조 켜기"와 온도를 선택한다.
2. 라이브러리는 필요 시 깨운 뒤 `climateOn()`, `setClimateTemp()`(FR-060, FR-062)를 보낸다.
3. Infotainment 응답의 `actionStatus.result == ERROR`면 차량이 준 사유 문자열을 그대로 에러에 담는다. (`08-errors §3.6`)

### S5. 충전 관리
1. 사용자가 충전 한도(%)와 전류(A)를 바꾸고 충전을 시작한다(FR-070~073).
2. 충전 스케줄 추가·삭제(FR-078~083)는 P1이며 v1에 포함된다.

### S6. 키 삭제
1. 사용자가 "등록된 키" 목록(FR-025, 인증 없음)에서 항목을 고른다.
2. Owner 키로 `removeKey(publicKey)`(FR-026)를 보낸다. Driver 역할 키는 `INSUFFICIENT_PRIVILEGES`를 받는다. (`03-protocol §3`, `08-errors §8`)

---

## 5. 기능 요구사항 (FR)

우선순위: **P0** = M4/M5 완료 기준이자 v1 DoD, **P1** = v1 포함, **P2** = v1.1. 도메인: VCSEC / INFO / – (전송·로컬).
Go 열은 `{{REF_REPO_DIR}}pkg/vehicle` 메서드명(포팅 대응). 근거 열은 `{{MANUAL_DIR}}` 문서.

### 5.1 BLE 전송

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-001 | VIN으로 광고 이름 `"S"+hex(SHA1(VIN)[:8])+"C"`를 계산해 스캔하고, 발견한 차량의 RSSI와 connectable 여부를 `Flow`로 알린다. connectable=false면 `MaxConnectionsExceeded`로 구분한다 | P0 | – | `VehicleLocalName`, `ScanVehicleBeacon` | `02-ble-transport §2~§3`, `10-porting-guide §1` |
| FR-002 | GATT 연결: 서비스 `…0211`, TX `…0212`(write with response), RX `…0213`(indication 구독), MTU 협상. 블록 길이 = `min(MTU,1024)-3`, 실패 시 20 | P0 | – | `tryToConnect` | `02-ble-transport §4~§5`, `10-porting-guide §2` |
| FR-003 | 프레이밍: 2바이트 BE 길이 + 메시지, 최대 1024바이트. 송신은 블록 길이로 분할해 순서대로 write. 수신은 재조립하고, 청크 간 1초 초과 시 버퍼 리셋, 길이>1024면 폐기 | P0 | – | `Send`, `rx`, `flush` | `02-ble-transport §6`, `10-porting-guide §3` |
| FR-004 | 연결 재시도: 스캔·연결·구독 실패 시 1초 간격 재시도. 어댑터 오류, 이름 불일치, connectable=false는 재시도하지 않음. 시간이 다 되면 마지막 실패의 오류를 돌려주고, 실패가 없으면 스캔이 차량을 찾았거나 기억한 `target`을 열던 중인 경우 `ConnectFailed`, 광고를 찾지 못한 경우 `ScanTimeout`(#140) | P0 | – | `NewConnectionFromScanResult` | `02-ble-transport §4.1`, `08-errors §4` |
| FR-005 | 명시적 연결 해제. 해제는 멱등. 명령을 보내지 않을 때 연결을 끊어 슬롯(3개)을 비우는 방법을 문서화 | P0 | – | `Close`, `Disconnect` | `02-ble-transport §11`, `00-agent-guide §3.3-19,20` |
| FR-006 | BLE 권한(Android 12+ `BLUETOOTH_SCAN/CONNECT`, iOS `NSBluetoothAlwaysUsageDescription`)이 없을 때 도메인 에러로 보고 | P0 | – | – | `10-porting-guide §12` |

### 5.2 프로토콜과 세션

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-010 | RoutableMessage 조립: 16B 랜덤 uuid, `FLAG_ENCRYPT_RESPONSE`(=2) 항상 설정. VCSEC는 요청마다 새 16B routing_address, Infotainment는 연결 동안 고정 주소 | P0 | 둘 다 | `Dispatcher.Send` | `03-protocol §1`, `10-porting-guide §4`, `01-architecture §4.1` |
| FR-011 | 응답 매칭: VCSEC는 routing_address만, Infotainment는 address+request_uuid로 매칭. 미등록 응답은 드롭 | P0 | 둘 다 | `receiverKey`, `process` | `01-architecture §4.1`, `00-agent-guide §5` |
| FR-012 | 도메인별 핸드셰이크(`SessionInfoRequest`)와 재전송(1초 간격). 두 도메인을 병렬로 수행하되 **VCSEC만** 지정할 수 있어야 함(잠든 차량) | P0 | 둘 다 | `StartSession(s)` | `03-protocol §7`, `10-porting-guide §5`, `00-agent-guide §5` |
| FR-013 | 키 합의와 KDF: `K = SHA1(ECDH_X)[:16]`, 서브키 `HMAC-SHA256(K, label)` | P0 | 둘 다 | `NativeSession` | `03-protocol §7.3`, `10-porting-guide §0.2` |
| FR-014 | 세션정보 HMAC 검증: TLV{SIG_TYPE=6, VIN, CHALLENGE=uuid} ‖ session_info, 상수 시간 비교. 태그 없음·불일치·오래된 uuid·요청 후 4초 초과·같은 epoch에서 clock 역행이면 폐기 | P0 | 둘 다 | `SessionInfoHMAC`, `UpdateSessionInfo`, `checkForSessionUpdate` | `03-protocol §7.4, §9.4`, `00-agent-guide §3.1-4,5,6` |
| FR-015 | 명령 암호화: AES-128-GCM, 12B nonce, AAD = SHA256(TLV{SIG_TYPE=5, DOMAIN, VIN, EPOCH, EXPIRES_AT, COUNTER, [FLAGS≠0]}). counter는 epoch 안에서 단조 증가, `0xFFFFFFFF`면 롤오버 에러. `expires_at`은 도메인 시계 기준, 기본 수명 5초 | P0 | 둘 다 | `Signer.Encrypt`, `extractMetadata` | `03-protocol §8.2`, `10-porting-guide §6`, `00-agent-guide §3.1-1,7,12` |
| FR-016 | 응답 복호화: AAD = SHA256(TLV{SIG_TYPE=9, DOMAIN, VIN, COUNTER, FLAGS(항상), REQUEST_HASH, FAULT}). `REQUEST_HASH = sigType(1B) ‖ 요청 tag`. 응답 counter는 요청별 슬라이딩 윈도우(32)로 재사용 검사, 실패 시 드롭 | P0 | 둘 다 | `Signer.Decrypt`, `responseMetadata`, `RequestID`, `SlidingWindow` | `03-protocol §9.2`, `10-porting-guide §7`, `00-agent-guide §3.1-3,10` |
| FR-017 | 세션 캐시: 도메인별 `SessionInfo{counter, vehiclePublicKey, epoch, clock_time}`와 저장 시각을 `SessionCache` 포트에 저장·복원. 복원 세션은 즉시 사용하고(세션정보 요청 없음) 첫 실패 시 FR-018로 복구. 세션 키 K는 저장하지 않음. 저장하는 counter는 인증 요청이 쓰기 전에 예약한 값(그 도메인의 지금 counter + 16, 저장 한 번이 16개를 덮음)이라 프로세스가 `disconnect()` 없이 끝나도(강제 종료, iOS가 멈춘 앱을 끝냄, 충돌) 다음 프로세스가 쓴 counter를 다시 쓰지 않는다. 저장 성공과 VIN·키당 살아 있는 연결 하나(끊긴 연결도 `disconnect()`가 끝난 뒤 다시 연결)가 전제. Go는 종료 때 실제 counter를 저장(의도한 차이, ADR-0016) | P0 | 둘 다 | `pkg/cache`, `CacheEntry`, `Export/ImportSessionInfo` | `10-porting-guide §9`, `01-architecture §6`, ADR-0016 |
| FR-018 | 세션 복구: 오류 응답에 동봉된 session_info로 FR-014 규칙에 따라 갱신하고 재시도. counter는 내리지 않음(Go 동작) | P0 | 둘 다 | `checkForSessionUpdate`, `processHello` | `08-errors §5`, `03-protocol §9.4` |
| FR-019 | 시계: `timeZero = now - clock_time`, `expiresAt = (now + lifetime) - timeZero`. `kotlin.time.TimeSource` 주입 가능 | P0 | 둘 다 | `session.go` | `10-porting-guide §5~§6`, `{{WORKFLOW_FILE}}` §2.4 |

### 5.3 키 관리

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-020 | P-256 키쌍 생성·보관. 하드웨어 보안 영역 우선, 불가 시 플랫폼 키스토어 소프트웨어 키(D10). 개인키는 내보내지 않음. ECDH는 키스토어 안에서 수행 | P0 | – | `ECDHPrivateKey` | `10-porting-guide §0.2, §12`, `00-agent-guide §3.3-21` |
| FR-021 | 공개키를 `0x04‖X‖Y`(65B)로 조회. 실제 보관 수준(HARDWARE/STRONGBOX/SOFTWARE)을 조회 | P0 | – | `PublicBytes` | `03-protocol §5` |
| FR-022 | `addKeyRequest(role = OWNER, formFactor = 플랫폼 기본)`: `ToVCSECMessage{SignedMessage{PRESENT_KEY, UnsignedMessage.whitelistOperation.addKeyToWhitelistAndAddPermissions}}`를 RoutableMessage 없이 직접 전송. formFactor 기본값은 Android `ANDROID_DEVICE(7)`, iOS `IOS_DEVICE(6)`. 역할 오버로드 제공(D11) | P0 | VCSEC | `SendAddKeyRequestWithRole` | `10-porting-guide §10`, `05-command-catalog B`, `00-agent-guide §4.2` |
| FR-023 | add-key-request 이후 차량의 `WAIT`/최종 응답을 **읽어** 진행 상태를 `Flow`로 노출(Go는 읽지 않음. 원본과 다른 점이므로 SDD와 ADR에 이유 기록) | P1 | VCSEC | (없음) | `10-porting-guide §10`, `03-protocol §11` |
| FR-024 | 등록 확인: 임의 공개키로 `SessionInfoRequest`를 보내 상태를 반환(`sessionInfo(publicKey, domain)`). 페어링 후 Infotainment 동기화 대기에 사용 | P0 | 둘 다 | `SessionInfo` | `05-command-catalog B`, `10-porting-guide §10` |
| FR-025 | 키 목록: `GET_WHITELIST_INFO` → 슬롯마다 `GET_WHITELIST_ENTRY_INFO`. 인증 없음. 공개키, 역할, 형태 반환 | P0 | VCSEC | `KeySummary`, `KeyInfoBySlot` | `05-command-catalog B`, `03-protocol §12` |
| FR-026 | 키 삭제: `removePublicKeyFromWhitelist` (인증 필요) | P0 | VCSEC | `RemoveKey` | `05-command-catalog B` |
| FR-027 | 인증된 키 추가: 등록된 Owner 키로 다른 공개키를 역할·형태와 함께 추가 | P1 | VCSEC | `AddKeyWithRole` | `05-command-catalog B` |
| FR-028 | 키 삭제(로컬): 키스토어의 키쌍을 삭제하고 관련 세션 캐시를 비움 | P0 | – | – | `10-porting-guide §12` |
| FR-037 | iOS 키 접근성 선택: `getOrCreate(alias, policy, accessibility: KeyAccessibility)`로 새 키의 Keychain 보호 등급을 고른다. `WHEN_UNLOCKED`(기본, `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, 지금과 같음), `AFTER_FIRST_UNLOCK`(`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, 재시동 뒤 첫 잠금 해제 다음에는 잠긴 동안에도 사용). 둘 다 `ThisDeviceOnly`. 기존 2인자 `getOrCreate`는 `WHEN_UNLOCKED`(Swift에 두 판 모두). 접근성은 생성 때 고정, 마이그레이션 없음: 이미 있는 별칭은 기존 키를 그대로 돌려주고 `VehicleKey.accessibility`로 실제 값(항목의 `kSecAttrAccessible`을 다시 읽음, 보고되지 않으면 `WHEN_UNLOCKED` + WARN)을 알린다. 잠긴 기기(`errSecInteractionNotAllowed` -25308)는 키 저장소 호출(`getOrCreate`/`get`/`delete`)에서 `KeyStoreError.Locked`(temporary)이고, 생성 중 `Locked`면 소프트웨어 대체 키를 만들지 않는다. Android·JVM은 요청을 무시하고 `AFTER_FIRST_UNLOCK`을 보고한다(Android Keystore 키에 잠금 해제·사용자 인증 요구 없음, 실기기 미확인). 잠금 전에 얻은 `WHEN_UNLOCKED` Secure Enclave 키 핸들로 잠긴 동안 핸드셰이크하면 `startSession`이 차량의 첫 응답 직후 `Locked`로 끝나고 다시 시도하지 않는다(시간 초과 아님). 캐시 세션 복원은 그 항목을 건너뛰되 캐시를 지우지 않는다(#96, ECDH의 iOS 오류 형태는 실기기 확인 전) | P1 | – | (없음 — Go는 키 파일·OS 키링을 쓴다) | ADR-0014, `13-lib-pairing` §Key accessibility, `17-lib-platform-notes` §Key storage |

### 5.4 조회

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-030 | 스캔 결과: 존재, RSSI, connectable (FR-001과 동일 Flow) | P0 | – | `ScanVehicleBeacon` | `02-ble-transport §3` |
| FR-031 | `vehicleStatus()`: `InformationRequest{GET_STATUS}` → `VehicleStatus`(잠금, 도어 4, 프렁크·트렁크, 충전구, 톤노, 수면 상태, 탑승자). 인증·깨우기 불필요 | P0 | VCSEC | `BodyControllerState` | `05-command-catalog B`, `03-protocol §12` |
| FR-032 | Whitelist 요약: 키 개수, 슬롯 비트마스크 (FR-025 하위) | P0 | VCSEC | `KeySummary` | `05-command-catalog B` |
| FR-033 | `getState(category)`: 12개 카테고리(Charge, Climate, Drive, Location, Closures, ChargeSchedule, PreconditioningSchedule, TirePressure, Media, MediaDetail, SoftwareUpdate, ParentalControls)를 Wire 생성 타입으로 반환. Infotainment 세션과 깨어 있는 차가 필요하다(세션 시작과 깨우기는 호출자 몫). 카테고리 하나당 요청 하나. `RESPONSE_MTU_EXCEEDED`는 "실행됐을 수 있음"(Go `MayHaveSucceeded`)으로 분류하며, 조회에서는 데이터 없는 결과로 구분해 돌려준다. 다시 보내지 않고, 이 fault 때문에 세션을 지우거나 다시 연결하거나 깨우지 않는다(동봉된 세션정보의 일반 처리는 그대로)(#116). `Drive`에서 자주 일어날 수 있다(§8) | P0 | INFO | `GetState` | `05-command-catalog I`, `04-go-api-reference state.go`, `08-errors §8` |
| FR-034 | `ping()`: 온라인+키 인식 확인. Go처럼 `ping_id = 1`인 인증 명령이며 아무것도 바꾸지 않고, 응답의 Ping 내용은 보지 않는다 | P1 | INFO | `Ping` | `05-command-catalog I`, `00-agent-guide §5` |
| FR-035 | `Vehicle.events: Flow<VehicleEvent>`: 차량이 요청 없이 보낸 평문 VCSEC 브로드캐스트를 공개 이벤트로 낸다. 게이트: from `DOMAIN_VEHICLE_SECURITY`, to `DOMAIN_BROADCAST`, `request_uuid` 비어 있음, `signature_data`·`session_info` 없음. `vehicleStatus` → `Status`(`vehicleStatus()`와 같은 매핑), `authenticationRequest` → `AuthenticationRequest`(`requestedLevel`, `reasons`; 한 프레임에 둘 다 오면 둘 다), 그 밖·디코딩 실패 → `Unrecognized`. 해석 못 한 부분은 `unknownFields`(경로 문자열)와 받은 프레임 전체 `raw`(방어 복사, VIN 마스킹 없음 — 앱이 가림). 연결마다 hot, replay 0, `connection`이 `Disconnected`(이유 무관)가 되거나 `disconnect()`가 불리면 정상 완료. 디스패처 버퍼 64, 넘치면 새 프레임을 버리고 WARN(1·100·200…번째). 응답 매칭에서 버리는 판정은 원본과 같다. **FR-112의 좁은 예외:** 차량이 처음부터 평문 브로드캐스트로 보낸 프레임의 원본 바이트만 내보내며, 라이브러리가 복호화한 데이터는 어떤 경우에도 내보내지 않는다 | P1 | VCSEC | (없음 — 원본은 브로드캐스트를 버린다, `dispatcher.go:270-272`) | `14-lib-reading-state` B2·B3, `18-lib-troubleshooting` Observation log |
| FR-036 | `VehicleStatus.gear`: VCSEC `VehicleStatus` 필드 7(`Gear_E`, TESLEMETRY-EXT)을 공개 `Gear`(`UNKNOWN`, `PARK`, `DRIVE`, `REVERSE`, `NEUTRAL`)로 노출. 없음 = `UNKNOWN`(proto3라 `GEAR_UNKNOWN`과 구별 불가), 스키마 밖 값도 `UNKNOWN`. 실차는 브로드캐스트로 확인, 조회 응답은 유력(144건 모두 포함) | P1 | VCSEC | (없음, TESLEMETRY-EXT 스키마) | `14-lib-reading-state` A2, B3.1 |
| FR-038 | `Vehicle.scanObservation: ConnectScanObservation?`: `connect`가 스스로 돌린 스캔에서 링크를 연 광고에 대해 본 값을 낸다. `hitAfterMillis`(연결 시작부터 라이브러리가 그 광고를 받을 때까지, 앞선 시도와 대기 포함. 단조 시계라 벽시계 시각으로 되돌릴 수 없다), `rssi`(dBm, 플랫폼이 값을 주지 않으면 null), `openAttempt`(그 링크를 연 열기 시도 번호, 1부터. 1보다 커도 다시 스캔했다는 뜻은 아니다). 이 호출에 그 광고의 관찰값이 없으면 null(`scan`에서 받은 `target`을 스캔 없이 쓴 경우). 연결 하나의 고정값이며 `disconnect()` 뒤에도 읽을 수 있다. 실패한 연결에는 결과가 없고, `connect`가 스스로 돌린 스캔의 발견마다 관찰 로그(태그 `observe`, DEBUG) `[connect:scan-hit]` 한 줄을 남긴다. 광고 이름(VIN에서 나온 값)과 기기 식별자는 값과 로그 어디에도 담지 않는다(FR-112). 연결 동작과 오류는 바꾸지 않는다 | P1 | – | (없음 — 원본에 없는 관찰 값) | #134, `12-lib-getting-started` Connect scan observation, `18-lib-troubleshooting` Observation log |

### 5.5 VCSEC 제어

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-040 | `lock()` | P0 | VCSEC | `Lock` | `05-command-catalog A` |
| FR-041 | `unlock()` | P0 | VCSEC | `Unlock` | 〃 |
| FR-042 | `wakeUp()`: `RKE_ACTION_WAKE_VEHICLE`(인증 필요, VCSEC 세션만으로 가능) | P0 | VCSEC | `Wakeup` | `05-command-catalog A`, `00-agent-guide §5` |
| FR-043 | `remoteDrive()` | P1 | VCSEC | `RemoteDrive` | `05-command-catalog A` |
| FR-044 | `autoSecureVehicle()` (Model X) | P1 | VCSEC | `AutoSecureVehicle` | 〃 |
| FR-045 | `openTrunk()` / `actuateTrunk()` (동일 페이로드), `closeTrunk()` | P0 | VCSEC | `OpenTrunk`, `ActuateTrunk`, `CloseTrunk` | `05-command-catalog C` |
| FR-046 | `openFrunk()` | P0 | VCSEC | `OpenFrunk` | 〃 |
| FR-047 | `openTonneau()`, `closeTonneau()`, `stopTonneau()` (Cybertruck) | P1 | VCSEC | `Open/Close/StopTonneau` | 〃 |
| FR-048 | VCSEC 응답 종료 규칙: RKE/Closure는 `commandStatus` 없는 메시지가 최종, whitelist는 `whitelistOperationStatus` 있는 메시지가 최종, 정보 요청은 첫 메시지. `WAIT`는 재시도, `nominalError`는 실패, 빈 메시지는 성공. 최대 3개 응답 | P0 | VCSEC | `unmarshalVCSECResponse`, `readUntil` | `03-protocol §11`, `08-errors §3.5` |
| FR-049 | VCSEC 요청 직렬화: 한 연결에서 VCSEC 요청은 동시에 보내지 않음 | P0 | VCSEC | (proxy `lockVIN`) | `00-agent-guide §3.1-2`, `02-ble-transport §11` |

### 5.6 Infotainment 제어: 차체

Infotainment 명령(FR-034, FR-050~053, FR-060~085, FR-090~092)의 시그니처는 M5에서 확정했다(공조·충전 PR A, 나머지와 `ping` PR B, 2026-11-08). 모두 `suspend`이고 `VehicleResult<Unit>`을 돌려주며 마지막 인자는 `timeout: Duration? = null`이다. 매개변수 타입은 `:domain`의 `SeatPosition`(Go 좌석 9종 + `UNKNOWN`), `SeatClimateLevel`, `ClimateKeeperMode`, `ChargingPolicy`, `CabinOverheatProtectionTemperature`와 Wire 생성 타입 `ChargeSchedule`·`PreconditionSchedule`(ADR-0002 개정 2026-11-08), 그 밖에는 `Int`·`Float`·`Boolean`·`String`이다. 로컬 인자 검증은 Go에 있는 것만(FR-063 좌석, FR-075 출발 시각, FR-085 PIN, FR-090 볼륨) 하며, 실패하면 보내지 않고 `InvalidArgument`다.

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-050 | `ventWindows()`, `closeWindows()` | P1 | INFO | `VentWindows`, `CloseWindows` | `05-command-catalog C` |
| FR-051 | `setSunroof(level: Int)` (절대 단계, 검사 없음. 0도 보낸다) | P1 | INFO | `ChangeSunroofState` | 〃 |
| FR-052 | `openChargePort()`, `closeChargePort()` | P1 | INFO | `OpenChargePort`(= `ChargePortOpen`), `CloseChargePort`(= `ChargePortClose`) | 〃 |
| FR-053 | `honkHorn()`, `flashLights()` | P1 | INFO | `HonkHorn`, `FlashLights` | 〃 |
| FR-054 | `triggerHomelink(lat, lon)` | P2 | INFO | `TriggerHomelink` | 〃 |

### 5.7 Infotainment 제어: 공조

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-060 | `climateOn()`, `climateOff()` | P0 | INFO | `ClimateOn/Off` | `05-command-catalog D` |
| FR-061 | `setSeatHeater(levels: Map<SeatPosition, SeatClimateLevel>)` (좌석 9종 + `UNKNOWN`, 단계 OFF/LOW/MED/HIGH. 좌석 선언 순서로 보내고 빈 맵도 보낸다) | P1 | INFO | `SetSeatHeater` | 〃 |
| FR-062 | `setClimateTemp(driverCelsius: Float, passengerCelsius: Float)` (섭씨, 범위 검사 없음) | P0 | INFO | `ChangeClimateTemp` | 〃 |
| FR-063 | `setSeatCooler(level: SeatClimateLevel, seat: SeatPosition)` (앞좌석만. 그 밖의 좌석은 보내지 않고 `InvalidArgument`) | P1 | INFO | `SetSeatCooler` | 〃 |
| FR-064 | `setSteeringWheelHeater(enabled: Boolean)` | P1 | INFO | `SetSteeringWheelHeater` | 〃 |
| FR-065 | `autoSeatAndClimate(seats: List<SeatPosition>, enabled: Boolean)` (`UNKNOWN`·`FRONT_LEFT`·`FRONT_RIGHT`만 보내고 나머지 좌석은 오류 없이 뺀다) | P1 | INFO | `AutoSeatAndClimate` | 〃 |
| FR-066 | `setPreconditioningMax(enabled: Boolean, manualOverride: Boolean)` | P1 | INFO | `SetPreconditioningMax` | 〃 |
| FR-067 | `setClimateKeeperMode(mode: ClimateKeeperMode, manualOverride: Boolean)` (OFF/ON/DOG/CAMP) | P1 | INFO | `SetClimateKeeperMode` | 〃 |
| FR-068 | `setBioweaponDefenseMode(enabled: Boolean, manualOverride: Boolean)` | P1 | INFO | `SetBioweaponDefenseMode` | 〃 |
| FR-069 | `setCabinOverheatProtection(enabled: Boolean, fanOnly: Boolean)`, `setCabinOverheatProtectionTemperature(temperature: CabinOverheatProtectionTemperature)` (UNSPECIFIED/LOW/MEDIUM/HIGH, 와이어 값 0~3) | P1 | INFO | `SetCabinOverheatProtection(+Temperature)` | 〃 |

### 5.8 Infotainment 제어: 충전·전원

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-070 | `chargeStart()`, `chargeStop()` | P0 | INFO | `ChargeStart/Stop` | `05-command-catalog E` |
| FR-071 | `setChargeLimit(percent: Int)` (범위 검사 없음) | P0 | INFO | `ChangeChargeLimit` | 〃 |
| FR-072 | `setChargingAmps(amps: Int)` (범위 검사 없음) | P0 | INFO | `SetChargingAmps` | 〃 |
| FR-073 | `chargeStandardRange()`, `chargeMaxRange()` | P1 | INFO | `ChargeStandardRange`, `ChargeMaxRange` | 〃 |
| FR-074 | `scheduleCharging(enabled: Boolean, minutesAfterMidnight: Int)` (차량 현지 자정 뒤 분, 검사 없음) | P1 | INFO | `ScheduleCharging` | 〃 |
| FR-075 | `scheduleDeparture(departAtMinutes: Int, offPeakEndMinutes: Int, preconditioning: ChargingPolicy, offPeak: ChargingPolicy)`(자정 뒤 분. 출발 시각이 0~1440 밖이면 보내지 않고 `InvalidArgument`, 오프피크 종료 시각은 검사 없음. 정책 OFF/ALL_DAYS/WEEKDAYS), `clearScheduledDeparture()` | P1 | INFO | `ScheduleDeparture`, `ClearScheduledDeparture` | 〃 |
| FR-076 | `setLowPowerMode(enabled: Boolean)` | P1 | INFO | `SetLowPowerMode` | 〃 |
| FR-077 | `setKeepAccessoryPowerMode(enabled: Boolean)` | P1 | INFO | `SetKeepAccessoryPowerMode` | 〃 |
| FR-078 | `addChargeSchedule(schedule: ChargeSchedule)` (Wire 생성 타입을 그대로 보낸다) | P1 | INFO | `AddChargeSchedule` | 〃 |
| FR-079 | `removeChargeSchedule(id: Long)` (uint64를 담은 `Long`) | P1 | INFO | `RemoveChargeSchedule` | 〃 |
| FR-080 | `batchRemoveChargeSchedules(home: Boolean, work: Boolean, other: Boolean)` | P1 | INFO | `BatchRemoveChargeSchedules` | 〃 |
| FR-081 | `addPreconditionSchedule(schedule: PreconditionSchedule)` (Wire 생성 타입을 그대로 보낸다) | P1 | INFO | `AddPreconditionSchedule` | 〃 |
| FR-082 | `removePreconditionSchedule(id: Long)` (uint64를 담은 `Long`) | P1 | INFO | `RemovePreconditionSchedule` | 〃 |
| FR-083 | `batchRemovePreconditionSchedules(home: Boolean, work: Boolean, other: Boolean)` | P1 | INFO | `BatchRemovePreconditionSchedules` | 〃 |

### 5.9 Infotainment 제어: 보안·모드

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-084 | `setSentryMode(enabled: Boolean)` | P1 | INFO | `SetSentryMode` | `05-command-catalog H` |
| FR-085 | `enableValetMode(pin: String)`(PIN은 ASCII 숫자 정확히 네 개, 아니면 보내지 않고 `InvalidArgument`. PIN은 오류·로그에 남기지 않는다), `disableValetMode()`(차량 거부 사유가 "already off"로 끝나면 성공, 대소문자 구분), `resetValetPin()` | P1 | INFO | `Enable/DisableValetMode`, `ResetValetPin` | 〃 |
| FR-086 | `clearPinToDrive()` (관리자 리셋). `SetPINToDrive`는 BLE 불가로 제외(§3.2) | P2 | INFO | `ClearPINToDrive` | 〃 |
| FR-087 | 속도 제한 5종: `activateSpeedLimit(pin)`, `deactivateSpeedLimit(pin)`, `clearSpeedLimitPin(pin)`, `clearSpeedLimitPinAdmin()`, `setSpeedLimitMph(mph)` | P2 | INFO | `*SpeedLimit*` | 〃 |
| FR-088 | 자녀 보호 5종: `parentalControlsActivate(pin)`, `Deactivate(pin)`, `EnableSetting(setting, on)`, `SetSpeedLimit(mph)`, `ClearPin()` | P2 | INFO | `ParentalControls*` | 〃 |
| FR-089 | `setGuestMode(on)`, `eraseGuestData()` | P2 | INFO | `SetGuestMode`, `EraseGuestData` | 〃 |

### 5.10 Infotainment 제어: 미디어·기타

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-090 | `volumeUp()`, `volumeDown()`, `setVolume(volume: Float)`(0~10, NaN도 거부 — Go와 다르다. 밖이면 보내지 않고 `InvalidArgument`) | P1 | INFO | `VolumeUp/Down`, `SetVolume` | `05-command-catalog F` |
| FR-091 | `mediaNextTrack()`, `mediaPreviousTrack()`, `mediaNextFavorite()`, `mediaPreviousFavorite()`, `toggleMediaPlayback()`. 토글은 결과가 불확실하면 재전송하지 않고 `getState(Media)`로 확인한다(NFR-007) | P1 | INFO | `Media*` | 〃 |
| FR-092 | `scheduleSoftwareUpdate(delaySeconds: Int)`(검사 없음), `cancelSoftwareUpdate()` | P1 | INFO | `Schedule/CancelSoftwareUpdate` | `05-command-catalog G` |
| FR-093 | `setVehicleName(name)` | P2 | INFO | `SetVehicleName` | `05-command-catalog H` |
| FR-094 | `getNearbyCharging()`: Go 원본은 응답 데이터를 버리고 오류만 반환. BLE로 데이터가 오는지 **미검증**. v1.1에서 응답 파싱 여부 결정 | P2 | INFO | `GetNearbyCharging` | `05-command-catalog I`, `04-go-api-reference infotainment.go` |

### 5.11 에러 모델과 명령 결과

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-100 | 모든 명령 결과는 **성공 / 실패 / 결과 불확실(PossibleSuccess)** 셋 중 하나. 응답 없이 타임아웃되면 불확실로 반환하고 자동 재전송하지 않음 | P0 | 둘 다 | `CommandError{MayHaveSucceeded}` | `08-errors §1, §7`, `00-agent-guide §3.3-22` |
| FR-101 | 재시도 정책: `Temporary`이고 `MayHaveSucceeded`가 아닌 오류만 1초 간격 재시도. 재시도는 새 counter·nonce·expires_at으로 재인가. 재시도 가능 fault: BUSY, TIMEOUT, INVALID_SIGNATURE, INVALID_TOKEN_OR_COUNTER, INTERNAL, INCORRECT_EPOCH, TIME_EXPIRED, TIME_TO_LIVE_TOO_LONG, `WAIT`. `RESPONSE_MTU_EXCEEDED`는 실행됐을 수 있음(`MayHaveSucceeded`). **예외(2026-11-08, Go와 다름, ADR-0010):** 요청의 BLE 쓰기를 부른 뒤 실패해 같은 바이트를 다시 보낸 명령은 재시도할 오류나 프로토콜 계층의 거부(`REPEATED_COUNTER`, `UNKNOWN_KEY_ID`, `INSUFFICIENT_PRIVILEGES` 포함)로 재인가하지 않고, 시간 제한까지 첫 사본의 응답을 기다린다(없으면 결과 불확실). 반복해도 안전한 조회(VCSEC 정보 요청, `getState`)는 예외에서 빠진다 | P0 | 둘 다 | `ShouldRetry`, `retriableErrors` | `08-errors §4`, `10-porting-guide §8` |
| FR-102 | 결과 불확실 시 상태를 재조회할 수 있는 API 안내: VCSEC 명령은 `vehicleStatus()`, Infotainment는 `getState()` | P0 | 둘 다 | – | `08-errors §7` |
| FR-103 | 에러는 `sealed` 계층으로 정의하고 원인 코드를 노출: `MessageFault`(0~28), `OperationStatus`, `SessionInfoStatus`, VCSEC `GenericError`, `WhitelistOperation_information`(KeychainError), Infotainment `actionStatus.result_reason` 문자열, 전송·키스토어·권한 오류 | P0 | 둘 다 | `pkg/protocol/error.go` | `08-errors §1~§3` |
| FR-104 | `InsufficientPrivileges`, `KeyNotPaired`, `TransportError.MaxConnectionsExceeded` 를 별도 타입으로 구분. Infotainment 응답이 없다는 것만으로 차가 잠들었다고 추론하지 않는다: 전송 후 시간 제한이 지나면 `Uncertain(Timeout(afterSend = true))` 이고 자동 재전송·깨우기는 없다. 앱은 UI와 깨우기 판단에 `vehicleStatus().sleepStatus` 를 직접 조회할 수 있다. 이 값은 별도의 미인증 관찰이며 앞선 요청의 원인이나 결과를 확정하지 않는다 | P0 | 둘 다 | sentinel errors | `08-errors §2, §8` |
| FR-105 | 암호화 명령(양 도메인)은 검증된 `AES_GCM_Response_data` 없이 성공하거나 데이터를 돌려주지 않는다(빈 성공 포함). 2024.38 이전 펌웨어는 지원하지 않는다. Go와 의도적으로 다름. **구현은 #118 첫 수집 뒤**, 태그 없는 `WAIT` 처리는 그 결과로 확정 (ADR-0015) | P0 | 둘 다 | – (Go는 평문 수용) | `03-protocol §9.2` |
| FR-106 | **구현.** `StateQueries.read`의 타임아웃 리포트에서 대응 응답 관찰 여부와 태그 검증에 실패한 응답이 표시한 미검증 fault를 구분한다. 호출·시도 단위로 귀속하고 기존 결과·재시도·취소 정책을 보존한다. 관찰 값은 한정된 메타데이터다 | P1 | Infotainment | [Go PR #544](https://github.com/teslamotors/vehicle-command/pull/544) | #177, ADR-0018 |
| FR-107 | **실차 비교용 빌드.** iOS 샘플에서 같은 연결의 DRIVE 조회로 압축 요청 전후를 비교한다. 일반 앱에 차량 데이터를 반환하는 기능은 구현 예정이다. `GetVehicleData` 조회에만 기본 비활성인 실험적 압축 옵션을 제공한다. 검증된 압축·비압축 응답은 기존 차량 데이터 계약으로 반환한다. 인증과 재생 검사 이후 상한을 둔 압축 해제를 수행한다. 전송 형식 구현은 인증된 응답 근거 뒤, 플랫폼별 차량 지원 표시는 실차 비교 뒤 확정한다 | P1 | Infotainment | 실험적 확장 | #177, #118, ADR-0018 |

### 5.12 샘플 앱과 로깅

샘플 앱 요구사항은 `{{SAMPLES_DOCS_DIR}}01-requirements.md`(SFR-xxx)에서 관리합니다. 이 PRD는 라이브러리 요구사항만 다룹니다. FR-110·111은 추적을 위해 이관 표시만 남깁니다.

| ID | 요구사항 | P | 도메인 | Go | 근거 |
|---|---|---|---|---|---|
| FR-110 | **샘플 요구사항으로 이관(2026-10-24)** → `{{SAMPLES_DOCS_DIR}}01-requirements.md` SFR-001 (Android 샘플). 원래 내용과 상태는 그 문서에서 관리 | P0 | – | `examples/ble` | `06-cli-tools examples/`, `09-recipes R1, R4~R6` |
| FR-111 | **샘플 요구사항으로 이관(2026-10-24)** → `{{SAMPLES_DOCS_DIR}}01-requirements.md` SFR-002 (iOS 샘플) | P0 | – | 〃 | 〃 |
| FR-112 | 디버그 로거 포트: TX/RX 헥사는 디버그 모드에서만, VIN 마스킹, 키·세션키·복호화된(평문) 페이로드는 어떤 레벨에서도 출력하지 않음. 차량이 원래 평문으로 보낸 브로드캐스트 프레임의 원본 바이트를 공개 API로 넘기는 것(`VehicleEvent.raw`, FR-035)은 좁은 예외이며 복호화한 데이터가 아니다 | P0 | – | `internal/log`, `-debug` | `08-errors §9.1`, `10-porting-guide §12` |

### 5.13 HANDOFF §5 ↔ FR 추적 요약

| HANDOFF §5 항목 | FR |
|---|---|
| 스캔 | FR-001, FR-030 |
| VCSEC VehicleStatus | FR-031 |
| VCSEC Whitelist | FR-025, FR-032 |
| Infotainment GetState 12 | FR-033 |
| VCSEC 제어 14개 | FR-040~047, FR-022, FR-024~027 |
| Infotainment 차체 8개 | FR-050~054 |
| 공조 10개 | FR-060~069 |
| 충전 14개 | FR-070~083 |
| 보안·모드 | FR-084~089 (`SetPINToDrive` 제외) |
| 미디어·기타 | FR-090~094, FR-034 |

---

## 6. 비기능 요구사항 (NFR)

| ID | 요구사항 | 검증 | 근거 |
|---|---|---|---|
| NFR-001 | **TDD**: 모든 동작은 실패 테스트로 시작. `protocol.md` 테스트 벡터 전부(키 유도, 세션정보 키, TLV, HMAC 태그, GCM, 광고 이름)를 commonTest로 옮김. Go 클라이언트 측 `*_test.go` 케이스 포팅. **GCM 벡터는 protocol.md 원문(FLAGS=2 포함, 태그 `c228e0ff…`)을 정본으로 하고, PoC의 flags=0 케이스는 FLAGS 생략 규칙 검증용으로 유지** | `jvmTest`, `iosSimulatorArm64Test` | `10-porting-guide §0.3`, `03-protocol §6`, `{{HANDOFF_DIR}}2026-09-26-phase0-setup.md` |
| NFR-002 | **골든 테스트**: `tesla-control -ble -debug`로 수집한 TX/RX 헥사(VIN 마스킹)를 픽스처로 인코딩·디코딩 검증. 랜덤 필드(uuid, routing_address, nonce)는 주입해 고정 | commonTest | `10-porting-guide §11`, `08-errors §9.2` |
| NFR-003 | **FakeVehicle**: `verifier.go`, `dispatcher_test.go`를 참고해 차량 측 핸드셰이크·응답을 결정적으로 재현. 시나리오: VCSEC 다중 응답(WAIT→최종), 응답 유실, epoch 변경, clock 역행, 잘못된 HMAC, 재전송 응답, 슬롯 초과. 시간은 `kotlin.time.TimeSource` 주입, 실제 sleep 없음 | commonTest | `09-recipes R15`, `{{WORKFLOW_FILE}}` §2.4 |
| NFR-004 | **키 보안**: 개인키는 하드웨어 우선 생성, 내보내기 API 없음(D10). 세션 키는 메모리에만. 캐시에는 세션정보만 | 코드 리뷰, 테스트 | `10-porting-guide §12`, `00-agent-guide §3.3-21` |
| NFR-005 | **암호 원시연산은 플랫폼 제공만** (JCA/Keystore, Security.framework/CommonCrypto 또는 ADR로 정한 GCM 공급자). 자체 구현 금지. HMAC 비교는 상수 시간 | 코드 리뷰 | `00-agent-guide §3.1-4` |
| NFR-006 | **로그**: FR-112. 릴리스 빌드 기본 로거는 no-op | 테스트 | `08-errors §9.1` |
| NFR-007 | **결과 불확실 명령은 자동 재전송 금지** (토글성 명령 이중 실행 방지). 쓰기 실패 뒤 같은 바이트를 다시 보낸 명령도 새 사본을 인가해 보내지 않는다(FR-101 예외, 2026-11-08) | FakeVehicle 테스트 | `08-errors §7` |
| NFR-008 | **라이선스**: Apache-2.0, `NOTICE`에 원본 저작권 고지, 포팅 파일 헤더 `// Ported from vehicle-command@a4b43c1 <경로> (Apache-2.0)`. AGPL 코드 유입 없음. 의존성(Wire, Kable, SKIE, kotlinx)은 모두 Apache-2.0 | 로컬 게이트 | `{{WORKFLOW_FILE}}` §4.4, §6 |
| NFR-009 | **플랫폼**: Android `minSdk 31`, iOS 16.0+ (D9). Kotlin/Native 타깃: `iosArm64`, `iosSimulatorArm64` | 빌드 | `10-porting-guide §12` |
| NFR-010 | **API 안정성**: `explicitApi()`, 공개 API KDoc 필수, `binary-compatibility-validator`(`apiCheck`), `ByteArray` 방어 복사, 값 객체 불변 | 로컬 게이트 | `{{WORKFLOW_FILE}}` §4.4 |
| NFR-011 | **지연**: 캐시된 세션으로 잠금/해제 왕복 1초 안팎(실차). 앱 재실행 후 첫 명령은 핸드셰이크 생략 | 실차 체크리스트 | `{{WORKFLOW_FILE}}` §8.4 |
| NFR-012 | **동시성**: 구조화된 동시성, 모든 호출 취소 가능, VCSEC 직렬화(FR-049), 타임아웃은 명령별 `timeout` 파라미터(기본 5초)로 라이브러리가 관리하고 전송 후 만료는 결과 불확실로 반환(전송 = 요청의 첫 BLE 쓰기를 부른 시점, 쓰기 확인이 아님 — 2026-11-07 개정), 외부 취소는 `CancellationException`으로 전파(SDD D29). `GlobalScope`, `runBlocking` 금지 | 코드 리뷰, 테스트 | `{{WORKFLOW_FILE}}` §4.4, `01-architecture §5` |
| NFR-013 | **i18n**: 에러 메시지·로그 영어, 코드 노출(D19). 문서 한국어 | 리뷰 | – |
| NFR-014 | **서버 없음**: 네트워크 권한·호출 없음. 새 네트워크 호출 PR은 반려 | 코드 리뷰, Android 매니페스트에 `INTERNET` 없음 | HANDOFF D1 |
| NFR-015 | **로컬 검증 게이트**: `{{WORKFLOW_FILE}}` §6 전부 (ktlint, detekt 0, 경고 0, apiCheck, jvmTest, Android 단위, iOS 시뮬레이터, 샘플 빌드, 라이선스, 비밀 스캔) | `tools/ci/verify.sh` (ADR-0012) | `{{WORKFLOW_FILE}}` §6 |
| NFR-016 | **아키텍처 경계**: `:domain`은 Wire 런타임·coroutines만 의존. 위반은 빌드가 잡음 | Gradle | `{{WORKFLOW_FILE}}` §4.2 |
| NFR-017 | **원본 충실**: 바이트 수준 동작(TLV 순서, FLAGS 포함 규칙, request hash 절단, counter 규칙)은 원본 코드 줄을 인용한 테스트로 고정. 의도적 차이는 주석 + ADR | 리뷰 | `{{WORKFLOW_FILE}}` §8.1 |

---

## 7. 제약과 의존성

| 구분 | 내용 | 근거 |
|---|---|---|
| iOS 암호 | Kotlin/Native는 CryptoKit(Swift 전용) 호출 불가. 키·ECDH는 Security.framework(`SecKeyCreateRandomKey` + Secure Enclave, `SecKeyCopyKeyExchangeResult`). AES-GCM은 CommonCrypto 공개 API 없음 → SDD에서 (a) Swift CryptoKit 주입 / (b) cryptography-kotlin Apple 프로바이더 중 ADR로 결정 | HANDOFF §6.3 |
| Android 암호 | Keystore `KeyAgreement`(API 31+), AES-GCM은 JCA. StrongBox는 있으면 사용 | HANDOFF §6.3 |
| BLE | Kable(JuulLabs). indication 구독과 MTU 처리를 M3 초기에 실기기로 확인. iOS 백그라운드에서는 Local Name 광고가 제한될 수 있음 → v1은 포그라운드 전제 | HANDOFF §6.2, `10-porting-guide §12` |
| Protobuf | Wire(Square). `pkg/protocol/protobuf/*.proto` 9개를 수정 없이 입력. `google.protobuf.Timestamp` 사용 | HANDOFF §6.2 |
| iOS 노출 | SKIE(Touchlab). Kotlin 버전과 호환 범위를 SDD에서 고정 | D12 |
| 차종 | 2021년 이후 차량. VCSEC 동시 연결 3개(키포브·폰키 공유) | `02-ble-transport §11` |
| 라이선스 | 저장소는 처음부터 공개(D13)이므로 `LICENSE`(Apache-2.0)와 `NOTICE`(원본 고지)를 Phase 1에 커밋함. `shoujiaxin/swift-tesla-ble`(MIT)는 참고 시 고지. `yoziru/tesla-ble`(AGPL)는 열람 금지 | HANDOFF §6.5, D13 |
| 툴체인 | 개발 머신: Java 25, Xcode 26.6, Android SDK. `go`/`protoc` 없음(Wire는 protoc 불필요). Gradle 래퍼 사용 | Phase 0 |
| 실차 | 실차 테스트는 사용자가 수행. 테스트 키(`protocol.md`)는 실차에 등록 금지 | `00-agent-guide §3.1-11` |

---

## 8. 리스크와 대응

| 리스크 | 영향 | 대응 |
|---|---|---|
| 펌웨어 변경으로 프로토콜·응답 형식 변화 | 명령 실패, 파싱 오류 | 원본 커밋 고정. 골든 픽스처 재수집 절차를 `troubleshooting.md`에 문서화. 알 수 없는 enum은 실패가 아닌 `Unknown`으로 파싱 |
| BLE 불안정(연결 끊김, indication 유실) | 결과 불확실 증가 | FR-100~102: 불확실 결과 + 재조회 API. 청크 1초 타임아웃, 연결 재시도 |
| 결과 불확실 명령의 이중 실행 | 토글 명령(트렁크, 재생) 오작동 | NFR-007 자동 재전송 금지. 문서에 재조회 후 재시도 안내 |
| 차량 응답 크기 상한으로 `getState(Drive)` 실패 (`vehicle-command` #472, 관측 상한 약 453바이트, 필드 선택 불가) | 속도·출력·주행거리를 얻지 못함. 경로가 있을 때 수십 초 연속 실패, 한국향 Model S/X `2026.27.6.15`는 경로 없이도 거의 항상 실패한다는 보고. 대체 경로 없음 | 실시간 속도를 보장하지 않는다. 오류를 구분해 전달(FR-033, #116), 문서에 마지막 값 유지와 경과 시간·조회 불가 표시를 안내. 실차 확인은 #118 |
| 슬롯 3개 초과(키포브·폰키) | 연결 불가 | `MaxConnectionsExceeded` 별도 타입(FR-104). 미사용 시 연결 해제 권장(FR-005) |
| Kable이 iOS indication/MTU를 기대대로 처리하지 못함 | M3 지연 | M3 첫 작업을 실기기 스파이크로 배치. 실패 시 `Transport` 포트 뒤에서 CoreBluetooth 직접 구현으로 대체(ADR) |
| iOS AES-GCM 공급자 선택 오류 | 암호 불일치 | 후보 두 가지 모두 `protocol.md` GCM 벡터로 검증한 뒤 ADR 확정 |
| Android Keystore ECDH가 일부 기기에서 공유 비밀을 다르게 반환 | 세션 키 불일치 | 테스트 벡터 개인키는 Keystore에 넣을 수 없으므로, 소프트웨어 키 경로로 벡터 검증 + 실기기에서 Keystore 경로 상호 검증(같은 공개키 → 같은 K) |
| Secure Enclave·StrongBox 미지원 기기 | 키 생성 실패 | D10 소프트웨어 대체 + 보관 수준 조회 |
| 페어링 직후 Infotainment 미동기화 | 첫 Infotainment 명령 실패 | FR-024 등록 확인 API + 샘플 앱 대기 UI |
| PoC 벡터가 스펙 예제와 다름 | 잘못된 벡터 이관 | NFR-001에 정본 명시 (Phase 0 인계 노트) |
| 매뉴얼과 원본 불일치 | 잘못된 구현 | 원본 우선, 발견 시 사용자 보고(현재까지 매뉴얼 불일치 없음. HANDOFF §5와 원본 불일치 2건은 §3.2·FR-094에 반영) |

---

## 9. 릴리스 계획 (`{{HANDOFF_FILE}}` §12 연계)

| M | 내용 | 포함 FR/NFR | 완료 기준 |
|---|---|---|---|
| M0 | 프로젝트 골격(모듈 5개 + 샘플 2개), Wire 코드 생성, PoC 이관, CI (`LICENSE`·`NOTICE`는 Phase 1에 선반영) | NFR-001(벡터), NFR-008, NFR-010, NFR-015, NFR-016 | 테스트 벡터 전부 PASS (JVM, iOS 시뮬레이터) |
| M1 | protocol 전체: Metadata, Signer(암호화·복호화), 세션정보 검증, SlidingWindow, 에러 분류 | FR-013~016, FR-019, FR-103, NFR-017 | Go 클라이언트 측 테스트 포팅본 PASS |
| M2 | dispatcher + FakeVehicle: 매칭, 핸드셰이크, VCSEC 직렬화·다중 응답, 재시도, 세션 캐시·복구 | FR-010~012, FR-017~018, FR-048~049, FR-100~102, NFR-003, NFR-007, NFR-012 | 시나리오 테스트 전부 PASS |
| M3 | transport(Kable) + keystore + 샘플 앱 골격 | FR-001~006, FR-020~021, FR-025, FR-028, FR-031, FR-112, NFR-004~006, NFR-009 | 샘플 앱에서 스캔, 연결, 키 목록, VehicleStatus (실차는 사용자 확인) |
| M4 | 키 등록 + VCSEC 제어 | FR-022~024, FR-026~027, FR-040~047, FR-104, FR-110~111(VCSEC 부분, → SFR-001~002) | 페어링, 잠금, 해제, 트렁크 (실차는 사용자 확인) |
| #91 (M4 뒤, M5 전) | 차량 브로드캐스트 이벤트, 기어, iOS 키 접근성 선택 (모니터 샘플의 선행 작업, 원래 M5 항목이던 `vehicle.events`를 앞당김) | FR-035, FR-036, FR-037 | FakeVehicle 시나리오 테스트·가짜 Keychain 테스트 PASS, 사용 문서 갱신. 실차·실기기 확인은 모니터 샘플로 |
| #134 (M5와 별개, 빌드 18 분석의 링크 안정화) | `connect`의 스캔 발견 시각과 RSSI를 공개 API로 제공 | FR-038 | 가짜 커넥터 테스트 PASS, 사용 문서 갱신. 실차 확인은 모니터 샘플에서 |
| M5 | Infotainment 제어 + GetState (P0/P1). **진행(2026-11-08):** 라이브러리 명령 전부 완료 — `getState`(FR-033, #115), 공조·충전(FR-052, FR-060~083, PR A), `ping`과 차체·보안·미디어·SW 업데이트(FR-034, FR-050·051·053, FR-084~085, FR-090~092, PR B). FakeVehicle 시험 통과, 실차 미확인(#118). 남은 것: 샘플의 공조·충전 항목(PR C, FR-110~111 → SFR-001~002) | FR-033~034, FR-050~053, FR-060~085, FR-090~092, FR-110~111(전체, → SFR-001~002) | P0/P1 항목 완료, 실차 체크리스트 전달 |
| M6 | 문서화, 배포. **1단계 완료(2026-11-15):** iOS SPM `v1.0.0` 릴리스(PR #163, #164), 원격 체크섬과 원격 소비자 검증 통과. 2단계(Android) 남음 | `{{LIB_DOCS_DIR}}` 완성, API 문서, NOTICE, XCFramework 빌드. **마지막 과제**(D13, ADR-0017): **1단계** iOS SPM — 배포용 static XCFramework, 격리된 iOS 소비자 앱 검증, 두 단계 릴리스 스크립트(`{{RELEASE_TOOLS_DIR}}`), 설치 문서, 첫 릴리스 `1.0.0`. **2단계** Android/JVM Maven Central(별도 계획) | 문서 링크 검증. 1단계: GitHub Release `v1.0.0`과 원격 체크섬·소비자 검증 통과. 2단계: Central 배포와 격리된 Android/JVM 소비자 검증 |
| v1.1 | P2 기능, BLE 목적지 설정 PoC(#119, 요구사항 아님, §3.2) | FR-054, FR-086~089, FR-093~094 | PoC는 실차 결과 기록과 지원 여부 판단 |

---

## 10. 라이브러리 사용 문서 요구사항 (`{{HANDOFF_FILE}}` §13)

위치는 `{{LIB_DOCS_DIR}}`(에이전트용 MD, 영어)와 `{{LIB_DOCS_HTML_DIR}}`(사람용 HTML, `ko/`·`en/`·`ja/`), 목차는 `{{LIB_DOCS_INDEX}}`. 같은 폴더의 Go 참고 문서(`00`~`10`)와 구분하려고 파일 이름에 `11-lib-`~`19-lib-` 를 붙인다. 내부 링크는 상대경로만. 라이브러리 동작·공개 API·마일스톤 상태를 바꾸는 PR은 해당 MD 페이지와 세 언어 HTML 페이지를 머지 전에 함께 갱신한다(`{{AGENTS_FILE}}` §7, 리뷰 체크 항목).

| 페이지 | 내용 | 갱신 시점 |
|---|---|---|
| `11-lib-overview` | 목차, 상태, 지원 플랫폼(D9), 한 줄 설치 | M0 |
| `12-lib-getting-started` | 의존성 추가(iOS: SPM `{{SPM_PACKAGE_URL}}`, Android: 소스 빌드, 2단계 이후 Maven Central), 권한 설정(Android 12+ BLE, iOS Info.plist), 첫 페어링 코드 | M3, M4, M6 |
| `13-lib-pairing` | 키 생성·보관 수준(D10), add-key-request 흐름과 NFC 안내, 역할(D11), 등록 확인, 키 목록·삭제 | M4 |
| `14-lib-reading-state` | `vehicleStatus`(인증 불필요) vs `getState`(깨우기 필요), 12개 카테고리 필드 표, 깨우기 정책 | M3, M5 |
| `15-lib-commands` | 제어 API 전체 표: 메서드 ↔ FR ↔ 도메인 ↔ 인증 ↔ 우선순위 | M4, M5 |
| `16-lib-errors` | 성공/실패/불확실 3분류, sealed 에러 계층, 코드 표, 재시도 정책, 재조회 안내 | M2, M5 |
| `17-lib-platform-notes` | iOS(Security.framework, GCM 공급자, 백그라운드 제한, SKIE 사용법, SPM 바이너리 조건: static, 시뮬레이터는 Apple Silicon만), Android(Keystore, 권한), 세션 캐시 저장 위치(D18) | M3, M6 |
| `18-lib-troubleshooting` | 슬롯 초과, 세션 오류, 페어링 직후 동기화, 디버그 로그 수집, 골든 픽스처 재수집 | M5 |
| `19-lib-architecture` | 기여자용 SDD 요약, 모듈 의존 방향, Go 원본 대응표 | M2, M6 |

---

## 부록 A. 매뉴얼·HANDOFF 불일치 보고 (Phase 1까지)

| # | 종류 | 내용 | 처리 |
|---|---|---|---|
| 1 | PoC ↔ protocol.md | PoC 테스트 항목 5·6의 GCM 메타데이터·태그가 `protocol.md` 예제(FLAGS=2, 태그 `c228e0ff…`)와 다름. 매뉴얼(`10-porting-guide §0.3`)과 원본은 일치 | NFR-001에 정본 명시. PoC 파일은 수정하지 않음 |
| 2 | HANDOFF §5.2 ↔ 원본 | `SetPINToDrive`는 BLE에서 `ErrRequiresEncryption`으로 전송 불가 (`pkg/vehicle/security.go`) | §3.2 비범위로 이동. `ClearPINToDrive`만 FR-086 |
| 3 | HANDOFF §5.2 ↔ 원본 | `GetNearbyCharging`은 Go가 응답 데이터를 버리고 오류만 반환 (`pkg/vehicle/infotainment.go`) | FR-094 P2, 응답 파싱 여부는 v1.1에서 결정 |
| 4 | HANDOFF §4.4 ↔ 원본 | HANDOFF는 "응답이 최대 3개까지 옴"이라 하고, Go `SendAddKeyRequest`는 응답을 **읽지 않음**. 라이브러리는 진행 상태를 위해 읽기로 함 | FR-023 P1, 원본과 다른 점으로 SDD·ADR에 기록 |

매뉴얼(`{{MANUAL_DIR}}`)과 원본 Go 코드 사이의 불일치는 Phase 1까지 발견되지 않았다.
