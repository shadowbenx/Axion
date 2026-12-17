package kizzy.gateway

import com.my.kizzy.domain.interfaces.Logger
import com.my.kizzy.domain.interfaces.NoOpLogger
import io.ktor.client.*
import io.ktor.client.plugins.websocket.*
import io.ktor.websocket.*
import kizzy.gateway.entities.Heartbeat
import kizzy.gateway.entities.Identify.Companion.toIdentifyPayload
import kizzy.gateway.entities.OutgoingPayload
import kizzy.gateway.entities.Payload
import kizzy.gateway.entities.PayloadData
import kizzy.gateway.entities.Ready
import kizzy.gateway.entities.Resume
import kizzy.gateway.entities.op.OpCode
import kizzy.gateway.entities.op.OpCode.*
import kizzy.gateway.entities.presence.Presence
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds

open class DiscordWebSocketImpl(
    private var token: String,
    private val logger: Logger = NoOpLogger
) : DiscordWebSocket {
    private val gatewayUrl = "wss://gateway.discord.gg/?v=10&encoding=json"
    private var websocket: DefaultClientWebSocketSession? = null
    private var sequence = 0
    private var sessionId: String? = null
    private var heartbeatInterval = 0L
    private var resumeGatewayUrl: String? = null
    private var heartbeatJob: Job? = null
    private var connectionJob: Job? = null
    @Volatile private var explicitlyClosed = false
    @Volatile private var connected = false
    @Volatile private var pendingPresence: Presence? = null
    @Volatile private var lastPresence: Presence? = null
    private var client: HttpClient = HttpClient {
        install(WebSockets)
    }
    private val scopeJob = SupervisorJob()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override val coroutineContext: CoroutineContext = scopeJob + Dispatchers.Default

    override suspend fun connect() {
        explicitlyClosed = false
        if (connectionJob?.isActive == true) return

        connectionJob = launch {
            var retryDelay = 1_000L
            while (isActive && !explicitlyClosed) {
                try {
                    val url = resumeGatewayUrl ?: gatewayUrl
                    logger.i("Gateway", "Connecting to Discord Gateway")
                    val session = client.webSocketSession(url)
                    websocket = session

                    session.incoming.receiveAsFlow().collect { frame ->
                        if (frame is Frame.Text) onMessage(frame.readText())
                    }

                    val close = session.closeReason?.await()
                    logger.w(
                        "Gateway",
                        "Socket closed: code=${close?.code}, reason=${close?.message}"
                    )
                    if (close?.code?.toInt() == 4007 || close?.code?.toInt() == 4009) {
                        sequence = 0
                        sessionId = null
                        resumeGatewayUrl = null
                    }
                    retryDelay = if (close?.code?.toInt() == 4000) 200L else 1_000L
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    // Never place exception payloads in user-visible logs; transport errors can
                    // include request details that should not be exposed alongside session data.
                    logger.e(
                        "Gateway",
                        "Discord Gateway connection failed (${exception.javaClass.simpleName})"
                    )
                    retryDelay = (retryDelay * 2).coerceAtMost(30_000L)
                } finally {
                    connected = false
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    websocket = null
                }

                if (!explicitlyClosed && isActive) delay(retryDelay)
            }
        }
    }

    private suspend fun onMessage(jsonString: String) {
        val payload = json.decodeFromString<Payload>(jsonString)
        logger.d("Gateway", "Received op:${payload.op}, seq:${payload.s}, event:${payload.t}")

        payload.s?.let { sequence = it }
        when (payload.op) {
            DISPATCH -> payload.handleDispatch(jsonString)
            HEARTBEAT -> sendHeartBeat()
            RECONNECT -> reconnectWebSocket()
            INVALID_SESSION -> handleInvalidSession()
            HELLO -> handleHello(jsonString)
            else -> Unit
        }
    }

    open fun Payload.handleDispatch(jsonString: String) {
        when (this.t.toString()) {
            "READY" -> {
                val ready = decodePayloadData<Ready>(jsonString) ?: return
                sessionId = ready.sessionId
                resumeGatewayUrl = ready.resumeGatewayUrl + "/?v=10&encoding=json"
                logger.i("Gateway", "Discord Gateway session is ready")
                connected = true
                launch { flushPendingPresence() }
            }
            "RESUMED" -> {
                connected = true
                logger.i("Gateway", "Discord Gateway session resumed")
                launch { flushPendingPresence() }
            }
        }
    }

    private suspend fun handleInvalidSession() {
        logger.i("Gateway", "Handling invalid session")
        delay(150)
        sendIdentify()
    }

    private suspend fun handleHello(jsonString: String) {
        if (sequence > 0 && !sessionId.isNullOrBlank()) sendResume() else sendIdentify()
        heartbeatInterval = decodePayloadData<Heartbeat>(jsonString)?.heartbeatInterval ?: return
        startHeartbeatJob(heartbeatInterval)
    }

    protected fun decodeReady(jsonString: String): Ready? = decodePayloadData(jsonString)

    private inline fun <reified T> decodePayloadData(jsonString: String): T? {
        return json.decodeFromString<PayloadData<T>>(jsonString).d
    }

    private suspend fun sendHeartBeat() {
        send(
            op = HEARTBEAT,
            d = if (sequence == 0) "null" else sequence.toString()
        )
    }

    private suspend fun reconnectWebSocket() {
        websocket?.close(
            CloseReason(code = 4000, message = "Attempting to reconnect")
        )
    }

    private suspend fun sendIdentify() {
        send(op = IDENTIFY, d = token.toIdentifyPayload())
    }

    private suspend fun sendResume() {
        send(
            op = RESUME,
            d = Resume(seq = sequence, sessionId = sessionId, token = token)
        )
    }

    private fun startHeartbeatJob(interval: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = launch {
            while (isActive && !explicitlyClosed) {
                sendHeartBeat()
                delay(interval)
            }
        }
    }

    private fun isSocketConnectedToAccount(): Boolean {
        return connected && websocket?.isActive == true
    }

    private suspend fun flushPendingPresence() {
        val queuedPresence = pendingPresence ?: lastPresence ?: return
        if (isSocketConnectedToAccount()) {
            send(op = PRESENCE_UPDATE, d = queuedPresence)
            if (pendingPresence === queuedPresence) pendingPresence = null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun isWebSocketConnected(): Boolean = isSocketConnectedToAccount()

    private suspend inline fun <reified T> send(op: OpCode, d: T?) {
        if (websocket?.isActive == true) {
            val payload = json.encodeToString(OutgoingPayload(op = op, d = d))
            websocket?.send(Frame.Text(payload))
        }
    }

    override fun clearCredentials() {
        token = ""
        close()
    }

    override fun close() {
        explicitlyClosed = true
        connected = false
        heartbeatJob?.cancel()
        heartbeatJob = null
        connectionJob?.cancel()
        connectionJob = null
        runBlocking {
            websocket?.close()
            websocket = null
            logger.i("Gateway", "Connection to gateway closed")
        }
        sequence = 0
        sessionId = null
        resumeGatewayUrl = null
        pendingPresence = null
        lastPresence = null
    }

    override suspend fun sendActivity(presence: Presence) {
        // Keep the latest activity so it can be restored after a Gateway resume.
        lastPresence = presence
        pendingPresence = presence
        if (isSocketConnectedToAccount()) {
            logger.i("Gateway", "Sending presence update")
            flushPendingPresence()
        }
    }
}
