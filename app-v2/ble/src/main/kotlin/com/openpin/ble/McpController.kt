package com.openpin.ble

import com.openpin.archive.ArchiveRepository
import com.openpin.archive.McpCallEntity
import com.openpin.mcp.McpHttpServer
import com.openpin.mcp.McpServerCore
import com.openpin.mcp.McpServerState
import com.openpin.mcp.McpToolHandler
import com.openpin.mcp.McpTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class McpRuntimeState(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val port: Int = McpConfigStore.DEFAULT_PORT,
    val host: String? = null,
    val error: String? = null,
    val tokenMasked: String = "",
)

/**
 * Owns the MCP HTTP server lifecycle. The foreground service starts and stops
 * this controller; the screens only observe state/calls and issue start/stop.
 */
class McpController(
    private val archive: ArchiveRepository,
    private val config: McpConfigStore,
    private val networkPolicy: NetworkPolicy,
    private val scope: CoroutineScope,
    private val strings: BleStrings,
) {

    private val _state = MutableStateFlow(
        McpRuntimeState(
            enabled = config.enabled,
            port = config.port,
            // The Keystore mask is filled asynchronously below.
            tokenMasked = "",
        )
    )
    val state: StateFlow<McpRuntimeState> = _state.asStateFlow()

    private val _calls = MutableStateFlow<List<McpCallEntity>>(emptyList())
    val calls: StateFlow<List<McpCallEntity>> = _calls.asStateFlow()

    private var server: McpHttpServer? = null
    private var stateJob: Job? = null
    private var networkCloseable: AutoCloseable? = null

    init {
        refreshCalls()
        scope.launch {
            val mask = withContext(Dispatchers.IO) { config.maskedToken() }
            _state.value = _state.value.copy(tokenMasked = mask)
        }
    }

    @Synchronized
    fun start(): Boolean {
        if (server != null) return true
        if (!networkPolicy.isLocalWifi()) {
            _state.value = _state.value.copy(
                running = false,
                error = strings.get(R.string.mcp_wifi_required),
            )
            return false
        }
        val host = networkPolicy.localIpv4()
        if (host.isNullOrBlank()) {
            _state.value = _state.value.copy(
                running = false,
                error = strings.get(R.string.mcp_no_ipv4),
            )
            return false
        }
        val token = config.token()
        if (token.isBlank()) {
            _state.value = _state.value.copy(
                error = strings.get(R.string.mcp_token_unavailable),
                running = false,
            )
            return false
        }
        val dataSource = McpDataSourceImpl(archive)
        val coreProvider = {
            McpServerCore(
                tools = McpTools.all,
                handler = McpToolHandler { name, arguments ->
                    dataSource.call(name, arguments)
                },
            )
        }
        val next = McpHttpServer(
            token = token,
            port = config.port,
            bindAddress = host,
            coreProvider = coreProvider,
            onCall = ::recordCall,
        )
        val started = next.start()
        if (!started) {
            val error = (next.state.value as? McpServerState.Error)?.message
                ?: strings.get(R.string.mcp_start_failed)
            _state.value = _state.value.copy(
                running = false,
                error = error,
                tokenMasked = config.maskedToken(),
            )
            return false
        }
        server = next
        config.setEnabled(true)
        _state.value = McpRuntimeState(
            enabled = true,
            running = true,
            port = next.boundPort.takeIf { it > 0 } ?: config.port,
            host = host,
            tokenMasked = config.maskedToken(),
        )
        networkCloseable?.close()
        networkCloseable = networkPolicy.observe { currentHost ->
            synchronized(this@McpController) {
                if (server == null) return@synchronized
                when {
                    currentHost == null -> {
                        stateJob?.cancel()
                        stateJob = null
                        server?.stop()
                        server = null
                        networkCloseable?.close()
                        networkCloseable = null
                        config.setEnabled(false)
                        _state.value = _state.value.copy(
                            enabled = false,
                            running = false,
                            error = strings.get(R.string.mcp_wifi_lost),
                        )
                    }
                    currentHost != host -> {
                        // DHCP renewal or roaming: rebind to the new Wi-Fi address.
                        stateJob?.cancel()
                        stateJob = null
                        server?.stop()
                        server = null
                        networkCloseable?.close()
                        networkCloseable = null
                        config.setEnabled(true)
                        start()
                    }
                }
            }
        }
        stateJob?.cancel()
        stateJob = scope.launch {
            next.state.collect { state ->
                when (state) {
                    is McpServerState.Running -> _state.value = _state.value.copy(
                        running = true,
                        port = state.port,
                        error = null,
                    )
                    is McpServerState.Error -> _state.value = _state.value.copy(
                        running = false,
                        error = state.message,
                    )
                    McpServerState.Stopped -> _state.value = _state.value.copy(running = false)
                }
            }
        }
        refreshCalls()
        return true
    }

    @Synchronized
    fun stop() {
        config.setEnabled(false)
        stateJob?.cancel()
        stateJob = null
        networkCloseable?.close()
        networkCloseable = null
        server?.stop()
        server = null
        _state.value = McpRuntimeState(
            enabled = false,
            running = false,
            port = config.port,
            tokenMasked = _state.value.tokenMasked,
        )
    }

    /** Rotates the token and keeps the server running if it was actually running. */
    @Synchronized
    fun rotateToken() {
        val wasRunning = server != null
        stateJob?.cancel()
        stateJob = null
        networkCloseable?.close()
        networkCloseable = null
        server?.stop()
        server = null
        config.rotateToken()
        if (wasRunning) start() else _state.value = _state.value.copy(
            tokenMasked = config.maskedToken(),
            running = false,
        )
    }

    fun refreshCalls() {
        scope.launch {
            _calls.value = withContext(Dispatchers.IO) { archive.mcpCalls(50) }
        }
    }

    private fun recordCall(log: com.openpin.mcp.McpCallLog) {
        scope.launch {
            withContext(Dispatchers.IO) {
                archive.recordMcpCall(
                    McpCallEntity(
                        id = UUID.randomUUID().toString(),
                        clientName = log.clientName,
                        tool = log.tool,
                        status = log.status,
                        latencyMs = log.latencyMs,
                        detail = null,
                        createdAtMs = System.currentTimeMillis(),
                    )
                )
            }
            refreshCalls()
        }
    }
}
