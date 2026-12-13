# SDD — tesla-ble-kmp (`{{LIB_NAME}}`) 소프트웨어 설계

| 항목 | 내용 |
|---|---|
| 상태 | **v1.0 승인** (2026-09-26). 2026-11-08 개정: 쓰기 실패 뒤 새 사본 금지(D29, §3.3, §3.4, §6, §9.3, §12, ADR-0010). 2026-11-08 개정: M5 PR A 공조·충전 명령(§1.3, §2.1~§2.3, §7.3, §9.2, §12, ADR-0002 개정). 2026-11-08 개정: M5 PR B 차체·보안·미디어·소프트웨어 업데이트 명령과 `ping`(§1.3, §2.2, §2.3, §9.2, §9.4, §12). 2026-11-14 개정: M6 1단계 iOS SPM 배포와 두 단계 릴리스(§8.5, §11, ADR-0017) |
| 상위 문서 | `{{PRD_FILE}}` (FR/NFR), `{{HANDOFF_FILE}}` §4, §6, §7 |
| 정답 기준 | `{{REF_REPO_DIR}}` @ `{{REF_REPO_COMMIT}}` + `pkg/protocol/protocol.md` |
| 1차 가이드 | `{{MANUAL_DIR}}` (`01-architecture`, `02-ble-transport`, `03-protocol`, `08-errors`, `10-porting-guide`) |
| 설계 원본 | `{{SPECS_DIR}}2026-09-26-tesla-ble-kmp-design.md` |
| 결정 기록 | `{{ADR_DIR}}0001` ~ `0017` (§11) |
| 다음 문서 | `{{PLANS_DIR}}` (Phase 3) |

경로는 `{{PATHS_FILE}}` 의 키로 참조한다. Go 파일 경로는 `{{REF_REPO_DIR}}` 기준이며, 인용한 줄 번호는 커밋 `{{REF_REPO_COMMIT}}` 기준이다.

---

## 0. Phase 2에서 결정한 사항 (PRD D19에 이어 번호 부여)

| # | 결정 | 선택 | ADR |
|---|---|---|---|
| D20 | 명령·조회 결과 표현 | **sealed `VehicleResult<T>` 반환** (Success / Uncertain / Failure). 예외는 취소와 프로그래밍 오류에만 | 0006 |
| D21 | 모듈 경계 | **헥사고날 6모듈 + 테스트 픽스처 모듈**: `:domain`, `:application`, `:adapter-ble`, `:adapter-crypto`, `:adapter-storage`, `:sdk`, `:testing`. Gradle이 의존 방향을 강제 | 0001 |
| D22 | protobuf | **Wire 7.0.4** (Gradle 플러그인, commonMain 생성). `.proto` 9개 무수정. 생성 패키지는 `java_package` 옵션 그대로 `com.tesla.generated.*`. **2026-10-18 개정:** 스키마 출처는 `{{PROTO_SCHEMA_REPO}}`@`{{PROTO_SCHEMA_COMMIT}}` `proto/command/`의 같은 9개(공식 proto의 상위 집합, `TESLEMETRY-EXT`). 의미·암호·라우팅 기준은 계속 공식 Go. 미검증 항목은 스키마로만 존재 | 0002 |
| D23 | BLE 스택 | **Kable**을 `Transport` 포트 뒤에 둠. indication·MTU가 실기기에서 기대와 다르면 같은 포트를 CoreBluetooth/BluetoothGatt로 직접 구현 | 0003 |
| D24 | iOS AES-GCM | **cryptography-kotlin 0.6.0 CryptoKit 프로바이더**를 AES-GCM에만 사용(Swift 브리지 플러그인). SHA·HMAC·난수는 CommonCrypto/Security, 키·ECDH는 Security.framework 직접 구현. M0에서 실패하면 SPM Swift 타깃 주입으로 전환 | 0004 |
| D25 | Swift 표면 | **SKIE** (`:sdk`에만 적용) | 0005 |
| D26 | 세션 캐시 | 포트 + 플랫폼 기본 구현(D18). **자체 바이너리 포맷 v1**, 키 공개키에 종속. Go JSON 포맷과 호환하지 않음 | 0007 |
| D27 | 키 보관과 세션 키 | 개인키는 플랫폼 키스토어 핸들로만 존재. ECDH 결과와 K는 `Session` 객체 메모리에만 있고 `close()` 시 0으로 덮어씀 | 0008 |
| D28 | add-key-request 응답 읽기 | Go와 달리 원시 `FromVCSECMessage` 프레임을 읽어 페어링 진행 상태를 알림 (FR-023) | 0009 |
| D29 | 타임아웃과 취소 | 명령별 `timeout` 파라미터(기본 5초)로 라이브러리가 `withTimeoutOrNull`을 걸고, 전송 후 타임아웃은 `Uncertain`. 외부 취소(`CancellationException`)는 값으로 바꾸지 않고 전파. `expires_at` 수명은 별도 `commandLifetime`(기본 5초). **2026-11-07 개정:** "전송"은 요청의 첫 BLE 쓰기를 **부른** 시점(쓰기 확인이 아님). 전송 재시도는 표시를 지우지 않는다(§5 타임아웃). **2026-11-08 개정:** 쓰기를 부른 뒤 실패해 같은 바이트를 다시 보낸 명령은 재시도할 오류나 프로토콜 계층의 거부로 새 사본을 인가해 보내지 않고 시간 제한까지 첫 사본의 응답을 기다린다. 조회는 면제(§6) | 0010 |
| D30 | 골든 픽스처 저장 | 리소스 파일 대신 **Kotlin 상수**(`:testing` commonMain). iOS 네이티브 테스트에서 리소스 로딩 문제 회피. `{{PATHS_FILE}}` `FIXTURES_DIR` 갱신 | 0011 |

---

## 1. 아키텍처 개요

### 1.1 목표
Go SDK의 BLE 경로(`pkg/connector/ble` → `internal/dispatcher` → `internal/authentication` → `pkg/vehicle`)를 **바이트 수준으로 동일하게** 재현하되, 구조는 헥사고날로 재배치해 차량·BLE·OS 없이 도메인을 테스트할 수 있게 한다. 원본의 goroutine + channel 설계는 코루틴 + `Channel`/`Flow`로 옮기고, 원본이 락으로 보호하던 상태는 `Mutex`와 단일 수신 코루틴으로 보호한다.

### 1.2 모듈 다이어그램

```
 앱 (Android Compose / iOS SwiftUI)  ──▶  :sdk  (TeslaBle 파사드, Vehicle 인터페이스 구현 조립, SKIE)
                                             │ api(:domain)  implementation(:application, :adapter-*)
                                             ▼
                          ┌──────────── :application ────────────┐
                          │ Dispatcher  SessionState  Retry      │
                          │ VcsecCommands  InfotainmentCommands  │
                          │ Pairing  StateQueries  KeyManagement │
                          └───────────────┬──────────────────────┘
                                          │ implementation(:domain)
                                          ▼
 ┌────────────────────────────── :domain (순수 Kotlin) ──────────────────────────────┐
 │ 생성 코드: com.tesla.generated.* (Wire)                                           │
 │ 값 객체: Vin, VehicleDomain, LocalName, RoutingAddress, RequestUuid                │
 │ 프로토콜: Metadata(TLV), SessionKeys, Signer(암호화/복호화/세션정보 검증),          │
 │           SlidingWindow, Framer, Reassembler, RequestHash, ResponseClassifier       │
 │ 결과·에러: VehicleResult, VehicleError                                            │
 │ 포트: Transport, TransportFactory, EcdhPrivateKey, VehicleKeyStore,                 │
 │       CryptoPrimitives, SessionCache, Clock, RandomSource, TeslaLogger              │
 └────────────────────────────────────────────────────────────────────────────────────┘
        ▲                         ▲                          ▲
        │ implementation          │ implementation           │ implementation
 :adapter-ble (Kable)      :adapter-crypto              :adapter-storage
  BleTransport (Kable 바인딩)  android: JCA + AndroidKeyStore     android: 앱 전용 파일
  KableGattConnector          ios: CommonCrypto + Security.fw     ios: Keychain
                                 + AES-GCM 공급자(ADR-0004)      common: InMemory
        ▲
 :testing (commonMain, 테스트 전용 의존): FakeVehicle, FakeTransport, FixedRandom,
          SoftwareEcdhKey(테스트 키), ProtocolVectors, GoldenFixtures
```

의존 방향은 항상 `:domain`을 향한다. `:domain`의 외부 의존은 `wire-runtime`, `kotlinx-coroutines-core`, `kotlinx-datetime`(없어도 됨, `Clock` 포트가 대체) 뿐이다. 위반은 Gradle 컨벤션 플러그인이 컴파일 시점에 막는다(§2.8).

### 1.3 Go 원본 ↔ 모듈 대응 (HANDOFF §7 확정판)

| Go (`{{REF_REPO_DIR}}`) | 줄 | KMP 모듈 · 파일 | 비고 |
|---|---|---|---|
| `internal/authentication/metadata.go` | 84 | `:domain` `protocol/Metadata.kt` | PoC 이관. `Checksum` = `serialize()` 후 해시 |
| `internal/authentication/native.go` (`NativeSession`, `sharedSecret`) | 212 | `:domain` `protocol/SessionKeys.kt`, `protocol/Session.kt` | ECDH·AES는 포트로 위임. PEM 로딩은 포팅하지 않음 |
| `internal/authentication/signer.go`, `peer.go` | 359 | `:domain` `protocol/Signer.kt`, `protocol/RequestHash.kt` | `Encrypt`, `Decrypt`, `UpdateSessionInfo`, `ExportSessionInfo`, `extractMetadata`, `responseMetadata`, `RequestID`. HMAC 인가(`AuthorizeHMAC`)는 포팅하지 않음(D6) |
| `internal/authentication/window.go` | 68 | `:domain` `protocol/SlidingWindow.kt` | PoC 이관 |
| `internal/authentication/crypto.go`, `error.go` | 134 | `:domain` `protocol/Constants.kt`, `VehicleError.kt` | 라벨, 길이, `epochLength`, `MessageFault` 오류 |
| `internal/dispatcher/dispatcher.go`, `session.go`, `receiver.go` | 729 | `:application` `dispatcher/Dispatcher.kt`, `SessionState.kt`, `PendingRequest.kt`, `HandshakeFlow.kt` | goroutine → 코루틴, `chan` → `Channel(10)`, `readySignal` → `CompletableDeferred` |
| `pkg/connector/connector.go` | 72 | `:domain` `port/Transport.kt` | `send`는 `VehicleResult<Unit>`(값), `AuthMethod`는 NONE/GCM |
| `pkg/connector/ble/ble.go` | 360 | `:domain` `transport/Framer.kt`, `Reassembler.kt`, `LocalName.kt` + `:adapter-ble` `BleTransport.kt`, `BleTransportFactory.kt`, `KableGattConnector.kt`, `KableGattLink.kt` | 프레이밍·재조립·이름은 순수 Kotlin(PoC), GATT는 Kable |
| `pkg/protocol/error.go` | 267 | `:domain` `ResponseClassifier.kt`(`GetError` → `protocolError`), `VehicleError.kt`(`MayHaveSucceeded`/`Temporary` → `mayHaveSucceeded`/`temporary` 프로퍼티, `ShouldRetry` → `shouldRetry()` 확장) | `GetError`, `ShouldRetry`, `MayHaveSucceeded`, `Temporary` |
| `pkg/protocol/key.go` | 173 | `:domain` `port/EcdhPrivateKey.kt`, `PublicKey.kt` | 파일 로딩은 포팅하지 않음. 65바이트 검증만 |
| `pkg/vehicle/vehicle.go` | 275 | `:application` `vehicle/VehicleSession.kt`, `SendWithRetry.kt`, `CommandTimeouts.kt` | `Send`, `trySend`, `StartSession`, `SessionInfo`, `Wakeup` |
| `pkg/vehicle/vcsec.go`, `security.go`(VCSEC 부분), `state.go`(`BodyControllerState`) | ~450 | `:application` `vcsec/VcsecResponses.kt`, `VcsecCommands.kt`(M2: `unmarshalVCSECResponse`, `readUntil`, `getVCSECResult`; 명령 빌더는 M4), `keys/KeyManagement.kt`, `pairing/Pairing.kt` | `unmarshalVCSECResponse`, `readUntil`, 종료 판정, `addKeyPayload`, `SendAddKeyRequestWithRole` |
| `pkg/vehicle/infotainment.go`, `climate.go`, `charge.go`, `actions.go`, `security.go`(INFO 부분), `state.go`(`GetState`) | ~1,200 | `:application` `infotainment/InfotainmentResponses.kt`, `InfotainmentCommands.kt`(M2: `getCarServerResponse`), `ClimateActions.kt`·`ChargeActions.kt`(M5 PR A: 공조·충전 `VehicleAction` 빌더), `VehicleControlActions.kt`·`SecurityActions.kt`·`MediaActions.kt`·`SoftwareUpdateActions.kt`(M5 PR B: 차체·보안·미디어·소프트웨어 업데이트 `VehicleAction` 빌더, `ping`은 `InfotainmentCommands` 안) | `getCarServerResponse`, 명령별 `Action` 조립 |
| `pkg/cache/cache.go`, `session.go` `CacheEntry` | 113+ | `:domain` `port/SessionCache.kt`, `cache/CachedSession.kt`, `cache/SessionCacheCodec.kt` + `:adapter-storage` `storage/InMemorySessionCache.kt` + `:application` `cache/SessionCacheSync.kt` | 포맷은 자체(D26) |
| `internal/authentication/verifier.go` | 328 | `:testing` `TestVerifier.kt`(M1, GCM 경로만), `FakeVehicle.kt`(M2, 도메인마다 `TestVerifier` 하나를 감싼다) | 차량 측 검증·응답 암호화 재현 |
| `internal/log` | – | `:domain` `port/TeslaLogger.kt` | Go `internal/log`(Error/Warning/Info/Debug) → `LogLevel`, `TeslaLogger` 함수형 인터페이스, 기본 `NoOp` |
| `pkg/protocol/protobuf/*.proto` | 1,930 | `:domain` `src/commonMain/proto/` (2026-10-18부터 `{{PROTO_SCHEMA_REPO}}` 스냅샷의 무수정 복사본, ADR-0002 개정) | Wire 입력. 출처는 `PROTO_SOURCE.md`와 `NOTICE` |

---

## 2. 모듈별 책임과 공개 API

### 2.1 `:domain` — 프로토콜 모델과 포트

**값 객체** (`data class` / `value class`, 불변, `ByteArray`는 방어 복사)

```kotlin
public class Vin(val value: String)                     // 17자 검증. toString()은 마스킹 "5YJ**********9ABC"
public enum class VehicleDomain(val wire: Int) { VCSEC(2), INFOTAINMENT(3) }
public class PublicKeyBytes(bytes: ByteArray)           // 0x04‖X‖Y 65바이트 검증. sha1Prefix()로 KeyId
public class LocalName(val value: String)               // "S" + hex(SHA1(vin)[:8]) + "C"
public class RoutingAddress(bytes: ByteArray)           // 16바이트
public class RequestUuid(bytes: ByteArray)              // 16바이트
public class Epoch(bytes: ByteArray)                    // 16바이트
```

`Vin`·`LocalName`은 `value class`가 아닌 일반 `class`다(value class는 Kotlin/Native ObjC 헤더에서 기반 타입으로 지워져 `export(:domain)`으로 Swift에 타입으로 남지 않는다).

**명령 매개변수 enum** (M5 PR A, `dev.mirolab.teslable.model`, Go 상수와 같은 순서)

```kotlin
public enum class SeatPosition { UNKNOWN, FRONT_LEFT, FRONT_RIGHT, SECOND_ROW_LEFT, SECOND_ROW_LEFT_BACK, SECOND_ROW_CENTER,
                                 SECOND_ROW_RIGHT, SECOND_ROW_RIGHT_BACK, THIRD_ROW_LEFT, THIRD_ROW_RIGHT }   // Go SeatPosition. _BACK = 등받이
public enum class SeatClimateLevel { OFF, LOW, MED, HIGH }          // Go Level. 히터는 단계마다 Void 멤버, 쿨러는 Go처럼 level + 1(OFF 1 … HIGH 4)
public enum class ClimateKeeperMode { OFF, ON, DOG, CAMP }          // Go ClimateKeeperMode
public enum class ChargingPolicy { OFF, ALL_DAYS, WEEKDAYS }        // Go ChargingPolicy. OFF는 하위 메시지를 보내지 않는다
public enum class CabinOverheatProtectionTemperature { UNSPECIFIED, LOW, MEDIUM, HIGH }   // ClimateState.CopActivationTemp 0~3(Go는 Level 캐스트, §12)
```

와이어 값은 `:application` 빌더가 명시적 `when`으로 대응한다(선언 순서를 와이어 값으로 쓰지 않는다). 일정 입력은 Wire 생성 타입 `ChargeSchedule`·`PreconditionSchedule`(`com.tesla.generated.carserver.common`)을 그대로 받는다(ADR-0002 개정 2026-11-08).

**프로토콜 코어** (Go 대응은 §1.3)

```kotlin
public class Metadata { fun add(tag: Tag, value: ByteArray?): Metadata; fun addUint32(tag, value: UInt); fun serialize(message: ByteArray = EMPTY): ByteArray }
public object SessionKeys { fun deriveK(sharedX: ByteArray, crypto: CryptoPrimitives): ByteArray /* SHA1(x)[:16] */; fun subkey(k, label) }
public class Session(k: ByteArray, val localPublic: PublicKeyBytes, val vehiclePublic: PublicKeyBytes) : AutoCloseable  // K 보관, close()에서 0으로 덮음
public class Signer private constructor(session, vin: Vin, epoch, counter, clockTime, crypto, random, timeSource, age = Duration.ZERO) : AutoCloseable {
    // signer.go 1:1. 시계는 kotlin.time.TimeSource 주입(M0 Reassembler와 동일), 벽시계 없음
    public val vin: Vin; public val vehiclePublicKey: PublicKeyBytes; public val localPublicKey: PublicKeyBytes
    public val counter: UInt; public val epoch: ByteArray
    public fun timestamp(): UInt                                                          // Go timestamp(): 차량 시계 기준 현재 초
    public fun updateSessionInfo(info: SessionInfo): SignerResult<Unit>
    public fun updateSignedSessionInfo(challenge: ByteArray, encodedInfo: ByteArray, tag: ByteArray): SignerResult<Unit>
    public fun exportSessionInfo(): ByteArray
    public fun encrypt(message: RoutableMessage, expiresIn: Duration): SignerResult<RoutableMessage>       // counter++, 롤오버 검사, nonce = random(12)
    public fun decrypt(message: RoutableMessage, requestHash: ByteArray): SignerResult<DecryptedResponse>  // DecryptedResponse(평문 message, counter)
    override fun close()                                                                  // 세션 키를 0으로 덮음. 이후 encrypt/decrypt/updateSignedSessionInfo는 IllegalStateException
    public companion object {
        public suspend fun create(privateKey, vin, info: SessionInfo, crypto, random, timeSource = TimeSource.Monotonic): SignerResult<Signer>
        public suspend fun createAuthenticated(privateKey, vin, challenge, encodedInfo, tag, crypto, random, timeSource = TimeSource.Monotonic): SignerResult<Signer>
        public suspend fun importSessionInfo(privateKey, vin, encodedInfo, age: Duration, crypto, random, timeSource = TimeSource.Monotonic): SignerResult<Signer>
    }
}
public sealed interface SignerResult<out T> {             // Go authentication.Error
    public data class Ok<T>(val value: T) : SignerResult<T>
    public data class Fault(val fault: MessageFault_E, val detail: String) : SignerResult<Nothing>
}
public object RequestHash { fun of(message: RoutableMessage): ByteArray? }   // peer.go RequestID
public class SlidingWindow(size = 32) { fun update(counter: UInt): Boolean }
public object Framer { fun frame(message: ByteArray, blockLength: Int): List<ByteArray> }
public class Reassembler(timeSource: TimeSource = TimeSource.Monotonic, rxTimeout = 1.seconds, maxMessageSize = 1024) { fun push(chunk): List<ByteArray>; fun reset() }
public object ResponseClassifier { fun protocolError(msg: RoutableMessage): VehicleError? /* GetError */ }   // shouldRetry는 VehicleError.shouldRetry() 확장으로 옮김
```

`Session`의 `NONCE_SIZE`는 공개(호출자가 매 호출마다 새 nonce를 만들어 넘긴다, ADR-0008), `TAG_SIZE`는 비공개다(태그 길이는 와이어 입력 검증의 내부 규칙이지 호출자가 다룰 값이 아니다).

**결과와 에러** (D20)

```kotlin
public sealed interface VehicleResult<out T> {
    public data class Success<T>(val value: T) : VehicleResult<T>
    public data class Uncertain(val error: VehicleError) : VehicleResult<Nothing>   // MayHaveSucceeded == true
    public data class Failure(val error: VehicleError) : VehicleResult<Nothing>
}
public sealed interface VehicleError {                   // §6 전체 계층
    public val message: String; public val mayHaveSucceeded: Boolean; public val temporary: Boolean
}
```

**포트**

```kotlin
public enum class AuthMethod { NONE, GCM }                // connector.AuthMethod (HMAC 인가는 없음, D6)
public sealed interface TransportState {                  // Connected / Disconnected(reason)
    public data object Connected : TransportState
    public data class Disconnected(val reason: VehicleError.TransportError?) : TransportState
}
public interface Transport {                              // connector.Connector
    public val vin: Vin
    public val incoming: Flow<ByteArray>                  // 재조립된 메시지 단위. 연결 직후부터 버퍼링(Channel(64)) — 구독 전 도착분도 넘긴다
    public val state: StateFlow<TransportState>           // Connected / Disconnected(reason)
    public val retryInterval: Duration                    // BLE 1s
    public val allowedLatency: Duration                   // BLE 4s
    public val scanObservation: ConnectScanObservation? get() = null  // FR-038. 이 링크를 연 광고에 대해 연결 호출이 본 값. 원본에 없음
    public suspend fun send(message: ByteArray): VehicleResult<Unit>  // 값으로(ADR-0006). Uncertain = 차량이 받았을 수 있음
    @InternalTeslableApi public suspend fun send(message: ByteArray, onWriteInvoked: () -> Unit): VehicleResult<Unit>
        // D29 2026-11-07: 첫 플랫폼 쓰기를 부르기 직전에 onWriteInvoked 한 번(쓰기 전에 끝나면 부르지 않음). 기본 구현은 진입 즉시 부르고 send(message)
    public suspend fun close()                            // 멱등
}
public data class ConnectScanObservation(val hitAfterMillis: Long, val rssi: Int?, val openAttempt: Int)   // FR-038. 광고 이름·기기 식별자 없음(FR-112). Long은 Swift용(non-null Duration은 내부 표현 그대로 Int64)
public interface TransportFactory {
    public fun scan(localName: LocalName): Flow<ScanEvent>   // Found(VehicleAdvertisement(localName, identifier, rssi, isConnectable?)) | Failed(TransportError) — 오류도 값(설계 구체화 1)
    public suspend fun connect(vin: Vin, target: VehicleAdvertisement?, options: ConnectOptions): VehicleResult<Transport>
}
public interface EcdhPrivateKey { public val publicKey: PublicKeyBytes; public suspend fun sharedX(peer: PublicKeyBytes): ByteArray /* 32B */ }
public interface VehicleKey : EcdhPrivateKey { public val alias: String; public val protection: KeyProtection /* SECURE_ENCLAVE, STRONGBOX, TEE, SOFTWARE */ }
public interface VehicleKeyStore {                        // 실패는 값(설계 구체화 8)
    suspend fun getOrCreate(alias: String = DEFAULT_ALIAS, policy: KeyPolicy = PREFER_HARDWARE): VehicleResult<VehicleKey>
    suspend fun get(alias: String = DEFAULT_ALIAS): VehicleResult<VehicleKey?>
    suspend fun delete(alias: String = DEFAULT_ALIAS): VehicleResult<Unit>
}
public interface CryptoPrimitives { fun sha1(d); fun sha256(d); fun hmacSha256(key, d); fun aesGcmEncrypt(key, nonce, plaintext, aad): AesGcmOutput; fun aesGcmDecrypt(...): ByteArray?; fun constantTimeEquals(a, b): Boolean }
public interface RandomSource { fun nextBytes(n: Int): ByteArray }
// 시계: kotlin.time.TimeSource를 주입한다(Reassembler, Signer, TestVerifier). 벽시계는 세션 캐시(:adapter-storage)의
// createdAt에서만 쓰고 age: Duration으로 변환해 넘긴다. age가 음수면(벽시계가 뒤로 감 — Go에서는 timeZero가 더 나중이 된다) Signer.importSessionInfo가
// 0으로 본다(런타임 조건이므로 예외 없음, ADR-0006).
public class KeyId(bytes: ByteArray /* 20 */) {           // SHA1(공개키 65B) = 세션 캐시 소유자(D26)
    public companion object { public fun of(publicKey: PublicKeyBytes, crypto: CryptoPrimitives): KeyId }
}
public class SessionSnapshot(public val domain: Domain, sessionInfo: ByteArray)                   // 내보내기(저장 시각 없음). Go session.export()
public class CachedSession(public val domain: Domain, sessionInfo: ByteArray, public val age: Duration)  // 불러오기(age = now − createdAt, 음수 가능)
public object SessionCacheCodec {                          // 세션 캐시 바이너리 형식 v1(§7.1). :domain 순수 Kotlin, Go JSON과 호환 없음(D26)
    public const val VERSION: Int = 1
    public fun encode(keyId: KeyId, entries: List<Entry>): ByteArray
    public fun decode(bytes: ByteArray, expectedKeyId: KeyId): List<Entry>?   // 매직·버전·keyId 불일치·잘림·꼬리 바이트면 null
}
public interface SessionCache {                             // pkg/cache (자체 형식 v1, D26)
    public suspend fun load(vin: Vin, keyId: KeyId): List<CachedSession>
    public suspend fun store(vin: Vin, keyId: KeyId, entries: List<SessionSnapshot>)
    public suspend fun clear(vin: Vin)
}
public enum class LogLevel { DEBUG, INFO, WARN, ERROR }     // Go internal/log의 Error/Warning/Info/Debug
public fun interface TeslaLogger {                           // 기본 NoOp
    public fun log(level: LogLevel, tag: String, message: () -> String)
    public companion object { public val NoOp: TeslaLogger }
}
```

`CryptoPrimitives`의 `aesGcmEncrypt`는 nonce를 **인자로 받는다**(테스트 벡터 고정용). 운영 코드는 항상 `RandomSource`에서 12바이트를 새로 뽑아 넘긴다. 이 설계는 Go `NativeSession.Encrypt`(내부에서 nonce 생성)와 다르지만 결과 바이트는 같다(ADR-0008에 기록).

`domain/protocol/UnknownFields.kt`의 `ByteString.unknownVarint(tag)`는 `@InternalTeslableApi`로 공개되어 `:application`(`VcsecResponses`)이 Wire `unknownFields`에서 등록되지 않은 varint 값(예: `whitelistOperationInformation`의 새 코드)을 되찾는 데 쓴다. 같은 `@InternalTeslableApi`로 공개된 `ProtoAdapter<M>.decodeOrNull(bytes)`(`WireDecoding.kt`)는 `IOException`뿐 아니라 Wire가 손상된 입력에 던지는 `IllegalStateException`·`IllegalArgumentException`도 잡아 `null`(값)로 돌려주며, `Dispatcher.process`·`VcsecResponses.interpret`·`InfotainmentResponses.interpret`가 모두 이 함수로 응답 바이트를 디코딩한다.

### 2.2 `:application` — 유스케이스

| 구성 요소 | 책임 | Go 대응 |
|---|---|---|
| `Dispatcher` | `Transport.incoming`을 단일 수신 코루틴에서 소비해 `RoutableMessage`로 파싱 → `PendingRequest` 매칭 → 세션정보 갱신 → 복호화 → 핸들러 채널 전달. `start`/`stop`/`close`로 수신 코루틴 생애주기 관리, `send`(인가+전송+재시도)·`requestSessionInfo`·`exportSessions`·`loadSessions`, `maxLatency`. 평문 브로드캐스트 흐름 `plainBroadcasts: SharedFlow<ByteArray>`(FR-035, 원본에 없음 — §3.3, §12) | `dispatcher.go` `New`, `Start`, `Stop`, `Send`, `RequestSessionInfo`, `Cache`, `LoadCache`, `listen`, `process`, `checkForSessionUpdate`, `decrypt` |
| `SessionState` (도메인별) | `Signer` 보유. `Mutex`(임계 구역은 `Signer` 호출뿐) + `CompletableDeferred<Unit>`(`ready`). `processHello`(첫 호출은 `Signer.createAuthenticated`)·`authorize`·`decrypt`·`export`·`loadFromCache` | `session.go` |
| `PendingRequest` | `(address, uuid?, domain)` 키, `Channel<RoutableMessage>(10)`, `SlidingWindow`(`antiReplay`), `requestHash`. `close()`는 suspend하지 않고 플래그 + 채널 닫기만(취소 중에도 안전); 맵에서 지우는 것은 `Dispatcher`가 `register`/`lookup` 때 지연 수행. `hadFailedWrite`(내부): 쓰기를 부른 뒤 재시도할 오류로 실패해 같은 바이트를 다시 보낸 요청(2026-11-08, 원본에 없음) | `receiver.go` |
| `HandshakeFlow` | `startSession(domain)`: 세션 준비(`ready`)·응답·재전송 간격(`select`) 중 먼저 오는 것을 처리, 캐시 복원 세션은 즉시 성공. `startSessions(domains)`: 도메인마다 병렬, 첫 실패에 나머지 취소 | `StartSession`, `tryStartSession`, `StartSessions` |
| `SendWithRetry` | 응답 하나를 기다리는 명령(Infotainment, 세션정보 등). `shouldRetry()` 오류면 `retryInterval` 후 새 counter·nonce로 재인가해 재전송. 시간 초과는 요청의 첫 BLE 쓰기를 부른 뒤면(쓰기가 끝나지 않았거나 전송 재시도 중이어도) `Uncertain(Timeout(afterSend=true))`, 그 전·재시도 대기 중이면 `Failure(Timeout(afterSend=false))`(D29, 2026-11-07 개정). 쓰기를 부른 뒤 실패해 같은 바이트를 다시 보낸 요청은 재시도할 오류·프로토콜 계층 거부로 새 사본을 보내지 않는다(`awaitOutcome`, 2026-11-08 개정). `query`(내부)는 반복해도 안전한 조회용으로 이 규칙에서 빠진다(`getState`) | `vehicle.go` `Send`, `trySend` |
| `VcsecCommands` | 페이로드를 VCSEC로 보내고 `VcsecResponses.readUntil`로 종료까지 읽는다. 한 연결의 VCSEC 명령은 인스턴스 안 `Mutex`로 직렬화(FR-049) — 생성자가 `internal`이라 `VehicleSession`이 연결마다 정확히 하나만 만든다. `execute`는 명령으로 다룬다: 쓰기를 부른 뒤 실패해 같은 바이트를 다시 보낸 요청은 `awaitOutcome`으로 결과를 정하지 않는 응답을 건너뛰고 새 사본을 보내지 않는다. `query`(내부)는 반복해도 안전한 정보 요청용(`VehicleInfoQueries`)으로 이 규칙에서 빠진다(2026-11-08, §6) | `vcsec.go` `getVCSECResult` |
| `VcsecResponses` | `interpret`(Go `unmarshalVCSECResponse`): 프로토콜 오류 → payload 종류 → 파싱 → `nominalError` → `commandStatus` 순 해석. `readUntil`(Go `readUntil`). `TerminalTest` 3종: `FIRST_MESSAGE`, `COMMAND_STATUS_ABSENT`, `WHITELIST_OPERATION_COMPLETE` | `vcsec.go` `unmarshalVCSECResponse`, `readUntil`, `isWhitelistOperationComplete` |
| `InfotainmentCommands` | `Action`을 Infotainment에 GCM으로 보내고 단일 응답을 `InfotainmentResponses.interpret`로 해석. `execute`는 `SendWithRetry.send`(명령), `getState`는 `SendWithRetry.query`(반복해도 안전한 조회, 2026-11-08 §6)로 보낸다. 명령 메서드 51개(M5: 공조·충전 31개는 PR A, FR-052·FR-060~083; 차체·보안·미디어·소프트웨어 업데이트 19개와 `ping`은 PR B, FR-034·FR-050·051·053·FR-084·085·FR-090~092)는 internal 빌더 `ClimateActions`·`ChargeActions`·`VehicleControlActions`·`SecurityActions`·`MediaActions`·`SoftwareUpdateActions`(Go `climate.go`·`charge.go`·`actions.go`·`security.go`·`infotainment.go`의 `VehicleAction` 조립과 1:1)가 만든 `VehicleAction`을 `Action`에 담아 `execute`로 보내고 성공 응답의 내용은 버린다(`Success(Unit)`, Go `executeCarServerAction`). `ping`은 `Ping{ping_id = 1}`을 같은 명령 경로로 보내고 응답의 `Ping`을 보지 않는다(Go `Ping`). 로컬 검증(좌석 쿨러 좌석, 출발 시각, 발렛 PIN 네 자리 ASCII 숫자, 볼륨 0..10과 NaN)에 실패하면 보내기 전에 `Failure(InvalidArgument)`이고, PIN은 오류 문구와 로그에 넣지 않는다. `disableValetMode`는 사유가 "already off"로 끝나는 `InfotainmentRejected`를 `Success`로 바꾼다(Go `SetValetMode`, 범위는 §12) | `infotainment.go` `executeCarServerAction`, `Ping`, 미디어·소프트웨어 업데이트, `climate.go`, `charge.go`, `actions.go`, `security.go`(INFO 부분) |
| `InfotainmentResponses` | `interpret`(Go `getCarServerResponse`): 파싱 실패 → `BadResponse(mayHaveSucceeded=true)`; `actionStatus.result == ERROR` → `InfotainmentRejected`; 그 외(모르는 값 포함)는 성공 | `infotainment.go` `getCarServerResponse` |
| `SessionCacheSync` | `load(dispatcher)`: `SessionCache.load` → `Dispatcher.loadSessions`. `store(dispatcher)`: 내보내기(`exportForCache`, counter는 확정한 예약보다 낮지 않다) → `SessionCache.store` → 쓴 항목의 예약 확정(세션이 없으면 빈 목록도 저장). 저장 시점은 핸드셰이크 완료·`disconnect()`·세션정보 갱신(`SessionEvent.Updated`, M3)이다(§3.4/§7.1). `reserve(dispatcher, domain)`(internal, H17, ADR-0016): 인증 요청이 캐시가 덮지 않는 counter를 쓰기 전에 그 도메인만 counter + 16으로 늘려 쓴다(이미 덮였으면 쓰지 않음, §7.1). 오래된 캐시 제외의 결정 수단은 동기 플래그 `SessionState.isReportedStale`(이벤트 발행 전에 설정)이고 `Dispatcher.exportSessions`와 캐시용 내보내기(`exportForCache`)가 그 세션을 건너뛴다. `markStale(domain)`·`StaleCache` 이벤트는 더 이른 재저장을 일으킬 뿐이며(이후 `store`도 그 도메인을 뺀다), 이벤트 저장 실패는 WARN 로그만 남기고 전파하지 않는다 | `NewVehicle`(캐시 로드), `UpdateCachedSessions` |
| `VehicleSession` | `connect()`(캐시 복원 + 수신 시작), `startSession(domains, timeout)`(재시도 + 성공 시 캐시 저장), `disconnect()`(캐시 저장 1회 + `Dispatcher.close`). `handshake`/`send`/`vcsec`/`infotainment`를 조립해 들고 있다 | `vehicle.go` `NewVehicle`, `Connect`, `StartSession`, `Disconnect` |
| `CommandTimeouts` | `commandTimeout`(5s)·`commandLifetime`(5s, `expires_at`)·`handshakeTimeout`(20s). M3 `TeslaBleConfig`가 채운다 | `tesla-control` 플래그 기본값 |
| `KeyManagement`(M4) | `keySummary`, `keyInfoBySlot`, `listKeys`(슬롯 순회), `addKey`, `removeKey`, `sessionInfo(publicKey, domain)` | `security.go`, `vehicle.go` `SessionInfo` |
| `VcsecBroadcasts` | 원본에 없음(FR-035). `events(frame)`: `plainBroadcasts`의 프레임 하나 → `List<VehicleEvent>`. 같은 게이트를 다시 확인하고, `vehicleStatus`(1)는 `VcsecInfoMapping.status`로 `Status`, `authenticationRequest`(3)는 `AuthenticationRequest`, 둘 다 없거나 디코딩 실패면 `Unrecognized`. 1과 3은 같은 oneof라 바이트를 따로 모아 디코딩한다. `unknownFields`는 `FromVCSECMessage`에서 시작하는 경로 문자열. 복호화하지 않는다. `:sdk`가 쓰도록 공개(`:application`은 공개 SDK 표면이 아니다) | (없음 — Go는 브로드캐스트를 버린다) |
| `Pairing`(M4) | `ToVCSECMessage{PRESENT_KEY}` 직접 전송(RoutableMessage 아님) + 원시 프레임 구독으로 `FromVCSECMessage.commandStatus` 진행 상태 방출(D28) | `SendAddKeyRequestWithRole` + 확장 |

### 2.3 `:sdk` — 공개 파사드

```kotlin
public class TeslaBle internal constructor(...) {
    public companion object {
        public fun create(platform: PlatformContext, config: TeslaBleConfig = TeslaBleConfig()): TeslaBle
        //  Android: PlatformContext(context: Context)  /  iOS: PlatformContext()
    }
    public val keys: VehicleKeyStore
    public fun scan(vin: Vin): Flow<ScanEvent>                                       // FR-001, FR-030. ScanEvent.Found(advertisement) / Failed(error: TransportError)
    public suspend fun connect(vin: Vin, key: VehicleKey?, target: VehicleAdvertisement? = null, options: ConnectOptions = ConnectOptions()): VehicleResult<Vehicle>   // FR-002~004. target가 없으면 스캔
    public suspend fun close()                                                       // 멱등. 연결된 모든 차량을 disconnect()(취소 불가, 실패는 로그)한 뒤 백그라운드 작업 정지. 진행 중 connect는 Failure(NotConnected), 이후 scan은 Failed(Disconnected) 하나
}

public data class TeslaBleConfig(
    val logger: TeslaLogger = TeslaLogger.NoOp,
    val sessionCache: SessionCache? = null,      // null이면 플랫폼 기본 구현
    val commandTimeout: Duration = 5.seconds,    // D29
    val commandLifetime: Duration = 5.seconds,   // expires_at
    val handshakeTimeout: Duration = 20.seconds,
    val connectTimeout: Duration = 30.seconds,
    val pairingTimeout: Duration = 60.seconds,   // add-key-request 진행 이벤트를 기다리는 시간(설계 구체화 4)
) {
    public companion object {
        public fun default(logger: TeslaLogger = TeslaLogger.NoOp): TeslaBleConfig   // Swift용: 기본 인자·Duration 없이 만든다
        public fun withSeconds(logger: TeslaLogger, commandTimeoutSeconds: Double, handshakeTimeoutSeconds: Double,
                               connectTimeoutSeconds: Double, pairingTimeoutSeconds: Double): TeslaBleConfig   // Swift용: 초 단위, 모든 인자 필수
    }
}

// Vin.parseOrNull(value: String): Vin?  — 형식 오류를 예외 없이 null로(Swift 친화)
// DebugLogger(): TeslaLogger  — expect/actual. Android Logcat, iOS 통합 로그, JVM java.util.logging. 개발용, 릴리스 빌드에는 쓰지 않는다

public interface Vehicle {
    public val vin: Vin
    public val hasKey: Boolean
    public val connection: StateFlow<TransportState>                                // Connected / Disconnected(reason). 링크 손실 뒤에도 disconnect()를 불러야 세션 키·스코프가 풀린다
    public val sessions: StateFlow<Map<VehicleDomain, SessionStatus>>               // None / Handshaking / Ready(fromCache)
    public val events: Flow<VehicleEvent>                                           // FR-035. 평문 VCSEC 브로드캐스트. 연결마다 hot, replay 0, 링크 손실·disconnect()에서 정상 완료
    public val scanObservation: ConnectScanObservation? get() = null                // FR-038. 연결 하나의 고정값, disconnect() 뒤에도 읽는다. null = 이 호출에 그 광고의 관찰값이 없음

    public suspend fun startSession(domains: Set<VehicleDomain> = VehicleDomain.ALL, timeout: Duration? = null): VehicleResult<Unit>   // FR-012
    public suspend fun sessionInfo(publicKey: PublicKeyBytes, domain: VehicleDomain, timeout: Duration? = null): VehicleResult<SessionInfoSummary>  // FR-024
    public suspend fun disconnect()

    // 키 (FR-022~027) — M4까지 구현됨(listKeys·keySummary는 인증 없음, addKey·removeKey는 VCSEC GCM)
    public fun addKeyRequest(publicKey: PublicKeyBytes, role: KeyRole = KeyRole.OWNER, formFactor: KeyFormFactor = platformKeyFormFactor(), timeout: Duration? = null): Flow<PairingEvent>   // null이면 pairingTimeout
    public suspend fun listKeys(timeout: Duration? = null): VehicleResult<List<WhitelistEntry>>
    public suspend fun keySummary(...): VehicleResult<WhitelistSummary>
    public suspend fun addKey(publicKey: PublicKeyBytes, role: KeyRole = KeyRole.OWNER, formFactor: KeyFormFactor = platformKeyFormFactor(), timeout: Duration? = null): VehicleResult<Unit>
    public suspend fun removeKey(publicKey: PublicKeyBytes, timeout: Duration? = null): VehicleResult<Unit>

    // 조회 (FR-031~034) — vehicleStatus는 M3(인증 없음), getState는 M5의 나머지보다 먼저 구현됨(#115), ping은 M5 PR B
    public suspend fun vehicleStatus(...): VehicleResult<VehicleStatus>              // 수기 값 객체
    public suspend fun getState(category: StateCategory, timeout: Duration? = null): VehicleResult<VehicleData>   // Wire 생성 타입 그대로
    public suspend fun ping(timeout: Duration? = null): VehicleResult<Unit>          // Ping{ping_id = 1}을 명령 경로로, 응답 내용은 보지 않음

    // VCSEC 제어 (FR-040~047, M4): lock, unlock, wakeUp, remoteDrive, autoSecureVehicle, openTrunk, actuateTrunk, closeTrunk,
    // openFrunk, openTonneau, closeTonneau, stopTonneau — 모두 suspend + VehicleResult<Unit>
    public suspend fun lock(timeout: Duration? = null): VehicleResult<Unit>
    // Infotainment 공조 (FR-060~069, M5 PR A) — 모두 suspend + VehicleResult<Unit>, 마지막 인자 timeout: Duration? = null
    public suspend fun climateOn(timeout: Duration? = null): VehicleResult<Unit>                                   // climateOff도 같은 모양
    public suspend fun setSeatHeater(levels: Map<SeatPosition, SeatClimateLevel>, timeout: Duration? = null): VehicleResult<Unit>
    public suspend fun setClimateTemp(driverCelsius: Float, passengerCelsius: Float, timeout: Duration? = null): VehicleResult<Unit>
    public suspend fun setSeatCooler(level: SeatClimateLevel, seat: SeatPosition, timeout: Duration? = null): VehicleResult<Unit>   // 앞좌석만
    // setSteeringWheelHeater(enabled), autoSeatAndClimate(seats: List<SeatPosition>, enabled), setPreconditioningMax(enabled, manualOverride),
    // setClimateKeeperMode(mode: ClimateKeeperMode, manualOverride), setBioweaponDefenseMode(enabled, manualOverride),
    // setCabinOverheatProtection(enabled, fanOnly), setCabinOverheatProtectionTemperature(temperature: CabinOverheatProtectionTemperature)

    // Infotainment 충전·전원 (FR-052, FR-070~083, M5 PR A) — 같은 모양
    public suspend fun scheduleDeparture(departAtMinutes: Int, offPeakEndMinutes: Int, preconditioning: ChargingPolicy, offPeak: ChargingPolicy,
                                         timeout: Duration? = null): VehicleResult<Unit>                           // 출발 시각 0..1440분
    public suspend fun addChargeSchedule(schedule: ChargeSchedule, timeout: Duration? = null): VehicleResult<Unit>  // Wire 생성 타입(ADR-0002 개정 2026-11-08)
    public suspend fun addPreconditionSchedule(schedule: PreconditionSchedule, timeout: Duration? = null): VehicleResult<Unit>
    // chargeStart(), chargeStop(), setChargeLimit(percent: Int), setChargingAmps(amps: Int), chargeStandardRange(), chargeMaxRange(),
    // scheduleCharging(enabled, minutesAfterMidnight: Int), clearScheduledDeparture(), setLowPowerMode(enabled), setKeepAccessoryPowerMode(enabled),
    // removeChargeSchedule(id: Long), batchRemoveChargeSchedules(home, work, other), removePreconditionSchedule(id: Long),
    // batchRemovePreconditionSchedules(home, work, other), openChargePort(), closeChargePort()

    // Infotainment 차체·보안·미디어·소프트웨어 업데이트 (FR-050·051·053, FR-084·085, FR-090~092, M5 PR B) — 같은 모양
    public suspend fun setSunroof(level: Int, timeout: Duration? = null): VehicleResult<Unit>                      // 절대 위치(absolute_level), 검사 없음(Go 그대로)
    public suspend fun enableValetMode(pin: String, timeout: Duration? = null): VehicleResult<Unit>                // 네 자리 ASCII 숫자, 오류·로그에 PIN 없음
    public suspend fun disableValetMode(timeout: Duration? = null): VehicleResult<Unit>                            // "already off" 거절 → Success(§12)
    public suspend fun setVolume(volume: Float, timeout: Duration? = null): VehicleResult<Unit>                    // 0..10, NaN 거부(§12)
    public suspend fun scheduleSoftwareUpdate(delaySeconds: Int, timeout: Duration? = null): VehicleResult<Unit>   // offset_sec, 검사 없음(Go 그대로)
    // ventWindows(), closeWindows(), honkHorn(), flashLights(), setSentryMode(enabled), resetValetPin(), volumeUp(), volumeDown(),
    // mediaNextTrack(), mediaPreviousTrack(), mediaNextFavorite(), mediaPreviousFavorite(), toggleMediaPlayback(), cancelSoftwareUpdate()
}

// expect fun platformKeyFormFactor(): KeyFormFactor  — Android ANDROID_DEVICE, iOS IOS_DEVICE, JVM CLOUD_KEY(테스트·실험용). FR-022
```

- 모든 `timeout: Duration? = null`은 `TeslaBleConfig.commandTimeout`을 기본으로 쓴다.
- **구현 범위(M4와 앞당긴 항목):** `Vehicle`에는 `vin`, `hasKey`, `connection`, `sessions`, `startSession`, `disconnect`, `vehicleStatus`, `keySummary`, `listKeys`(M3)와 `sessionInfo`, `addKeyRequest`, `addKey`, `removeKey`, VCSEC 제어 12종(M4), `events`(#91, FR-035), `getState`(M5의 나머지보다 먼저, FR-033, #115), Infotainment 명령 51종(M5: 공조·충전 31종은 PR A, FR-052·FR-060~083; 차체·보안·미디어·소프트웨어 업데이트 19종과 `ping`은 PR B, FR-034·FR-050·051·053·FR-084·085·FR-090~092)이 있다. M5 PR B로 위 코드 블록의 메서드는 모두 생겼다.
- **Infotainment 명령(M5):** `DefaultVehicle`은 VCSEC 명령과 같은 모양으로 `session.infotainment.<명령>(…, timeout ?: config.commandTimeout).reconciling(VehicleDomain.INFOTAINMENT)`를 부른다. 세션을 시작하거나 차를 깨우지 않는다(세션이 없으면 `NoSession`, 잠든 Infotainment는 `Uncertain(Timeout(afterSend = true))`). 로컬 검증은 Go에 있는 것만(좌석 쿨러 좌석, 출발 시각 0..1440분, 발렛 PIN 네 자리 ASCII 숫자, 볼륨 0..10) 하며 세션 확인보다 먼저다. 볼륨은 Go와 달리 NaN도 거부하고, PIN은 오류 문구와 로그에 넣지 않는다(§12). `disableValetMode`는 Go처럼 "already off" 거절을 `Success`로 본다(범위는 §12). `toggleMediaPlayback`은 토글이라 `Uncertain`이면 다시 보내지 않고 `getState(MEDIA)`로 확인하라고 문서화한다(FR-091, NFR-007). Swift는 모든 인자를 넘기고, 좌석 히터는 Swift 딕셔너리를 그대로 받으며, 일정은 Wire 전체 생성자 + `unknownFields`로 만든다. `level`·`delaySeconds`는 `Int32`, `volume`은 `Float`, `pin`은 `String`으로 보인다(`{{LIB_DOCS_DIR}}17-lib-platform-notes.md`).
- **브로드캐스트 이벤트(FR-035):** `events`는 `Dispatcher.plainBroadcasts`(`DefaultVehicle` 생성자 인자 `broadcasts`로 받는다)를 `VcsecBroadcasts.events`로 바꿔 낸다. 모델은 `:domain`의 `VehicleEvent`(sealed: `Status(status)`, `AuthenticationRequest(requestedLevel, reasons)`, `Unrecognized`; 공통 `raw`(받은 `RoutableMessage` 프레임 전체, 읽을 때마다 사본, VIN 마스킹 없음)·`unknownFields`(경로 문자열))와 `AuthenticationLevel`, `AuthenticationReason`. 수집할 때마다 구독 하나(`channelFlow` 안에서 `UNDISPATCHED`로 구독, replay 0). 끝 신호는 `combine(connection, closed)`: `connection`이 `Disconnected`(이유 무관)이거나 `disconnect()`가 `closed`를 세우면, 먼저 온 쪽에서 구독만 취소하고 채널을 닫아 **정상 완료**한다(앱의 수집 코루틴은 취소되지 않는다). 이미 끝난 연결에서 수집하면 바로 끝난다. 그 순간 넘겨주지 못한 프레임은 버려질 수 있다. 버퍼는 `RENDEZVOUS`라 느린 수집자를 위한 버퍼는 디스패처의 64개 하나뿐이다. 재연결 판단은 `connection`으로 한다(아래 링크 손실 규칙 그대로).
- **세션 표시:** `sessions`는 사건만 따르지 않고 `VehicleSession.isReady(domain)`을 원천으로 한다. 세션 사건(`Updated`/`StaleCache`)은 신호일 뿐이라 그 도메인을 다시 맞추고, 명령이 `NoSession`으로 끝나도 다시 맞춘다(사건이 유실돼도 회복). 핸드셰이크 중(`Handshaking`)이거나 `disconnect()` 뒤에는 건드리지 않는다. 이 연결의 키로 한 `sessionInfo`가 세션을 만들면 `Ready(fromCache = false)`로 보이고, 다른 차량 키로 저장된 오래된 캐시는 첫 명령이 `NoSession`으로 끝난 뒤 `None`으로 바뀐다.
- **링크 손실:** BLE 링크가 끊기면 전송은 수신 흐름을 닫고 `connection`을 `Disconnected`로 바꾸며(M3에서 전송 자원은 풀린다), 진행 중이던 명령은 `Uncertain`/`NotConnected`로 끝난다. 세션 키와 스코프는 앱이 `Vehicle.disconnect()`를 불러야 풀린다. `connect`가 늦게 실패하거나 취소돼도 전송과 스코프를 풀고 다시 던진다.
- `Vehicle`은 연결 하나에 객체 하나다. `disconnect()` 뒤 명령은 `Failure(NotConnected)`이고 세션 캐시는 유지된다(설계 구체화 13).
- `PairingEvent`: `Sent`, `WaitingForTap`, `Accepted`, `Rejected(VehicleError)`, `Unknown(raw)`, `Failed(VehicleError)`, `TimedOut`(끝 이벤트는 `isTerminal`). 실차에서 응답 형식이 확인되기 전까지 `Unknown`을 통해 원시 바이트를 노출한다(M4 실차 검증 항목).
- `VehicleStatus`, `WhitelistEntry`, `WhitelistSummary`, `SessionInfoSummary`, `VehicleAdvertisement`는 **수기 값 객체**다(작고 안정적). `VehicleData`(GetState 12 카테고리, 200여 필드)와 그 하위 타입은 **Wire 생성 타입을 그대로 노출**한다(FR-033). 이유: 필드가 많고 펌웨어에 따라 늘어나며, 래핑하면 손실·지연이 생긴다. `VehicleData`는 Teslemetry 스냅샷에서 생성되므로 `TESLEMETRY-EXT` 필드도 공개 타입에 함께 드러나지만, 라이브러리는 이 필드를 요청하거나 해석하지 않고 지원을 보장하지 않는다(ADR-0002 개정 2026-11-01). 생성 타입은 `@TeslableGenerated` 문서 주석으로 표시하고 `apiDump`에 포함한다.
- iOS: SKIE가 `suspend` → `async throws`, `Flow` → `AsyncSequence`로 바꾸고, `sealed`는 `onEnum(of:)`로 Swift `switch`에서 다룬다. `VehicleResult`는 Swift에서 `switch onEnum(of: result) { case .success(let s): ... case .uncertain(let u): ... case .failure(let f): ... }`(실제 코드는 `samples/ios/Sources/SampleModel.swift`).
- **Android 공개 API와 `apiCheck`:** `androidVehicleKeyStore`, `androidSessionCache`, `androidBleAvailability`는 공개 함수지만, 어느 모듈에도 Android용 BCV 덤프가 없어 `apiCheck`가 다루지 않는다. Android 변형의 공개 API 호환성 검사는 보류(deferred)한다.

#### 조회 진단 및 압축 설계 (FR-106·107, #177)

FR-106의 공개 진입점은 `StateQueries.read(vehicle, category, options)`다. `StateQueryReport`는 기존 결과와 시간 초과 때만 제공하는 `timeoutObservation`을 담는다. 내장 차량은 기존 조회와 재시도 경로를 공유하고, 일반 조회를 위임한 외부 구현의 타임아웃은 `Unavailable`이다. 수신 응답과 열린 시도를 대응시킨 뒤, 검증기가 태그 불일치를 식별한 경우에만 미검증 크기 오류를 집계한다. JCA는 이 판별을 제공하고 현재 iOS 프로바이더는 원인이 모호한 실패를 `OtherResponseObserved`로 처리한다.

FR-107은 `StateQueries.detectDriveCompression`으로 같은 연결의 비압축·압축 요청을 비교해 설정을 적용한다. 명시적 선택은 `setDriveCompression`, 단일 조회 재정의는 `StateQueryOptions.withDriveCompression`을 사용한다. 설정은 연결마다 새로 시작하고 이미 진행 중인 조회의 재시도에는 처음 선택한 값을 쓴다. 압축을 켠 DRIVE는 수신 플래그로 인증과 재생 검사를 거친 압축·비압축 응답에서 `CarServer.Response.vehicleData`를 반환한다. 형식 오류는 `StateQueryReport.compressionFailure`로 식별한다. 별도 `probeDrive`는 측정 메타데이터를 반환한다. [실차 근거와 검증 계획](../superpowers/plans/2026-12-13-177-drive-telemetry.md)

### 2.4 `:adapter-ble`

- 구조: `KableGattConnector`(스캔·열기; 0213 구독은 **연결 전에** 시작해 연결 중 구독 실패를 `connect()` 예외로 받는다) / `KableGattLink`(`state`가 `Disconnected`가 되면 수신을 닫아 끊김을 알린다; `disconnect()`는 `NonCancellable`이되 플랫폼 끊김 대기는 5초로 제한) / `BleTransportFactory`·`BleTransport`(Kable 없는 코어). 팩토리에 넘기는 스코프는 `SupervisorJob`을 가져야 한다.
- 스캔: `Scanner { filters { match { name = Filter.Name.Exact(localName.value) } } }.advertisements` → `VehicleAdvertisement(localName, identifier, rssi, isConnectable)`. iOS의 `isConnectable`은 `CBAdvertisementDataIsConnectable`, Android는 `ScanResult.isConnectable`(API 26+).
- 열기: `Peripheral(advertisement)` → `connect()` → 서비스 `…0211` 특성 `…0212`/`…0213` 확인 → 블록 길이 결정. 구독 방식은 ADR-0003 스파이크 결과(`DEFAULT_SUBSCRIPTION`; `ANDROID_FORCE_INDICATION`이면 구독 직후 CCCD에 `0x0200`). 블록 길이: Android `requestMtu(517)` → `min(mtu, 1024) - 3`(실패 시 20), iOS `maximumWriteValueLength(.withResponse)` → `min(len, 1021)`, JVM 20. `open`은 취소 외에는 던지지 않고 모든 실패를 `OpenResult.Failed`로 돌려준다.
- 재시도 규칙은 Go `tryToConnect`/`NewConnectionFromScanResult`와 같다: 스캔·연결·탐색·구독 실패는 재시도, 이름 불일치·connectable=false·권한 없음은 즉시 실패.
- 시간이 다 됐을 때의 오류: 실패한 시도가 있으면 그 오류(Go `lastError`). 없으면 Go는 스캔과 dial을 나누지 않고 일반 `ctx.Err()`를 돌려주지만, 여기서는 셋으로 나눈다(#140): 이 호출의 스캔이 광고를 받았으면 `ConnectFailed`, 스캔 없이 기억한 `target`을 열던 중이면 역시 `ConnectFailed`이되 차량이 아직 있는지 모르므로 `cause`가 찾았다고 말하지 않는다, 그 밖에는 `ScanTimeout`. `ScanTimeout`은 광고를 찾지 못했을 때만 쓴다. 모두 `temporary`이고 `mayHaveSucceeded`가 아니므로 재시도 판단은 같다.
- 연결 스캔 관찰(FR-038, 원본에 없음): `BleTransportFactory.connect`가 시작 시각을 잡고, 스스로 돌린 스캔의 흐름이 광고를 내는 순간(스캔을 정리하기 전) 경과 시간을 호출별 상태에 적는다. `recentHits`의 `ScanHit`은 호출 사이에 공유되므로 시간을 붙이지 않는다. 링크가 열리면 그 `ScanHit`이 이 호출의 스캔이 찾은 객체일 때만(동일성 비교) `Transport.scanObservation`을 채운다 — 기억해 둔 `target`을 스캔 없이 쓴 경우와, 재시도 사이에 앱의 `scan`이 기억을 바꾼 경우는 null이다. RSSI의 "값 없음"(CoreBluetooth 127, btleplug `Int.MIN_VALUE`)은 여기서 null로 바꾸고 `VehicleAdvertisement.rssi`는 그대로 둔다. 발견마다 `observe` 태그 DEBUG 줄 `[connect:scan-hit]`을 남겨 실패한 연결의 발견도 로그로 볼 수 있게 한다(`:adapter-ble`은 `:application`에 의존하지 않으므로 태그 문자열을 따로 둔다). 공개 형태의 논의는 #134 커밋 본문.
- `send`: `Framer.frame` → `write(txChar, chunk, WriteType.WithResponse)` 순차. 전송 중 `Mutex`. `send(message, onWriteInvoked)`는 잠금·연결 검사·프레이밍·TX 로그 뒤, 첫 `write` 바로 앞에서 `onWriteInvoked`를 한 번 부른다(사이에 중단점 없음; 이미 취소됐으면 `ensureActive`로 쓰지도 알리지도 않는다, D29 2026-11-07 개정).
- `incoming`: `observe(rxChar)` → `Reassembler.push` → 메시지 단위 `Flow`. 버퍼는 `Channel(BUFFERED=64)`; Go의 5보다 크게 잡아 드롭 가능성을 줄인다(매뉴얼 `10-porting-guide §3` 권고).

### 2.5 `:adapter-crypto`

| 플랫폼 | `CryptoPrimitives` | `VehicleKeyStore` / `EcdhPrivateKey` |
|---|---|---|
| Android (API 31+) | JCA `MessageDigest`(SHA-1/256), `Mac`(HmacSHA256), `Cipher("AES/GCM/NoPadding")`, `SecureRandom`, `MessageDigest.isEqual` | `AndroidKeyStore` EC P-256, `PURPOSE_AGREE_KEY`, `setIsStrongBoxBacked(true)` 시도 → 실패 시 TEE → 실패 시 `KeyPairGenerator("EC")` 소프트웨어 키를 `04‖X‖Y‖d`(97바이트)로 직렬화해 Keystore AES 키로 감싼 `TBK1` 파일로 앱 전용 보관(D10, 설계 구체화 10). Keystore 별칭은 `teslable.key:<alias>`/`teslable.wrap:<alias>`로 네임스페이스를 둔다. `KeyAgreement("ECDH", "AndroidKeyStore").generateSecret()` = 32바이트 X |
| iOS (16+) | CommonCrypto `CC_SHA1`, `CC_SHA256`, `CCHmac`; `SecRandomCopyBytes`; AES-GCM은 **ADR-0004** 공급자; 상수 시간 비교는 Kotlin 구현(XOR 누적) | `SecKeyCreateRandomKey` + `kSecAttrTokenIDSecureEnclave`(가능 시) → 실패 시 Keychain generic password(service `dev.mirolab.teslable.key`)에 `04‖X‖Y‖d`(97바이트)로 저장한 소프트웨어 키(설계 구체화 10). Secure Enclave 조회 자체가 실패한 경우는 "키 없음"이 아니라 오류다(덮어쓰지 않음). 새 키의 보호 등급은 `getOrCreate`의 `KeyAccessibility`(SE는 접근 제어, 소프트웨어 키는 Keychain 항목), 기존 키는 항목의 `kSecAttrAccessible`을 다시 읽는다. `errSecInteractionNotAllowed`(-25308)는 `KeyStoreError.Locked`(FR-037, ADR-0014). `SecKeyCopyKeyExchangeResult(kSecKeyAlgorithmECDHKeyExchangeStandard)` = 32바이트 X. 공개키는 `SecKeyCopyExternalRepresentation`(65바이트 X9.63) |
| 테스트 (`:testing`) | JVM: 위 JCA 구현 재사용. iOS 시뮬레이터: 위 iOS 구현 | `SoftwareEcdhKey(privateScalar)`: JVM은 JCA `ECPrivateKeySpec`, iOS는 `SecKeyCreateWithData`(kSecAttrKeyClassPrivate). `protocol.md` 클라이언트 키로 벡터 검증 |

### 2.6 `:adapter-storage`

| 플랫폼 | 구현 | 위치 |
|---|---|---|
| Android | `FileSessionCache` | `context.filesDir/teslable/sessions/<sha1(vin)>.bin` (MODE_PRIVATE) |
| iOS | `KeychainSessionCache` | Keychain generic password, service `dev.mirolab.teslable.session`, account `<sha1(vin)>`, `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` |
| 공통 | `InMemorySessionCache` | 테스트·옵트아웃용 |

포맷은 §7.1.

### 2.7 `:testing`

`FakeVehicle`(§9.3), `FakeTransport`, `FixedRandom`(시퀀스 주입), `SoftwareEcdhKey`, `ProtocolVectors`(`protocol.md` 값), `GoldenFixtures`(Kotlin 상수, D30). 시간은 클래스가 아니라 `kotlinx-coroutines-test`의 `testTimeSource`(`TestTimeSource`)를 `FakeVehicle`/`Dispatcher`에 그대로 주입해 흐른다. 이 모듈은 다른 모듈의 `commonTest`에서만 의존한다.

### 2.8 경계 강제 (Gradle)

`build-logic/` 컨벤션 플러그인이 모듈 종류별로 허용 의존성을 선언하고, 그 밖의 `project(...)` 의존이나 금지 라이브러리(`:domain`에 Kable/Android SDK)를 추가하면 `configure` 단계에서 실패시킨다. `:domain`은 Android 타깃에서도 `android.*` 임포트가 없도록 `detekt` 규칙 `ForbiddenImport`를 함께 건다. `apiCheck`(binary-compatibility-validator)는 모든 라이브러리 모듈(`:domain`, `:application`, `:adapter-*`, `:sdk`)에 적용하고, `samples/*`와 `:testing`만 제외한다(루트 `build.gradle.kts`의 `apiValidation.ignoredProjects`).

---

## 3. 시퀀스: 스캔 → 연결 → 핸드셰이크 → 명령 → 응답 매칭 → 세션 복구

### 3.1 스캔과 연결 (FR-001~005)

```
App ─ scan(vin) ──▶ KableGattConnector: Filter.Name.Exact(LocalName(vin))  ──▶ Flow<ScanEvent>
App ─ connect(vin, key) ──▶ TransportFactory.connect
        loop(재시도, Go NewConnectionFromScanResult):
          scan 첫 매치 (없으면 connectTimeout까지 대기)
          isConnectable == false → Failure(MaxConnectionsExceeded)   (재시도 없음)
          peripheral.connect → discover 0211/0212/0213 → subscribe 0213 (indication) → MTU
          실패 → 1초 후 재시도 (connectTimeout 안에서)
        Transport 준비 → Dispatcher 생성(address 16B 랜덤) → 수신 코루틴 시작
        SessionCache.load(vin, keyId) → 있으면 SessionState(ready=true, Signer.import)   (Go LoadCache)
        → VehicleResult.Success(Vehicle)
```

### 3.2 핸드셰이크 (FR-012~014)

```
Vehicle.startSession({VCSEC, INFOTAINMENT})              // VehicleSession.startSession → HandshakeFlow.startSessions
  for each domain (병렬 async, HandshakeFlow.startSessions):
    HandshakeFlow.startSession(domain):
      dispatcher.session(domain) 없으면 RequiresKey; 캐시로 ready면 즉시 성공
      loop (tryStartSession):
        pending = dispatcher.requestSessionInfo(domain)   // AuthMethod.NONE. 내부에서 dispatcher.send가 register + transport.send
        withTimeoutOrNull(retryInterval) {
          select { session.ready.onAwait()                → Ready
                   pending.onReceive()                     → Reply(msg) }
        } ?: Retry                                          // 시간이 다 되면 재시도(다음 while 반복이 새 pending으로 재전송)
        Reply(msg) → ResponseClassifier.protocolError(msg)?.let { return Failure }
                       ?: pending.keyLocked면 return Failure(KeyStoreError.Locked)   // FR-037·#96: 기기 잠금, 재전송 없음(Go에 없음)
                       ?: withTimeoutOrNull(retryInterval) { session.awaitReady() } ?: 다시 루프
  수신 측 (Dispatcher.process):
    session_info 있음 → checkForSessionUpdate(순서대로 검사, Dispatcher.kt:452-483):
      privateKey == null → 폐기(WARN "does not have a private key")
      handler.expired(maxLatency=4s) → 폐기(WARN "received more than … after request")
      tag 없거나 비었음(`ByteString.EMPTY`) → 폐기(WARN "unauthenticated session info")
      key.domain에 등록된 세션 없음 → 드롭(ERROR "unregistered domain")
      SessionState.processHello(challenge=request_uuid, info, tag):
        최초(signer == null): Signer.createAuthenticated(challenge, encodedInfo, tag) — 태그 검증 포함 → ready.complete()
        기존: updateSignedSessionInfo (공개키 일치, epoch 변경 또는 setTime<=clock_time 일 때만 갱신, counter 비롤백)
        결과 로그: Fault면 WARN, Ok면 INFO
        최초의 ECDH가 KeyLockedException(기기 잠금, #96) → WARN "Session info not applied … private key is locked",
          pending.markKeyLocked(), 응답은 그대로 전달. 그 밖의 예외는 ERROR "Session info processing failed"(최종 리뷰 I3)
  VehicleSession.startSession 성공 → SessionCacheSync.store(dispatcher)   // 핸드셰이크 완료 시 저장(§3.4/§7.1). 세션정보 갱신 시 저장은 M2에 없음
```

### 3.3 명령과 응답 (FR-010, FR-011, FR-015, FR-016, FR-048, FR-049, FR-100~101)

```
Vehicle.lock(timeout)                                          // VcsecCommands.execute(payload, GCM, COMMAND_STATUS_ABSENT)
  withAttemptTimeout(timeout) {                                 // D29: 첫 BLE 쓰기 호출 전이면 Failure(Timeout(false)), 그 뒤면 Uncertain(Timeout(true))
    serial.withLock {                                           // FR-049: 연결당 VcsecCommands 인스턴스 하나(생성자 internal)
      retryWhileRetriable(retryInterval) {                      // shouldRetry() 오류마다 새 시도(아래 attempt 전체를 다시)
        afterSend(false)
        msg = RoutableMessage(to=VCSEC, payload, flags=2)        // uuid·from_destination은 dispatcher.send가 채운다
        pending = dispatcher.send(msg, AuthMethod.GCM, commandLifetime) { afterSend(true) }.valueOr { return it }
          // dispatcher.send 내부: SessionState.authorize(ready.await(); Signer.encrypt(msg, lifetime) — counter++, AAD=SHA256(TLV), nonce=rand12) → register
          //   → transport.send(bytes, onWriteInvoked)              // 첫 link.write 직전에 onWriteInvoked → afterSend(true). 전송 재시도도 지우지 않는다
          //   쓰기를 부른 뒤 재시도할 오류로 실패하면 pending.markFailedWrite() 후 같은 바이트를 다시 쓴다(2026-11-08 개정, 원본에 없음)
        afterSend(true)                                          // 알리지 않는 전송 구현 대비
        pending.awaitOutcome(repeatSafe) {                       // 2026-11-08: 표시된 명령이면 결과를 정하지 않는 오류를 건너뛰고 같은 pending을 계속 읽는다
          readUntil(pending, done):                               //   (새 시도를 시작할 오류, 프로토콜 계층 판정 → WARN "possible duplicate"; 끝내 없으면 Uncertain(Timeout(true)))
            from = interpret(pending.receive())                  // 프로토콜 오류 → 값으로 반환(재시도는 retryWhileRetriable이 함)
              interpret: FromVCSECMessage 파싱; nominalError → Failure(VcsecRejected); commandStatus.operationStatus WAIT → Failure(Busy)
            done.check(from): Continue(다음 메시지) / Done(Success) / Fail(error)
        }
        afterSend(false)                                         // 응답 처리를 마침: 재시도할 응답 뒤 재시도 대기 중 만료는 Failure(Go vcsec.go:98-100)
      }
    }
  }
  // WAIT(Busy)는 shouldRetry() == true이므로 readUntil이 즉시 Failure(Busy)를 반환하고, retryWhileRetriable이 retryInterval 뒤
  // attempt를 처음부터 다시 부른다 — 같은 pending에서 계속 읽지 않고 새 routing_address·counter로 새 요청을 보낸다(Go와 동일).
  수신 측 (Dispatcher.process, 단일 코루틴):
    from_destination 없음 / request_uuid 길이 ≠ 0,16 / to_destination이 domain / address 길이 ≠ 16 → 드롭
      └ to_destination이 domain(TO_DOMAIN)이고 평문 브로드캐스트 게이트(from VCSEC 도메인, to BROADCAST 도메인, request_uuid·signature_data·session_info 없음) 통과
        → plainBroadcasts.tryEmit(프레임 사본)(FR-035, 원본에 없음; replay 0, 버퍼 64, 실패하면 새 프레임을 버리고 세며 1·100·200…번째에 WARN)
        → Vehicle.events(수집자마다 구독): VcsecBroadcasts.events(frame) → Status / AuthenticationRequest / Unrecognized. 드롭 판정·로그는 그대로
    key = (address, uuid if domain != VCSEC else EMPTY, domain); pending 없음 → 드롭("without registered handler", WARN)
    checkForSessionUpdate (위와 동일)
    AES_GCM_Response_data 있음 → SessionState.decrypt(msg, pending.requestHash): AAD = SHA256(TLV{9, domain, VIN, counter, flags(항상), request_hash, fault})
       → pending.antiReplay.update(counter) 실패 → 드롭(중복 응답) / 복호화 실패 → 드롭
    pending.deliver(msg)(= channel.trySend) 실패(가득) → 드롭 로그(ERROR)
```

Infotainment(`climateOn`)는 `serial` 락 없이 같은 경로를 타며(`InfotainmentCommands.execute` → `SendWithRetry.send`), `key.uuid = msg.uuid`, 단일 응답, `CarServer.Response.actionStatus` 해석(`ERROR` → `Failure(InfotainmentRejected(reason))`).

### 3.4 세션 복구 (FR-018)

오류 응답에 동봉된 `session_info`는 위 §3.2 수신 규칙으로 갱신된 뒤 응답이 그대로 핸들러에 전달된다. `SendWithRetry`/`VcsecCommands`가 `shouldRetry()` 오류(INVALID_SIGNATURE, INCORRECT_EPOCH, TIME_EXPIRED, INVALID_TOKEN_OR_COUNTER, BUSY, TIMEOUT, INTERNAL, TIME_TO_LIVE_TOO_LONG, `Busy`)를 보면 `retryInterval` 후 **새 counter·nonce·expires_at으로 재인가**해 재전송한다. 예외(2026-11-08, §6): 그 요청의 쓰기가 실패해 같은 바이트를 다시 보냈고 반복해도 안전한 조회가 아니면 재인가하지 않는다(세션정보 반영은 그대로). 쓰기 실패가 없는 회복(캐시 세션을 차량이 받지 않는 경우, 분석 보고서 F2)은 바뀌지 않는다. 단 깨끗하지 않은 종료로 캐시의 counter가 차량보다 뒤처져 생기던 거부(분석 보고서 2026-11-14 F21)는 2026-11-14부터 생기지 않는다: counter를 쓰기 전에 예약해 저장한다(ADR-0016, §7.1, 저장 성공 전제). M2에서 세션 캐시 저장은 핸드셰이크 완료와 `disconnect()` 두 시점뿐이다(§7.1) — 수신 코루틴은 캐시 I/O로 suspend해서는 안 되므로(§5), 세션정보 갱신 때마다 저장하는 것은 M3 파사드가 연결한다.

---

## 4. 키 등록 시퀀스 (FR-022~024, D28)

```
App ─ vehicle.addKeyRequest(publicKey, role=OWNER, formFactor=ANDROID_DEVICE|IOS_DEVICE, timeout=60s).collect { event -> UI }
  1. Pairing: inner = UnsignedMessage{WhitelistOperation{addKeyToWhitelistAndAddPermissions{key=publicKey, keyRole}, metadataForKey{keyFormFactor}}}
     envelope = ToVCSECMessage{signedMessage{protobufMessageAsBytes=inner, signatureType=PRESENT_KEY}}
     UNKNOWN role → Failed(InvalidArgument), 전송 없음. 페어링끼리는 연결당 pairingMutex로 직렬화.
     dispatcher.unroutedFrames 구독 시작 + transportState 감시 → VCSEC 직렬화 락 안에서 sendUnrouted(envelope)만 (응답 대기는 락 밖, FR-049)
     (RoutableMessage 아님, 인증 없음, 재시도 없음)  → 전송 실패면 emit(Failed), 성공(Uncertain 포함)이면 emit(Sent)
  2. 차량 화면에 승인 요청. 사용자가 NFC 키카드를 태그하고 확인.
  3. unroutedFrames(RoutableMessage로 파싱되지 않거나 from_destination이 없는 프레임)를 FromVCSECMessage로 해석(PairingEvents.interpret):
       파싱 불가                                                    → emit(Unknown(raw)), 계속
       nominalError                                                 → emit(Rejected(VcsecRejected|UnknownVcsecError)), 종료
       commandStatus.whitelistOperationStatus.information == NONE   → emit(Accepted), 종료
       ... != NONE                                                  → emit(Rejected(KeychainRejected|UnknownKeychainCode)), 종료
       commandStatus.operationStatus == WAIT                        → emit(WaitingForTap)
       그 밖(브로드캐스트 vehicleStatus, authenticationRequest, 중간 OK, legacy ERROR) → 무시
     링크 끊김(transportState Disconnected)                         → emit(Failed(원인 또는 NotConnected)), 즉시 종료
     타임아웃(기본 60초, 전송 뒤부터) → emit(TimedOut), 종료 (결과는 4로 확인)
  4. App ─ vehicle.sessionInfo(myPublicKey, INFOTAINMENT) 를 수 초 간격으로 폴링 → status == OK 이면 등록·동기화 완료
```

Go는 1단계에서 `conn.Send` 후 즉시 반환하고 3단계를 하지 않는다. 3단계는 원본에 없는 동작이므로 실차 검증 전까지 `Unknown` 이벤트로 원시 바이트를 노출하고, `Dispatcher.process`의 드롭 로직에는 영향을 주지 않는다(원시 프레임 탭은 파싱 전에 분기).

---

## 5. 동시성 모델

| 항목 | 설계 | Go 대응 |
|---|---|---|
| 스코프 | `Vehicle`마다 `CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineName("teslable-$vinMasked"))`. `disconnect()`가 취소 | `Dispatcher.Start/Stop` |
| 수신 루프 | `Dispatcher.start()`가 띄우는 코루틴 1개가 `transport.incoming.collect { process(it) }`. 세션 갱신·복호화·채널 전달이 이 코루틴에서 순차 실행. **여기서 suspend 대기 금지** — 다른 코루틴의 진행을 기다리는 suspend(채널 receive, `Deferred.await`, `delay`)를 금지한다는 뜻이고, 채널 전달은 `trySend`(비suspend)만 쓴다. **예외 한 가지:** `start()`가 새 수신 코루틴을 띄울 때, 아직 끝나지 않은 이전 정지 대상 job이 있으면 `incoming` 구독 **전**에 그 job의 종료를 `NonCancellable`로 감싸 기다린다(같은 `incoming`을 두 수신 코루틴이 동시에 구독하지 않도록) — 구독 이후에는 이 대기가 없다 | `listen` goroutine |
| 핸들러 등록 | `Mutex`로 보호되는 `Map<PendingKey, PendingRequest>`(`pendingMutex`). `PendingRequest.close()`는 suspend하지 않고 플래그 + 채널 닫기만 한다(취소 중 `finally`에서도 안전) — 맵에서 지우는 것은 `Dispatcher`가 다음 `register`/`lookup` 때 지연 수행한다(Go `closeHandler`는 즉시 맵에서 지운다; 관찰 결과는 같다 — 닫힌 요청에 온 응답은 "without registered handler"로 드롭) | `handlerLock`, `closeHandler` |
| 세션 | `Dispatcher`가 만들 때 `Map<Domain, SessionState>`(도메인마다 하나, 불변 — 잠금으로 보호할 필요 없음). `SessionState` 내부 `Mutex`(Signer 상태) + `CompletableDeferred<Unit> ready`. `Signer` 변경 멤버: `encrypt`, `updateSessionInfo`, `updateSignedSessionInfo`, `close`; 읽기 전용: `decrypt`, `exportSessionInfo`, `timestamp`, `counter`/`epoch`/공개키 getter — 임계 구역이 이 호출들뿐이라 락 대기가 µs 단위로 유계다(설계 구체화 4). counter 예약(H17, ADR-0016): 확정한 예약 안에 있는지 확인과 `encrypt`가 한 임계 구역이다. 예약을 늘리는 캐시 쓰기는 이 락 밖, `Dispatcher` 인가 단계(BLE 쓰기 전, 호출자의 코루틴, VCSEC는 직렬화 락을 쥔 채)에서 `VehicleSession` 해제 락 → `SessionCacheSync` 저장 락 순서로 한다. 수신 코루틴은 예약하지 않는다 | `session.lock` |
| VCSEC 직렬화 | `VcsecCommands` 인스턴스 안의 `Mutex serial`(연결당 하나 — 생성자가 `internal`이라 `VehicleSession`이 정확히 하나만 만든다). `readUntil`이 끝날 때까지(재시도 포함) 다음 VCSEC 요청이 대기. Infotainment는 병렬 허용 | 프록시 `lockVIN`, 매뉴얼 `00-agent-guide §3.1-2` |
| 핸드셰이크 병렬 | `HandshakeFlow.startSessions`: 도메인마다 `async { startSession(it) }`, `select`로 먼저 끝나는 것을 처리; 하나가 실패하면 나머지 `job.cancel()`, 첫 실패 반환 | `StartSessions` |
| 타임아웃 | 명령별 `withAttemptTimeout(timeout)`(D29). `afterSend`는 **현재 시도**의 단계다: 그 시도 요청의 첫 BLE 쓰기를 **부른** 때(`Transport.send(message, onWriteInvoked)`의 알림 — 쓰기 확인이 아니다, 2026-11-07 개정)부터 응답 처리를 마칠 때까지 `true`(`Uncertain`) — 쓰기 실패 뒤 결과를 정하지 않는 응답을 건너뛰며 같은 요청을 계속 읽는 동안(`awaitOutcome`, 2026-11-08)도 포함한다. 쓰기가 끝나지 않았거나, 쓰기를 부른 뒤 실패해 `Dispatcher.transmit`이 다시 보내는 동안(전송 재시도 대기 포함)에도 `true`다. 쓰기를 부르기 전(VCSEC 락 대기, `BleTransport` 전송 잠금 대기, 쓰기 전 검사·실패)이거나 재시도할 응답을 받은 뒤 다음 시도를 기다리는 중(`retryWhileRetriable`의 `delay(retryInterval)`)이면 `false`(`Failure`) — 이전 시도의 쓰기·응답 대기는 영향을 주지 않는다. `VcsecCommands`, `SendWithRetry`, `KeyManagement.sessionInfo`가 같다. 핸드셰이크(`VehicleSession.startSession`)도 같은 헬퍼를 쓰지만 `HandshakeFlow`는 `setAfterSend`를 절대 부르지 않으므로 항상 `afterSend = false`(사용자 승인 답 b) | `ctx` deadline |
| 취소 | 호출 코루틴 취소 → `CancellationException` 전파. 전송 후 취소된 명령의 `PendingRequest`는 `finally`에서 해제(`close()`) | `ctx.Done()` |
| 백프레셔 | `PendingRequest.channel = Channel(10)`, 가득 차면 `deliver()`가 `false`를 돌려주고 디스패처가 **ERROR** 레벨로 드롭 로그를 남긴다(Go `dispatcher.go:313`도 error 레벨 — 동일). 전송은 `Transport` 구현이 자체 순서를 보장. 평문 브로드캐스트(FR-035)는 `MutableSharedFlow(extraBufferCapacity = 64)`(기본 SUSPEND) + `tryEmit`: 수신 코루틴은 기다리지 않고, 가득 차면 새 프레임을 버리고 연결별로 세어 1·100·200…번째에 WARN(이미 버퍼에 든 프레임의 순서는 지킨다) | `receiverBufferSize` |
| 스레드 안전 공개 API | `Vehicle` 메서드는 어느 스레드에서든 호출 가능. 콜백은 없고 `Flow`/`StateFlow`만 노출 | – |

---

## 6. 에러 모델과 재시도 정책

```kotlin
public sealed interface VehicleError { val message: String; val mayHaveSucceeded: Boolean; val temporary: Boolean }
// 프로토콜 계층 (pkg/protocol/error.go)
public data class ProtocolFault(val fault: MessageFault) : VehicleError
        // temporary = fault in {BUSY, TIMEOUT, INVALID_SIGNATURE, INVALID_TOKEN_OR_COUNTER, INTERNAL, INCORRECT_EPOCH, TIME_EXPIRED, TIME_TO_LIVE_TOO_LONG}
        // mayHaveSucceeded = fault in {NONE, RESPONSE_MTU_EXCEEDED}
public object KeyNotPaired : VehicleError                 // UNKNOWN_KEY_ID 또는 SessionInfo.status KEY_NOT_ON_WHITELIST
public object InsufficientPrivileges : VehicleError        // MESSAGEFAULT_ERROR_INSUFFICIENT_PRIVILEGES (FR-104): 키 역할이나 차량 상태가 명령을 허용하지 않음. message = fault 이름
public object Busy : VehicleError                          // operation_status WAIT / VCSEC commandStatus WAIT  (temporary)
public data class UnknownFault(val rawCode: Int) : VehicleError  // 모르는 signed_message_fault: RoutableMessageError{Code}, "unrecognized error code N"
public object UnknownResponse : VehicleError               // ErrUnknown: 모르는 session_info.status·operation_status (코드 없음)
public object NotConnected, NoSession, RequiresKey : VehicleError
public data class BadResponse(val detail: String) : VehicleError   // 파싱 실패. VCSEC(Go vcsec.go)·Infotainment(Go infotainment.go) 응답 파싱 실패는 mayHaveSucceeded = true
// 애플리케이션 계층
public data class KeychainRejected(val code: WhitelistOperationInformation) : VehicleError
public data class UnknownKeychainCode(val rawCode: Int) : VehicleError             // 모르는 whitelistOperationInformation 코드(더 새 펌웨어). Go KeychainError{Code}와 같은 정보
public data class VcsecRejected(val error: GenericError) : VehicleError            // nominalError
public data class UnknownVcsecError(val rawCode: Int) : VehicleError               // 모르는 nominalError.genericError 코드(L58). Go NominalVCSECError, "vcsec could not execute command: unrecognized error code N"
public data class InfotainmentRejected(val reason: String) : VehicleError          // actionStatus ERROR + plain_text ("unspecified error" 기본)
// 전송·플랫폼 계층 (어댑터가 변환)
public sealed interface TransportError : VehicleError { ScanTimeout, MaxConnectionsExceeded, ConnectFailed(cause), Disconnected, BluetoothOff, PermissionDenied, WriteFailed(cause, temporary=true) }
public sealed interface KeyStoreError : VehicleError { HardwareUnavailable, KeyNotFound, PlatformFailure(cause), Locked(temporary=true) }  // Locked: 잠긴 iPhone(-25308), FR-037. 키 저장소 호출과 핸드셰이크(#96)
public data class Timeout(val afterSend: Boolean) : VehicleError                   // mayHaveSucceeded = afterSend, temporary = true
public data class InvalidArgument(val detail: String) : VehicleError               // PIN 형식, 볼륨 범위, 좌석 조합 등
// 중복 응답(재전송 응답)은 공개 VehicleError가 아니다: PendingRequest.antiReplay(SlidingWindow)가 실패하면 Dispatcher.process가
// 그냥 드롭하고 로그만 남긴다(핸들러에는 전달되지 않음) — Go도 오류를 만들지 않고 receiver에 전달하지 않는다.
```

- `shouldRetry(e) = !e.mayHaveSucceeded && e.temporary` (Go `ShouldRetry`). 단 `KeyStoreError.Locked`는 temporary지만 `retryWhileRetriable`이 되풀이하지 않는다(FR-037, #96: 잠금 해제는 사용자 몫, 되풀이하면 `Timeout`으로 바뀐다). Go에 없는 오류다. 새 시도를 시작하는 조건은 `startsNewAttempt()`(= `shouldRetry()`이고 `Locked`가 아님)다.
- **쓰기 실패 뒤 새 사본 금지(2026-11-08, ADR-0010 개정, 사용자 결정 ③, 원본에 없음).** `Dispatcher.transmit`는 한 번의 `Transport.send`가 쓰기를 부른 뒤 재시도할 오류로 실패하면 재시도 대기 전에 그 `PendingRequest`에 `hadFailedWrite`를 세운다(요청마다, 내리지 않음, 쓰기 전 실패는 제외). 표시된 요청이 보호 대상(명령: `VcsecCommands.execute`, `SendWithRetry.send`)이면 `awaitOutcome`이 결과를 정하지 않는 오류(`isInconclusiveAfterFailedWrite`: `mayHaveSucceeded`가 아니고 `startsNewAttempt()`이거나 `ProtocolFault`(모든 코드, `REPEATED_COUNTER` 포함. `mayHaveSucceeded`인 `RESPONSE_MTU_EXCEEDED`는 앞 조건으로 결과를 정한다)·`KeyNotPaired`·`InsufficientPrivileges`·`UnknownFault`)를 WARN 한 줄(태그 `Dispatcher`, `possible duplicate`)과 함께 건너뛰고 **같은 요청**을 계속 읽는다 — 새로 인가한 사본은 없다. 첫 사본의 늦은 응답은 결과가 되고, 없으면 시간 제한이 `Uncertain(Timeout(afterSend = true))`로 끝낸다(`afterSend`는 그동안 true). 성공, `mayHaveSucceeded` 오류, 페이로드 안의 애플리케이션 결과(`VcsecRejected`, `KeychainRejected`, `InfotainmentRejected` …)는 결과를 정한다(그 사본이 counter 검사를 통과했고 같은 counter의 사본은 하나만 통과한다). 면제: 반복해도 안전한 조회는 내부 `VcsecCommands.query`(`VehicleInfoQueries`)·`SendWithRetry.query`(`getState`)로 보내고 Go처럼 재시도한다(`AuthMethod`로 추론하지 않음). 핸드셰이크·`KeyManagement.sessionInfo`는 표시를 읽지 않는다.
- `VehicleResult` 매핑: `mayHaveSucceeded` → `Uncertain`, 그 외 → `Failure`.
- `getState`(FR-033, #115, #116): 카테고리 하나당 요청 하나만 보낸다. 세션을 시작하거나 깨우지 않으므로 세션이 없으면 보내지 않고 `Failure(NoSession)`, Infotainment가 잠들어 응답이 없으면 `Uncertain(Timeout(afterSend = true))`다. 차량 응답이 크기 상한을 넘으면 `Uncertain(ProtocolFault(RESPONSE_MTU_EXCEEDED))`로 돌려준다. `shouldRetry`가 거짓이라 자동 재전송은 없고, 이 fault 때문에 세션을 지우거나 다시 연결하거나 깨우지 않는다(동봉된 세션정보의 일반 처리는 그대로: `Dispatcher`가 fault 분류 전에 처리한다, Go `dispatcher.go:295-299`). 빠른 재조회 금지와 화면 표시 방법은 `16-lib-errors`에 적는다.
  - **빈 응답:** 응답에 `vehicleData`가 없으면 `Success(VehicleData())`다. Go는 `(nil, nil)`을 돌려주지만(`state.go:86`) nil 메시지의 필드는 빈 메시지처럼 읽히고, 호출자는 어차피 필드마다 null을 확인하므로 반환 타입을 nullable로 넓히지 않는다. 대가로 "메시지 없음"과 "빈 메시지"를 구분할 수 없다. `Ping` 같은 다른 종류의 응답도 같은 결과다.
  - **응답 내용:** 응답을 `category`와 맞춰 보지 않고(Go와 같다) 값이 없는 필드를 0으로 바꾸지 않는다.
  - **조회의 `Uncertain`:** 조회는 차량 상태를 바꾸지 않으므로 "실행됐을 수 있다"가 아니라 "데이터를 확인하지 못했다"는 뜻이다. 오류 타입을 명령과 함께 쓰므로 `mayHaveSucceeded`는 그대로 참이다.
- Go의 `GetError` 순서를 그대로 유지: `signed_message_fault` → `session_info.status` → `operation_status`. RoutableMessage 계층의 `OPERATIONSTATUS_ERROR`는 Go와 같이 **오류로 취급하지 않는다**(`error.go:257-263` 스위치가 빈 case로 통과).
- 재시도 간격은 `Transport.retryInterval`(BLE 1초). 재시도 횟수 상한 없이 `timeout` 안에서 반복한다(Go와 동일).

---

## 7. 데이터

### 7.1 세션 캐시 스키마 (D26)

```
CachedSessions v1 (little-endian 아님, 모두 big-endian; :domain 순수 Kotlin 코덱)
  magic "TBSC"(4) | version u8 = 1 | keyId(20: SHA1(publicKey 65B)) | count u8
  entry × count: domain u8 | createdAtEpochMillis i64 | infoLen u16 | Signatures.SessionInfo bytes
```

- `Signatures.SessionInfo{counter, publicKey(차량), epoch, clock_time}`의 `clock_time`은 Go `ExportSessionInfo`와 같이 저장 시점의 도메인 시각(`timestamp()`), 복원 시 `timeZero = createdAt - clock_time`.
- `keyId`가 현재 키와 다르면 캐시를 무시하고 삭제한다(Go는 잘못된 캐시를 로드 후 첫 명령 실패로 복구; 우리는 사전 차단).
- 캐시된 **차량** 공개키가 현재 차량과 다르면(차량 키 교체, 같은 VIN의 다른 캐시) 세션 안에서는 복구하지 않는다(Go와 같음, 공개키 고정 유지). 대신 그 도메인의 캐시 항목을 지운다. Go는 아무것도 하지 않는다(2026-09-27 사용자 결정, M2 계획 설계 구체화 8). 감지: 캐시 복원 후 미확인 세션의 세션정보 갱신 실패 → 수신 코루틴이 동기 플래그 `SessionState.isReportedStale`을 먼저 설정(이후 `Dispatcher.exportSessions`가 그 세션을 건너뛰므로 이벤트가 유실돼도 마지막 저장에 되살아나지 않는다) → `SessionEvent.StaleCache`는 `SessionCacheSync.markStale` + 나머지 재저장(더 이른 저장)만 일으킨다. 이벤트 저장 실패는 WARN 로그만 남기고 전파하지 않는다.
- 세션 키 K, 개인키, VIN 원문은 저장하지 않는다. 파일명은 `sha1(vin)`.
- 구현: `SessionCacheCodec`(`:domain`, `encode`/`decode`/`encodeSnapshots`/`decodeSessions`), `InMemorySessionCache`(`:adapter-storage`, 벽시계 `() -> Long` 주입). `age`는 어댑터가 원시값(`nowEpochMillis - createdAtEpochMillis`, 음수 가능)으로 넘기고 클램프하지 않는다 — `Signer.importSessionInfo`가 0으로 본다(설계 구체화 7). 세션이 없으면 빈 목록을 저장한다(Go `Update(nil)`도 옛 캐시를 지운다). 개별 `SessionInfo` 디코딩이 실패한 손상된 항목은 건너뛰고 `Dispatcher.loadSessions`가 WARN 로그를 남긴다. 반면 `SessionCacheCodec.decode`가 Wire가 인식하지 못하는 도메인 원시값의 항목은 로그 없이 조용히 버린다(그 항목은 결과에 실리지도 않는다) — Wire는 알지만 `Dispatcher`에 세션이 없는 도메인(예: `DOMAIN_BROADCAST`)은 여기서 걸러지지 않고 `Dispatcher.loadSessions`까지 도달해 "no session (private key missing)" WARN을 남긴다(`Dispatcher.kt:288` 부근).
- 저장 시점: 핸드셰이크 완료(`VehicleSession.startSession` 성공 — 단 `disconnect()`가 `Dispatcher.close()`에 들어간 뒤 끝난 핸드셰이크는 저장하지 않는다, 빈 목록이 disconnect 시점 저장을 지우지 않게), 세션정보 갱신(`SessionEvent.Updated`, M3 — `eventScope`에서 수집), `disconnect()`(1회만 — 두 번째 이상 호출은 건너뛴다, `SessionCacheSync`/`VehicleSession` KDoc). 갱신 저장은 수신 코루틴이 아니라 `VehicleSession`의 이벤트 수집 코루틴이 한다(수신 코루틴은 `tryEmit`만, §5). `disconnect()`는 이벤트 수집을 취소·합류한 뒤 마지막 저장을 한다. `disconnect()`의 저장은 반드시 `Dispatcher.close()`보다 먼저 끝나야 한다 — `close()`가 모든 세션 키를 지운 뒤 저장하면 빈 목록이 이전 저장을 지워 버린다. 각 저장은 실패해도 명령 결과에 영향을 주지 않는다(로그만). 2026-11-14(ADR-0016)부터 인증 요청 앞의 예약 저장이 더해지고, 모든 저장은 각 도메인의 counter를 확정한 예약보다 낮게 쓰지 않는다(아래).
- counter 예약(H17, ADR-0016, Go에 없음): 불변 조건은 "캐시에 있는 항목의 counter는 그 epoch에서 쓴 가장 큰 counter 이상"이다(저장 성공 전제). `Dispatcher`의 GCM 인가는 `SessionState.authorizeNow(requireReservation = true)`로 다음 counter가 확정한 예약(`reservedThrough`, 같은 `generation`) 안에 있을 때만 암호화하고, 아니면 `VehicleSession.connect`가 단 훅(`CounterReservation`)을 부른다. 훅은 해제 락 안에서 `SessionCacheSync.reserve`를 부르고, 그것은 저장 락 안에서 이미 덮였는지 다시 본 뒤 그 도메인만 `counter + 16`(`SessionState.COUNTER_RESERVATION`, `0xFFFFFFFF`에서 멈춤)으로 늘려 쓰고, 포트가 정상으로 돌아오면 실제로 쓴 항목의 counter를 확정한다(같은 `generation`일 때만, 늘리기만). 결과가 `RESERVED`(이미 덮였거나 그 도메인을 썼음)면 다시 인가하고, 그래도 덮이지 않았으면(다른 요청이 예약을 다 썼거나, 쓰는 사이 `Signer`·epoch가 바뀌어 확정되지 않았으면) 또 예약한다. `NOT_RESERVED`(잠금 보존으로 쓰지 않음, 포트 예외, 세션 없음)면 예약 없이 인가하고 실제로 보낼 때만 WARN(이전 동작), `CLOSING`(해제가 닫기에 들어감)이면 counter를 쓰지 않고 `NotConnected`. 취소는 전파한다. `generation`은 `Signer` 생성·교체·무효화·닫힘, epoch 변경 때 오르고 같은 epoch 갱신에는 그대로다. 캐시 항목의 counter가 `0xFFFFFFFF − 16`보다 크면 복원하지 않는다(WARN `anti-replay counter exhausted`, 핸드셰이크). 살아 있는 세션이 `0xFFFFFFFF`를 쓴 뒤의 인가는 준비 상태를 되돌리고 `NoSession`이며, 다음 인증된 세션정보가 같은 차량 공개키일 때만 새 `Signer`를 만든다(다르면 `UNKNOWN_KEY_ID`, 옛 `Signer`는 그때까지 응답 복호화에 남는다). 차량이 그 counter를 받지 못했으면 같은 epoch에서 차량의 낮은 counter부터 다시 시작한다(받은 적 없는 counter라 재사용이 아니다). 인증 없는 요청은 예약하지 않는다. 보증의 전제: 저장 성공(포트는 실패를 로그로만 알린다 — 기본 어댑터가 로그만 남긴 실패는 저장된 것으로 쳐진다. iOS 어댑터의 삭제 + 추가 사이 종료는 항목 손실 = 핸드셰이크일 뿐 재사용은 아니다)과 VIN·키당 살아 있는 연결 하나(끊긴 연결도 `disconnect()`가 끝난 뒤 다시 연결, SDK가 강제하지 않는다).
- 기기 잠금으로 복원하지 못한 항목(FR-037, #96): `Dispatcher.loadSessions`가 `KeyLockedException`인 항목을 WARN 후 건너뛰고 그 도메인을 `restoresBlockedByLock`에 남긴다. `SessionCacheSync.store`는 그 도메인에 세션이 없는 동안 아무것도 쓰지 않는다(INFO 로그) — 포트는 목록 전체를 덮어쓰고 저장 시각을 새로 붙이므로 아직 유효한 옛 항목만 남길 수 없다(나이가 틀려진다). 그 도메인에 세션이 생기면 평소처럼 쓴다. 단 같은 연결에서 `markStale`한 도메인이 있으면 이 예외를 쓰지 않고 오래된 도메인을 뺀 목록을 쓴다(오래된 항목이 남아 매 연결 다시 복원되는 것보다 막힌 항목을 잃는 쪽이 싸다, Codex 종료 리뷰). Go에는 없는 규칙이다(Go `LoadCache`는 전체 실패하고 CLI는 저장하지 않는다).

### 7.2 키 메타데이터

`VehicleKeyStore`는 별칭(`alias`, 기본 `"teslable-default"`)으로 키를 찾는다. 키마다 `KeyProtection`(SECURE_ENCLAVE / STRONGBOX / TEE / SOFTWARE), `KeyAccessibility`(WHEN_UNLOCKED / AFTER_FIRST_UNLOCK, FR-037)와 공개키 65바이트를 노출한다(생성 시각은 노출하지 않는다 — `VehicleKey`에 없다). 소프트웨어 대체 키의 개인키 직렬화는 플랫폼 공통으로 `04‖X‖Y‖d`(97바이트)다(설계 구체화 10). Android는 `filesDir/teslable/keys/<alias>.enc` = `"TBK1" ‖ wrap(04‖X‖Y‖d)`(Keystore AES-GCM 키 `teslable.wrap:<alias>`로 감쌈, 임시 파일 + rename으로 원자적 쓰기)에 둔다. iOS는 Keychain generic password에 두며 보호 등급은 키를 만들 때 고른 접근성이다(`ThisDeviceOnly`, §8.2). **손상된 저장 키(매직·길이·태그 불일치, 복호화 실패)는 자동으로 교체하지 않고** `KeyStoreError.PlatformFailure("stored key is corrupted")`로 돌려준다 — 앱이 `delete` 후 재생성하고 차량에 다시 등록한다. Android 자동 백업이 `.enc` 파일만 복원하면 이 상태가 되므로 앱은 `files/teslable/keys/`를 백업에서 제외한다(`{{LIB_DOCS_DIR}}platform-notes.md`).

### 7.3 공개 값 객체 ↔ protobuf

| 값 객체 | 원본 protobuf | 비고 |
|---|---|---|
| `VehicleStatus` | `VCSEC.VehicleStatus` | 잠금 상태, 도어 4, 프렁크·트렁크, 충전구, 톤노(+%), 수면, 탑승자, 기어(`gear: Gear`, 필드 7, TESLEMETRY-EXT, FR-036 — 없음과 `GEAR_UNKNOWN`은 proto3에서 구별할 수 없어 둘 다 `UNKNOWN`). 알 수 없는 enum은 `UNKNOWN`. `closures`는 non-null — 차량이 `closureStatuses`를 생략하면(모두 닫힘) 전부 `CLOSED`(Go getter 기본값, 실차 확인 2026-10-18) |
| `WhitelistSummary`, `WhitelistEntry` | `VCSEC.WhitelistInfo`, `WhitelistEntryInfo` | 공개키, 역할, 형태, 슬롯 |
| `VehicleEvent`(`Status`, `AuthenticationRequest`, `Unrecognized`), `AuthenticationLevel`, `AuthenticationReason` | 평문 브로드캐스트의 `FromVCSECMessage.vehicleStatus`(1)·`authenticationRequest`(3, TESLEMETRY-EXT) | FR-035. `raw`는 받은 프레임 전체(방어 복사, VIN 마스킹 없음), `unknownFields`는 경로 문자열. `equals`/`hashCode`는 `raw` 내용 기준, `toString`은 `raw` 길이만. 토큰(20 B)은 필드가 아니다(`raw`에 있음). 스키마 밖 `requestedLevel`·`reasons` 값은 `UNKNOWN`(이유는 아는 값 뒤) |
| `SessionInfoSummary` | `Signatures.SessionInfo` | status, counter, epoch(hex), clockTime |
| `VehicleData` | `CarServer.VehicleData` (Wire) | 그대로 노출 |
| `KeyRole`, `KeyFormFactor`, `StateCategory`, `SeatPosition`, `SeatClimateLevel`(Go `Level`), `ClimateKeeperMode`, `ChargingPolicy` 등 | 각 enum | Go의 상수와 같은 값. 명령의 와이어 값은 빌더가 명시적 `when`으로 대응 |
| `CabinOverheatProtectionTemperature` | `ClimateState.CopActivationTemp` | Go는 `Level`을 캐스트한다. 와이어 값 0~3은 같다(§12) |
| `ChargeSchedule`, `PreconditionSchedule` (입력) | `CarServer.ChargeSchedule`, `PreconditionSchedule` (Wire) | 그대로 받아 보낸다. `id`는 uint64를 담은 `Long`(ADR-0002 개정 2026-11-08) |

---

## 8. 플랫폼 계층

### 8.1 버전 고정 (2026-09-26 확인, M0에서 `gradle/libs.versions.toml`에 기록)

| 구성 요소 | 버전 | 비고 |
|---|---|---|
| Kotlin / KGP | 2.4.20 | K2. Gradle 9.6, JDK 17 |
| kotlinx-coroutines | 1.11.0 | |
| Android Gradle Plugin | 9.3.1 | KGP 2.4.20의 공식 지원 상한. `minSdk 31`, `compileSdk 37` (Compose BOM 2026.09.00 요구, M0 Task 13에서 상향) |
| Wire | 7.0.4 | `wire-runtime` iOS 아티팩트 있음. `google.protobuf.Timestamp` → `com.squareup.wire.Instant` |
| Kable | 0.45.0 | Kotlin 2.4.10으로 빌드. `Filter.Name.Exact`, `Advertisement.isConnectable`, `WriteType.WithResponse`, Android `requestMtu`, Apple `maximumWriteValueLengthForType` |
| SKIE | 0.10.15 | Kotlin 2.4.20 지원. `:sdk`에만 적용 |
| cryptography-kotlin | 0.6.0 | `cryptography-provider-cryptokit`(iOS AES-GCM). `dev.whyoleg.swiftinterop` 플러그인 필요, iOS 14+ |
| binary-compatibility-validator | 0.18.2 | `apiCheck` / `apiDump` |
| detekt | 1.23.8 | 경고 0 |
| ktlint / kotlinter | 1.8.0 / 5.7.0 | |
| Compose BOM (샘플) | 2026.09.00 | material3 1.4.0 |
| iOS 배포 타깃 | 16.0 | `iosArm64`, `iosSimulatorArm64` |

버전을 올릴 때는 SKIE ↔ Kotlin, Kable ↔ Kotlin 조합을 먼저 확인한다(SKIE는 Kotlin 버전마다 별도 릴리스).

### 8.2 키스토어 (FR-020, FR-021, FR-028, D10, D27)

| | Android | iOS |
|---|---|---|
| 생성 | `KeyPairGenerator("EC", "AndroidKeyStore")`, `KeyGenParameterSpec(alias, PURPOSE_AGREE_KEY)`, `setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))`. 1차 `setIsStrongBoxBacked(true)` → `StrongBoxUnavailableException`이면 2차 TEE → 실패 시 소프트웨어 대체 | `SecKeyCreateRandomKey` with `kSecAttrKeyTypeECSECPrimeRandom`, 256비트, `kSecAttrTokenIDSecureEnclave`, 접근 제어 `SecAccessControlCreateWithFlags(<접근성의 보호 등급>, kSecAccessControlPrivateKeyUsage)` → 실패(시뮬레이터 등) 시 토큰 없는 Keychain 소프트웨어 키(같은 보호 등급). 잠긴 기기 실패(CFError OSStatus -25308)는 소프트웨어로 넘어가지 않고 `Locked` |
| 보관 수준 판정 | `KeyInfo.securityLevel` (API 31+): `STRONGBOX` / `TRUSTED_ENVIRONMENT` / `SOFTWARE` | 생성 경로로 판정: SE 성공이면 `SECURE_ENCLAVE`, 아니면 `SOFTWARE` |
| 접근성(FR-037, ADR-0014) | 요청 무시, 항상 `AFTER_FIRST_UNLOCK`: EC 키와 래핑 AES 키의 `KeyGenParameterSpec`에 `setUnlockedDeviceRequired`·`setUserAuthenticationRequired` 없음(API 기준, 실기기 미확인) | 생성: `WHEN_UNLOCKED`(기본) → `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, `AFTER_FIRST_UNLOCK` → `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`. 기존 키: `SecItemCopyMatching`에 `kSecReturnAttributes`를 더해 `kSecAttrAccessible`(`pdmn`)을 읽음(AfterFirstUnlock 계열 → `AFTER_FIRST_UNLOCK`, 나머지 → `WHEN_UNLOCKED`, 없음·모름 → `WHEN_UNLOCKED` + WARN). 마이그레이션 없음 |
| 잠긴 기기 | 해당 없음(키에 잠금 요구 없음) | `errSecInteractionNotAllowed`(-25308): 조회·읽기·쓰기·삭제의 OSStatus와 `SecKeyCreateRandomKey`의 CFError(OSStatus 도메인) → `KeyStoreError.Locked`. 잠금 전에 얻은 `WHEN_UNLOCKED` Secure Enclave 핸들의 `SecKeyCopyKeyExchangeResult` CFError(같은 규칙)는 `KeyLockedException`(`EcdhPrivateKey.sharedX` 계약, #96) → 핸드셰이크는 첫 응답 직후 `Locked`(재시도 없음), 캐시 복원은 건너뛰고 캐시를 지우지 않는다. 그 밖의 ECDH 실패는 그대로 `BAD_PARAMETER`. 소프트웨어 키 핸들은 개인키를 메모리에 가져 잠긴 뒤에도 쓸 수 있다(API 기준). 실기기 확인 전: SE ECDH가 실제로 이 도메인·코드로 알리는지 |
| 공개키 | `ECPublicKey.w` → `0x04‖X(32)‖Y(32)` (좌표를 32바이트로 0-패딩) | `SecKeyCopyPublicKey` → `SecKeyCopyExternalRepresentation` (X9.63 65바이트 그대로) |
| ECDH | `KeyAgreement.getInstance("ECDH", "AndroidKeyStore").init(priv); doPhase(peerPub, true); generateSecret()` → 32바이트 X | `SecKeyCopyKeyExchangeResult(priv, kSecKeyAlgorithmECDHKeyExchangeStandard, peerPub, params{})` → 32바이트 X. peerPub는 `SecKeyCreateWithData`(65바이트, `kSecAttrKeyClassPublic`) |
| 삭제 | `KeyStore.deleteEntry(alias)` + 대체 키 파일 삭제 | `SecItemDelete` |
| 스레드 | `Dispatchers.IO` | 기본 디스패처(Security.framework는 스레드 안전) |
| 핸들 수명(#97) | JVM 객체(`PrivateKey`)라 GC가 관리 | 키 객체(`SecureEnclaveKey`, `AppleSoftwareEcdhKey`)가 생성자에서 `SecKeyRef`의 +1 참조를 맡고(생성자가 실패해도), 객체가 수거되면 첫 필드의 `ReleaseWhenCollected`(Kotlin/Native `createCleaner`)가 정확히 한 번 `CFRelease`. 넘긴 쪽은 해제하지 않는다. 호출 하나 안의 임시 참조(질의 딕셔너리, 상대 공개키, `CFData`, `CFError`)는 `releasing`/`use`로 즉시 해제. `VehicleKey`에 `close()` 없음(Go `ECDHPrivateKey`와 같음) |

소프트웨어 대체 키(Android): `KeyPairGenerator("EC")`로 만든 개인키를 `04‖X‖Y‖d`(97바이트)로 직렬화하고, Keystore의 AES-256-GCM 키(`teslable.wrap:<alias>`)로 감싸 `TBK1` 파일 `filesDir/teslable/keys/<alias>.enc`에 저장(설계 구체화 10). 하드웨어 키의 Keystore 별칭은 `teslable.key:<alias>`. 파일이 손상됐거나 래핑 키가 없으면 자동 교체 없이 `PlatformFailure("stored key is corrupted")`. iOS: Secure Enclave 조회 실패(`find` 실패)는 "없음"으로 취급하지 않고 오류로 돌려준다(없을 때만 Keychain 소프트웨어 키를 찾는다). ECDH는 JCA 소프트웨어 `KeyAgreement`. `KeyProtection.SOFTWARE`로 보고.

`EcdhPrivateKey.sharedX`는 항상 32바이트를 반환한다(Go `sharedX.FillBytes(32)`와 동일). 공유점이 무한원점이면 `KeyStoreError.PlatformFailure`.

### 8.3 암호 원시연산 (NFR-005, D24)

| 연산 | Android | iOS |
|---|---|---|
| SHA-1, SHA-256 | `MessageDigest` | `CC_SHA1`, `CC_SHA256` (`platform.CoreCrypto`) |
| HMAC-SHA256 | `Mac("HmacSHA256")` | `CCHmac(kCCHmacAlgSHA256)` |
| AES-128-GCM (12B nonce, 16B tag, AAD) | `Cipher("AES/GCM/NoPadding")` + `GCMParameterSpec(128, nonce)` + `updateAAD` | `cryptography-provider-cryptokit` `AES.GCM` (`createEncryptFunction(associatedData)`), nonce는 라이브러리가 주입 |
| CSPRNG | `SecureRandom` | `SecRandomCopyBytes(kSecRandomDefault)` |
| 상수 시간 비교 | `MessageDigest.isEqual` | Kotlin: 길이 비교 후 XOR 누적(분기 없음) |

`CryptoPrimitives`는 도메인 포트다. 앱은 `TeslaBleConfig.crypto`로 교체할 수 있다(예: Swift CryptoKit 직접 주입). 자체 구현 알고리즘은 어느 경로에도 없다.

### 8.4 BLE 권한과 백그라운드 (FR-006)

| | Android | iOS |
|---|---|---|
| 매니페스트/Info.plist | `BLUETOOTH_SCAN`(`neverForLocation`), `BLUETOOTH_CONNECT`. `INTERNET` 없음(NFR-014) | `NSBluetoothAlwaysUsageDescription` |
| 런타임 확인 | `checkSelfPermission` 두 가지 → 없으면 `TransportError.PermissionDenied`. 어댑터 꺼짐 → `BluetoothOff` | `CBCentralManager.state` → `.unauthorized` → `PermissionDenied`, `.poweredOff` → `BluetoothOff` |
| 백그라운드 | v1 포그라운드 전제. `platform-notes.md`에 제약 명시 | 백그라운드에서는 Local Name 광고가 제한될 수 있어 스캔이 실패할 수 있음. v1 포그라운드 전제 |

### 8.5 산출물과 배포 형태 (D13, ADR-0017)

배포는 두 단계다. 1단계는 iOS Swift Package Manager, 2단계는 Android/JVM Maven Central(별도 계획). GitHub Packages와 CocoaPods는 쓰지 않는다.

- **iOS (1단계, SPM, `{{SPM_PACKAGE_URL}}`)**
  - `:sdk`의 `binaries.framework { baseName = "Teslable"; isStatic = true; export(project(":domain")) }`(`iosArm64`, `iosSimulatorArm64`)를 `XCFramework("Teslable")`에 더한다. `./gradlew :sdk:assembleTeslableReleaseXCFramework` → `sdk/build/XCFrameworks/release/Teslable.xcframework`. 슬라이스는 정확히 `ios-arm64` + `ios-arm64-simulator`(arm64만), 각 슬라이스 `MinimumOSVersion` 16.0. cryptokit 프로바이더의 Swift 코드가 들어 있고 Swift 런타임은 iOS 16에 내장돼 있다.
  - SKIE: `produceDistributableFramework()`(Swift library evolution, `.swiftinterface`, 정적 프레임워크의 clang 모듈 breadcrumb 제거), `enableRelativeSourcePathsInDebugSymbols` 끔, `-debug-prefix-map`, 사용 통계(`analytics`) 끔. 배포(release) 링크에는 `-Xdebug-prefix-map`으로 저장소 루트를 가짜 절대 경로 `/teslable`로, 서드파티 klib의 빌드 경로를 `thirdparty`로 바꾼다(SKIE의 swiftc `-debug-prefix-map`도 같은 `/teslable`). 이 SKIE 설정은 프로젝트 전체라 디버그 프레임워크에도 적용된다.
  - 디버그 정보: 별도 dSYM은 배포하지 않는다. Kotlin DWARF는 정적 아카이브 안에 있고, 소비자 앱의 Release 빌드에서 dsymutil이 앱 dSYM으로 옮긴다(크래시 리포트의 Kotlin 프레임이 파일:줄과 인라인 프레임까지 심볼화된다). 저장소 루트를 상대 경로(`.`)로 바꾸면 안 된다: K/N은 `DW_AT_comp_dir` 없이 컴파일 단위 이름만 쓰는데, 이 이름이 상대 경로면 Xcode `ld`가 Kotlin 오브젝트의 디버그 맵(`N_OSO`)을 만들지 않아 앱 dSYM에서 Kotlin 디버그 정보가 빠진다(dsymutil `could not open` 경고). 앱이 패키지를 쓰면 Xcode는 정적 아카이브를 뺀 빈 stub `Teslable.framework`를 앱 `Frameworks/`에 넣는다(정적 프레임워크에 대한 Xcode의 의도된 동작, 앱은 이 stub을 로드하지 않음).
  - `{{RELEASE_TOOLS_DIR}}build-xcframework.sh`: 빌드캐시 없이 다시 빌드하고 검사(슬라이스 구성, iOS 16, `.swiftinterface`, static 아카이브, `.pcm` 0개, Kotlin 컴파일 단위 이름이 절대 경로, zip 구조, 빌드한 Mac의 경로 없음)한 뒤 `.swiftsourceinfo`를 빼고 `build/release/Teslable.xcframework.zip`(`ditto -c -k --keepParent`)과 `.sha256`(`swift package compute-checksum`)을 만든다. 실행할 때마다 체크섬이 바뀐다.
  - 저장소 루트 `Package.swift`(`prepare.sh`만 쓴다): `// swift-tools-version:5.9`, `name: "Teslable"`, `platforms: [.iOS(.v16)]`, product·target `Teslable`, `.binaryTarget(name: "Teslable", url: "{{SPM_PACKAGE_URL}}/releases/download/v<버전>/Teslable.xcframework.zip", checksum: "<sha256>")`. 버전은 SemVer, 첫 버전 `1.0.0`, 태그 `v<버전>`.
  - 릴리스 두 단계(`{{RELEASE_TOOLS_DIR}}README.md`, GitHub Actions 없음, ADR-0012):
    1. `prepare.sh <버전>`: 사전 검사(형식, 깨끗한 트리, 최신 `origin/main`, 원격 태그 없음) → 브랜치 `release/v<버전>` → `check-consumer-ios.sh`(XCFramework 빌드 + 소비자 검사) → zip·체크섬·빌드한 소스 트리를 `build/release/v<버전>/`에 보관 → `Package.swift` 작성과 `swift package dump-package` 확인 → 커밋 `chore: release <버전>`. 푸시와 PR은 사람이 한다. 체크섬을 읽은 뒤에는 아무것도 zip을 다시 만들지 않는다.
    2. PR 머지 뒤 `publish.sh <버전>`: zip을 만들지 않는다. `Package.swift`·보관한 zip의 체크섬·소스 트리 대조 → `tools/ci/verify.sh`(커밋과 zip마다 한 번) → 주석 태그 `v<버전>`만 푸시 → GitHub Release 초안 + 자산 업로드 → 내려받아 체크섬 확인 → 정식 릴리스로 게시 → 공개 URL 체크섬 재확인 → `check-consumer-ios.sh --remote <버전>` → `RELEASED v<버전>`. 다시 실행하면 이미 끝난 단계는 건너뛴다.
  - 격리된 소비자 검증 `{{RELEASE_TOOLS_DIR}}check-consumer-ios.sh`: `consumer-ios/`(xcodegen 앱 `ConsumerApp` + `ConsumerAppTests`, iOS 16)가 SwiftPM으로 XCFramework를 링크한다. 기기용 빌드(`generic/platform=iOS`, 서명 없음), 기기용 Release 아카이브(앱 dSYM에 Kotlin 컴파일 단위가 있고 앱과 dSYM의 UUID가 같음; Debug 빌드는 dSYM을 만들지 않아 대신하지 못한다), 시뮬레이터 시험 4개(SKIE async, Flow, sealed `switch`, 키 생성; ad-hoc 서명, Keychain이 서명된 앱을 요구). xcodebuild 경고가 있으면 실패한다(이름을 적어 둔 Xcode 도구 잡음 한 가지만 뺀다). `--no-build`는 기존 산출물, `--remote <버전>`은 게시된 패키지(`exactVersion`)로 검사한다.
  - `tools/ci/verify.sh` 9단계 `{{RELEASE_TOOLS_DIR}}test_release_scripts.sh`가 두 릴리스 스크립트의 사전 검사와 재시도 판단을 오프라인으로 시험한다.
- **Android/JVM (2단계, Maven Central, 별도 계획)**: `:sdk` AAR + KLIB 변형, 그룹 네임스페이스 `dev.mirolab`. 아직 배포 설정(`maven-publish`)이 없다. 그때까지 앱은 이 저장소의 Gradle 빌드 안에서 `project(":sdk")`에 의존해 소스로 빌드한다.
- 샘플 앱은 계속 Gradle 모듈(Android)과 소스 빌드의 로컬 프레임워크(`sdk/build/bin/<target>/debugFramework`, iOS)로 라이브러리를 참조한다. SPM으로 바꾸지 않는다. `verify.sh` (c)·(d) 단계도 같은 디버그 프레임워크를 쓴다.

---

## 9. 테스트 전략 (NFR-001~003)

### 9.1 벡터 테스트 (`:domain` commonTest, JVM + iOS 시뮬레이터)

| 이름 | 입력 → 기대값 | 출처 |
|---|---|---|
| `derivesSharedKeyFromProtocolDocKeys` | client.key × vehicle.pem → `K = 1b2fce19…ea9a` | `03-protocol §7.3` |
| `derivesSessionInfoSubkey` | `HMAC(K,"session info")` = `fceb679e…e300` | §7.4 |
| `serializesHandshakeMetadataTlv` | `{SIG_TYPE=6, VIN, CHALLENGE}` → `000106…ff` | §7.4 |
| `computesSessionInfoTag` | → `996c1fe3…a002` | §7.4 |
| `serializesCommandMetadataWithFlags` | `{5, 3, VIN, epoch, 2655, 7, flags=2}` → `000105…070400000002ff` | §8.2.1 |
| `encryptsHvacOnLikeProtocolDoc` | nonce `dbf79447…caed` → ct `38038e8c0f2e`, tag `c228e0ff…96c5` (**정본**) | `protocol_doc_test.go` |
| `omitsFlagsTagWhenFlagsZero` | flags=0 → `…050400000007ff`, 태그 `8e128da1…f82a` (PoC 보조 케이스) | PoC |
| `computesLocalNameFromVin` | `5YJS0000000000000` → `S1a87a5a75f3df858C` | `02-ble-transport §2` |
| `truncatesRequestHashForVcsecHmac` | HMAC+VCSEC → 17바이트, GCM → 17바이트 | `peer_test.go TestRequestID` |
| `decryptsResponseRoundTrip` | 응답 AAD `SHA256(TLV{9,…})`로 왕복 | PoC |
| `slidingWindowAcceptsAndRejects` | 10,12,11,11,12,50 → T,T,T,F,F,T + `window_test.go` 케이스 | `window_test.go` |
| `reassemblesAcrossChunksAndResetsAfterTimeout` | 20바이트 청크 3개 → 원문; 1초 초과 → 리셋; 길이>1024 → 폐기 | `02-ble-transport §6` |

### 9.2 골든 픽스처 (D30)

- 수집: 사용자가 실차에서 `tesla-control -ble -vin $VIN -debug <cmd>`로 TX/RX hex를 얻는다(M3 이후 제공). 명령: `list-keys`, `body-controller-state`, `session-info … vcsec`, `lock`, `unlock`, `climate-on`, `state charge`.
- 마스킹: VIN 17자는 `5YJ30123456789ABC`(테스트 VIN)로 치환하되 **바이트 길이가 같으므로** TLV 길이는 유지. 실제 키·세션 정보가 있는 캡처는 커밋하지 않는다(비밀 스캔 게이트).
- 저장: `{{FIXTURES_DIR}}` 아래 Kotlin `object` 상수(`GoldenFixtures.ListKeysTx = "3202…"`).
- 검증: 랜덤 필드(uuid, routing_address, nonce)를 `FixedRandom`으로 주입해 TX와 같은 메시지인지, RX를 디코딩해 기대 필드가 나오는지 확인. `RoutableMessage`는 바이트 배열이 아니라 디코딩한 메시지(필드마다)와 길이로 비교한다: protobuf-go는 oneof가 아닌 필드(6, 7, 51, 52)를 먼저, oneof(`payload` 10, `sub_sigData` 13)를 나중에 쓰고, Wire는 선언 순서(6, 7, 10, 13, 51, 52)로 쓴다(`LIST_KEYS_TX`에서 uuid가 payload보다 앞인 이유, `10-porting-guide §11` 2단계). 안쪽 평문(`CarServer.Action`)은 M5 명령에서 두 순서가 같아 바이트로 비교한다(PR A는 Codex 확인 2026-11-08. PR B 메시지는 메시지마다 oneof 멤버 하나만 채우거나, 발렛 `on`(1)·`password`(2)처럼 oneof가 아닌 필드만 번호 순으로 채운다).
- 합성 골든(M5 PR A, 2026-11-08): climate-on은 `protocol.md` §8.2.1의 결과 메시지 전체(`ProtocolVectors.HVAC_ON_TX`, 공개 테스트 키·고정 nonce, 세션정보는 age 0 캐시 복원으로 주입), state charge는 요청 평문과 손으로 인코딩한 응답(`InfotainmentVectors`). 실차 캡처 골든은 #118 실차 항목으로 남는다.

### 9.3 FakeVehicle (`:testing`)

`verifier.go`와 `dispatcher_test.go`의 `dummyConnector`를 합친 결정적 시뮬레이터. 도메인(VCSEC/INFOTAINMENT)마다
`:testing`의 `TestVerifier.kt`를 하나씩 감싸 verifier.go의 GCM 경로를 재사용한다(M1에서 이미 구현·검증됨). Go `dummyConnector`는
세션정보 요청만 처리하지만 이 픽스처는 인증 명령도 검증한다(NFR-003 시나리오 — Go와 다름, 픽스처 선택). 검증자는 도메인마다
**하나를 유지한다**(클라이언트 공개키가 바뀌면 새로 만든다) — Go `dummyConnector`는 요청마다 새로 만든다; 실차와 같은 epoch
지속성을 재현하기 위한 픽스처 선택이다.

```
FakeVehicle(vin, vehicleKey: EcdhPrivateKey, crypto, random, timeSource)
  domains: VCSEC, INFOTAINMENT 각각 { verifier: TestVerifier?, script, handshakeFaults, asleep, corruptTagsRemaining, lastReply }
  transport(retryInterval = 1ms): FakeTransport   // Transport 구현. send(bytes) → 프레이밍 없이 RoutableMessage 파싱 → handle → incoming으로 응답
  connect(): VehicleResult<FakeTransport>   // M3 TransportFactory.connect의 M2 모델: connectable이 아니면 Failure(MaxConnectionsExceeded), 재시도 없음
  handle(msg):
    asleep인 도메인은 inbox에 메시지가 도착한 기록(received)만 남고 콜백을 부르지 않는다(세션정보 요청 카운트·대본 소비·검증자 상태 불변) — Go dummyConnector.handleAsync와 동일
    session_info_request → verifier.setSessionInfo(challenge=msg.uuid, initReply(msg))
    인증 명령(AES_GCM_Personalized_data) → verifier.verify(msg): 실패 시 fault + 동봉 session_info, 성공 시 대본 응답
    대본 응답: flags&2 이면 verifier.encrypt(response, requestHash, counter++)로 AES_GCM_Response 암호화
  API (테스트가 조작): verifier(domain), epoch(domain), setConnectable(value), sleep(domains=ALL)/wake(),
    dropNextReplies(count), holdNextReplies(count)/releaseHeldReplies(), script(domain, *perRequest), scriptHandshake(domain, *faults),
    rotateEpoch(domain), shiftClock(domain, by), attachSessionInfoOnce(domain), corruptNextSessionInfoTag(domain, count=1),
    replayLastResponse(domain)
  FakeTransport 쓰기 대본: enqueueSendError(쓰기 전 실패) / enqueueWriteError(쓰기 뒤 실패, 차량에 안 감) /
    enqueueWriteErrorAfterDelivery(차량이 받아 처리한 뒤 실패 — 쓰기 실패 뒤 재전송 경로, 2026-11-08), preWriteGate / writeGate
```

시간은 `timeSource`(`TimeSource.Monotonic` 또는 테스트의 `kotlinx-coroutines-test` `testTimeSource`/`TestTimeSource`)로만 흐른다. `retryInterval`은 `FakeTransport`에서 1ms로 줄여 테스트를 빠르게 한다(Go `dummyConnector.RetryInterval = 1ms`와 동일).

### 9.4 Go 클라이언트 측 테스트 포팅 목록

| 마일스톤 | 원본 | 포팅 대상 (Go) | Kotlin (완료) |
|---|---|---|---|
| M1 | `metadata_test.go` | `TestOutOfOrder`, `TestValueTooLong`, `TestCheckSum`, `TestHash512CheckSum`(HMAC 컨텍스트 = 우리는 `serialize` 후 HMAC이라 별도 이식 없음) | **완료 — M0.** `MetadataTest.rejectsOutOfOrderTags`, `.rejectsValueLongerThan255`, `.sha256ChecksumMatchesGoTestVector` |
| M1 | `window_test.go` | `TestSlidingWindow` | **완료 — M0.** `SlidingWindowTest.matchesGoWindowTable`(+ 경계값 테스트 4개) |
| M1 | `signer_test.go` | `TestUpdateSessionInfo`, `TestBadSessionInfoProto`, `TestBadSessionInfoTag`, `TestUpdateSessionInfoBadChallenge`, `…BadCounter`, `…BadEpoch`, `…BadPublicKey`, `TestRemotePublicKey`, `TestUpdateInvalidSessionInfo`, `TestSignerCounterRollover`, `TestNewAuthenticatedSigner`, `TestSetSessionInfo`, `TestExportImport`, `TestImportWrongTime`, `TestInvalidExpirationTime` (15개) | **완료 — M1.** `SignerTest`: `.acceptsValidSignedSessionInfo`(`TestUpdateSessionInfo`), `.rejectsTamperedSessionInfoProto`(`…BadSessionInfoProto`), `.rejectsTamperedTagAndChallenge`(`…BadSessionInfoTag`+`…BadChallenge`), `.rejectsReencodedCounterAndEpoch`(`…BadCounter`+`…BadEpoch`), `.rejectsImposterVehicleKey`(`…BadPublicKey`), `.exposesVehiclePublicKey`(`TestRemotePublicKey`), `.authenticatedCreationChecksProtoThenTag`(`TestNewAuthenticatedSigner`), `.acceptsSessionInfoAttachedToMessage`(`TestSetSessionInfo`), `.exportRoundTripsThroughImportWithAge`(`TestExportImport` 상태 부분). `SignerCryptoTest`: `.staleSessionInfoDoesNotRollBackVerifier`(`TestUpdateInvalidSessionInfo`), `.refusesToEncryptAfterCounterRollover`(`TestSignerCounterRollover`), `.exportedSessionResumesAfterThirtyMinutes`(`TestExportImport` 암복호화 부분), `.importWithWrongAgeExpiresImmediately`(`TestImportWrongTime`), `.rejectsExpirationBeyondEpochLength`(`TestInvalidExpirationTime` — BLE는 `AuthorizeHMAC`을 쓰지 않으므로(D6) `encrypt`로 같은 경계를 검증) |
| M1 | `peer_test.go` | `TestRequestID` | **완료 — M0.** `RequestHashTest.truncatesHmacTagTo16BytesForVcsec` |
| M1 | `protocol_doc_test.go` | `TestProtocolDocAESGCMExample` | **완료 — M0(`Session.encrypt`) + M1(`Signer.encrypt`).** `ProtocolVectorTest.encryptsHvacOnLikeProtocolDoc`, `SignerCryptoTest.reproducesProtocolDocHvacVector` |
| M1 | `native_test.go` | `TestSharedSecretPadding`(X 좌표 0-패딩), `TestLocalPublicBytes` | **완료 — M0에 작성, M1(PR #19)에서 서로 맞물리는 키 쌍으로 교체.** `:adapter-crypto` `SoftwareEcdhKeyTest.sharedXIsZeroPaddedTo32Bytes`; `SignerTest.exposesVehiclePublicKey` |
| M1 | `pkg/protocol/error.go`(`GetError`), `error_test.go` | `TestWrappedErrorClassification`, `TestRetriableError` | **완료 — M1.** `VehicleErrorTest.shouldRetryIsFalseWhenCommandMayHaveSucceeded`, `.classifiesEveryMessageFaultLikeGo`, `.messagesAreEnglishAndCarryCodes`(D19), `.unknownFaultCarriesRawCodeLikeGo`(`RoutableMessageError.Error()`의 미등록 코드). `ResponseClassifierTest`(9개)는 같은 `GetError`를 이식하며, Go에는 없는 Wire `unknownFields`(모르는 enum 값) 분류를 추가로 검증한다(`unknownFaultCarriesRawCodeAsUnknownFault` 등 — SDD §12) |
| M1 | `verifier_test.go`(GCM 경로만) | `TestGCMKnown` | **완료 — M1.** `TestVerifierTest.decryptsMessageProducedByGoSigner`(`GoVectors` 상수로 재현) |
| M2 | `verifier_test.go` 중 클라이언트 의미가 있는 것(FakeVehicle을 통해 검증) | `TestValidGCMEncryption`, `TestGCMFlags`, `TestGCMMissingDestination`, `TestGCMOutOfOrderMessage`, `TestEpochChange`, `TestGCMExpired`, `TestGCMInvalidEpoch`, `TestGCMInvalidTime`, `TestGCMCorruptedCiphertext`, `TestVerifierEncryption`, `TestGCMWindow`, `TestProvideHandle` | **완료 — M2.** `FakeVehicleTest.acceptsThenRejectsReplayedCommand`, `.rejectsTamperedFlags`, `.rejectsMissingDestinationAsInvalidDomains`, `.rejectsOutOfOrderMessageWithTtlTooLong`, `.rejectsAfterRebootThenResyncsWithAttachedSessionInfo`, `.rejectsExpiredCommand`, `.rejectsWrongEpoch`, `.rejectsExpirationBeyondEpochLength`, `.rejectsCorruptedCiphertext`, `.encryptsResponseThatSignerDecrypts`, `.enforcesSlidingWindowLikeGo`; `TestVerifierTest.sessionInfoCarriesAssignedHandle` |
| M2 | `dispatcher_test.go` | `TestSendWithoutSession`, `TestStartSession`, `TestTimeout`, `TestInvalidMessages`, `TestVehicleDropsReply`, `TestUnsolicitedSessionInfo`, `TestCorruptedSessionInfo`, `TestDiscardUnauthenticatedSessionInfo`, `TestVehicleUnreachable`, `TestConnect`, `TestWaitForAllSessions`, `TestRetrySend`, `TestSendTimeout`, `TestStopDispatcher`, `TestDoNotBlockOnResponder`, `TestRequestSessionWithoutKey`, `TestHandshakeWithoutKey`, `TestNoValidHandshakeResponse`, `TestRetryNonresponsive`, `TestCache` (20) | **완료 — M2.** `DispatcherTest.sendWithoutSessionReturnsNoSessionButUnauthenticatedSendWorks`, `HandshakeFlowTest.startSessionCompletesHandshakeAndAllowsAuthenticatedSend`, `.commandWithoutReplyTimesOut`, `DispatcherTest.dropsInvalidMessagesAndDeliversTheValidOne`, `HandshakeFlowTest.retransmitsSessionInfoRequestEveryRetryIntervalWhileVehicleSleeps`, `DispatcherTest.discardsSessionInfoWithBadTag`(×2), `.discardsUnauthenticatedSessionInfo`, `.unreachableVehicleFailsSendWithoutRetry`, `HandshakeFlowTest.startSessionsTimesOutWhileAsleepThenHandshakesBothDomains`(×2), `DispatcherTest.retriesTemporarySendErrorsAndStopsOnMayHaveSucceeded`, `.sendGivesUpWhenCallerTimesOutDuringRetries`, `.sendBeforeStartOrAfterStopReturnsNotConnected`, `.doesNotBlockOtherHandlersWhenOneQueueIsFull`, `.requestSessionInfoWithoutKeyReturnsRequiresKey`, `HandshakeFlowTest.startSessionWithoutKeyReturnsRequiresKey`, `.startSessionFailsWithKeyNotPairedAfterBogusRepliesThenUnknownKeyId`, `.retransmitsSessionInfoRequestEveryRetryIntervalWhileVehicleSleeps`, `SessionCacheSyncTest.resumesSessionFromCacheWithoutHandshake` |
| M2 | `pkg/vehicle/vehicle_test.go`, `vcsec_test.go`, `security_test.go` | `TestVehicle*` 8개, `TestNominalVSCECError`, `TestGibberishVCSECResponse`, `TestWhitelistOperationError`, `TestValidPIN` | **완료 — M2(`TestValidPIN`은 M5 PR B).** `VehicleSessionTest.startSessionReturnsFatalHandshakeErrorWithoutRetry`, `.startSessionRetriesTransientHandshakeError`, `.startSessionTimesOutWhileErrorsStayTransient`, `SendWithRetryTest.returnsTerminalFailureAfterTransientSendError`, `.timesOutBeforeSendWhenTransportKeepsFailingTransiently`, `.retriesWhileVehicleAnswersBusyThenTimesOutBetweenAttempts`, `.noResponseTimesOutAsUncertainAndIsNeverResent`, `.retriesEveryRetriableFaultThenReturnsTheTerminalOne`; `VcsecCommandsTest.nominalErrorFailsWhitelistAndRkeCommands`, `.gibberishResponseIsUncertainBadResponse`, `.whitelistOperationRetriesBusyReadsIntermediateThenReportsKeychainError`. `TestValidPIN`(Go `IsValidPIN`, 발렛 모드 `SetValetMode`와 자녀 보호 `ParentalControlsActivate`·`Deactivate`의 인자 검증 — `security.go:49, 371, 389`)은 M2 범위가 아니어서 M5 PR B에서 `SecurityCommandsTest.goTestValidPinCasesKeepTheirVerdicts`(Go 표 그대로, `enableValetMode`)로 포팅했다(2026-11-08). 자녀 보호 명령(FR-088)은 P2라 v1.1로 미뤘다 |
| M2 | `pkg/cache/cache_test.go` | `TestImportExport`(자체 포맷), `TestEviction`은 해당 없음(VIN당 1파일) | **완료 — M2.** `SessionCacheCodecTest.roundTripsTwoDomainsInOrder`(+ `encodesVersion1LayoutFromSdd` 벡터). `TestEviction` 해당 없음 |
| M2 | FakeVehicle 시나리오 7종(NFR-003) | – | **완료 — M2.** `FakeVehicleScenarioTest.scenario1VcsecWaitThenFinalSucceedsWithReauthorizedRetry` … `.scenario7NotConnectableVehicleRefusesConnectionWithoutRetry`(7개) |
| M2 | FR-014 디스패처 규칙(원본 테스트 없음, PRD 요구사항 검증) | – | **완료 — M2.** `DispatcherTest.discardsSessionInfoReceivedMoreThanMaxLatencyAfterRequest`, `.discardsSessionInfoWhoseChallengeMatchesNoOutstandingRequest`, `.appliesReplayedSessionInfoWithSameClockTimeLikeGo` |

### 9.5 어댑터 통합 테스트 (수동·야간)

- Android instrumented: Keystore 키와 소프트웨어 키가 같은 상대 공개키에 대해 같은 K를 만드는지(Keystore ECDH 정합성), StrongBox/TEE/소프트웨어 대체 경로.
- iOS XCTest(샘플 앱 타깃): Secure Enclave 키 ECDH vs 소프트웨어 키 ECDH 정합성, cryptokit GCM 벡터.
- iOS Keychain: 시뮬레이터 테스트 실행 파일에서는 Keychain을 쓸 수 없다(`SecItemAdd`가 -25291 errSecNotAvailable로 실패). `AppleKeychainItems` 왕복은 단위 테스트 대신 Task 14 iPhone 샘플로 확인하고, 키스토어 로직은 가짜 Keychain·Secure Enclave로 검증한다.
- **M3 결과(시뮬레이터 Keychain):** 확인됨 — 시뮬레이터의 순수 Kotlin/Native 테스트 바이너리에서는 `SecItemAdd`가 -25291로 실패한다. 실제 Keychain(키·세션 캐시)은 샘플 앱(번들 앱)에서 확인한다.
- **기기에서만 검증되는 것:** Kable 바인딩(`KableGattConnector`/`KableGattLink`), Android Keystore(StrongBox/TEE/래핑 키), iOS Secure Enclave, BLE 링크 손실 처리, MTU 협상, 권한 흐름은 단위 테스트 대신 샘플 앱 확인(M3 Task 14 표)으로 검증한다. 실차 확인 결과는 M3 인계 노트에 기록한다. Android 실기기 BLE는 아직 미확인이다.
- Kable 스파이크(M3 첫 작업): 완료(2026-10-17, iOS). 판정 (b) — Kable 기본 구독(notify)으로 응답 수신, 대체 경로 불필요. 결과는 ADR-0003 "스파이크 결과" 절.

### 9.6 실차 체크리스트

**M3 iOS 실차 결과 (2026-10-16~18, iPhone 16 Pro / iOS 27.0.1, Model Y):** 키 생성·재실행(Secure Enclave), 스캔, 연결, `vehicleStatus`, `listKeys`(7개), 끊기 후 재연결, Bluetooth 꺼짐·권한 거부 오류, 이동 중 링크 손실 표시를 확인했다. 연결은 첫 빌드에서 DebugLogger NSLog 크래시로 실패했고, 그 크래시와 닫힘 상태 부재 처리, iOS 링크 손실 문구를 고친 뒤 모든 항목이 통과했다. Android 실기기는 미확인이다. 자세한 표와 미결 항목은 `{{HANDOFF_DIR}}2026-10-18-m3-transport-keystore.md`.

`{{WORKFLOW_FILE}}` §8.4의 9개 시나리오에 **페어링 진행 이벤트(D28) 관찰**을 추가한다: `addKeyRequest` 수집 중 `WaitingForTap`/`Accepted`가 실제로 오는지, 오지 않으면 `Unknown(raw)` 바이트를 보고.

푸시 관찰 7개 시나리오(M4 Task 1)는 `samples/ios/README.md`의 "실차 푸시 관찰" 절.

---

## 10. 로깅과 보안 (FR-112, NFR-004~006)

- `TeslaLogger` 포트. 기본 `NoOp`. 샘플 앱은 `DebugLogger`(플랫폼 로그)를 주입.
- `DEBUG` 레벨에서만 `TX: <hex>` / `RX: <hex>`(암호문 그대로, Go `-debug`와 동일). `INFO`는 세션·연결 이벤트, `WARN`은 드롭·폐기 사유(Go 로그 문구 유지: "Discarding unauthenticated session info" 등).
- VIN은 모든 로그에서 `Vin.toString()` 마스킹(`5YJ**********9ABC`). 로컬 이름(`S…C`)은 VIN의 해시라 그대로 남겨도 된다.
- 개인키(핸들만 존재), 공유 X, K, 서브키, 복호화된(평문) 페이로드는 어떤 레벨에서도 로그에 쓰지 않는다. `Session.toString()`은 공개키 지문만 출력.
- `Session.close()`는 K와 서브키 배열을 0으로 덮는다. `Vehicle.disconnect()`가 모든 세션을 닫는다.
- `protocol.md` 테스트 키는 `:testing`에만 존재하고 `:sdk`에서 참조하지 않는다(detekt `ForbiddenImport`로 `:testing` → 운영 모듈 유입 차단).
- 비밀 스캔 로컬 게이트(`tools/ci/verify.sh`, ADR-0012): `[A-HJ-NPR-Z0-9]{17}` VIN 패턴은 테스트 VIN(`5YJ30123456789ABC`, `5YJS0000000000000`, `0123456789ABCDEFG`) 허용 목록만 통과.
- 서버 없음: Android 매니페스트에 `INTERNET` 권한이 없어야 하며, 로컬 게이트가 확인한다.
- 평문 브로드캐스트 원본(FR-035): `VehicleEvent.raw`는 차량이 처음부터 평문으로 보낸 브로드캐스트 프레임 바이트 그대로다(게이트는 §3.3). VIN을 가리지 않으므로 저장·공유 전에 앱이 가린다. 복호화한 데이터는 이벤트로 나가지 않고 로그에도 쓰지 않는다. FR-112의 좁은 예외이며 관찰 로그의 상세 디코드와 같은 성격이다.
- 관찰 로그(M4, #118): `Dispatcher`가 버리는 메시지와 자기 요청의 응답(양 도메인)마다 요약 한 줄을 `DEBUG`, 태그 `observe`로 남긴다. 바이트 필드는 길이만, 공개키는 SHA-1 앞 4바이트만, 암호문과 세션정보는 길이만 쓰고, 감싸지 않은 프레임은 `FromVCSECMessage`로 다시 해석해 요약한다(복호화한 평문 페이로드는 쓰지 않는다, FR-112). 단 하나의 좁은 예외로, VCSEC가 원래 평문으로 보낸 `DOMAIN_BROADCAST` 프레임(서명·세션정보·요청 UUID 없음)의 `FromVCSECMessage` 미공개 필드 48·53과 `VehicleStatus` 미공개 필드 8, 스키마 밖 값으로 온 필드 7(`gear`)은 값을 탐색용으로 상세 디코드한다(깊이 3, 필드 64개, LEN 256바이트 제한. 바이트를 포맷하기 전에 VIN을 가리고, 키·서명처럼 보이는 16/32/33/64/65바이트 LEN은 `redacted(NB)`로 남긴다). 복호화한 것이 아니라 원래 평문이므로 FR-112와 충돌하지 않는다. 형식은 `{{LIB_DOCS_DIR}}18-lib-troubleshooting.md` "Observation log". BLE inbox 넘침은 연결당 횟수를 세어 연결이 끝날 때 한 줄 남긴다. 응답 줄(#118, ADR-0015)은 복호화 단계 뒤에 복호화 전 원래 봉투로 만들고(복호화가 버린 응답도 한 줄) 끝에 ` attempt=<N> auth=<값>`을 붙인다. `auth=`는 페이로드 검사 결과일 뿐이고 바깥 `operation_status`는 덮지 않는다. 시도 번호는 디스패처가 요청마다 매긴다. 닫힌 요청의 `(PendingKey, attempt)`는 FIFO 이력 32개에 남아 늦은 응답을 `to=address(16B, closed)`로 보낸 시도와 잇는다. `PendingRequest.close()`가 suspend하지 않으므로 이력은 맵 제거와 같은 지연 정리 때 채우고, 수신 코루틴이 끝나면 잊는다(끊길 때 열려 있다가 뒤에 닫힌 요청도 다음 연결의 이력에 넣지 않는다). 이 대응은 검증이 아니다: 닫힌 키로 온 응답은 복호화하지 않아 재전송 창을 건드리지 않는다. Go에 없는 진단 로그이며 응답 처리와 전달은 바꾸지 않는다.

---

## 11. ADR 목록

| ADR | 제목 | 결정 |
|---|---|---|
| 0001 | 헥사고날 모듈 경계와 Gradle 강제 | D21 |
| 0002 | protobuf: Wire | D22 |
| 0003 | BLE: Kable을 Transport 포트 뒤에, indication 강제 방안과 대체 경로 | D23 |
| 0004 | iOS AES-GCM: cryptography-kotlin CryptoKit 프로바이더 | D24 |
| 0005 | Swift 표면: SKIE | D25 |
| 0006 | 결과 모델: sealed `VehicleResult` | D20 |
| 0007 | 세션 캐시: 포트 + 플랫폼 기본 구현 + 자체 포맷 v1 | D26 |
| 0008 | 키 보관과 세션 키 메모리 정책 | D27 |
| 0009 | add-key-request 응답 읽기 (원본과 다른 동작) | D28 |
| 0010 | 타임아웃 파라미터와 취소 전파 | D29 |
| 0011 | 골든 픽스처를 Kotlin 상수로 | D30 |
| 0012 | 로컬 검증 게이트가 GitHub Actions CI를 대체 | 사용자 결정 (2026-09-27) |
| 0013 | 패키지 루트를 `dev.mirolab.teslable` 로 변경 | PRD D14 (2026-10-17) |
| 0014 | iOS 키 접근성 선택(잠긴 휴대폰에서 키 사용), 기본값 유지·옵트인, ADR-0008 보완 | 설계 §5.6 (2026-10-24), FR-037 |
| 0015 | 명령 응답 인증 정책, 성공·데이터에 검증된 응답 요구, 2024.38 이전 펌웨어 미지원, Go와 의도적으로 다름 | 사용자 승인 (2026-11-01), FR-105 |
| 0016 | 세션 캐시 counter 선예약(인증 요청이 쓰기 전에 counter + 16을 저장), 소진 처리, Go와 의도적으로 다름, ADR-0007 개정 | 사용자 승인 (2026-11-14), FR-017, H17 |
| 0017 | iOS는 SPM으로 먼저 배포(static XCFramework, 두 단계 릴리스, 첫 버전 1.0.0), Android는 2단계 Maven Central, GitHub Packages·CocoaPods 미사용, PRD D13 개정 | 사용자 결정 (2026-11-14), D13 |
| 0018 | 조회 타임아웃 관찰과 실험적 응답 압축 | 사용자 진행 승인 (2026-12-08), FR-106·FR-107, #177 |

---

## 12. 매뉴얼과 원본의 불일치 (Phase 2까지)

| # | 매뉴얼 위치 | 원본 위치 | 내용 | 처리 |
|---|---|---|---|---|
| 1 | `03-protocol.md` §9.2 "응답 메타데이터 (AAD)" 첫 문장 | `internal/authentication/peer.go` `responseMetadata` (`newMetadata()` = SHA-256 컨텍스트, `Checksum(nil)` 반환) | 매뉴얼은 "AAD는 SHA-256 해시가 아니라 직렬화 바이트 자체"라고 굵게 적었으나, 같은 문단 괄호와 원본 코드는 `SHA256(TLV‖0xFF)`를 AAD로 사용 | **원본을 따름**(SHA-256 다이제스트). §3.3, PoC `decryptResponse`도 동일. 사용자에게 보고. 2026-10-17 사용자 승인으로 매뉴얼 수정 완료(MD §9.2, HTML `04-protocol` ko/en/ja) |
| 2 | `10-porting-guide.md:88` | `pkg/connector/ble/ble.go:20, 349` | 매뉴얼은 `ble.MaxMTU = 517`. Go는 go-ble `ble.MaxMTU`를 요청(go-ble 소스는 이 저장소에 없어 값 미확인; 517은 Android 상한). 우리는 Android `requestMtu(517)` | **원본을 따름**. 매뉴얼은 승인 전 수정하지 않음 |
| 3 | `10-porting-guide.md:92` | `ble.go:314-352` | 매뉴얼은 "서비스·특성·구독·MTU 실패 시 연결을 끊고 재시도". Go는 끊지 않고(누수), MTU 실패는 재시도 없이 블록 20 | 원본의 재시도 구조를 따르되 실패한 시도의 연결은 닫는다(아래 "의도" 절). 매뉴얼은 승인 전 수정하지 않음 |
| 4 | `10-porting-guide.md:72` | `ble.go:234-250, 270-275` | 매뉴얼 "timeout → retry". Go 스캔은 ctx 만료까지 하나이고, 다른 스캔 오류일 때만 재시도 | **원본을 따름**. 매뉴얼은 승인 전 수정하지 않음 |
| 5 | `02-ble-transport.md` §13.7(351행) | `ble.go:89-92`, `connector.go:48-52` | 매뉴얼 "Close 멱등". Go BLE `Close`에는 멱등 장치가 없음(계약은 멱등 요구) | 계약(멱등)을 따름. 매뉴얼은 승인 전 수정하지 않음 |
| 6 | `02-ble-transport.md`:182 | `ble.go:98-109` | "청크는 락으로 직렬화"는 송신에만 해당. `rx`는 락 없이 버퍼를 만진다 | **원본을 따름**(수신 코루틴 1개). 매뉴얼은 승인 전 수정하지 않음 |
| 7 | `00-agent-guide.md`:142 | `ble.go:345` | 표 머리 "Read/notify" — 원본은 indication 구독 | **원본을 따름**(ADR-0003 스파이크로 실기기 확인). 매뉴얼은 승인 전 수정하지 않음 |
| 8 | `10-porting-guide.md` §12 보안 체크리스트 | `pkg/connector/ble/ble.go` `-debug` 로그(TX/RX 암호문 헥사) | 매뉴얼은 "복호화 전 페이로드를 로그에 남기지 말 것" — 복호화 전은 암호문이라 같은 줄 설명과 충돌. 뜻은 평문 | 평문 페이로드를 어떤 레벨에서도 로그에 쓰지 않음(FR-112). 2026-10-17 사용자 승인으로 매뉴얼 수정 완료(PRD FR-112, 이 문서 §보안도 같은 표현으로 정정) |
| 9 | `03-ble-transport.html` `#sec-ids` (ko/en/ja) | `pkg/connector/ble/ble.go:291-300` | 매뉴얼은 "이름이 일치하지만 다른 값을 가진 광고"에서 `unexpected local name` 오류가 난다고 설명. 원본은 호출자가 넘긴 `ScanResult`의 이름이 VIN에서 계산한 이름과 다를 때 재시도 불가 오류 | **원본을 따름**. 2026-10-17 사용자 승인으로 HTML 세 언어 수정 완료(MD `02-ble-transport.md`는 원래 맞음) |

**스키마 출처와 원본(ADR-0002 개정 2026-10-18).** `.proto`는 `{{PROTO_SCHEMA_REPO}}`@`{{PROTO_SCHEMA_COMMIT}}` 스냅샷이지만 동작 기준은 공식 Go다. 공식 Go에 없는 스냅샷 값의 처리: `Session_Info_Status` 2(`INVALID_HANDLE`)는 Go `default: ErrUnknown`처럼 `UnknownResponse`; `MessageFault_E` 29는 `ProtocolFault`(Go는 `RoutableMessageError{Code: 29}`, 메시지 "unrecognized error code 29" — 우리 메시지는 enum 이름)이며 재시도 대상 아님; `WhitelistOperation_information_E` 29~32와 `GenericError_E` 8·9는 이름 있는 `KeychainRejected`·`VcsecRejected`(Go는 코드 숫자만); 새 `Role`·`KeyFormFactor` 값은 모델 `UNKNOWN`; `Domain` 4·5·7·8은 이름 있는 도메인으로 읽히고 핸들러가 없어 드롭(Go와 결과 같음). 응답 AAD의 도메인 값은 Go처럼 원시 값이 된다(전에는 0으로 대체; 이 도메인들은 세션이 없어 복호화하지 않는다). `VehicleStatus.gear`(필드 7)는 공식 Go 스키마에 없는 스냅샷 필드지만 실차 브로드캐스트로 의미를 확인해 공개 `Gear`로 노출한다(FR-036). Go에는 대응 동작이 없다(Go는 필드 7을 모르는 필드로 둔다). `FromVCSECMessage.authenticationRequest`(필드 3)도 공식 Go 스키마에 없는 스냅샷 필드지만 실차 캡처로 발생을 확인해 `VehicleEvent.AuthenticationRequest`로 노출한다(FR-035, 하위 필드 이름은 미검증). 스냅샷은 3을 oneof `sub_message`에 넣었다(Go 스키마에서는 모르는 필드).

HANDOFF ↔ 원본 불일치는 `{{PRD_FILE}}` 부록 A에 있다. 매뉴얼의 나머지 내용은 이번 설계에서 인용한 범위(`01`, `02`, `03`, `05`, `08`, `10`)에서 원본과 일치했다.

### 원본과 다른 동작 (의도)

- `Dispatcher`가 버리는 메시지·VCSEC 응답의 요약을 DEBUG로 남긴다(Go는 조용히 버린다, `dispatcher.go:269-293`); BLE inbox 넘침을 센다(`ble.go:78-82`). 버리는 동작은 같다.
- 평문 VCSEC 브로드캐스트를 내보낸다(FR-035): `TO_DOMAIN`으로 버리는 프레임 중 평문 브로드캐스트 게이트를 통과한 것의 사본을 `Dispatcher.plainBroadcasts`로 넘기고, `Vehicle.events`가 `VehicleEvent`로 바꾼다. Go `process`는 `Destination_Domain`이면 "Dropping message to ..."(DEBUG)만 남기고 아무것도 내보내지 않는다(`dispatcher.go:270-272`). 응답 매칭에서 버리는 판정·로그는 그대로라 브로드캐스트는 여전히 어떤 요청에도 배달되지 않는다. 수신 코루틴은 `tryEmit`만 하고 기다리지 않는다(버퍼 64, 넘치면 새 프레임을 버리고 WARN). Wire는 oneof에서 마지막 멤버만 남기므로(Go와 같음) `vehicleStatus`(1)와 `authenticationRequest`(3)가 한 프레임에 같이 오면 디코딩 결과에는 하나만 남는다. `VcsecBroadcasts`는 두 필드의 바이트를 따로 모아 디코딩해 이벤트 둘(`Status`, `AuthenticationRequest`)을 낸다. 관찰 로그 줄은 지금처럼 Wire 디코딩 결과(마지막 멤버)만 보여 준다.
- `Framer.frame`는 1024바이트를 넘는 메시지를 `IllegalArgumentException`으로 거부한다. Go `Connection.Send`(`pkg/connector/ble/ble.go`)는 검사하지 않지만 차량이 1024바이트 초과 메시지를 버리므로(`maxBLEMessageSize`) 정상 입력의 wire 바이트는 동일하다. 근거: NFR-017, 최종 리뷰 M-5.
- `Signer.encrypt`는 `expiresIn`으로 계산한 만료 초가 음수이거나 2^30(`CommandMetadata.EPOCH_LENGTH_SECONDS`)을 넘으면 `BAD_PARAMETER`로 거부한다. Go는 먼저 `uint32`로 잘라서 2^32 이상이면 wrap된 값으로 검사한다. 정상 수명에서는 도달 불가.
- `Signer.decrypt`의 인증 실패는 `SignerResult.Fault(INVALID_SIGNATURE)`다. Go는 AEAD 오류를 그대로 돌려준다(둘 다 드롭 대상이라는 결과는 같다).
- `ResponseClassifier`는 Wire가 모르는 enum 값(`unknownFields`)을 찾아 Go `GetError`와 같은 분류(temporary=false, mayHaveSucceeded=false)를 따른다. 모르는 fault는 `UnknownFault(rawCode)`로 코드를 보존한다(Go `RoutableMessageError{Code}`와 같음); 모르는 session_info status·operation_status는 `UnknownResponse`(Go `ErrUnknown`).
- `Signer.createAuthenticated`는 태그 검증이 실패하거나 예외가 나면 세션 키를 0으로 지운다(Go는 GC에 맡긴다). `Signer.importSessionInfo`에서 음수 `age`는 0으로 본다(Go는 미래 `generatedAt`을 그대로 받아 `timeZero`가 더 나중이 된다).
- `Signer.decrypt`는 nonce·태그 길이가 틀린 응답을 `Fault(INVALID_SIGNATURE)`로 돌려준다(M0 `Session.decrypt`가 null을 돌려주기 때문). Go `gcm.Open`은 nonce 길이가 틀리면 panic한다.
- Wire는 모르는 enum 값을 기본값(fault NONE, domain null→BROADCAST)으로 디코딩한다. **M2에서 보완:** `Signer.decrypt`가 응답 AAD를 만들 때 `unknownFields`에서 원시 fault 값을 되찾아 쓴다(`SignerCryptoTest.decryptsResponseWhoseFaultCodeIsUnknownToWire`) — 그래서 새 펌웨어가 모르는 fault 코드를 실은 암호화 응답도 태그가 맞아 `INVALID_SIGNATURE`로 잘못 드롭되지 않는다(M1 인계 노트의 우려 사항 해소). `from_destination.domain`이 모르는 값(`null`)이면 `Domain.DOMAIN_BROADCAST`로 떨어져 등록된 핸들러가 없으므로 Go와 같이 드롭된다(관찰 결과 동일 — 편차 아님).
- `Dispatcher.process`·`VcsecResponses.interpret`·`InfotainmentResponses.interpret`는 모두 `decodeOrNull`(`IOException`뿐 아니라 Wire가 손상된 입력에 던지는 `IllegalStateException`·`IllegalArgumentException`도 값으로 받는다, ADR-0006)로 응답을 디코딩한다. Go의 protobuf 파서 오류 문구는 재현하지 않는다 — "Dropping unparseable message"·"vcsec: undecodable response"·"unable to parse vehicle response: undecodable" 로그·오류 메시지에 원본 파서 상세가 없다(Wire는 Go처럼 oneof가 두 번 나오면 마지막에 이긴 멤버만 남긴다 — 이 부분은 Go와 동일).
- `SessionState.authorize`는 `Signer.encrypt` 실패를 `Failure(ProtocolFault)`로 돌려준다. Go `session.authorize`는 오류를 지우고 즉시 재시도한다(ctx 만료까지 바쁜 루프). 재시도는 `SendWithRetry`/`VcsecCommands`가 `retryInterval` 간격을 두고 한다 — 관찰 결과는 같다.
- `Dispatcher.loadSessions`는 손상된 항목·모르는 도메인 값의 항목을 건너뛰고 나머지를 복원한다(기존 세션 맵에 병합). Go `LoadCache`는 손상된 항목 하나만 있어도 전체 실패한다. 새 `Dispatcher`(세션이 모두 빈 상태)에서 부르면 병합과 교체의 결과는 같다.
- 핸드셰이크 시간 초과(`VehicleSession.startSession`)는 항상 `Failure(Timeout(afterSend = false))`다 — `HandshakeFlow`는 `withAttemptTimeout`의 `setAfterSend`를 절대 부르지 않기 때문이다(사용자 승인 답 b — 전용 타입 없음). Go는 `context.DeadlineExceeded`를 그대로 돌려준다.
- 명령·조회의 "전송"은 요청의 첫 BLE 쓰기를 **부른** 시점이다(D29·ADR-0010 2026-11-07 개정, 실차 2026-11-07 F4). Go는 BLE 쓰기에서 `ctx`를 무시하므로(`ble.go:108-127`) 전송 뒤의 만료가 늘 응답 대기에 걸려 `PossibleSuccess: true`다(`vcsec.go:78`, `vehicle.go:211-212`). 이 포트의 쓰기는 취소되므로 쓰는 도중의 만료를 따로 `Uncertain(Timeout(afterSend = true))`로 본다 — `VcsecCommands`·`SendWithRetry`에서 결과는 Go와 같다(`sessionInfo`는 Go가 그냥 `ctx.Err()`이고, 이 포트는 M3부터 응답 대기 중 만료를 `Uncertain`으로 보아 왔다). Go의 BLE 연결은 실패한 쓰기를 다시 시도하지 않고 그 오류로 끝낸다(`ble.go:121`의 오류는 `protocol.ShouldRetry`가 false, `error.go:125-138`). 이 포트는 `WriteFailed`를 일시 오류로 보고(§6) 같은 바이트를 다시 쓰며, 앞서 쓰기를 부른 적이 있으면 그 재전송 중의 만료도 `Uncertain`이다(실패한 write-with-response도 차량에 닿았을 수 있음, 사용자 승인 H1). 같은 바이트의 재전송은 서명 명령이면 차량의 재전송 검사가 `INVALID_TOKEN_OR_COUNTER`로 거부한다. 실패로 보인 첫 쓰기가 실행됐어도 보통은 그 응답이 먼저 와 `Success`다. 첫 응답이 오지 않으면 예전에는 그 fault가 재시도 대상이라 새 counter로 다시 보내 두 번 실행될 수 있었다. 2026-11-08 개정(사용자 결정 ③, ADR-0010)부터는 그런 요청이 명령이면 재시도할 오류와 프로토콜 계층의 판정(`REPEATED_COUNTER`·`UNKNOWN_KEY_ID`·`INSUFFICIENT_PRIVILEGES` 포함)을 결과로 받지 않고 같은 요청에서 첫 사본의 응답을 시간 제한까지 기다린다(없으면 `Uncertain(Timeout(afterSend = true))`, §6). Go라면 쓰기 실패 오류로 끝났을 경로이고, Go에서 곧바로 오류인 재시도 대상 밖 fault도 이 경로에서는 `Uncertain`이 될 수 있다. 반복해도 안전한 조회(`VehicleInfoQueries`, `getState`)는 Go처럼 재시도한다. 알려진 한계: 재전송이 재시도하지 않는 전송 오류(`Disconnected` 등)로 끝나면 그 오류의 `Failure`이고, 프로토콜 계층에서 온 `UnknownResponse`·`BadResponse(mayHaveSucceeded = false)`는 값으로 가려낼 수 없어 결과로 둔다. 쓰기 전 실패(`FakeTransport.enqueueSendError`, Go `TestVehicleSendTimeout`의 포팅 — 실제 `BleTransport`의 쓰기 전 실패는 모두 재시도하지 않는 오류다)는 그대로 `Failure`이고 표시하지 않는다.
- Wire가 모르는 `whitelistOperationInformation`은 `UnknownKeychainCode(rawCode)`(Go `KeychainError{Code}`와 같은 정보 — 원시 코드를 `unknownFields`에서 되찾는다). 모르는 VCSEC `operationStatus`·Infotainment `actionStatus.result`는 Go처럼 그냥 통과(default 분기가 없다). 모르는 VCSEC `nominalError.genericError`는 Wire가 `NONE`으로 읽으므로 `unknownFields`에서 원시 코드를 되찾아 `UnknownVcsecError(rawCode)`로 보존한다(Go `vcsec.go:44-45`는 항상 실제 코드를 담는다; L58 해소, M4).
- `PendingRequest.close()`는 suspend하지 않고 플래그 + 채널 닫기만 한다(Go `closeHandler`는 즉시 맵에서 제거한다). 맵에서 지우는 것은 `Dispatcher`가 다음 `register`/`lookup` 때 지연 수행한다. 관찰 결과는 같다: 닫힌 요청에 온 응답은 "without registered handler"로 드롭된다.
- `Dispatcher.send`는 `Domain.DOMAIN_BROADCAST`도 `InvalidArgument`로 거부한다(Go도 `Domain_DOMAIN_BROADCAST`를 거부한다 — 동일 동작, 기록만).
- `Dispatcher`가 두 도메인(VCSEC, INFOTAINMENT)의 `SessionState`를 미리 만들어 둔다(Go는 `StartSession`이 부를 때 만든다). 그 결과 태그가 맞는 세션정보 응답이 오면 `HandshakeFlow.startSession`을 부르지 않은 도메인도 준비 상태가 된다 — Go는 등록되지 않은 도메인의 세션정보를 드롭한다. 핸드셰이크와 같은 신뢰 수준(HMAC 태그 검증)이라 관찰 가능한 안전 문제는 없다.
- `incoming`이 끝나면(BLE 연결 끊김) `Dispatcher.send`는 `NotConnected`를 돌려준다. Go의 `Send`는 `listen`이 반환할 때 `terminate`를 지우지 않으므로 오히려 성공한다(`dispatcher.go:350-351`) — 관찰 결과는 다르지만 더 안전한 방향(전송하지 않음)이다. `isListening`은 정지 중이거나(취소된 순간부터) 교대 대기 중(새 코루틴이 이전 코루틴의 종료를 기다리는 동안)에도 `false`다 — Go도 이 두 창에서 `Send`가 `ErrNotConnected`이므로 관찰 결과는 같다.
- `VehicleSession.disconnect()`는 `SessionCacheSync.store` 후 `Dispatcher.close()`를 부른다(반드시 이 순서 — `close()`가 먼저면 빈 세션을 저장해 이전 저장을 지운다). Go에서 이 저장은 `Vehicle.Disconnect` 자체가 아니라 CLI(`cmd/tesla-control/main.go`)의 `defer UpdateCachedSessions`다 — 이 라이브러리는 그 책임을 `VehicleSession`으로 옮겼다.
- 세션 캐시의 counter는 쓰기 **전에** 예약한다(H17, ADR-0016, §7.1): 인증 요청이 캐시가 덮지 않는 counter를 쓰기 전에 `counter + 16`을 저장하고, 모든 저장은 확정한 예약보다 낮게 쓰지 않는다. Go CLI는 종료 때 실제 마지막 counter를 저장하므로(`cmd/tesla-control/main.go:177`) 프로세스가 깨끗하게 끝나야 맞다. 캐시 바이트 모양(`SessionInfo`)은 같다. 차량은 앞으로 뛴 counter를 받아들인다(`internal/authentication/window.go:40-49`. `protocol.md` 726-728행은 클라이언트가 counter를 되돌리지 않는다는 규칙이다). 소진도 다르다: 예약 하나도 남지 않은 캐시 항목은 복원하지 않고, `0xFFFFFFFF`를 쓴 세션의 다음 인가는 `NoSession`이며 같은 차량 공개키의 다음 인증된 세션정보가 새 `Signer`를 만든다(같은 epoch면 counter가 차량의 값으로 내려갈 수 있다 — `protocol.md` 726-728행의 되돌림 금지와 다른 점, 차량이 받은 적 없는 counter다). Go는 로컬 롤오버 오류를 기한까지 되풀이하고 그 `Signer`로는 회복하지 못한다(`signer.go:103-110`은 counter를 내리지 않는다).
- `SendWithRetry.send`와 `VcsecCommands.execute`는 페이로드를 호출당 한 번만 `ByteString`으로 복사해 얼린다. Go `Vehicle.Send`(vehicle.go:236-238)도 한 번 복사하지만 Go `getVCSECResult`는 원본 슬라이스를 그대로 넘긴다 — 이 라이브러리가 더 엄격하다(호출자가 재시도 대기 중 배열을 바꿔도 재시도에 새어 들어가지 않는다).
- `HandshakeFlow.startSession`은 `Dispatcher.ALL_DOMAINS` 밖의 도메인에 대해 `RequiresKey`를 돌려준다(`dispatcher.session(domain) == null`이므로). Go `StartSession`은 그런 도메인의 세션을 그때 만든다 — M2는 `ALL_DOMAINS`(VCSEC, INFOTAINMENT) 두 개만 다루므로 관찰 가능한 차이는 없다.
- `BleTransport.send`가 프레임 중간(첫 청크 이후)에 취소되면 전송을 닫는다. Go `Connection.Send`는 `ctx`를 무시하고 끝까지 쓴다(`ble.go:108-127`).
- `BleTransport.close()`는 멱등이고 `incoming`을 완료한다. Go `Close`(`ble.go:89-92`)는 멱등 장치가 없고 `inbox`를 닫지 않는다(인터페이스 계약 `connector.go:48-52`는 멱등을 요구한다). 매뉴얼 `02-ble-transport.md` §13.7의 "멱등"은 계약 기준이다.
- 수신 버퍼는 64(Go 5), SDD §2.4 권고 그대로.
- 연결 재시도는 시도 사이에 1초를 둔다(FR-004). Go `NewConnectionFromScanResult`는 sleep 없이 반복한다(`ble.go:259-278`). 실패한 시도의 연결은 닫는다(Go는 닫지 않는다, `ble.go:280-360`). 다른 VIN의 광고를 `target`으로 주면 `InvalidArgument`(Go는 일반 오류, 재시도 없음 — 같은 결과).
- 오래된 캐시 감지·삭제는 Go에 없다(사용자 결정 2026-09-27). 같은 연결에서의 회복(무효화 뒤 `startSession()`)은 다음 항목에 적는다.
- 오래된 캐시로 판정된 세션은 무효화되어 `NoSession`을 돌려주고 `startSession()`이 같은 연결에서 새로 핸드셰이크한다(Go는 같은 연결에서 회복하지 못한다). 회복한 도메인은 핸드셰이크 저장에 다시 포함된다(`SessionCacheSync.markFresh`).
- `getState`는 응답에 `vehicleData`가 없으면 `Success(VehicleData())`를 돌려준다. Go `GetState`는 `(nil, nil)`이다(`state.go:86`). 근거는 §6 `getState` 항목.
- 닫힌 세션은 준비 상태가 아니다(`SessionState.isReady`는 `close()` 이후 false). 그래서 disconnect 뒤 `startSession()`은 캐시 세션에도 `NotConnected`다.
- 인증 없는 VCSEC 조회에서 응답에 기대한 필드가 없으면 `BadResponse("missing …")`다(Go `BodyControllerState`/`KeySummary`/`KeyInfoBySlot`은 nil, nil). `listKeys`는 첫 슬롯 실패를 돌려준다(Go `list-keys`는 실패 슬롯을 출력하고 계속한다). Wire가 모르는 잠금·개폐·역할·형태 값은 `UNKNOWN`이다(Wire 기본값으로 보이지 않게 `unknownFields`로 판별).
- 다른 공개키로 물은 `sessionInfo`(`Dispatcher.querySessionInfo`)의 응답 세션정보는 이 연결의 세션에 반영하지 않는다(`PendingRequest.acceptsSessionInfo = false`). Go는 반영을 시도하고 태그 불일치를 경고한다 — 캐시 복원 세션을 오래된 것으로 오판하는 것을 막는다. 이 연결의 키로 물으면 Go와 같이 반영한다.
- 기기 잠금으로 개인키를 쓸 수 없을 때(FR-037, #96, ADR-0014): 키가 `KeyLockedException`을 던지면 `Signer`·`SessionState`는 값으로 바꾸지 않고 전파하고, 디스패처가 그 응답을 받은 요청에 표시해 `HandshakeFlow`가 첫 응답 직후 `Failure(KeyStoreError.Locked)`로 끝낸다(차량이 응답에 실은 오류가 먼저). `retryWhileRetriable`은 `Locked`를 되풀이하지 않는다. 캐시 복원은 그 항목만 건너뛰고 캐시를 지우지 않는다(§7.1). Go는 키 `Exchange` 오류를 구별하지 않는다: 핸드셰이크는 "Session info error"를 남기고 `RetryInterval`마다 재전송하다 데드라인으로 끝나고, `LoadCache`는 전체 실패한다. 응답은 ECDH 전이라 인증되지 않았지만 Locked는 이 기기의 사실이고 응답의 상태는 쓰지 않는다.
- `setSeatHeater`는 좌석을 `SeatPosition` 선언 순서로 정렬해 담는다. Go `SetSeatHeater`는 맵 순회 순서로 담아(`climate.go:162`, Go 맵은 순서가 정해지지 않는다) 좌석이 둘 이상이면 바이트가 실행마다 달라진다. 원소 집합은 같고 이 라이브러리의 바이트만 결정적이다(공개 `Map`은 Swift 브리지에서 순서를 보장하지 않는다, M5 계획 결정 기록).
- `setCabinOverheatProtectionTemperature`는 전용 enum `CabinOverheatProtectionTemperature`(UNSPECIFIED, LOW, MEDIUM, HIGH)를 받는다. Go는 좌석 단계 `Level`을 `ClimateState_CopActivationTemp`로 캐스트한다(`climate.go:237-243`, `LevelOff` → Unspecified). 와이어 값 0~3은 같다. `UNSPECIFIED`가 기능을 끈다고 문서화하지 않는다(실차 의미 미확인).
- 인자 검증 오류의 문구: 앞좌석이 아닌 좌석의 `setSeatCooler`는 `InvalidArgument("invalid seat position for seat cooler: <SEAT>")`, 0..1440분 밖의 출발 시각인 `scheduleDeparture`는 `InvalidArgument("invalid departure time: <n> minutes after midnight (expected 0..1440)")`다. Go는 `invalid seat position`·`invalid departure time`만 돌려준다(`climate.go:19`, `charge.go:217`). 검사 조건과 시점(보내기 전, 세션 확인보다 먼저)은 Go와 같다. 출발 시각은 Go `time.Duration`(0~24h) 대신 분(`Int`)으로 받으므로 경계 1440분은 Go의 24h와 같다.
- `setVolume`은 NaN도 `InvalidArgument("invalid volume (should be in [0, 10])")`로 거부한다(M5 PR B). Go `SetVolume`은 `volume < 0 || volume > 10`만 검사하므로(`infotainment.go:98`) NaN은 두 비교가 모두 거짓이라 그대로 보낸다. 문구, 양 끝을 포함한 0..10 범위, -0.0 통과, ±무한대 거부는 Go와 같다.
- `disableValetMode`는 결과가 `Failure(InfotainmentRejected)`이고 사유(`result_reason.plain_text`)가 "already off"로 끝날 때만(대소문자 구분) `Success`로 바꾼다(M5 PR B). Go `SetValetMode`는 끌 때 모든 오류에 `strings.HasSuffix(err.Error(), "already off")`를 적용한다(`security.go:63`). Go의 차량 거절 문구는 "car could not execute command: <사유>"(`infotainment.go:42`)라 차량 거절에서는 결과가 같고, 다른 오류(전송·세션·시간 초과)의 문구가 우연히 "already off"로 끝나는 경우만 다르다(이 라이브러리는 그 오류를 그대로 돌려준다). 켤 때(`enableValetMode`)는 Go처럼 적용하지 않는다.
- `scheduleSoftwareUpdate`는 Go `time.Duration` 대신 초(`delaySeconds: Int`)를 받는다(M5 PR B). Go는 `int32(delay / time.Second)`로 초 미만을 버려 `offset_sec`에 담으므로(`infotainment.go:171`) 와이어 값은 같다. 두 쪽 모두 값을 검사하지 않는다(음수도 그대로 보낸다).

### 알려진 한계 (원본과 같은 동작)

| 항목 | 내용 | 상태 |
|---|---|---|
| 평문 응답 수용 | Go와 같이 `signature_data.AES_GCM_Response_data`가 없는 응답을 평문으로 받아들인다(`Dispatcher.decryptIfNeeded`, Go `dispatcher.go:301` "Decryption is a no-op for plaintext messages"). 2024.38 이전 펌웨어는 `FLAG_ENCRYPT_RESPONSE`를 무시하고 평문으로 답하기 때문이다(`pkg/protocol/protocol.md:751`). 평문 응답에는 인증 태그가 없으므로 BLE 링크 위의 제3자가 조회 데이터를 위조할 수 있다. 그래서 `16-lib-errors` "Reply authenticity"에 `getState`로 안전 판단을 하지 말라고 적는다. 평문 경로에는 도메인 검사가 없어 명령 응답도 예외가 아니며, 위조한 평문 VCSEC 응답을 받으면 차량이 실행하지 않았어도 `lock()` 같은 명령이 `Success`를 돌려줄 수 있다(`VcsecResponses.interpret`, `COMMAND_STATUS_ABSENT`, Go `vcsec.go:32-33, 175-180`). ADR-0015가 성공·데이터에 검증된 응답을 요구하기로 정했다(FR-105, Go와 의도적으로 다름, 2024.38 이전 펌웨어 미지원). 거부하더라도 fault만 담긴 평문 응답은 계속 분류해야 한다: 실차가 MTU fault를 평문으로 보내면(#118) 버려져 `Timeout`이 되어 #116이 막으려는 혼동이 생긴다(`mtuFaultWithAttachedSessionInfoStillRefreshesTheSession`이 경고한다). `BleTransport`의 DEBUG RX 헥사에는 평문 응답이 위치까지 그대로 보인다(Go `ble.go:76`과 같다). 복호화한 데이터가 아니므로 FR-112 위반은 아니다 | **정책 채택, 구현 대기** (ADR-0015, #118 첫 수집 뒤) |
