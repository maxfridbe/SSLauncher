package com.vibecoding.aeezolauncher

import android.app.ActivityManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class NavigationOverlayService : Service() {

    companion object {
        @Volatile
        private var activeInstance: NavigationOverlayService? = null

        fun requestForegroundCheck() {
            activeInstance?.triggerImmediateForegroundCheck()
        }
    }

    private lateinit var windowManager: WindowManager
    private var taskbarView: View? = null
    private var startMenuView: View? = null
    private var isStartMenuOpen = false
    private var isCollapsed = false
    private var isPortraitBar = false
    private var currentOverscanSpec = ""
    private var lastOutsideDismissMs = 0L
    @Volatile private var watchdogRunning = false
    private val watchdogLock = Object()

    private val handler = Handler(Looper.getMainLooper())

    private fun isPortraitNow(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        }
    }

    private fun triggerImmediateForegroundCheck() {
        synchronized(watchdogLock) {
            watchdogLock.notifyAll()
        }
    }

    private fun isFullscreenPackage(pkgOrFocus: String): Boolean {
        return pkgOrFocus.contains("com.vibecoding.frameviewer") ||
            pkgOrFocus.contains("org.vibe.irix")
    }

    @Suppress("DEPRECATION")
    private fun detectForegroundPackage(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
            val tasks = runCatching { am.getRunningTasks(1) }.getOrNull()
            return tasks?.firstOrNull()?.topActivity?.packageName
        }
        val proc = Runtime.getRuntime()
            .exec(arrayOf("/system/xbin/su", "0", "dumpsys", "window", "windows"))
        var focusLine = ""
        try {
            proc.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.contains("mCurrentFocus=")) {
                        focusLine = line
                        break
                    }
                }
            }
        } finally {
            runCatching { proc.destroy() }
        }
        if (focusLine.isEmpty() || focusLine.contains("mCurrentFocus=null")) return null
        val match = Regex("""u0\s+([a-zA-Z0-9._]+)/""").find(focusLine)
        return match?.groupValues?.get(1) ?: focusLine
    }

    private fun applyOverlayVisibility(visible: Boolean) {
        handler.post {
            if (!visible) {
                closeStartMenu()
            }
            val targetVis = if (visible) View.VISIBLE else View.GONE
            if (taskbarView?.visibility != targetVis) {
                taskbarView?.visibility = targetVis
            }
            val barPx = if (visible) (if (isCollapsed) dp(14) else dp(54)) else 0
            setEdgeOverscan(barPx)
        }
    }

    private fun startForegroundWatchdog() {
        if (watchdogRunning) return
        watchdogRunning = true
        val pollMs = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) 500L else 1500L
        Thread {
            while (watchdogRunning) {
                runCatching {
                    val fg = detectForegroundPackage()
                    if (!fg.isNullOrEmpty()) {
                        applyOverlayVisibility(!isFullscreenPackage(fg))
                    }
                }
                synchronized(watchdogLock) {
                    if (watchdogRunning) {
                        runCatching { watchdogLock.wait(pollMs) }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun setEdgeOverscan(barPx: Int) {
        // Android 4.4 (KitKat) does not apply `wm overscan` insets to overlays, and on rotated
        // portrait displays `wm overscan` acts in physical (unrotated) panel coordinates which
        // leaves a stray black strip on the wrong edge and pushes the bottom bar off-screen.
        // Only apply left-edge overscan on API >= 21 in unrotated landscape mode.
        val portrait = isPortraitBar
        val rotation = runCatching {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }.getOrDefault(android.view.Surface.ROTATION_0)
        val useOverscan = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP &&
            !portrait &&
            rotation == android.view.Surface.ROTATION_0

        if (!useOverscan) {
            handler.post {
                taskbarView?.let { v ->
                    val p = v.layoutParams as? WindowManager.LayoutParams ?: return@let
                    if (p.x != 0 || p.y != 0) {
                        p.x = 0
                        p.y = 0
                        runCatching { windowManager.updateViewLayout(v, p) }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && currentOverscanSpec != "0,0,0,0") {
                currentOverscanSpec = "0,0,0,0"
                Thread {
                    runCatching {
                        Runtime.getRuntime()
                            .exec(arrayOf("/system/xbin/su", "0", "wm", "overscan", "0,0,0,0"))
                            .waitFor()
                    }
                }.start()
            }
            return
        }

        val spec = if (barPx <= 0) "0,0,0,0" else "$barPx,0,0,0"
        if (spec == currentOverscanSpec) return
        currentOverscanSpec = spec
        handler.post {
            taskbarView?.let { v ->
                val p = v.layoutParams as? WindowManager.LayoutParams ?: return@let
                p.x = -barPx
                p.y = 0
                runCatching { windowManager.updateViewLayout(v, p) }
            }
        }
        Thread {
            runCatching {
                Runtime.getRuntime()
                    .exec(arrayOf("/system/xbin/su", "0", "wm", "overscan", spec))
                    .waitFor()
            }
        }.start()
    }

    private val visibilityReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val visible = intent?.getBooleanExtra("visible", true) ?: true
            applyOverlayVisibility(visible)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createTaskbar(startHidden = true)
        registerReceiver(
            visibilityReceiver,
            IntentFilter("com.vibecoding.frame159klauncher.SET_OVERLAY_VISIBLE")
        )
        startForegroundWatchdog()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (taskbarView == null) {
            createTaskbar(startHidden = true)
        }
        startForegroundWatchdog()
        if (intent?.getBooleanExtra("start_hidden", false) == true) {
            applyOverlayVisibility(false)
        } else {
            triggerImmediateForegroundCheck()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance === this) {
            activeInstance = null
        }
        watchdogRunning = false
        triggerImmediateForegroundCheck()
        runCatching { unregisterReceiver(visibilityReceiver) }
        removeStartMenu()
        taskbarView?.let { windowManager.removeView(it) }
        taskbarView = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nowPortrait = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        if (nowPortrait != isPortraitBar) {
            val wasVisible = taskbarView?.visibility == View.VISIBLE
            removeStartMenu()
            taskbarView?.let { runCatching { windowManager.removeView(it) } }
            taskbarView = null
            currentOverscanSpec = ""
            createTaskbar(startHidden = !wasVisible)
        }
    }

    private fun createTaskbar(startHidden: Boolean = true) {
        val portrait = isPortraitNow()
        isPortraitBar = portrait
        val barOrient = if (portrait) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val barGrav = if (portrait) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL

        val root = LinearLayout(this).apply {
            orientation = barOrient
            gravity = barGrav
            background = createCardDrawable("#E60F172A", "#334155", dp(8), false)
            if (portrait) setPadding(dp(8), dp(4), dp(8), dp(4))
            else setPadding(dp(4), dp(8), dp(4), dp(8))
        }

        // --- EXPANDED TASKBAR CONTENT ---
        val expandedContent = LinearLayout(this).apply {
            orientation = barOrient
            gravity = barGrav
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP

        // 1. Start Button
        val startBtn = TextView(this).apply {
            text = if (legacy) "MENU" else "⊞"
            textSize = if (legacy) 11f else 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = createRoundButtonDrawable("#0284C7", "#0369A1", dp(8))
            val size = dp(42)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (portrait) rightMargin = dp(14) else bottomMargin = dp(14)
            }
            isClickable = true
            setOnClickListener { toggleStartMenu() }
        }
        expandedContent.addView(startBtn)

        // 2. Back Button
        val backBtn = createNavIcon(if (legacy) "BACK" else "◀", "#1E293B", "#38BDF8") {
            triggerBackKey()
        }
        if (legacy) backBtn.textSize = 11f
        expandedContent.addView(backBtn)

        // 3. Home Button
        val homeBtn = createNavIcon(if (legacy) "HOME" else "⌂", "#1E293B", "#4ADE80") {
            goToHome()
        }
        if (legacy) homeBtn.textSize = 11f
        expandedContent.addView(homeBtn)

        // 4. Volume Up (+) & Volume Down (-) Buttons
        val volUpBtn = createNavIcon(if (legacy) "V+" else "🔊+", "#1E293B", "#FACC15") {
            stepVolume(AudioManager.ADJUST_RAISE)
        }
        volUpBtn.textSize = 14f
        expandedContent.addView(volUpBtn)

        val volDownBtn = createNavIcon(if (legacy) "V-" else "🔉-", "#1E293B", "#FACC15") {
            stepVolume(AudioManager.ADJUST_LOWER)
        }
        volDownBtn.textSize = 14f
        expandedContent.addView(volDownBtn)

        // 5. Settings Button
        val settingsBtn = createNavIcon(if (legacy) "SET" else "⚙", "#1E293B", "#94A3B8") {
            closeStartMenu()
            val intent = Intent(Settings.ACTION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        }
        if (legacy) settingsBtn.textSize = 11f
        expandedContent.addView(settingsBtn)

        // Spacer to push collapse toggle to the far end
        val spacer = View(this).apply {
            layoutParams = if (portrait) {
                LinearLayout.LayoutParams(0, 1, 1f)
            } else {
                LinearLayout.LayoutParams(1, 0, 1f)
            }
        }
        expandedContent.addView(spacer)

        // 6. Collapse Button
        val collapseBtn = createNavIcon(
            if (legacy) {
                if (portrait) "v" else "<<"
            } else {
                if (portrait) "▼" else "◀"
            },
            "#0F172A",
            "#64748B"
        ) {
            toggleCollapse(root, expandedContent)
        }
        if (legacy) collapseBtn.textSize = 12f
        collapseBtn.layoutParams = LinearLayout.LayoutParams(dp(36), dp(30)).apply {
            if (portrait) rightMargin = dp(4) else bottomMargin = dp(4)
        }
        expandedContent.addView(collapseBtn)

        root.addView(expandedContent)

        // WindowManager LayoutParams for Taskbar
        val overlayType = overlayWindowType()
        val params = WindowManager.LayoutParams(
            if (portrait) WindowManager.LayoutParams.MATCH_PARENT else dp(54),
            if (portrait) dp(54) else WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (portrait) (Gravity.BOTTOM or Gravity.START) else (Gravity.START or Gravity.TOP)
            x = 0
            y = 0
        }

        root.visibility = if (startHidden) View.GONE else View.VISIBLE
        taskbarView = root
        runCatching { windowManager.addView(root, params) }
        setEdgeOverscan(if (startHidden) 0 else (if (isCollapsed) dp(14) else dp(54)))
    }

    private fun toggleCollapse(root: LinearLayout, expandedContent: LinearLayout) {
        isCollapsed = !isCollapsed
        closeStartMenu()

        val params = root.layoutParams as WindowManager.LayoutParams
        val barSize = if (isCollapsed) dp(14) else dp(54)
        if (isCollapsed) {
            expandedContent.visibility = View.GONE
            if (isPortraitBar) params.height = barSize else params.width = barSize
            root.background = createCardDrawable("#CC0284C7", "#0369A1", dp(6), false)
            root.setOnClickListener {
                toggleCollapse(root, expandedContent)
            }
            setEdgeOverscan(barSize)
        } else {
            expandedContent.visibility = View.VISIBLE
            if (isPortraitBar) params.height = barSize else params.width = barSize
            root.background = createCardDrawable("#E60F172A", "#334155", dp(8), false)
            root.setOnClickListener(null)
            setEdgeOverscan(barSize)
        }
        windowManager.updateViewLayout(root, params)
    }

    private fun createNavIcon(
        icon: String,
        bgColor: String,
        textColor: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = icon
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textColor))
            gravity = Gravity.CENTER
            background = createRoundButtonDrawable(bgColor, "#334155", dp(8))
            val size = dp(40)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (isPortraitBar) rightMargin = dp(10) else bottomMargin = dp(10)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun toggleStartMenu() {
        if (isStartMenuOpen) {
            closeStartMenu()
        } else {
            if (SystemClock.uptimeMillis() - lastOutsideDismissMs < 300L) {
                return
            }
            openStartMenu()
        }
    }

    private fun openStartMenu() {
        if (isStartMenuOpen) return
        isStartMenuOpen = true

        val dm = resources.displayMetrics
        val menuW = minOf(dp(520), dm.widthPixels - (if (isPortraitBar) dp(24) else dp(72))).coerceAtLeast(dp(280))
        val menuH = minOf(dp(760), dm.heightPixels - (if (isPortraitBar) dp(76) else dp(24))).coerceAtLeast(dp(320))

        val menuLayout = createStartMenuLayout(menuW)

        val overlayType = overlayWindowType()
        val params = WindowManager.LayoutParams(
            menuW,
            menuH,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (isPortraitBar) {
                gravity = Gravity.BOTTOM or Gravity.START
                x = dp(12)
                y = dp(60)
            } else {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                x = dp(58) // Place directly right of the 54dp taskbar
                y = 0
            }
        }

        menuLayout.setOnTouchListener { _, event ->
            if (event.action == android.view.MotionEvent.ACTION_OUTSIDE) {
                lastOutsideDismissMs = SystemClock.uptimeMillis()
                closeStartMenu()
                true
            } else {
                false
            }
        }

        startMenuView = menuLayout
        windowManager.addView(menuLayout, params)
    }

    private fun closeStartMenu() {
        if (!isStartMenuOpen) return
        isStartMenuOpen = false
        removeStartMenu()
    }

    private fun removeStartMenu() {
        startMenuView?.let {
            runCatching { windowManager.removeView(it) }
        }
        startMenuView = null
    }

    private fun createStartMenuLayout(menuW: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createCardDrawable("#F00F172A", "#38BDF8", dp(16), true)
            setPadding(dp(18), dp(16), dp(18), dp(16))

            // --- HEADER ---
            val header = LinearLayout(this@NavigationOverlayService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
                }
            }
            val titleLayout = LinearLayout(this@NavigationOverlayService).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(this@NavigationOverlayService).apply {
                text = "159K START"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#F8FAFC"))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    letterSpacing = 0.05f
                }
            }
            val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP
            val sub = TextView(this@NavigationOverlayService).apply {
                text = "${Build.MODEL} • ${resources.displayMetrics.widthPixels}×${resources.displayMetrics.heightPixels}"
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
            }
            titleLayout.addView(title)
            titleLayout.addView(sub)
            header.addView(titleLayout)

            // Close button
            val closeBtn = TextView(this@NavigationOverlayService).apply {
                text = if (legacy) "X" else "✕"
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                val s = dp(32)
                layoutParams = LinearLayout.LayoutParams(s, s)
                background = createRoundButtonDrawable("#1E293B", "#334155", dp(6))
                isClickable = true
                setOnClickListener { closeStartMenu() }
            }
            header.addView(closeBtn)
            addView(header)

            // --- QUICK PINNED ROW ---
            val pinnedTitle = TextView(this@NavigationOverlayService).apply {
                text = "QUICK SHORTCUTS"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#64748B"))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    letterSpacing = 0.08f
                }
                setPadding(0, 0, 0, dp(6))
            }
            addView(pinnedTitle)

            val pinnedRow = LinearLayout(this@NavigationOverlayService).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
                }
            }

            pinnedRow.addView(createPinnedItem(if (legacy) "Firefox" else "🌐 Firefox", "#2563EB") {
                launchPackage("org.mozilla.firefox")
            })
            pinnedRow.addView(createPinnedItem(if (legacy) "Settings" else "⚙ Settings", "#0284C7") {
                startActivity(Intent(Settings.ACTION_SETTINGS).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
                closeStartMenu()
            })
            pinnedRow.addView(createPinnedItem(if (legacy) "Wi-Fi" else "📶 Wi-Fi", "#0D9488") {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
                closeStartMenu()
            })
            pinnedRow.addView(createPinnedItem(if (legacy) "Files" else "📁 Files", "#4F46E5") {
                val intent = packageManager.getLaunchIntentForPackage("me.zhanghai.android.files")
                    ?: packageManager.getLaunchIntentForPackage("com.android.documentsui")
                    ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                runCatching { startActivity(intent) }
                closeStartMenu()
            })
            addView(pinnedRow)

            // --- ALL APPS GRID ---
            val appsHeader = TextView(this@NavigationOverlayService).apply {
                text = "ALL APPLICATIONS"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#64748B"))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    letterSpacing = 0.08f
                }
                setPadding(0, 0, 0, dp(6))
            }
            addView(appsHeader)

            val scroll = ScrollView(this@NavigationOverlayService).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                isVerticalScrollBarEnabled = true
            }

            val grid = GridLayout(this@NavigationOverlayService).apply {
                columnCount = 4
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            populateApps(grid, menuW)
            scroll.addView(grid)
            addView(scroll)

            // --- FOOTER BAR ---
            val footer = LinearLayout(this@NavigationOverlayService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                }
            }

            val homeFooterBtn = TextView(this@NavigationOverlayService).apply {
                text = if (legacy) "Home" else "⌂ Home"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = createRoundButtonDrawable("#1E293B", "#334155", dp(6))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                isClickable = true
                setOnClickListener { goToHome() }
            }
            val killBtn = TextView(this@NavigationOverlayService).apply {
                text = if (legacy) "Kill App" else "⏹ Kill App"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#F59E0B"))
                gravity = Gravity.CENTER
                background = createRoundButtonDrawable("#1E293B", "#78350F", dp(6))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                isClickable = true
                setOnClickListener { killActiveApp() }
            }
            val rebootBtn = TextView(this@NavigationOverlayService).apply {
                text = if (legacy) "Reboot" else "🔄 Reboot"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#F87171"))
                gravity = Gravity.CENTER
                background = createRoundButtonDrawable("#1E293B", "#7F1D1D", dp(6))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                isClickable = true
                setOnClickListener {
                    Toast.makeText(this@NavigationOverlayService, "Rebooting...", Toast.LENGTH_SHORT).show()
                    Thread {
                        runCatching { Runtime.getRuntime().exec(arrayOf("/system/xbin/su", "0", "reboot")) }
                    }.start()
                }
            }

            footer.addView(homeFooterBtn)
            footer.addView(killBtn)
            footer.addView(rebootBtn)
            addView(footer)
        }
    }

    private fun createPinnedItem(label: String, colorHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = createRoundButtonDrawable(colorHex, colorHex, dp(6))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun populateApps(grid: GridLayout, menuW: Int) {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val apps = pm.queryIntentActivities(mainIntent, 0)
            .filter { it.activityInfo.packageName != packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase(Locale.getDefault()) }

        val legacyTileWidth = ((menuW - dp(36)) / 4 - dp(8)).coerceAtLeast(dp(64))
        for (app in apps) {
            val appCard = createAppItem(app, pm, legacyTileWidth)
            grid.addView(appCard)
        }
    }

    private fun createAppItem(app: ResolveInfo, pm: PackageManager, legacyTileWidth: Int): View {
        val appName = app.loadLabel(pm).toString()
        val pkg = app.activityInfo.packageName
        val cls = app.activityInfo.name
        val icon = app.loadIcon(pm)

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = createRoundButtonDrawable("#1E293B", "#334155", dp(8))
            setPadding(dp(6), dp(8), dp(6), dp(8))
            isClickable = true

            val gridParam = GridLayout.LayoutParams().apply {
                height = GridLayout.LayoutParams.WRAP_CONTENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f)
                } else {
                    width = legacyTileWidth
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1)
                }
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            layoutParams = gridParam

            val iconView = ImageView(this@NavigationOverlayService).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    bottomMargin = dp(4)
                }
                setImageDrawable(icon)
            }
            val labelView = TextView(this@NavigationOverlayService).apply {
                text = appName
                textSize = 11f
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#E2E8F0"))
            }

            addView(iconView)
            addView(labelView)

            setOnClickListener {
                closeStartMenu()
                val isFullscreenApp =
                    pkg == "com.vibecoding.frameviewer" || pkg == "org.vibe.irix"
                taskbarView?.visibility = if (isFullscreenApp) View.GONE else View.VISIBLE
                setEdgeOverscan(if (isFullscreenApp) 0 else (if (isCollapsed) dp(14) else dp(54)))
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName(pkg, cls)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                }
                runCatching { startActivity(intent) }
            }
        }
    }

    private fun launchPackage(pkg: String) {
        closeStartMenu()
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            startActivity(intent)
        } else {
            Toast.makeText(this, "App not installed: $pkg", Toast.LENGTH_SHORT).show()
        }
    }

    private fun triggerBackKey() {
        closeStartMenu()
        if (NavAccessibilityService.performBack()) {
            return
        }
        Thread {
            runCatching {
                Runtime.getRuntime().exec(arrayOf("/system/xbin/su", "0", "input", "keyevent", "4"))
            }
        }.start()
    }

    private fun goToHome() {
        closeStartMenu()
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        runCatching { startActivity(intent) }.onFailure {
            NavAccessibilityService.performHome()
        }
    }

    private fun killActiveApp() {
        closeStartMenu()
        Thread {
            try {
                val fg = detectForegroundPackage()
                val targetPkg = if (!fg.isNullOrEmpty() && !fg.contains(" ") && !fg.contains("{")) {
                    fg
                } else {
                    Regex("""u0\s+([a-zA-Z0-9._]+)/""").find(fg.orEmpty())?.groupValues?.get(1)
                }

                if (!targetPkg.isNullOrEmpty() && targetPkg != packageName && targetPkg != "com.android.systemui") {
                    handler.post { goToHome() }
                    runCatching {
                        Runtime.getRuntime().exec(arrayOf(
                            "/system/xbin/su", "0", "am", "force-stop", targetPkg
                        )).waitFor()
                    }
                    // Rootless fallback (some KitKat su binaries reject app UIDs): once the app
                    // is backgrounded by HOME, killBackgroundProcesses can reap it.
                    val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    for (delayMs in longArrayOf(700L, 1500L)) {
                        runCatching { Thread.sleep(delayMs) }
                        runCatching { am?.killBackgroundProcesses(targetPkg) }
                    }
                    handler.post {
                        Toast.makeText(this, "Closed $targetPkg", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    handler.post { triggerBackKey() }
                }
            } catch (_: Exception) {
                handler.post { triggerBackKey() }
            }
        }.start()
    }

    private fun stepVolume(direction: Int) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun createCardDrawable(bgColor: String, borderColor: String, radius: Int, fullBorder: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(bgColor))
            setStroke(dp(1), Color.parseColor(borderColor))
            cornerRadius = radius.toFloat()
        }
    }

    private fun createRoundButtonDrawable(bgColor: String, borderColor: String, radius: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(bgColor))
            setStroke(dp(1), Color.parseColor(borderColor))
            cornerRadius = radius.toFloat()
        }
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
