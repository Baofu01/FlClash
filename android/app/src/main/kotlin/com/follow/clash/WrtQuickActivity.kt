package com.follow.clash

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import com.follow.clash.common.Components
import com.follow.clash.common.R as CommonR
import com.follow.clash.wrt.FlwClient
import com.follow.clash.wrt.FlwConnection
import com.follow.clash.wrt.FlwEndpointKind
import com.follow.clash.wrt.FlwStatus
import com.follow.clash.wrt.shouldSkipLanForWrt
import java.util.Locale
import java.util.function.Consumer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * QS shortcut panel for FlClash Wrt — iOS Control Center / Settings look with
 * real cross-window glass blur (API 31+) per AOSP window-blurs guidance.
 */
class WrtQuickActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var opJob: Job? = null
    private var applyingUi = false
    private var client: FlwClient? = null
    private var status: FlwStatus? = null
    private var selectedMode = "smart"

    private lateinit var viaBadge: TextView
    private lateinit var proxySubtitle: TextView
    private lateinit var summary: TextView
    private lateinit var health: TextView
    private lateinit var modeHint: TextView
    private lateinit var busy: ProgressBar
    private lateinit var proxySwitch: Switch
    private lateinit var bootSwitch: Switch
    private lateinit var modeGroup: LinearLayout
    private lateinit var refreshBtn: TextView
    private lateinit var openFullBtn: TextView

    private var windowBackgroundDrawable: Drawable? = null
    private var blurListener: Consumer<Boolean>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupGlassWindow()
        setContentView(R.layout.activity_wrt_quick)
        bindViews()
        setControlsEnabled(false)
        refreshBtn.setOnClickListener { load(forceToast = true) }
        openFullBtn.setOnClickListener { openFullSettings() }
        proxySwitch.setOnCheckedChangeListener { _, checked ->
            if (applyingUi) return@setOnCheckedChangeListener
            runOp(
                successToast = {
                    getString(
                        if (checked) CommonR.string.tile_wrt_toast_on
                        else CommonR.string.tile_wrt_toast_off,
                    )
                },
            ) {
                client!!.setOnline(checked)
            }
        }
        bootSwitch.setOnCheckedChangeListener { _, checked ->
            if (applyingUi) return@setOnCheckedChangeListener
            runOp(successToast = {
                getString(
                    if (checked) CommonR.string.wrt_panel_boot_on
                    else CommonR.string.wrt_panel_boot_off,
                )
            }) {
                client!!.setBoot(checked)
            }
        }
        for (i in 0 until modeGroup.childCount) {
            val child = modeGroup.getChildAt(i)
            child.setOnClickListener {
                if (applyingUi || !child.isEnabled) return@setOnClickListener
                val mode = child.tag as? String ?: return@setOnClickListener
                if (mode == status?.mode) return@setOnClickListener
                selectModeSegment(mode)
                runOp(successToast = { getString(CommonR.string.wrt_panel_mode_ok) }) {
                    client!!.setMode(mode)
                }
            }
        }
        selectModeSegment("smart")
        load(forceToast = false)
    }

    override fun onDestroy() {
        opJob?.cancel()
        scope.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurListener?.let { windowManager.removeCrossWindowBlurEnabledListener(it) }
        }
        super.onDestroy()
    }

    private fun setupGlassWindow() {
        windowBackgroundDrawable = getDrawable(R.drawable.wrt_glass_window)?.mutate()
        window.setBackgroundDrawable(windowBackgroundDrawable)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            setupWindowBlurListener()
        } else {
            updateWindowForBlurs(false)
        }
    }

    private fun setupWindowBlurListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val listener = Consumer<Boolean> { enabled -> updateWindowForBlurs(enabled) }
        blurListener = listener
        window.decorView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                windowManager.addCrossWindowBlurEnabledListener(listener)
            }

            override fun onViewDetachedFromWindow(v: View) {
                windowManager.removeCrossWindowBlurEnabledListener(listener)
            }
        })
    }

    private fun updateWindowForBlurs(blursEnabled: Boolean) {
        val glassOn = blursEnabled && BACKGROUND_BLUR_RADIUS > 0
        windowBackgroundDrawable?.alpha =
            if (glassOn) WINDOW_BG_ALPHA_WITH_BLUR else WINDOW_BG_ALPHA_NO_BLUR
        window.setDimAmount(
            if (blursEnabled && BLUR_BEHIND_RADIUS > 0) DIM_WITH_BLUR else DIM_NO_BLUR,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setBackgroundBlurRadius(BACKGROUND_BLUR_RADIUS)
            val attrs = window.attributes
            attrs.blurBehindRadius = BLUR_BEHIND_RADIUS
            window.attributes = attrs
        }
    }

    private fun bindViews() {
        viaBadge = findViewById(R.id.wrt_via_badge)
        proxySubtitle = findViewById(R.id.wrt_proxy_subtitle)
        summary = findViewById(R.id.wrt_summary)
        health = findViewById(R.id.wrt_health)
        modeHint = findViewById(R.id.wrt_mode_hint)
        busy = findViewById(R.id.wrt_busy)
        proxySwitch = findViewById(R.id.wrt_proxy_switch)
        bootSwitch = findViewById(R.id.wrt_boot_switch)
        modeGroup = findViewById(R.id.wrt_mode_group)
        refreshBtn = findViewById(R.id.wrt_refresh)
        openFullBtn = findViewById(R.id.wrt_open_full)
    }

    private fun load(forceToast: Boolean) {
        runOp(
            connectIfNeeded = true,
            successToast = {
                if (forceToast) getString(CommonR.string.wrt_panel_refreshed) else null
            },
        ) {
            ensureClient().status()
        }
    }

    private fun runOp(
        connectIfNeeded: Boolean = false,
        successToast: (() -> String?)? = null,
        block: () -> FlwStatus,
    ) {
        if (opJob?.isActive == true) {
            toast(getString(CommonR.string.tile_wrt_toast_busy))
            return
        }
        setBusy(true)
        opJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (connectIfNeeded || client == null) {
                            ensureClient()
                        }
                        block()
                    }
                }
                result.fold(
                    onSuccess = { next ->
                        status = next
                        applyStatus(next, client?.via)
                        WrtTileService.publishCache(next, client?.via, failed = false)
                        successToast?.invoke()?.takeIf { it.isNotBlank() }?.let(::toast)
                    },
                    onFailure = { error ->
                        status?.let { applyStatus(it, client?.via) }
                        val raw = error.message?.trim().orEmpty()
                        val nice = FlwClient.humanizeMessage(raw.ifEmpty { "操作失败" })
                        when {
                            raw.contains("未配置") || nice.contains("未配置") -> {
                                viaBadge.text = getString(CommonR.string.tile_wrt_offline)
                                summary.text = getString(CommonR.string.wrt_panel_not_configured)
                                setControlsEnabled(false)
                                openFullBtn.isEnabled = true
                                refreshBtn.isEnabled = true
                                toast(getString(CommonR.string.wrt_panel_not_configured))
                            }
                            else -> toast(nice.ifBlank { getString(CommonR.string.tile_wrt_toast_fail) })
                        }
                        WrtTileService.publishCache(status, client?.via, failed = true)
                    },
                )
            } finally {
                setBusy(false)
            }
        }
    }

    private fun ensureClient(): FlwClient {
        client?.let { return it }
        val prefs = getSharedPreferences(FlwConnection.PREFS_FILE, MODE_PRIVATE)
        val conn = FlwConnection.fromPrefs(prefs)
        if (!conn.isConfigured) {
            throw IllegalStateException("未配置")
        }
        val next = FlwClient.connect(
            conn,
            skipLan = shouldSkipLanForWrt(conn),
        )
        client = next
        return next
    }

    private fun applyStatus(status: FlwStatus, via: FlwEndpointKind?) {
        applyingUi = true
        try {
            viaBadge.text = when (via) {
                FlwEndpointKind.LAN -> getString(CommonR.string.wrt_panel_via_lan)
                FlwEndpointKind.REMOTE -> getString(CommonR.string.wrt_panel_via_remote)
                null -> getString(CommonR.string.tile_wrt_offline)
            }
            proxySwitch.isChecked = status.online
            proxySubtitle.text = if (status.online) {
                val ver = status.version?.takeIf { it.isNotBlank() }
                if (ver != null) {
                    "${getString(CommonR.string.wrt_panel_running)} · $ver"
                } else {
                    getString(CommonR.string.wrt_panel_running)
                }
            } else {
                getString(CommonR.string.wrt_panel_stopped)
            }
            summary.text = getString(
                CommonR.string.wrt_panel_traffic,
                formatBytes(status.down),
                formatBytes(status.up),
                status.count,
            )
            val healthText = status.healthText?.trim().orEmpty()
            if (healthText.isNotEmpty()) {
                health.visibility = View.VISIBLE
                health.text = healthText
            } else {
                health.visibility = View.GONE
            }
            bootSwitch.isChecked = status.boot
            selectModeSegment(status.mode)
            setControlsEnabled(true)
        } finally {
            applyingUi = false
        }
    }

    private fun selectModeSegment(mode: String) {
        selectedMode = when (mode) {
            "rule", "global", "direct" -> mode
            else -> "smart"
        }
        modeHint.text = when (selectedMode) {
            "rule" -> getString(CommonR.string.wrt_panel_mode_rule)
            "global" -> getString(CommonR.string.wrt_panel_mode_global)
            "direct" -> getString(CommonR.string.wrt_panel_mode_direct)
            else -> getString(CommonR.string.wrt_panel_mode_smart)
        }
        for (i in 0 until modeGroup.childCount) {
            val child = modeGroup.getChildAt(i) as TextView
            val selected = child.tag == selectedMode
            child.setBackgroundResource(
                if (selected) R.drawable.wrt_segment_selected else 0,
            )
            child.setTextColor(
                getColor(if (selected) R.color.wrt_label else R.color.wrt_secondary),
            )
        }
    }

    private fun setBusy(on: Boolean) {
        busy.visibility = if (on) View.VISIBLE else View.GONE
        setControlsEnabled(!on && client != null && status != null)
        refreshBtn.isEnabled = !on
        openFullBtn.isEnabled = true
        if (on) {
            proxySwitch.isEnabled = false
            bootSwitch.isEnabled = false
            setModeEnabled(false)
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        proxySwitch.isEnabled = enabled
        bootSwitch.isEnabled = enabled
        refreshBtn.isEnabled = enabled || client == null
        setModeEnabled(enabled)
    }

    private fun setModeEnabled(enabled: Boolean) {
        for (i in 0 until modeGroup.childCount) {
            modeGroup.getChildAt(i).isEnabled = enabled
            modeGroup.getChildAt(i).alpha = if (enabled) 1f else 0.45f
        }
    }

    private fun openFullSettings() {
        val intent = Intent().setComponent(Components.mainActivity).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
        finish()
    }

    private fun toast(message: String?) {
        if (message.isNullOrBlank()) return
        (application as android.app.Application).showToast(message)
    }

    companion object {
        // AOSP guidance: ~80px frosted glass, ~20px depth-of-field behind.
        private const val BACKGROUND_BLUR_RADIUS = 80
        private const val BLUR_BEHIND_RADIUS = 20
        private const val WINDOW_BG_ALPHA_WITH_BLUR = 160
        private const val WINDOW_BG_ALPHA_NO_BLUR = 242
        private const val DIM_WITH_BLUR = 0.12f
        private const val DIM_NO_BLUR = 0.42f

        fun formatBytes(n: Long): String {
            if (n < 1024) return "$n B"
            if (n < 1024 * 1024) {
                return String.format(Locale.US, "%.1f KB", n / 1024.0)
            }
            if (n < 1024L * 1024 * 1024) {
                return String.format(Locale.US, "%.1f MB", n / (1024.0 * 1024))
            }
            return String.format(Locale.US, "%.2f GB", n / (1024.0 * 1024 * 1024))
        }
    }
}
