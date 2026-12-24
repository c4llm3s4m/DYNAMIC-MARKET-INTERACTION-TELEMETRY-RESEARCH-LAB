package com.siam.dmiatrl.data.network

import android.util.Log
import com.siam.dmiatrl.data.model.ConnectionState
import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.random.Random

/**
 * Single-symbol Binance USD-M Futures kline WebSocket client.
 *
 * Design choices for low-latency, ordered streaming:
 * - Parses frames directly on the OkHttp WebSocket reader thread (no coroutine-per-frame).
 * - Uses identity guards to ignore callbacks from stale sockets after reconnect/switch.
 * - Tracks reconnect attempts with exponential backoff + jitter.
 * - Runs a watchdog for silent freezes (>30s) and Binance's 24h forced disconnect (23h50m).
 * - Re-starts the watchdog whenever [subscribe] is active after [disconnect].
 */
class BinanceKlineWsClient(
    private val scope: CoroutineScope,
    private val wsUrl: String = DEFAULT_WS_URL,
    okHttpClient: OkHttpClient? = null
) {
    companion object {
        const val DEFAULT_WS_URL = "wss://fstream.binance.com/market/stream"
        private const val NORMAL_CLOSURE_CODE = 1000
        private const val WATCHDOG_INTERVAL_MS = 5_000L
        private const val STALE_TICK_THRESHOLD_MS = 30_000L
        private const val PROACTIVE_RECONNECT_MS = 23L * 3_600_000L + 50L * 60_000L
        private const val BASE_RECONNECT_MS = 1_000L
        private const val MAX_RECONNECT_MS = 30_000L

        fun streamName(symbol: String, timeframe: Timeframe): String =
            "${symbol.trim().lowercase(Locale.US)}@kline_${timeframe.apiValue}"

        fun computeReconnectDelayMs(attempt: Int, jitterFactor: Double = Random.nextDouble(0.8, 1.2)): Long {
            val base = min(BASE_RECONNECT_MS * (1L shl attempt.coerceIn(0, 5)), MAX_RECONNECT_MS)
            return (base * jitterFactor).toLong().coerceIn(800L, 36_000L)
        }
    }

    private val client: OkHttpClient = okHttpClient ?: OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val lock = Any()
    private val requestId = AtomicInteger(1)
    private val lastTickMs = AtomicLong(0L)
    private val connectedAtMs = AtomicLong(0L)

    private var activeSocket: WebSocket? = null
    private var activeStream: String? = null
    private var targetStream: String? = null
    private var isSocketOpen = false
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var reconnectAttempt = 0
    private var isStopped = true

    private val _klineFlow = MutableSharedFlow<ParsedWsKline>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val klineFlow: SharedFlow<ParsedWsKline> = _klineFlow.asSharedFlow()

    private val _connectionState = MutableStateFlow(ConnectionState.CONNECTING)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _reconnectedSignal = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val reconnectedSignal: SharedFlow<Unit> = _reconnectedSignal.asSharedFlow()

    val lastTickTimestampMs: Long
        get() = lastTickMs.get()

    fun subscribe(symbol: String, timeframe: Timeframe) {
        val desired = streamName(symbol, timeframe)
        synchronized(lock) {
            isStopped = false
            val previous = targetStream
            targetStream = desired
            startWatchdogLocked()

            val socket = activeSocket
            if (socket != null) {
                if (!isSocketOpen) {
                    // Socket handshake is in progress; onOpen will subscribe to targetStream.
                    return
                }
                if (activeStream == desired && previous == desired) {
                    return
                }
                activeStream?.let { sendSubscription(socket, "UNSUBSCRIBE", it) }
                sendSubscription(socket, "SUBSCRIBE", desired)
                activeStream = desired
                lastTickMs.set(System.currentTimeMillis())
            } else {
                connectLocked()
            }
        }
    }

    fun disconnect() {
        val socketToClose: WebSocket?
        synchronized(lock) {
            isStopped = true
            isSocketOpen = false
            reconnectJob?.cancel()
            reconnectJob = null
            watchdogJob?.cancel()
            watchdogJob = null
            activeStream = null
            socketToClose = activeSocket
            activeSocket = null
        }
        socketToClose?.close(NORMAL_CLOSURE_CODE, "Client stopped")
    }

    private fun connectLocked() {
        if (isStopped || targetStream == null) return
        activeSocket?.cancel()
        activeSocket = null
        isSocketOpen = false
        _connectionState.value = if (reconnectAttempt == 0) {
            ConnectionState.CONNECTING
        } else {
            ConnectionState.RECONNECTING
        }

        val wasReconnect = reconnectAttempt > 0
        val request = Request.Builder().url(wsUrl).build()
        Log.d("DMIATRL_WS", "Connecting to $wsUrl for stream=$targetStream attempt=$reconnectAttempt")
        activeSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val streamToSub: String
                synchronized(lock) {
                    if (isStopped || activeSocket !== webSocket) {
                        webSocket.close(NORMAL_CLOSURE_CODE, "Stale socket")
                        return
                    }
                    isSocketOpen = true
                    reconnectAttempt = 0
                    connectedAtMs.set(System.currentTimeMillis())
                    lastTickMs.set(System.currentTimeMillis())
                    streamToSub = targetStream ?: return
                    activeStream = streamToSub
                    sendSubscription(webSocket, "SUBSCRIBE", streamToSub)
                    _connectionState.value = ConnectionState.LIVE
                    Log.d("DMIATRL_WS", "OPEN HTTP ${response.code}, subscribed $streamToSub")
                }
                if (wasReconnect) {
                    _reconnectedSignal.tryEmit(Unit)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (isStopped || activeSocket !== webSocket) return
                if (BinanceParsers.isSubscribeAck(text)) {
                    Log.d("DMIATRL_WS", "ACK: $text")
                    return
                }
                val parsed = BinanceParsers.parseWsKlineFrame(text) ?: return
                lastTickMs.set(System.currentTimeMillis())
                if (_connectionState.value != ConnectionState.LIVE) {
                    _connectionState.value = ConnectionState.LIVE
                }
                _klineFlow.tryEmit(parsed)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d("DMIATRL_WS", "CLOSING $code $reason")
                webSocket.close(NORMAL_CLOSURE_CODE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d("DMIATRL_WS", "CLOSED $code $reason")
                handleDisconnect(webSocket)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e("DMIATRL_WS", "FAILURE http=${response?.code} err=${t.javaClass.simpleName}: ${t.message}")
                handleDisconnect(webSocket)
            }
        })
    }

    private fun sendSubscription(socket: WebSocket, method: String, stream: String) {
        val id = requestId.getAndIncrement()
        socket.send("{\"method\":\"$method\",\"params\":[\"$stream\"],\"id\":$id}")
    }

    private fun handleDisconnect(socket: WebSocket) {
        synchronized(lock) {
            if (activeSocket !== socket) return
            activeSocket = null
            activeStream = null
            if (isStopped) return
            if (reconnectJob?.isActive == true) return
            val delayMs = computeReconnectDelayMs(reconnectAttempt)
            reconnectAttempt++
            _connectionState.value = ConnectionState.RECONNECTING
            reconnectJob = scope.launch {
                delay(delayMs)
                synchronized(lock) {
                    if (!isStopped && activeSocket == null) {
                        connectLocked()
                    }
                }
            }
        }
    }

    private fun startWatchdogLocked() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                val now = System.currentTimeMillis()
                synchronized(lock) {
                    if (isStopped || activeSocket == null || targetStream == null) return@synchronized
                    val tickAge = now - lastTickMs.get()
                    val uptime = now - connectedAtMs.get()
                    val isStale = connectedAtMs.get() > 0L &&
                        uptime >= STALE_TICK_THRESHOLD_MS &&
                        tickAge > STALE_TICK_THRESHOLD_MS
                    val needs24hCycle = connectedAtMs.get() > 0L && uptime >= PROACTIVE_RECONNECT_MS
                    if (isStale) {
                        _connectionState.value = ConnectionState.STALE
                    }
                    if (isStale || needs24hCycle) {
                        val staleSocket = activeSocket
                        activeSocket = null
                        activeStream = null
                        staleSocket?.close(NORMAL_CLOSURE_CODE, "Watchdog reconnect")
                        reconnectAttempt++
                        connectLocked()
                    }
                }
            }
        }
    }
}
