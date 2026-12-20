package com.vibecoding.aeezolauncher

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var appGridLayout: GridLayout
    private lateinit var rootLayoutView: LinearLayout
    private lateinit var headerContainer: LinearLayout
    private lateinit var actionsContainer: LinearLayout
    private lateinit var clockTextView: TextView
    private lateinit var dateTextView: TextView
    private lateinit var statsTextView: TextView
    private lateinit var appCountTextView: TextView
    private lateinit var bgImageView: ImageView
    private lateinit var brandTitleView: TextView

    private val timeFormat = SimpleDateFormat("h:mm:ss a", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockAndStats()
            handler.postDelayed(this, 1000)
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val bgImage = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }
        bgImageView = bgImage
        container.addView(bgImage)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Translucent slate veil so optional custom wallpaper shines through while text stays crisp
            setBackgroundColor(Color.parseColor("#880F141C"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayoutView = rootLayout
        applyTaskbarSafePadding()

        // Header: Brand, Specs, Stats, Clock (rebuilt responsively on portrait/landscape)
        headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rebuildHeader()
        rootLayout.addView(headerContainer)

        // Quick Settings & Actions bar (2 rows in portrait, 1 row in landscape)
        actionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rebuildActionsBar()
        rootLayout.addView(actionsContainer)

        // Section title
        val titleLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(10))
        }
        val sectionTitle = TextView(this).apply {
            text = "INSTALLED APPLICATIONS"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#64748B"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                letterSpacing = 0.08f
            }
        }
        appCountTextView = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(10), 0, 0, 0)
        }
        titleLayout.addView(sectionTitle)
        titleLayout.addView(appCountTextView)
        rootLayout.addView(titleLayout)

        // Main App Grid inside ScrollView
        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isVerticalScrollBarEnabled = true
        }

        appGridLayout = GridLayout(this).apply {
            columnCount = if (isPortraitNow()) 4 else 8
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        scrollView.addView(appGridLayout)
        rootLayout.addView(scrollView)
        container.addView(rootLayout)

        setContentView(container)

        // Register package receiver
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, filter)

        loadApps()
        startService(Intent(this, NavigationOverlayService::class.java))
    }

    private fun isPortraitNow(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private fun applyTaskbarSafePadding() {
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP
        val portrait = isPortraitNow()
        val leftPad = if (legacy && !portrait) dp(68) else dp(24)
        val bottomPad = if (portrait) dp(68) else dp(20)
        rootLayoutView.setPadding(leftPad, dp(20), dp(24), bottomPad)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyTaskbarSafePadding()
        rebuildHeader()
        rebuildActionsBar()
        applyActiveBootTheme()
        updateClockAndStats()
        appGridLayout.removeAllViews()
        appGridLayout.columnCount = if (isPortraitNow()) 4 else 8
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        applyActiveBootTheme()
        sendBroadcast(
            Intent("com.vibecoding.frame159klauncher.SET_OVERLAY_VISIBLE")
                .putExtra("visible", true)
        )
        handler.post(clockRunnable)
        loadApps()
    }

    private fun resolveDisplayName(): String {
        val pref = getSharedPreferences("sslauncher_prefs", Context.MODE_PRIVATE)
            .getString("display_name", "")?.trim().orEmpty()
        if (pref.isNotEmpty()) return pref

        val fileName = runCatching {
            java.io.File("/sdcard/BootThemes/device_name.txt").readText().trim()
        }.getOrDefault("")
        if (fileName.isNotEmpty()) return fileName

        val sysDevice = runCatching {
            Settings.Global.getString(contentResolver, "device_name")?.trim().orEmpty()
        }.getOrDefault("")
        if (sysDevice.isNotEmpty()) return sysDevice

        val btName = runCatching {
            Settings.Secure.getString(contentResolver, "bluetooth_name")?.trim().orEmpty()
        }.getOrDefault("")
        if (btName.isNotEmpty()) return btName

        val hostName = runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("getprop", "net.hostname"))
            proc.inputStream.bufferedReader().readText().trim()
        }.getOrDefault("")
        if (hostName.isNotEmpty() && !hostName.startsWith("android-")) return hostName

        return "SSLauncher"
    }

    private fun showLauncherSettingsDialog() {
        val input = android.widget.EditText(this).apply {
            setText(resolveDisplayName())
            hint = "Display Name (e.g. Living Room Frame)"
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("SSLauncher Display Name")
            .setMessage("Set a custom display name, or leave blank to use the device / mDNS hostname.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val entered = input.text.toString().trim()
                getSharedPreferences("sslauncher_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("display_name", entered)
                    .apply()
                runCatching {
                    val f = java.io.File("/sdcard/BootThemes/device_name.txt")
                    if (f.parentFile?.exists() == true) {
                        if (entered.isNotEmpty()) f.writeText("$entered\n") else f.delete()
                    }
                }
                applyActiveBootTheme()
            }
            .setNeutralButton("Reset") { _, _ ->
                getSharedPreferences("sslauncher_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .remove("display_name")
                    .apply()
                applyActiveBootTheme()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyActiveBootTheme() {
        val theme = runCatching {
            java.io.File("/sdcard/BootThemes/active_theme.txt").readText().trim().lowercase()
        }.getOrDefault("")
        brandTitleView.text = resolveDisplayName()

        val candidates = buildList {
            if (theme.isNotEmpty()) {
                add(java.io.File("/sdcard/BootThemes/$theme/wallpaper.png"))
                add(java.io.File("/sdcard/BootThemes/$theme/wallpaper.jpg"))
            }
            add(java.io.File("/sdcard/BootThemes/wallpaper.png"))
            add(java.io.File("/sdcard/BootThemes/wallpaper.jpg"))
        }
        val wpFile = candidates.firstOrNull { it.isFile && it.length() > 0 }
        if (wpFile != null) {
            val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(wpFile.absolutePath) }.getOrNull()
            if (bmp != null) {
                bgImageView.setImageBitmap(bmp)
                return
            }
        }
        bgImageView.setImageDrawable(null)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(clockRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(packageReceiver)
    }

    override fun onBackPressed() {
        // Home launcher stays on home screen
    }

    private fun rebuildHeader() {
        headerContainer.removeAllViews()
        headerContainer.addView(createHeader())
    }

    private fun rebuildActionsBar() {
        actionsContainer.removeAllViews()
        actionsContainer.addView(createActionsBar())
    }

    private fun createHeader(): LinearLayout {
        val portrait = isPortraitNow()
        val brandLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val brandText = TextView(this).apply {
            text = "SSLauncher"
            textSize = if (portrait) 24f else 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            maxLines = 1
            isClickable = true
            setOnClickListener { showLauncherSettingsDialog() }
        }
        brandTitleView = brandText
        val socText = TextView(this).apply {
            text = "${android.os.Build.MODEL} • Android ${android.os.Build.VERSION.RELEASE} • ${resources.displayMetrics.widthPixels}×${resources.displayMetrics.heightPixels}"
            textSize = if (portrait) 12f else 14f
            maxLines = 1
            setTextColor(Color.parseColor("#94A3B8"))
        }
        brandLayout.addView(brandText)
        brandLayout.addView(socText)

        statsTextView = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                if (portrait) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (portrait) topMargin = dp(10)
            }
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = if (portrait) Gravity.CENTER else Gravity.START
            setTextColor(Color.parseColor("#E2E8F0"))
            background = createCardDrawable("#1E293B", "#334155", dp(6))
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        val clockLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(12)
            }
        }
        clockTextView = TextView(this).apply {
            textSize = if (portrait) 22f else 26f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setTextColor(Color.parseColor("#38BDF8"))
        }
        dateTextView = TextView(this).apply {
            textSize = 12f
            maxLines = 1
            setTextColor(Color.parseColor("#94A3B8"))
        }
        clockLayout.addView(clockTextView)
        clockLayout.addView(dateTextView)

        if (portrait) {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, 0, 0, dp(12))

                val topRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    addView(brandLayout)
                    addView(clockLayout)
                }
                addView(topRow)
                addView(statsTextView)
            }
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 0, 0, dp(12))

            addView(brandLayout)
            addView(statsTextView)
            addView(clockLayout)
        }
    }

    private fun createActionsBar(): LinearLayout {
        val portrait = isPortraitNow()
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP
        val buttons: List<Triple<String, String, () -> Unit>> = listOf(
            Triple(if (legacy) "Settings" else "⚙ Settings", "#2563EB", {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }),
            Triple(if (legacy) "Wi-Fi" else "📶 Wi-Fi", "#0284C7", {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            }),
            Triple(if (legacy) "Display" else "🖥 Display", "#0D9488", {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            }),
            Triple(if (legacy) "Files" else "📁 Files", "#4F46E5", {
                val intent = packageManager.getLaunchIntentForPackage("me.zhanghai.android.files")
                    ?: packageManager.getLaunchIntentForPackage("com.android.documentsui")
                    ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
                runCatching { startActivity(intent) }
                Unit
            }),
            Triple(if (legacy) "Sound" else "🔊 Sound", "#7C3AED", {
                startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
            }),
            Triple(if (legacy) "Name" else "✎ Name", "#0F766E", {
                showLauncherSettingsDialog()
            }),
            Triple(if (legacy) "Refresh" else "🔄 Refresh", "#334155", {
                loadApps()
                Toast.makeText(this@MainActivity, "Apps refreshed", Toast.LENGTH_SHORT).show()
            }),
        )

        if (portrait) {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, 0, 0, dp(8))

                for (chunk in listOf(buttons.subList(0, 4), buttons.subList(4, buttons.size))) {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            bottomMargin = dp(8)
                        }
                    }
                    chunk.forEachIndexed { idx, (label, color, action) ->
                        val btn = createActionButton(label, color, action).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f
                            ).apply {
                                if (idx < chunk.lastIndex) marginEnd = dp(8)
                            }
                        }
                        row.addView(btn)
                    }
                    addView(row)
                }
            }
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 0, 0, dp(10))
            for ((label, color, action) in buttons) {
                addView(createActionButton(label, color, action))
            }
        }
    }

    private fun createActionButton(label: String, colorHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = createButtonDrawable(colorHex)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
            layoutParams = params
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun loadApps() {
        appGridLayout.removeAllViews()

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val pm = packageManager
        val apps = pm.queryIntentActivities(mainIntent, 0)
            .filter { it.activityInfo.packageName != packageName } // Exclude this launcher
            .sortedBy { it.loadLabel(pm).toString().lowercase(Locale.getDefault()) }

        appCountTextView.text = "(${apps.size} apps)"

        for (app in apps) {
            val appCard = createAppCard(app, pm)
            appGridLayout.addView(appCard)
        }
    }

    private fun createAppCard(app: ResolveInfo, pm: PackageManager): View {
        val appName = app.loadLabel(pm).toString()
        val pkgName = app.activityInfo.packageName
        val className = app.activityInfo.name
        val iconDrawable = app.loadIcon(pm)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = createCardDrawable("#CC1A2232", "#475569", dp(10))
            setPadding(dp(10), dp(14), dp(10), dp(14))
            isClickable = true

            val gridParam = GridLayout.LayoutParams().apply {
                height = GridLayout.LayoutParams.WRAP_CONTENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f)
                } else {
                    val cols = appGridLayout.columnCount.coerceAtLeast(1)
                    val horizPad = rootLayoutView.paddingLeft + rootLayoutView.paddingRight
                    width = ((resources.displayMetrics.widthPixels - horizPad) / cols - dp(12))
                        .coerceAtLeast(dp(84))
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1)
                }
                setMargins(dp(6), dp(6), dp(6), dp(6))
            }
            layoutParams = gridParam

            val iconView = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                    bottomMargin = dp(10)
                }
                setImageDrawable(iconDrawable)
            }

            val labelView = TextView(this@MainActivity).apply {
                text = appName
                textSize = 14f
                maxLines = 2
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#F1F5F9"))
            }

            addView(iconView)
            addView(labelView)

            setOnClickListener {
                val isFullscreenApp =
                    pkgName == "com.vibecoding.frameviewer" || pkgName == "org.vibe.irix"
                sendBroadcast(
                    Intent("com.vibecoding.frame159klauncher.SET_OVERLAY_VISIBLE")
                        .putExtra("visible", !isFullscreenApp)
                )
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName(pkgName, className)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                }
                runCatching {
                    startActivity(intent)
                }.onFailure {
                    Toast.makeText(this@MainActivity, "Failed to launch $appName", Toast.LENGTH_SHORT).show()
                }
            }

            setOnLongClickListener {
                Toast.makeText(this@MainActivity, "$appName ($pkgName)", Toast.LENGTH_SHORT).show()
                val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$pkgName")
                }
                runCatching { startActivity(detailsIntent) }
                true
            }
        }

        return card
    }

    private fun updateClockAndStats() {
        val now = Date()
        clockTextView.text = timeFormat.format(now)
        dateTextView.text = dateFormat.format(now)

        // Memory Info
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val availMemMb = memInfo.availMem / (1024 * 1024)
        val totalMemMb = memInfo.totalMem / (1024 * 1024)

        // Storage Info
        val statFs = StatFs(Environment.getDataDirectory().path)
        val availStorageMb = (statFs.availableBlocksLong * statFs.blockSizeLong) / (1024 * 1024)

        // Connected Wi-Fi SSID
        val wifiSsid = runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val raw = wm.connectionInfo?.ssid?.trim()?.removePrefix("\"")?.removeSuffix("\"") ?: ""
            if (raw.isEmpty() || raw.equals("<unknown ssid>", ignoreCase = true)) {
                "Disconnected"
            } else {
                raw
            }
        }.getOrDefault("Disconnected")

        statsTextView.text = "Wi-Fi: $wifiSsid  •  RAM: ${availMemMb}M free / ${totalMemMb}M  •  Storage: ${availStorageMb / 1024}G free"
    }

    private fun createCardDrawable(bgColor: String, borderColor: String, radius: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(bgColor))
            setStroke(dp(1), Color.parseColor(borderColor))
            cornerRadius = radius.toFloat()
        }
    }

    private fun createButtonDrawable(baseColor: String): StateListDrawable {
        val defaultDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(baseColor))
            cornerRadius = dp(6).toFloat()
        }
        val pressedDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor("#475569"))
            cornerRadius = dp(6).toFloat()
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedDrawable)
            addState(intArrayOf(), defaultDrawable)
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
