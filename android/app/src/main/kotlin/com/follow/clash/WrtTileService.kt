package com.follow.clash

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.follow.clash.common.R as CommonR
import com.follow.clash.wrt.FlwClient
import com.follow.clash.wrt.FlwConnection
import com.follow.clash.wrt.FlwEndpointKind
import com.follow.clash.wrt.FlwStatus
import com.follow.clash.wrt.WrtTileGate
import com.follow.clash.wrt.shouldSkipLanForWrt
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WrtTileService : TileService() {
    private var listenScope: CoroutineScope? = null
    private var pollJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        activeTile = WeakReference(this)
        ensureSyncScheduled(applicationContext)
        listenScope?.cancel()
        listenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        applyCachedTile()
        pollJob = listenScope?.launch {
            refreshStatus(force = false)
            while (isActive) {
                delay(LISTEN_POLL_MS)
                refreshStatus(force = false)
            }
        }
    }

    override fun onClick() {
        super.onClick()
        openQuickPanel()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openQuickPanel() {
        val intent = Intent(this, WrtQuickActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onStopListening() {
        pollJob?.cancel()
        pollJob = null
        listenScope?.cancel()
        listenScope = null
        if (activeTile?.get() === this) {
            activeTile = null
        }
        super.onStopListening()
    }

    private fun refreshStatus(force: Boolean) {
        if (!gate.tryBeginRefresh()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastOkAtMs < MIN_REFRESH_GAP_MS && cachedStatus != null) {
            applyCachedTile()
            gate.endRefresh()
            return
        }
        refreshJob?.cancel()
        refreshJob = opScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching { fetchStatus(applicationContext) }
                }
                // Toggle may have preempted us after we started.
                if (gate.isToggling) return@launch
                result.fold(
                    onSuccess = { pair ->
                        cachedVia = pair.first
                        cacheAndApply(pair.second, failed = false)
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        cacheAndApply(null, failed = true)
                    },
                )
            } catch (_: CancellationException) {
                // cancelled by toggle or stop
            } finally {
                gate.endRefresh()
            }
        }
    }

    private fun cacheAndApply(status: FlwStatus?, failed: Boolean) {
        if (!failed && status != null) {
            cachedStatus = status
            lastOkAtMs = System.currentTimeMillis()
            lastFailed = false
        } else {
            lastFailed = true
        }
        applyTile(status, failed)
    }

    private fun applyCachedTile() {
        applyTile(cachedStatus, failed = lastFailed && cachedStatus == null)
    }

    private fun applyTile(status: FlwStatus?, failed: Boolean) {
        qsTile?.apply {
            state = when {
                status?.online == true -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            label = getString(CommonR.string.tile_wrt)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val viaLabel = when (cachedVia) {
                    FlwEndpointKind.LAN -> "内网"
                    FlwEndpointKind.REMOTE -> "外网"
                    null -> null
                }
                subtitle = when {
                    failed || status == null -> getString(CommonR.string.tile_wrt_offline)
                    status.online && viaLabel != null ->
                        "${getString(CommonR.string.tile_wrt_on)} · $viaLabel"
                    status.online -> getString(CommonR.string.tile_wrt_on)
                    viaLabel != null ->
                        "${getString(CommonR.string.tile_wrt_off)} · $viaLabel"
                    else -> getString(CommonR.string.tile_wrt_off)
                }
            }
            updateTile()
        }
    }

    companion object {
        private const val SYNC_JOB_ID = 91701
        private const val PERIODIC_SYNC_MS = 15 * 60 * 1000L
        private const val LISTEN_POLL_MS = 60_000L
        private const val MIN_REFRESH_GAP_MS = 45_000L

        private val opScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private val gate = WrtTileGate()

        @Volatile private var refreshJob: Job? = null
        @Volatile private var cachedStatus: FlwStatus? = null
        @Volatile private var cachedVia: FlwEndpointKind? = null
        @Volatile private var lastOkAtMs = 0L
        @Volatile private var lastFailed = false
        @Volatile private var activeTile: WeakReference<WrtTileService>? = null

        fun publishCache(status: FlwStatus?, via: FlwEndpointKind?, failed: Boolean) {
            if (!failed && status != null) {
                cachedStatus = status
                if (via != null) cachedVia = via
                lastOkAtMs = System.currentTimeMillis()
                lastFailed = false
                activeTile?.get()?.applyTile(status, failed = false)
            } else {
                lastFailed = true
                if (via != null) cachedVia = via
                activeTile?.get()?.applyTile(
                    cachedStatus,
                    failed = cachedStatus == null,
                )
            }
            val app = runCatching {
                com.follow.clash.common.GlobalState.application
            }.getOrNull() ?: return
            requestListeningState(app, ComponentName(app, WrtTileService::class.java))
        }

        private fun connectClient(context: Context): FlwClient {
            val prefs = context.getSharedPreferences(
                FlwConnection.PREFS_FILE,
                Context.MODE_PRIVATE,
            )
            val conn = FlwConnection.fromPrefs(prefs)
            if (!conn.isConfigured) {
                throw IllegalStateException("未配置")
            }
            return FlwClient.connect(
                conn,
                skipLan = context.shouldSkipLanForWrt(conn),
            )
        }

        private fun fetchStatus(context: Context): Pair<FlwEndpointKind, FlwStatus> {
            val client = connectClient(context)
            return client.via to client.status()
        }

        fun ensureSyncScheduled(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(SYNC_JOB_ID) != null) return
            val component = ComponentName(context, WrtStatusSyncJob::class.java)
            val info = JobInfo.Builder(SYNC_JOB_ID, component)
                .setPeriodic(PERIODIC_SYNC_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build()
            scheduler.schedule(info)
        }

        fun syncFromJob(context: Context, onDone: () -> Unit) {
            opScope.launch {
                try {
                    if (!gate.tryBeginRefresh()) return@launch
                    val now = System.currentTimeMillis()
                    if (now - lastOkAtMs < MIN_REFRESH_GAP_MS && cachedStatus != null) {
                        gate.endRefresh()
                        requestListeningState(
                            context,
                            ComponentName(context, WrtTileService::class.java),
                        )
                        return@launch
                    }
                    try {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { fetchStatus(context) }
                        }
                        if (gate.isToggling) return@launch
                        result.fold(
                            onSuccess = { pair ->
                                cachedVia = pair.first
                                cachedStatus = pair.second
                                lastOkAtMs = System.currentTimeMillis()
                                lastFailed = false
                                activeTile?.get()?.applyTile(pair.second, failed = false)
                            },
                            onFailure = {
                                lastFailed = true
                                activeTile?.get()?.applyTile(null, failed = true)
                            },
                        )
                        requestListeningState(
                            context,
                            ComponentName(context, WrtTileService::class.java),
                        )
                    } finally {
                        gate.endRefresh()
                    }
                } finally {
                    onDone()
                }
            }
        }
    }
}
