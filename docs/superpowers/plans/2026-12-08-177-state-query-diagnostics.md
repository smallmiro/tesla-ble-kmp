# #177 차량 상태 조회의 타임아웃 진단 구현 계획

**사용자 승인** · 2026-12-08 · FR-106 · 설계 ADR-0018 · 기준 커밋 `0c0a6d0`

**목표** · 앱이 한 번의 상태 조회가 시간 초과됐을 때, SDK가 그 조회에 대응하는 응답을 보았는지, 그중 태그 검증에 실패하면서 응답 크기 오류를 표시한 응답이 있었는지 알 수 있게 한다.

**설계 근거** · `{{PRD_FILE}}` FR-106, `{{SDD_FILE}}` §조회 진단 및 압축 설계, `{{ADR_DIR}}0018-drive-query-observation-and-compression.md`, `{{SPECS_DIR}}2026-12-08-177-drive-query-requirements.md`. 매뉴얼 `{{MANUAL_DIR}}` 00·02·03·05·08, `{{LIB_DOCS_DIR}}` 11·14·16·17·18. Go `{{REF_REPO_COMMIT}}`의 `Dispatcher.process`, `Signer.Decrypt`, `Vehicle.trySend`를 전송·인증·재시도 대조 기준으로 쓴다.

[이슈 #177](https://github.com/smallmiro/tesla-ble-kmp/issues/177) · [채택된 설계 PR #181](https://github.com/smallmiro/tesla-ble-kmp/pull/181)

## 앱에서 보게 될 결과

추가할 호출은 `StateQueries.read(vehicle, category, options): StateQueryReport`다. `StateQueryOptions`는 SDK 팩토리 `StateQueryOptions.create(timeout: Duration? = null)`로 만들고, 리포트는 읽기 전용 `result: VehicleResult<VehicleData>`, `timeoutObservation: StateQueryTimeoutObservation?`을 제공한다. 옵션에는 이번 단계에서 적용 가능한 제한 시간만 둔다. 기존 `Vehicle.getState` 구현체와 호출 시그니처를 보존한다.

| 최종 결과와 현재 호출에서 관찰한 내용 | 리포트의 `timeoutObservation` |
| --- | --- |
| 성공 또는 타임아웃 이외의 오류 | `null`. 예를 들어 뒤이어 도착한 유효 응답으로 조회가 성공하면 그 데이터를 돌려준다. |
| 내장 차량에서 제한 시간이 끝날 때까지 대응한 응답이 없음 | `NoResponseObserved`. SDK에서 대응시킬 수 있었던 응답을 기준으로 한다. |
| 하나 이상 대응했으나 아래의 미검증 fault 요건을 충족한 건이 없음 | `OtherResponseObserved`. 검증 후 재시도하게 된 응답도 포함한다. |
| 구조가 유효한 대응 응답에서 실제 태그 불일치를 식별했고, 수신 fault가 허용 목록의 코드임 | `UnverifiedFault(reportedFault, count)`. 최초 허용 목록은 `RESPONSE_MTU_EXCEEDED`(25) 한 항목이며 SDK 열거값으로 노출한다. 중복 수신을 포함하여 `Int.MAX_VALUE`에서 포화한다. 다른 응답을 함께 관찰했으면 이 상태를 우선한다. |
| 외부 `Vehicle` 구현에서 조회가 시간 초과됨 | `Unavailable`. 외부 구현의 `getState`를 원래 제한 시간으로 한 번 호출한다. |

관찰값은 재시도·세션·연결 정책에 입력하지 않는다. 리포트를 일반 클래스로 만들어 문자열화가 중첩된 `VehicleData`를 출력하지 않게 한다. 공개 관찰에는 요청 ID, 주소, 원본 바이트, VIN, 키, 목적지 및 좌표를 넣지 않는다.

## 구현과 검증 순서

각 항목은 앞 항목의 테스트를 통과한 뒤 진행한다. `{{WORKFLOW_FILE}}`에 따라 테스트를 하나씩 추가해 Red를 확인하고 최소 변경으로 Green을 만든다. 구조 추출이 필요하면 동작 변경보다 먼저 독립 커밋한다.

### 1. 태그 검증 결과의 출처 보존

- [x] 기존 `CryptoPrimitivesKatTest`를 보존하고 `JcaGcmTagTest`와 `SignerCryptoTest`에 올바른 응답, 길이가 잘못된 nonce/tag, 실제 태그 불일치, 원인 미상의 프로바이더 실패를 독립 입력으로 추가한다. 기존 `Session.decrypt`의 `null`은 여러 원인이 공유한다. 결과를 좁혀 주지 않는 기존 프로바이더로도 시험한다.
- [x] `:domain`에 기존 `CryptoPrimitives`와 별개의 선택적 내부용 프로바이더 계약을 둔다. 한 번 수행한 검증에서 성공·확인된 태그 불일치·그 밖의 실패를 구분한다. `Session`·`Signer`·`SessionState`가 이 판정을 디스패처까지 전달하고 기존 복호화 진입점은 기존 결과로 매핑한다. `null`, 오류 문자열, 포괄적인 `INVALID_SIGNATURE`만으로 원인을 추론하지 않는다.
- [x] JCA에서는 크기 검사를 통과한 뒤 `doFinal`의 `AEADBadTagException`을 근거로 삼는다. 현재 `AppleCryptoPrimitives`의 `IllegalStateException`은 키 디코딩 등에서도 생길 수 있으므로 이 경로는 기타 실패다. iOS에서 구체적인 태그 오류를 식별할 수 있다는 주장은 플랫폼에서 그 판별을 검증한 뒤에만 추가한다. 세션 정보의 HMAC은 동봉된 세션 정보에 대해서만 기존 규칙을 적용한다.
- [x] `./gradlew :domain:jvmTest :adapter-crypto:jvmTest :adapter-crypto:iosSimulatorArm64Test`로 기존 암호 벡터와 새 결과 분류를 확인한다.

### 2. 열린 조회 시도와 관찰의 수명 일치

- [x] 기존 `DispatcherObservationTest`의 디스패처 하네스를 사용해 `ObservedStateQueryTest`와 `PendingRequestTest`에서 현재 시도, 다른 UUID·주소·도메인, 닫는 도중의 응답, 이전 연결, 태그 없음, 세션 없음, 재생 검사 탈락, 허용 목록 밖 fault를 검사한다. 미검증 25를 두 번 받으면 2, 포화값 직전에서 두 번 기록하면 포화값이다. 디버그 로그를 끈 상태에서도 결과가 같아야 한다.
- [x] `Dispatcher.register`에서 조회 시도를 호출별 집계에 연결한다. 프레임 인코딩은 등록 전에 끝낸다. 기록·시도 닫기·호출 스냅샷에 하나의 원자적 경계를 써서 정지하지 않는 `PendingRequest.close()`와 늦은 기록이 경합해도 닫힌 시도에서 집계가 증가하지 않게 한다. 호출당 상태는 현재 시도 식별, 관찰 여부, 허용된 코드와 카운트로 제한한다. 프레임 목록을 보관하지 않는다.
- [x] `Dispatcher.process`의 라우팅·열린 핸들러 대조 후 수신 당시의 fault와 `decryptIfNeeded`의 실제 검증·재생 판정을 함께 사용한다. 복호화 후 `Signer`가 지운 서명 필드로 인증 여부를 복원하지 않는다. 기존 채널 전달 및 세션 정보 처리를 유지한다. 연결 수신기가 교체되면 이전 수신기의 관찰 등록을 종료하고, 해당 호출이 이미 관찰한 값은 최종 결과까지 보존한다.
- [x] `Dispatcher.transmit`에서 핸들을 반환하기 전의 쓰기 오류·취소, 반환 후 `use` 종료 및 동시 호출에서 관찰을 정리한다. `handlerClosedWhileProcessingIsObservedAsHandlerClosed`의 경합 지점과 `DispatcherLifecycleTest`를 활용해 두 호출 간 혼입과 연결 교체 후 기록이 각각 0건임을 검증한다.

### 3. 조회 결과 및 재시도와 결합

- [x] `GetStateFailureTest`·`SendWithRetryTest`의 기존 결과를 기준으로 `ObservedStateQueryTest`에서 대응하는 응답 시퀀스를 관찰 조회에 전달한다. 반환값, `afterSend`, 쓰기·재인가 횟수, 세션 상태가 같아야 한다. 무응답, 미검증 fault 뒤 유효 데이터·인증된 fault, 인증 후 손상된 페이로드, 동시 DRIVE/CHARGE 호출을 각각 검증한다.
- [x] 요청 등록 전의 `Failure(NoSession)`에는 관찰이 없다. 열린 시도에 대응한 수신 프레임의 `GCM_NO_SESSION` 뒤 시간 초과에는 `OtherResponseObserved`가 담긴다. 키 초기화·세션 재협상·재연결·wake 전송 횟수가 기존 경로와 같은지 검사한다.
- [x] `InfotainmentCommands`의 상태 조회 본문을 공유하고 `SendWithRetry.query`에서만 호출 집계를 각 시도에 전달한다. `withAttemptTimeout`과 `retryWhileRetriable` 바깥에서 최종 관찰을 만든다. 이전 시도의 미검증 fault 뒤에 검증된 BUSY로 재시도 대기에 들어가 만료되면 `Failure(Timeout(afterSend = false))`에 이전 관찰이 남아야 한다. 쓰기를 호출한 뒤 만료되면 기존 `Uncertain`, 외부 취소는 코루틴 취소로 전파돼야 한다.
- [x] `./gradlew :application:jvmTest`로 쿼리, 제어, VCSEC, 기존 평문 처리와 재시도 회귀를 검사한다. 관찰 기능을 사용해도 요청 플래그는 기존 값 `0x02`다.

### 4. 공개 SDK, Kotlin·Swift 소비자, 사용 문서

- [x] `:sdk`의 `StateQueries`가 내장 차량의 비공개 capability를 통해 `:application`의 좁은 모듈 간 진입점을 사용하게 한다. `DefaultVehicle.getState`와 제한 시간 기본값 및 `reconciling(INFOTAINMENT)` 처리를 공유한다. 애플리케이션 모듈의 타입을 SDK 호출 시그니처에 노출하지 않는다.
- [x] `VehicleStateTest`와 외부 `Vehicle` 대역으로 기본·명시 제한 시간, 호출 횟수, 모든 결과 분류, 문자열 비노출을 검증한다. Swift 소비자에서 SDK 팩토리의 `timeout: nil`과 `Timeouts.shared.seconds(seconds: 8)`을 사용하고 SKIE가 생성한 조회·리포트 접근을 컴파일한다. 기능이 들어간 로컬 XCFramework 대상으로 `{{RELEASE_TOOLS_DIR}}check-consumer-ios.sh`를 실행한다.
- [x] `./gradlew apiDump`의 JVM·KLIB 차이를 검토한 뒤 `apiCheck`를 실행한다. `{{PRD_FILE}}`과 `{{SDD_FILE}}`에 구현 범위를 반영하고, `{{LIB_DOCS_DIR}}` 11·14·16·17·18 및 `{{LIB_DOCS_HTML_DIR}}` en/ko/ja에 사용례, 상태 해석과 플랫폼 판별 범위를 싣는다. 생성형 사용 가이드를 갱신하고 `tools/ci/verify.sh`와 AI 리뷰를 거친다.

## FR-107과 실차 근거

FR-106은 합성 입력과 플랫폼 시험으로 검증할 수 있다. FR-107은 ADR-0018의 다음 단계다. #118에서 같은 차량·펌웨어·주행 경로 조건의 읽기 전용 off/on 쌍으로 플랫폼별 요청 수, 인증 결과, 성공·크기 오류·기타 타임아웃 수와 가장 긴 DRIVE 공백을 기록한다. 관찰된 차량 응답 크기와 연결에서 협상한 ATT MTU는 각각 기록한다. 압축 플래그·래퍼·처리 순서를 검증할 인증된 응답 근거를 확보한 뒤, 입력·출력·작업량 상한과 양 플랫폼의 디코더 시험을 포함한 구현 계획을 별도로 승인받는다.

## 착수 시 검증과 Codex 협의

- 기준 커밋에서 `./gradlew :application:jvmTest --tests '*GetStateFailureTest'`를 실행했다. 7건 통과, 실패·오류·건너뜀 0건이다. 기존 크기 오류, 세션 갱신, 조회 타임아웃, 세션 없음, BUSY 재시도, 취소 동작의 비교 기준이다.
- 같은 커밋에서 JVM 회귀 기준을 확장했다. `:application` 전체 406건(위 7건 포함), `VehicleStateTest` 3건, `SignerCryptoTest` 17건, `CryptoPrimitivesKatTest` 8건, 합계 434건이 통과했다. 이번 실행 범위는 기존 구현의 JVM 테스트다.
- 제안은 열린 요청에만 관찰을 붙이고 검증 결과가 허용하는 코드만 한정적으로 노출하는 것이다. Codex는 현재 복호화 API에서 형식 오류와 태그 오류가 같은 값으로 합쳐지는 점, 요청 등록과 인코딩 사이의 정리 공백을 짚었다. 구체적 검증 결과를 전달하는 선택적 계약과 등록 전 인코딩을 반영했다.
- Codex는 처음에 인증 판정을 내부 메시지에 함께 전달하는 안을 제시했다. FR-106의 유일한 소비자인 디스패처가 원본 수신 메시지와 판정을 함께 소유하므로 그 자리에서 집계하고 기존 응답 채널을 유지하기로 2차 협의에서 합의했다. 두 세션 부재 경로, BUSY 후 백오프 만료, 수신기 교체 시 기존 관찰 보존도 시험에 포함한다. 계획에 남은 이견은 없으며, iOS의 구체적 태그 오류 판별과 차량의 압축 응답 형식은 확인된 범위까지만 문서화한다.

## 구현 중 확인한 사항

- 실제 JCA 검증의 태그 불일치, 형식 오류와 기존 프로바이더의 원인 미상 실패를 각각 시험했다. 기존 2인자 복호화 호출은 같은 검증 본문을 사용한다.
- 요청과 응답을 대응시킨 뒤 세션 정보 검증이 지연되는 동안 시간이 만료되는 시험에서, 이미 받은 응답을 미관측으로 분류하는 현상을 재현했다. 대응 즉시 수신 사실을 기록하고, 그 시도가 열려 있는 동안 태그 불일치를 확인하면 힌트로 갱신한다.
- Codex 리뷰에서 수신기를 교체한 뒤 새 요청이 등록되는 재시도와, 카운터 예약 중 수신기를 교체하는 첫 시도를 점검했다. 두 경우 모두 수정 전 테스트가 실패했다. 등록 시점에 같은 잠금 아래 관찰을 연결하고 수신기 종료 시 기존 등록의 관찰을 해제하는 데 합의했다. 수신기 사이에 등록하고 다음 수신기에서 응답을 받는 경우도 시험했다. 독립 검토의 최종 의견은 추가 정확성 지적 없음이다.
- 최종 소스의 관찰 시나리오 17건은 JVM, Android 호스트, iOS 시뮬레이터에서 각각 통과했다. 전체 로컬 게이트 9단계(샘플 iOS XCTest 453건 포함) 및 디버그 프레임워크 상대 Swift 6 소비자 타입 검사를 통과했다. 실차 검증은 #118에서 이어간다.
- 로컬 Release XCFramework를 새로 빌드해 기기용·시뮬레이터용 슬라이스 검사를 통과했다. SwiftPM 소비자 앱은 기기용 빌드와 Release 아카이브에 성공했고, 앱과 dSYM의 UUID 일치 및 Kotlin 컴파일 단위를 확인했다. iOS 시뮬레이터에서 소비자 테스트 5건이 모두 통과했다.
