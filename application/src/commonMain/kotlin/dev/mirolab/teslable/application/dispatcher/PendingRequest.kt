// Ported from vehicle-command@a4b43c1 internal/dispatcher/receiver.go (Apache-2.0)
// receiverKey, receiver, expired
package dev.mirolab.teslable.application.dispatcher

import com.tesla.generated.universalmessage.Domain
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.protocol.SlidingWindow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.SelectClause1
import okio.ByteString
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.TimeMark

/** Go `receiverKey`: `(routing_address, request_uuid | VCSEC면 EMPTY, from domain)`. `toString`은 Go `String()`과 같은 꼴. */
internal data class PendingKey(
    val address: ByteString,
    val uuid: ByteString,
    val domain: Domain,
) {
    override fun toString(): String = "<${address.hex()}-${uuid.hex()}: $domain>"
}

/**
 * 보낸 요청 하나에 대한 응답 대기(Go `receiver`). 응답은 [receive]로 순서대로 받는다(버퍼 [BUFFER_SIZE], 가득 차면 디스패처가 드롭).
 * 다 쓰면 반드시 [close]한다(`use {}` 권장) — 닫지 않으면 디스패처가 뒤늦은 응답을 이 요청에 계속 배달한다.
 * [close]는 suspend하지 않는 플래그 + 채널 닫기라서 취소 중 `finally`에서도 안전하다; 맵 제거는 디스패처가 지연 수행한다.
 */
public class PendingRequest internal constructor(
    internal val key: PendingKey,
    requestHash: ByteArray?,
    private val sentAt: TimeMark,
    /** false면 응답의 세션정보로 세션을 갱신하지 않는다 — 다른 공개키로 물은 `sessionInfo`(설계 구체화 3). */
    internal val acceptsSessionInfo: Boolean = true,
    /** 원본에 없음 — 디스패처가 요청마다 매기는 불투명한 시도 번호(관찰 로그 `attempt=`, 재시도는 새 번호). 다른 뜻은 없다. */
    internal val attempt: Long = 0,
    @Volatile private var queryObservation: QueryObservation? = null,
) : AutoCloseable {
    // Fixed at registration even when the observation retires during receiver replacement.
    internal val driveProbe = queryObservation?.driveProbe == true
    private val channel = Channel<RoutableMessage>(BUFFER_SIZE)
    private val requestHashBytes: ByteArray? = requestHash?.copyOf()

    @Volatile
    private var closed = false

    @Volatile
    private var lockedKey = false

    @Volatile
    private var failedWrite = false

    /** Go `receiver.antireplay`: 이 요청의 응답 counter 슬라이딩 윈도우(32). 수신 코루틴만 갱신한다. */
    internal val antiReplay: SlidingWindow = SlidingWindow()

    /** 응답 AAD의 REQUEST_HASH(Go `receiver.requestID`, `RequestHash.of(요청)`). 인증하지 않은 요청이면 null. 사본. */
    public val requestHash: ByteArray? get() = requestHashBytes?.copyOf()

    /** 매칭 키의 uuid(Infotainment 16바이트, VCSEC는 빈 배열). 로그·테스트용. */
    public val uuid: ByteArray get() = key.uuid.toByteArray()

    /** [close] 뒤 true. 디스패처가 맵에서 지운다. */
    internal val isClosed: Boolean get() = closed

    /**
     * 이 요청의 응답에 실린 세션정보를 기기 잠금 때문에 반영하지 못했는지(FR-037, #96, Go에 없음). 수신 코루틴이 그 응답을 전달하기
     * **전에** 세우므로 응답을 받은 쪽에서 보인다. 내려가지 않지만 요청마다 새 객체라 다음 시도에 남지 않는다. 요청 하나의 첫 응답만 보는
     * 핸드셰이크([HandshakeFlow])만 읽는다.
     */
    internal val keyLocked: Boolean get() = lockedKey

    /** 수신 코루틴이 [keyLocked]를 세운다. */
    internal fun markKeyLocked() {
        lockedKey = true
    }

    /**
     * 이 요청의 쓰기를 부른 뒤 쓰기가 실패해, 전송 루프가 같은 바이트를 다시 썼는지(원본에 없음, ADR-0010 2026-11-08 개정). 그러면 차량이
     * 첫 사본을 받아 실행했을 수 있고, 다시 보낸 사본에 대한 거부는 중복 사본에 대한 거부일 수 있다. [Dispatcher]의 전송 루프가 재시도 대기
     * 전에 세우고 내리지 않는다(요청마다 새 객체라 다음 시도에 남지 않는다). 쓰기를 부르기 전의 실패는 세우지 않는다.
     */
    internal val hadFailedWrite: Boolean get() = failedWrite

    /** 전송 루프가 [hadFailedWrite]를 세운다. */
    internal fun markFailedWrite() {
        failedWrite = true
    }

    /** Go `Recv()`의 `select` 용 절. */
    internal val onReceive: SelectClause1<RoutableMessage> get() = channel.onReceive

    /**
     * 다음 응답을 기다린다(Go `<-recv.Recv()`).
     * @throws kotlinx.coroutines.channels.ClosedReceiveChannelException [close] 뒤 버퍼에 남아 있던 응답을 모두 받은
     *   다음에 발생한다 — 버퍼가 남아 있는 동안은 계속 받을 수 있다.
     */
    public suspend fun receive(): RoutableMessage = channel.receive()

    /** 기다리지 않고 다음 응답을 꺼낸다. 없거나 닫혔으면 null. */
    public fun tryReceive(): RoutableMessage? = channel.tryReceive().getOrNull()

    /** 디스패처가 부른다: 버퍼가 가득 찼거나 닫혔으면 false(드롭). Go `select { case handler.ch <- message: default: }`. */
    internal fun deliver(message: RoutableMessage): Boolean = channel.trySend(message).isSuccess

    /** Go `expired`: 요청을 보낸 지 [lifetime]이 지났으면 동봉 세션정보를 버려야 한다. */
    internal fun expired(lifetime: Duration): Boolean = sentAt.elapsedNow() > lifetime

    internal val observingQuery: Boolean get() = queryObservation != null

    internal fun recordQueryReply(unverifiedMtuFault: Boolean) {
        queryObservation?.record(attempt, unverifiedMtuFault)
    }

    internal fun retireQueryObservation() {
        queryObservation?.retire(attempt)
        queryObservation = null
    }

    /** Go `Close()`: 더 이상 응답을 받지 않는다. 멱등. */
    override fun close() {
        retireQueryObservation()
        closed = true
        channel.close()
    }

    /** 상수. */
    public companion object {
        /** Go `receiverBufferSize`: 요청당 응답 버퍼. */
        public const val BUFFER_SIZE: Int = 10
    }
}

/**
 * 원본에 없음 — 관찰 로그 전용(Go에는 이런 진단 로그가 없다, ADR-0015, #118). 이 연결에서 닫힌 요청의 `(PendingKey, attempt)`를 FIFO로 [LIMIT]개까지
 * 기억해 늦게 온 응답을 보낸 시도와 잇는다. 요청 객체는 쥐지 않는다: 버퍼에 남은 복호화한 응답을 더 오래 살려 두지 않는다. 스레드 안전하지 않다 — 호출자가 잠근다.
 */
internal class ClosedRequestHistory {
    private val attempts = LinkedHashMap<PendingKey, Long>()
    private var forgottenThrough = 0L

    /** 넣고, 상한을 넘으면 가장 오래된 항목을 밀어낸다. [forget]으로 잊은 시도는 넣지 않는다. */
    fun add(
        key: PendingKey,
        attempt: Long,
    ) {
        if (attempt <= forgottenThrough) return
        attempts[key] = attempt
        if (attempts.size > LIMIT) attempts.remove(attempts.keys.first())
    }

    /** [key]의 시도 번호. 이력에 없으면 null. 찾아도 항목은 남긴다: 늦은 응답은 또 올 수 있다. */
    fun attemptOf(key: PendingKey): Long? = attempts[key]

    /**
     * 연결이 끝났다: [lastAttempt]까지의 시도를 잊는다. 이력만 비우면 모자란다 — 끊길 때 열려 있던 요청은 호출자가 시간 초과로 그 뒤에 닫으므로 다음 연결의
     * 이력으로 들어온다.
     */
    fun forget(lastAttempt: Long) {
        forgottenThrough = lastAttempt
        attempts.clear()
    }

    private companion object {
        /** 이력 상한. */
        const val LIMIT = 32
    }
}
