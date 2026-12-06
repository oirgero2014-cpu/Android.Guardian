package org.androidguardian.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlertDialog
import android.net.Uri
import android.view.accessibility.AccessibilityManager
import android.app.Activity
import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.SharedPreferences
import android.os.IBinder
import android.os.Build
import android.content.pm.ServiceInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private data class ServiceItem(val label: String, val component: ComponentName, val type: String, val enabled: Boolean?)
    private var dark = true
    private var page = 0
    private var filter = 0
    private var search = ""
    private var selectedOnly = false
    private val selectedApps = mutableSetOf<String>()
    private val visibleChecks = mutableMapOf<String, MutableList<CheckBox>>()
    private var selectionSummary: TextView? = null
    private var items = emptyList<ServiceItem>()
    private var checkedAt = 0L
    private var shizuku = false
    private var readFailed = false
    private var allowAccessibility = false
    private var allowNotifications = false
    private var allowShizukuStatus = false
    private var started = false
    private var lastAlert: String? = null
    private var alertText: TextView? = null
    private var monitorButton: Button? = null
    private var monitorLabel: TextView? = null
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var nav: LinearLayout
    private var list: LinearLayout? = null
    private var overview: TextView? = null
    private val prefs by lazy { getSharedPreferences("guardian_ui", MODE_PRIVATE) }
    private fun tr(id: Int, vararg args: Any) = GuardianLanguage.text(this, id, *args)
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { refresh() }
    }

    private val background get() = if (dark) Color.rgb(10, 12, 11) else Color.rgb(246, 249, 247)
    private val surface get() = if (dark) Color.rgb(23, 27, 25) else Color.WHITE
    private val border get() = if (dark) Color.rgb(42, 53, 46) else Color.rgb(213, 224, 218)
    private val primary get() = if (dark) Color.rgb(246, 249, 247) else Color.rgb(17, 25, 20)
    private val muted get() = if (dark) Color.rgb(171, 186, 176) else Color.rgb(72, 91, 78)
    private val green get() = if (dark) Color.rgb(82, 232, 147) else Color.rgb(0, 105, 56)
    private val amber get() = if (dark) Color.rgb(255, 208, 123) else Color.rgb(141, 82, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = prefs.getBoolean("dark", true)
        selectedApps.addAll(prefs.getStringSet("selected_apps", emptySet()) ?: emptySet())
        allowAccessibility = prefs.getBoolean("allow_accessibility_diagnosis", false)
        allowNotifications = prefs.getBoolean("allow_notification_diagnosis", false)
        allowShizukuStatus = prefs.getBoolean("allow_shizuku_status", false)
        page = savedInstanceState?.getInt("page") ?: if (prefs.getBoolean("consent_seen", false)) 0 else 4
        build()
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        started = true
        registerObservers()
    }

    private fun registerObservers() {
        contentResolver.unregisterContentObserver(observer)
        if (!started) return
        try {
            if (allowAccessibility) contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer)
            if (allowNotifications) contentResolver.registerContentObserver(Settings.Secure.getUriFor("enabled_notification_listeners"), false, observer)
        } catch (_: SecurityException) { }
    }

    override fun onResume() { super.onResume(); if (::root.isInitialized) refresh() }
    override fun onStop() { started = false; contentResolver.unregisterContentObserver(observer); super.onStop() }

    private fun build() {
        window.statusBarColor = background
        window.navigationBarColor = background
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val flags = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.post {
                window.decorView.windowInsetsController?.setSystemBarsAppearance(if (dark) 0 else flags, flags)
            }
        }
        root = column().apply { background = sceneBackground() }
        // Android 15+ draws edge-to-edge; respect the system bar and cutout insets.
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        val header = column().apply { setPadding(dp(20), dp(14), dp(20), dp(12)) }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val emblem = ImageView(this).apply {
            background = glass(16); setPadding(dp(10), dp(10), dp(10), dp(10))
            setImageDrawable(guardianSymbol()); contentDescription = "Android Guardian"
        }
        brand.addView(emblem, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(12) })
        val identity = column()
        identity.addView(txt("Android Guardian", 22, primary, true))
        identity.addView(txt(tr(11), 10, green, true).apply { letterSpacing = 0.1f })
        brand.addView(identity, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(brand)
        root.addView(header)
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        body = column().apply { setPadding(dp(16), dp(6), dp(16), dp(18)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(8), dp(8), dp(8)); background = glass(20) }
        root.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(8)) })
        renderPage()
    }

    private fun renderPage() {
        body.removeAllViews(); nav.removeAllViews(); list = null; overview = null; selectionSummary = null; alertText = null; monitorButton = null; monitorLabel = null; visibleChecks.clear()
        listOf(tr(12), tr(13), tr(14), tr(15)).forEachIndexed { index, name ->
            val selected = page == index
            val b = Button(this).apply {
                text = name; isAllCaps = false; textSize = 13f
                setTextColor(if (selected) this@MainActivity.background else muted)
                background = buttonSurface(selected)
                minWidth = 0; minimumWidth = 0; minHeight = dp(48)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                setOnClickListener { val wasConsent = page == 4; page = index; if (wasConsent) { prefs.edit().putBoolean("consent_seen", true).apply(); renderPage(); refresh() } else renderPage() }
            }
            nav.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
        }
        when (page) {
            0 -> panel()
            1 -> servicesPage()
            2 -> settingsPage()
            3 -> helpPage()
            else -> consentPage()
        }
    }

    private fun panel() {
        title(tr(16), tr(17))
        overview = txt("", 13, muted)
        val hero = card()
        hero.addView(txt(tr(18), 11, green, true).apply { letterSpacing = 0.08f })
        hero.addView(txt(if (!allowShizukuStatus) tr(19) else if (shizuku) tr(20) else tr(21), 23, primary, true))
        hero.addView(txt(if (!allowShizukuStatus) tr(22) else if (shizuku) tr(23) else tr(24), 13, muted))
        hero.addView(overview)
        body.addView(hero, gap())
        addMonitorPanel()
        addAlertPanel()
        val grid = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val acc = items.filter { it.type == tr(25) }
        val not = items.filter { it.type == tr(26) }
        grid.addView(metric(tr(25), acc), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        grid.addView(metric(tr(26), not), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        body.addView(grid, gap())
        val chosen = card()
        chosen.addView(txt(tr(27), 11, green, true))
        chosen.addView(txt("${selectedApps.size}", 28, primary, true))
        chosen.addView(txt(tr(29), 13, muted))
        chosen.addView(action(tr(30)) { page = 1; renderPage() })
        body.addView(chosen, gap())
        body.addView(action(tr(31), false) { refresh() }, gap())
        body.addView(action(tr(32), false) { page = 4; renderPage() }, gap())
        val note = card()
        note.addView(txt(tr(33), 17, primary, true))
        note.addView(txt(tr(34), 14, muted))
        body.addView(note, gap())
        overview?.text = timeText()
    }

    private fun metric(label: String, values: List<ServiceItem>): LinearLayout = card().apply {
        addView(txt(label, 13, muted, true))
        val allowed = if (label == tr(25)) allowAccessibility else allowNotifications
        val unknown = !allowed || readFailed || values.any { it.enabled == null }
        addView(txt(if (unknown) "—" else "${values.count { it.enabled == true }}/${values.size}", 28, green, true))
        addView(txt(if (!allowed) tr(37) else if (unknown) tr(38) else tr(39), 12, muted))
    }

    private fun servicesPage() {
        title(tr(40), tr(41))
        addAlertPanel()
        if (!allowAccessibility || !allowNotifications) {
            body.addView(txt(tr(42), 13, muted))
            body.addView(action(tr(43), false) { page = 4; renderPage() }, gap())
        }
        val input = EditText(this).apply {
            hint = tr(44)
            setHintTextColor(muted); setTextColor(primary); textSize = 15f
            setSingleLine(true); setText(search)
            setPadding(dp(14), dp(10), dp(14), dp(10)); background = glass(14)
        }
        body.addView(input, gap())
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(tr(45), tr(25), tr(26)).forEachIndexed { index, label ->
            tabs.addView(action(label, filter == index) { filter = index; renderFilters(tabs); renderList() },
                LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(tabs, gap())
        val only = CheckBox(this).apply {
            text = tr(46)
            setTextColor(primary)
            buttonTintList = ColorStateList.valueOf(green)
            isChecked = selectedOnly
            setOnCheckedChangeListener { _, checked -> selectedOnly = checked; renderList() }
        }
        body.addView(only)
        selectionSummary = txt("", 13, green, true)
        body.addView(selectionSummary, gap())
        overview = txt(timeText(), 12, muted)
        body.addView(overview, gap())
        list = column()
        body.addView(list)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { search = s.toString(); renderList() }
            override fun afterTextChanged(s: Editable?) {}
        })
        renderList()
    }

    private fun renderFilters(tabs: LinearLayout) {
        for (i in 0 until tabs.childCount) (tabs.getChildAt(i) as Button).apply {
            setTextColor(if (filter == i) this@MainActivity.background else primary)
            background = buttonSurface(filter == i)
        }
    }

    private fun renderList() {
        val container = list ?: return
        container.removeAllViews()
        visibleChecks.clear()
        updateSelectionSummary()
        val shown = items.filter {
            (filter == 0 || it.type == if (filter == 1) tr(25) else tr(26)) &&
                (!selectedOnly || it.component.packageName in selectedApps) &&
                (it.label.contains(search, true) || it.component.flattenToShortString().contains(search, true))
        }.sortedWith(compareByDescending<ServiceItem> { it.enabled == true }.thenBy { it.label.lowercase() })
        if (shown.isEmpty()) container.addView(txt(if (readFailed) tr(47) else if (selectedOnly) tr(48) else tr(49), 15, muted))
        shown.forEach { item ->
            val tile = card()
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val pkg = item.component.packageName
            val check = CheckBox(this).apply {
                buttonDrawable = selectionDrawable()
                buttonTintList = null
                contentDescription = tr(50, item.label)
                isChecked = pkg in selectedApps
                minWidth = dp(48)
                minHeight = dp(48)
                setOnClickListener {
                    if (isChecked) selectedApps.add(pkg) else selectedApps.remove(pkg)
                    prefs.edit().putStringSet("selected_apps", selectedApps.toSet()).apply()
                    visibleChecks[pkg]?.forEach { it.isChecked = isChecked }
                    updateSelectionSummary()
                    if (selectedOnly && !isChecked) renderList()
                }
            }
            visibleChecks.getOrPut(pkg) { mutableListOf() }.add(check)
            line.addView(check, LinearLayout.LayoutParams(dp(48), dp(48)))
            val icon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { packageManager.defaultActivityIcon })
                contentDescription = null
            }
            line.addView(icon, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
            val info = column()
            info.addView(txt(item.label, 16, primary, true))
            info.addView(txt(item.component.packageName, 11, muted))
            line.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            tile.addView(line)
            val label = when (item.enabled) { true -> tr(51); false -> tr(52); null -> tr(53) }
            tile.addView(txt("${item.type}  •  $label", 13, if (item.enabled == true) green else amber, true).apply { setPadding(0, dp(10), 0, 0) })
            tile.addView(txt(item.component.className, 11, muted))
            tile.addView(action(tr(55), false) { showAppGuide(item) })
            container.addView(tile, gap())
        }
    }

    private fun helpPage() {
        title(tr(56), tr(57))
        helpCard(tr(58),
            tr(59))
        helpCard(tr(60),
            tr(61))
        helpCard(tr(62),
            tr(63))
        helpCard(tr(64),
            tr(65))
        helpCard(tr(66),
            tr(67))
        helpCard(tr(68),
            tr(69))
        helpCard(tr(70),
            tr(71))
        helpCard(tr(72),
            tr(73))
        body.addView(action(tr(74)) { page = 1; renderPage() }, gap())
        body.addView(action(tr(75), false) { page = 2; renderPage() }, gap())
    }

    private fun helpCard(heading: String, description: String) {
        val panel = card()
        panel.addView(txt(heading, 17, green, true))
        panel.addView(txt(description, 14, primary).apply { setPadding(0, dp(6), 0, 0) })
        body.addView(panel, gap())
    }

    private fun showAppGuide(item: ServiceItem) {
        val pm = packageManager
        val pkg = item.component.packageName
        val applicationLabel = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { item.label }
        val scroll = ScrollView(this)
        val panel = column().apply { background = sceneBackground(); setPadding(dp(20), dp(18), dp(20), dp(18)) }
        scroll.addView(panel)
        fun section(heading: String, description: String) {
            val entry = card()
            entry.addView(txt(heading, 16, green, true))
            entry.addView(txt(description, 14, primary).apply { setPadding(0, dp(6), 0, 0) })
            panel.addView(entry, gap())
        }
        panel.addView(txt(applicationLabel, 23, primary, true))
        panel.addView(txt(pkg, 12, muted), gap())
        val related = items.filter { it.component.packageName == pkg }
        val states = related.joinToString("\n") { service ->
            val state = when (service.enabled) { true -> tr(77); false -> tr(78); null -> tr(79) }
            "${service.label} • ${service.type}: $state"
        }
        section(tr(81), states.ifBlank { tr(82) })
        var description: String? = null
        val capabilities = mutableListOf<String>()
        if (item.type == tr(25)) {
            try {
                val manager = getSystemService(AccessibilityManager::class.java)
                val service = manager?.installedAccessibilityServiceList?.firstOrNull {
                    val info = it.resolveInfo.serviceInfo
                    info != null && ComponentName(info.packageName, info.name) == item.component
                }
                description = service?.loadDescription(pm)?.takeIf { it.isNotBlank() }
                if (service != null) {
                    val bits = service.capabilities
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0) capabilities.add(tr(83))
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS != 0) capabilities.add(tr(84))
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0) capabilities.add(tr(85))
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_CONTROL_MAGNIFICATION != 0) capabilities.add(tr(86))
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION != 0) capabilities.add(tr(87))
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0) capabilities.add(tr(88))
                }
            } catch (_: Exception) { }
        }
        if (description == null) {
            description = try {
                @Suppress("DEPRECATION")
                val info = pm.getServiceInfo(item.component, 0)
                if (info.descriptionRes != 0) pm.getText(pkg, info.descriptionRes, info.applicationInfo)?.toString()?.takeIf { it.isNotBlank() } else null
            } catch (_: Exception) { null }
        }
        section(tr(90), description ?: tr(91))
        if (item.type == tr(25)) {
            section(tr(92), if (capabilities.isNotEmpty()) capabilities.joinToString("\n") { "• $it" } else tr(94))
        } else {
            section(tr(92), tr(95))
        }
        section(tr(96), tr(97))
        val dialog = AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setView(scroll).setPositiveButton(tr(98), null).create()
        panel.addView(action(tr(99), false) {
            dialog.dismiss()
            reviewSystemPermission(item.type == tr(25))
        }, gap())
        panel.addView(action(tr(100), false) {
            dialog.dismiss()
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
            catch (_: Exception) { android.widget.Toast.makeText(this, tr(102), android.widget.Toast.LENGTH_SHORT).show() }
        }, gap())
        dialog.show()
    }

    private fun updateSelectionSummary() {
        selectionSummary?.text = tr(103, selectedApps.size)
    }

    private fun selectionDrawable() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_checked), squareMark(true))
        addState(intArrayOf(), squareMark(false))
    }

    private fun squareMark(checked: Boolean): Drawable = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun getIntrinsicWidth() = dp(28)
        override fun getIntrinsicHeight() = dp(28)
        override fun draw(canvas: Canvas) {
            val inset = dp(2).toFloat()
            val l = bounds.left + inset; val t = bounds.top + inset
            val r = bounds.right - inset; val b = bounds.bottom - inset
            paint.style = Paint.Style.FILL
            paint.color = if (checked) green else Color.TRANSPARENT
            canvas.drawRoundRect(l, t, r, b, dp(4).toFloat(), dp(4).toFloat(), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2).toFloat()
            paint.color = if (checked) green else muted
            canvas.drawRoundRect(l, t, r, b, dp(4).toFloat(), dp(4).toFloat(), paint)
            if (checked) {
                paint.color = this@MainActivity.background
                paint.strokeCap = Paint.Cap.ROUND
                val pad = dp(6).toFloat()
                canvas.drawLine(l + pad, t + pad, r - pad, b - pad, paint)
                canvas.drawLine(r - pad, t + pad, l + pad, b - pad, paint)
            }
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Suppress("DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun consentPage() {
        title(tr(104), tr(105))
        body.addView(action(tr(168), false) { chooseLanguage() }, gap())
        helpCard(tr(106), tr(107))
        consentCard(tr(25), tr(108), allowAccessibility) { allowAccessibility = it }
        consentCard(tr(109), tr(110), allowNotifications) { allowNotifications = it }
        consentCard("Shizuku", tr(112), allowShizukuStatus) { allowShizukuStatus = it }
        helpCard(tr(113), tr(114))
        body.addView(action(tr(115)) {
            prefs.edit().putBoolean("consent_seen", true).apply()
            page = 0; refresh()
        }, gap())
        body.addView(action(tr(116), false) {
            allowAccessibility = false; allowNotifications = false; allowShizukuStatus = false
            saveConsent(); prefs.edit().putBoolean("consent_seen", true).apply()
            page = 0; refresh()
        }, gap())
    }

    private fun consentCard(name: String, description: String, allowed: Boolean, change: (Boolean) -> Unit) {
        val box = card()
        box.addView(txt(name, 17, green, true))
        box.addView(txt(description, 14, primary))
        val toggle = CheckBox(this).apply {
            text = tr(117, name)
            setTextColor(primary)
            buttonTintList = ColorStateList.valueOf(green)
            isChecked = allowed
            setOnCheckedChangeListener { _, checked -> change(checked); saveConsent() }
        }
        box.addView(toggle)
        body.addView(box, gap())
    }

    private fun saveConsent() {
        prefs.edit().putBoolean("allow_accessibility_diagnosis", allowAccessibility)
            .putBoolean("allow_notification_diagnosis", allowNotifications)
            .putBoolean("allow_shizuku_status", allowShizukuStatus).apply()
        items = emptyList()
        checkedAt = 0L
        lastAlert = null
        registerObservers()
        if (!allowAccessibility && !allowNotifications) stopService(Intent(this, GuardianMonitorService::class.java))
    }

    private fun addMonitorPanel() {
        val box = card()
        box.addView(txt(tr(118), 11, green, true))
        monitorLabel = txt("", 14, primary, true)
        box.addView(monitorLabel)
        box.addView(txt(tr(119), 13, muted))
        monitorButton = action(tr(120)) {
            if (GuardianMonitorService.running) {
                stopService(Intent(this, GuardianMonitorService::class.java))
                Handler(Looper.getMainLooper()).postDelayed({ updateMonitorPanel() }, 350)
            } else confirmMonitor()
        }
        box.addView(monitorButton)
        body.addView(box, gap())
        updateMonitorPanel()
    }

    private fun updateMonitorPanel() {
        val active = GuardianMonitorService.running
        monitorLabel?.text = if (active) tr(121) else tr(122)
        monitorLabel?.setTextColor(if (active) green else muted)
        monitorButton?.text = if (active) tr(123) else tr(120)
    }

    private fun confirmMonitor() {
        if ((!allowAccessibility && !allowNotifications) || selectedApps.isEmpty()) {
            android.widget.Toast.makeText(this, tr(124), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(tr(125))
            .setMessage(tr(126))
            .setNegativeButton(tr(127), null)
            .setPositiveButton(tr(128)) { _, _ ->
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
                else startMonitor()
            }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 71 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startMonitor()
        else if (requestCode == 71) android.widget.Toast.makeText(this, tr(129), android.widget.Toast.LENGTH_LONG).show()
    }

    private fun startMonitor() {
        if ((!allowAccessibility && !allowNotifications) || selectedApps.isEmpty()) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager?.areNotificationsEnabled() != true) {
            android.widget.Toast.makeText(this, tr(130), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
            startForegroundService(Intent(this, GuardianMonitorService::class.java))
            Handler(Looper.getMainLooper()).postDelayed({ updateMonitorPanel() }, 800)
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, tr(131), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun addAlertPanel() {
        alertText = txt(lastAlert ?: if (!allowAccessibility && !allowNotifications) tr(132) else tr(133), 14, if (lastAlert == null) muted else amber, true)
        val box = card()
        box.addView(txt(tr(134), 11, green, true))
        box.addView(alertText)
        box.addView(action(tr(135), false) { page = 2; renderPage() })
        body.addView(box, gap())
    }

    private fun reviewSystemPermission(accessibility: Boolean) {
        val title = if (accessibility) tr(25) else tr(109)
        val explanation = if (accessibility) tr(136) else tr(137)
        AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(title)
            .setMessage(tr(138, explanation))
            .setNegativeButton(tr(139), null)
            .setPositiveButton(tr(140)) { _, _ -> openSettings(if (accessibility) Settings.ACTION_ACCESSIBILITY_SETTINGS else Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
            .show()
    }

    private fun chooseLanguage() {
        val keys = GuardianLanguage.choices
        val labels = GuardianLanguage.labels.copyOf()
        labels[0] = tr(169)
        val current = keys.indexOf(prefs.getString("app_language", "system") ?: "system").coerceAtLeast(0)
        AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(tr(168))
            .setSingleChoiceItems(labels, current) { dialog, index ->
                dialog.dismiss()
                if (index != current) {
                    prefs.edit().putString("app_language", keys[index]).apply()
                    recreate()
                }
            }
            .setNegativeButton(tr(170), null)
            .show()
    }

    private fun settingsPage() {
        title(tr(14), tr(141))
        body.addView(action(tr(168), false) { chooseLanguage() }, gap())
        val state = card()
        state.addView(txt("Shizuku", 18, primary, true))
        state.addView(txt(if (!allowShizukuStatus) tr(37) else if (shizuku) tr(142) else tr(143), 14, if (shizuku) green else amber))
        state.addView(txt(tr(144), 13, muted))
        body.addView(state, gap())
        body.addView(action(if (dark) tr(145) else tr(146), false) {
            dark = !dark; prefs.edit().putBoolean("dark", dark).apply(); build()
        }, gap())
        addMonitorPanel()
        body.addView(action(tr(32)) { page = 4; renderPage() }, gap())
        body.addView(action(tr(147), false) { reviewSystemPermission(true) }, gap())
        body.addView(action(tr(109), false) { reviewSystemPermission(false) }, gap())
        val privacy = card()
        privacy.addView(txt(tr(148), 17, primary, true))
        privacy.addView(txt(tr(149), 14, muted))
        body.addView(privacy, gap())
        body.addView(txt(tr(150), 12, muted))
    }

    private fun openSettings(action: String) {
        try { startActivity(Intent(action)) } catch (_: Exception) {
            android.widget.Toast.makeText(this, tr(151), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun refresh() {
        if (!::root.isInitialized) return
        // Do not scan installed services or query Shizuku without the user's independent choices.
        if (page == 4) return
        shizuku = allowShizukuStatus && try { Shizuku.pingBinder() } catch (_: Exception) { false }
        readFailed = false
        val previous = items.associateBy { it.component to it.type }
        items = (if (allowAccessibility) query(AccessibilityService.SERVICE_INTERFACE, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, tr(25)) else emptyList()) +
                (if (allowNotifications) query(NotificationListenerService.SERVICE_INTERFACE, "enabled_notification_listeners", tr(26)) else emptyList())
        val lost = items.filter { it.component.packageName in selectedApps && it.enabled == false && previous[it.component to it.type]?.enabled == true }
        if (lost.isNotEmpty()) lastAlert = lost.joinToString("\n") { tr(152, it.label, it.type) }
        checkedAt = if (allowAccessibility || allowNotifications || allowShizukuStatus) System.currentTimeMillis() else 0L
        if (page == 1) {
            renderList(); overview?.text = timeText()
            alertText?.text = lastAlert ?: if (!allowAccessibility && !allowNotifications) tr(132) else tr(133)
            alertText?.setTextColor(if (lastAlert == null) muted else amber)
        } else renderPage()
    }

    private fun query(action: String, setting: String, label: String): List<ServiceItem> {
        val enabled = try {
            Settings.Secure.getString(contentResolver, setting).orEmpty().split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }.toSet()
        } catch (_: Exception) { readFailed = true; null }
        val services = try {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(Intent(action), PackageManager.MATCH_ALL)
        } catch (_: Exception) { readFailed = true; emptyList() }
        return services.mapNotNull { resolved ->
            val info = resolved.serviceInfo ?: return@mapNotNull null
            val component = ComponentName(info.packageName, info.name)
            val name = try { resolved.loadLabel(packageManager).toString() } catch (_: Exception) { info.packageName }
            ServiceItem(name, component, label, enabled?.contains(component))
        }.distinctBy { it.component }
    }

    private fun timeText() = if (!allowAccessibility && !allowNotifications && !allowShizukuStatus) tr(153) else if (checkedAt == 0L) tr(154) else
        tr(155, DateFormat.getTimeInstance(DateFormat.MEDIUM, GuardianLanguage.locale(this)).format(Date(checkedAt))) +
            if (readFailed) tr(156) else ""

    private fun title(name: String, subtitle: String) {
        body.addView(txt(name, 27, primary, true))
        body.addView(txt(subtitle, 14, muted), gap())
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun gap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    private fun rounded(fill: Int, radius: Int, stroke: Int = fill) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), stroke)
    }
    private fun sceneBackground() = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (dark) intArrayOf(Color.rgb(7, 10, 8), Color.rgb(16, 35, 24), Color.rgb(8, 12, 10))
        else intArrayOf(Color.WHITE, Color.rgb(225, 243, 232), Color.rgb(246, 249, 247))
    )
    // Translucent layered glass: no real-time blur or expensive custom effects.
    private fun glass(radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (dark) intArrayOf(Color.argb(216, 38, 54, 45), Color.argb(185, 20, 27, 23))
        else intArrayOf(Color.argb(238, 255, 255, 255), Color.argb(190, 238, 249, 242))
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), if (dark) Color.argb(180, 96, 139, 113) else Color.argb(210, 180, 210, 190))
    }
    private fun card() = column().apply {
        background = glass(19)
        setPadding(dp(16), dp(15), dp(16), dp(15))
    }
    private fun txt(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun guardianSymbol(): Drawable = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 32f, bounds.height() / 32f)
            val shield = android.graphics.Path().apply {
                moveTo(16f, 2f); lineTo(29f, 7f); lineTo(28f, 17f)
                quadTo(26f, 25f, 16f, 30f); quadTo(6f, 25f, 4f, 17f)
                lineTo(3f, 7f); close()
            }
            paint.color = green; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f
            paint.strokeJoin = Paint.Join.ROUND; paint.strokeCap = Paint.Cap.ROUND
            canvas.drawPath(shield, paint)
            val check = android.graphics.Path().apply { moveTo(10f, 16f); lineTo(14f, 20f); lineTo(23f, 11f) }
            canvas.drawPath(check, paint)
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Suppress("DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
    private fun buttonSurface(highlighted: Boolean): Drawable {
        val fill = if (highlighted) rounded(green, 14) else glass(14)
        return android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(if (highlighted) Color.argb(40, 0, 0, 0) else Color.argb(45, 128, 128, 128)), fill, rounded(Color.WHITE, 14))
    }
    private fun action(label: String, highlighted: Boolean = true, click: () -> Unit) = Button(this).apply {
        text = label; textSize = 13f; isAllCaps = false; minHeight = dp(48)
        minWidth = 0; minimumWidth = 0
        setPadding(dp(8), dp(10), dp(8), dp(10))
        setTextColor(if (highlighted) this@MainActivity.background else primary)
        background = buttonSurface(highlighted)
        setOnClickListener { click() }
    }
}


/** Read-only, user-started foreground monitoring. Never writes secure settings. */
class GuardianMonitorService : Service() {
    companion object {
        @Volatile var running = false
            private set
        private const val STATUS_CHANNEL = "guardian_monitor"
        private const val ALERT_CHANNEL = "guardian_permission_alerts"
        private const val STATUS_ID = 401
        private const val ALERT_ID = 402
        private const val STOP = "org.androidguardian.app.STOP_MONITOR"
    }
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("guardian_ui", MODE_PRIVATE) }
    private val manager by lazy { requireNotNull(getSystemService(NotificationManager::class.java)) }
    private fun tr(id: Int, vararg args: Any) = GuardianLanguage.text(this, id, *args)
    private val baseline = mutableMapOf<String, Set<ComponentName>>()
    private var initialized = false
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { if (running) inspect() }
    }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "app_language") {
            handler.post {
                if (running) {
                    try {
                        updateChannels()
                        manager.notify(STATUS_ID, statusNotification())
                    } catch (_: Exception) { /* Monitoring is still active. */ }
                }
            }
        }
        if (key in setOf("allow_accessibility_diagnosis", "allow_notification_diagnosis", "selected_apps")) {
            // Reset comparison after a change of scope; never treat a privacy choice as a loss.
            handler.post {
                if (running) {
                    baseline.clear()
                    manager.cancel(ALERT_ID)
                    if (configureObservers()) inspect() else stopSelf()
                }
            }
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(STATUS_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
                stopSelf(); return
            }
            inspect()
            handler.postDelayed(this, 60_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (initialized) return START_NOT_STICKY
        try {
            updateChannels()
            if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(STATUS_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
                stopSelf(); return START_NOT_STICKY
            }
            val status = statusNotification()
            if (Build.VERSION.SDK_INT >= 34) startForeground(STATUS_ID, status, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(STATUS_ID, status)
            initialized = true
            running = true
            prefs.registerOnSharedPreferenceChangeListener(prefsListener)
            if (!configureObservers()) { stopSelf(); return START_NOT_STICKY }
            inspect()
            handler.postDelayed(tick, 60_000L)
        } catch (_: Exception) { stopSelf() }
        return START_NOT_STICKY
    }

    private fun updateChannels() {
        manager.createNotificationChannel(NotificationChannel(STATUS_CHANNEL, tr(160), NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, tr(161), NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun settingsToWatch(): List<Pair<String, String>> = buildList {
        if (prefs.getBoolean("allow_accessibility_diagnosis", false)) add(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES to tr(25))
        if (prefs.getBoolean("allow_notification_diagnosis", false)) add("enabled_notification_listeners" to tr(26))
    }

    private fun configureObservers(): Boolean {
        contentResolver.unregisterContentObserver(observer)
        val settings = settingsToWatch()
        if (settings.isEmpty() || prefs.getStringSet("selected_apps", emptySet()).isNullOrEmpty()) return false
        settings.forEach {
            try { contentResolver.registerContentObserver(Settings.Secure.getUriFor(it.first), false, observer) }
            catch (_: Exception) { /* Periodic read remains available. */ }
        }
        return true
    }

    private fun inspect() {
        val chosen = prefs.getStringSet("selected_apps", emptySet()).orEmpty().toSet()
        val categories = settingsToWatch()
        if (chosen.isEmpty() || categories.isEmpty() || !manager.areNotificationsEnabled()) { stopSelf(); return }
        val lost = mutableListOf<String>()
        categories.forEach { (setting, category) ->
            val current = try {
                Settings.Secure.getString(contentResolver, setting).orEmpty().split(':')
                    .mapNotNull { ComponentName.unflattenFromString(it) }.filter { it.packageName in chosen }.toSet()
            } catch (_: Exception) { null }
            if (current != null) {
                val previous = baseline.put(setting, current)
                previous?.minus(current)?.forEach { component ->
                    // Do not treat an uninstalled package as a permission revocation.
                    val label = try {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(component.packageName, 0)).toString()
                    } catch (_: Exception) { null }
                    if (label != null) lost.add("$label • $category")
                }
            }
        }
        if (lost.isNotEmpty()) {
            val message = lost.distinct().take(5).joinToString("\n")
            val notification = Notification.Builder(this, ALERT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(tr(163))
                .setContentText(tr(164))
                .setStyle(Notification.BigTextStyle().bigText(tr(165, message)))
                .setContentIntent(openApp())
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true).build()
            try { manager.notify(ALERT_ID, notification) } catch (_: SecurityException) { stopSelf() }
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 1,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun statusNotification(): Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, GuardianMonitorService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, STATUS_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Android Guardian")
            .setContentText(tr(166))
            .setContentIntent(openApp())
            .setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, tr(167), stop).build())
            .build()
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        contentResolver.unregisterContentObserver(observer)
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        manager.cancel(ALERT_ID)
        if (initialized) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}



/** App-owned translations. No network is used and no Android permissions are changed. */
private object GuardianLanguage {
    val choices = arrayOf("system", "pt", "en", "es", "fr")
    val labels = arrayOf("", "Português (Brasil)", "English", "Español", "Français")

    private fun language(context: android.content.Context): String {
        val saved = context.getSharedPreferences("guardian_ui", android.content.Context.MODE_PRIVATE)
            .getString("app_language", "system") ?: "system"
        val requested = if (saved == "system") context.resources.configuration.locales[0].language else saved
        return if (requested in choices.drop(1)) requested else "en"
    }

    fun locale(context: android.content.Context): java.util.Locale {
        val code = language(context)
        return java.util.Locale.forLanguageTag(if (code == "pt") "pt-BR" else code)
    }

    fun text(context: android.content.Context, id: Int, vararg args: Any): String {
        val languageIndex = choices.indexOf(language(context)) - 1
        val template = messages.getValue(id)[languageIndex]
        return if (args.isEmpty()) template else String.format(locale(context), template, *args)
    }

    // Columns: Portuguese (BR), English, Spanish, French.
    private val messages = mapOf(
        11 to arrayOf("CENTRAL DE PERMISSÕES", "PERMISSION CENTER", "CENTRO DE PERMISOS", "CENTRE DES AUTORISATIONS"),
        12 to arrayOf("Painel", "Dashboard", "Panel", "Tableau de bord"),
        13 to arrayOf("Serviços", "Services", "Servicios", "Services"),
        14 to arrayOf("Ajustes", "Settings", "Ajustes", "Paramètres"),
        15 to arrayOf("Ajuda", "Help", "Ayuda", "Aide"),
        16 to arrayOf("Seu painel", "Your dashboard", "Tu panel", "Votre tableau de bord"),
        17 to arrayOf("Acompanhe as permissões que você escolheu.", "Monitor the permissions you choose.", "Supervisa los permisos que elijas.", "Suivez les autorisations de votre choix."),
        18 to arrayOf("CONEXÃO SHIZUKU", "SHIZUKU CONNECTION", "CONEXIÓN SHIZUKU", "CONNEXION SHIZUKU"),
        19 to arrayOf("Consulta Shizuku desativada", "Shizuku checks disabled", "Consulta de Shizuku desactivada", "Vérification Shizuku désactivée"),
        20 to arrayOf("Shizuku conectado", "Shizuku connected", "Shizuku conectado", "Shizuku connecté"),
        21 to arrayOf("Shizuku desconectado", "Shizuku disconnected", "Shizuku desconectado", "Shizuku déconnecté"),
        22 to arrayOf("Você pode autorizar a consulta em Ajustes.", "You can allow this check in Settings.", "Puedes permitir la consulta en Ajustes.", "Vous pouvez autoriser cette vérification dans les paramètres."),
        23 to arrayOf("Serviço disponível para integração.", "Service available for integration.", "Servicio disponible para integración.", "Service disponible pour l’intégration."),
        24 to arrayOf("O diagnóstico básico continua disponível.", "Basic diagnostics remain available.", "El diagnóstico básico sigue disponible.", "Le diagnostic de base reste disponible."),
        25 to arrayOf("Acessibilidade", "Accessibility", "Accesibilidad", "Accessibilité"),
        26 to arrayOf("Notificações", "Notifications", "Notificaciones", "Notifications"),
        27 to arrayOf("APLICATIVOS SELECIONADOS", "SELECTED APPLICATIONS", "APLICACIONES SELECCIONADAS", "APPLICATIONS SÉLECTIONNÉES"),
        29 to arrayOf("Lista pessoal de acompanhamento", "Your personal watchlist", "Tu lista de seguimiento", "Votre liste de suivi"),
        30 to arrayOf("Gerenciar aplicativos", "Manage apps", "Gestionar aplicaciones", "Gérer les applications"),
        31 to arrayOf("Atualizar diagnóstico", "Refresh diagnostics", "Actualizar diagnóstico", "Actualiser le diagnostic"),
        32 to arrayOf("Minhas escolhas de privacidade", "My privacy choices", "Mis opciones de privacidad", "Mes choix de confidentialité"),
        33 to arrayOf("Modo de diagnóstico", "Diagnostic mode", "Modo de diagnóstico", "Mode diagnostic"),
        34 to arrayOf("O diagnóstico atualiza as autorizações ao abrir o app. O monitoramento em segundo plano é opcional. Autorizado não significa que o serviço está funcionando. Nenhuma permissão é modificada.", "Diagnostics refresh authorization states when you open the app. Background monitoring is optional. Authorized does not mean the service is working. No permissions are changed.", "El diagnóstico actualiza las autorizaciones al abrir la aplicación. La supervisión en segundo plano es opcional. Estar autorizado no implica que el servicio funcione. No se modifican permisos.", "Le diagnostic actualise les autorisations à l’ouverture. Le suivi en arrière-plan est facultatif. Une autorisation ne garantit pas le fonctionnement du service. Aucun droit n’est modifié."),
        37 to arrayOf("Consulta não permitida", "Check not allowed", "Consulta no permitida", "Vérification non autorisée"),
        38 to arrayOf("Leitura indisponível", "Reading unavailable", "Lectura no disponible", "Lecture indisponible"),
        39 to arrayOf("Autorizados", "Authorized", "Autorizados", "Autorisés"),
        40 to arrayOf("Serviços especiais", "Special services", "Servicios especiales", "Services spéciaux"),
        41 to arrayOf("Marque com X os aplicativos que deseja acompanhar. A seleção não altera permissões.", "Mark the apps to monitor with an X. Selection does not change permissions.", "Marca con una X las aplicaciones que quieras supervisar. La selección no modifica permisos.", "Cochez d’une croix les applications à suivre. La sélection ne modifie aucune autorisation."),
        42 to arrayOf("Uma ou mais consultas estão desativadas por sua escolha.", "One or more checks are disabled by your choice.", "Una o más consultas están desactivadas por tu elección.", "Une ou plusieurs vérifications sont désactivées selon vos choix."),
        43 to arrayOf("Revisar minhas escolhas", "Review my choices", "Revisar mis opciones", "Revoir mes choix"),
        44 to arrayOf("Buscar aplicativo ou pacote", "Search app or package", "Buscar aplicación o paquete", "Rechercher une application ou un paquet"),
        45 to arrayOf("Todos", "All", "Todos", "Tout"),
        46 to arrayOf("Mostrar apenas selecionados", "Show selected only", "Mostrar solo seleccionados", "Afficher uniquement la sélection"),
        47 to arrayOf("Não foi possível consultar todos os serviços.", "Not all services could be checked.", "No se pudieron consultar todos los servicios.", "Impossible de vérifier tous les services."),
        48 to arrayOf("Nenhum aplicativo selecionado neste filtro.", "No selected apps match this filter.", "Ninguna aplicación seleccionada coincide con este filtro.", "Aucune application sélectionnée ne correspond à ce filtre."),
        49 to arrayOf("Nenhum serviço encontrado.", "No services found.", "No se encontraron servicios.", "Aucun service trouvé."),
        50 to arrayOf("Acompanhar %s", "Monitor %s", "Supervisar %s", "Suivre %s"),
        51 to arrayOf("●  Autorizado", "●  Authorized", "●  Autorizado", "●  Autorisé"),
        52 to arrayOf("○  Não autorizado", "○  Not authorized", "○  No autorizado", "○  Non autorisé"),
        53 to arrayOf("—  Estado desconhecido", "—  Unknown state", "—  Estado desconocido", "—  État inconnu"),
        55 to arrayOf("ⓘ  Entender este aplicativo", "ⓘ  About this app", "ⓘ  Acerca de esta aplicación", "ⓘ  À propos de cette application"),
        56 to arrayOf("Central de ajuda", "Help center", "Centro de ayuda", "Centre d’aide"),
        57 to arrayOf("Aprenda a usar o Guardian e entenda as permissões especiais.", "Learn how to use Guardian and understand special permissions.", "Aprende a usar Guardian y comprender los permisos especiales.", "Apprenez à utiliser Guardian et à comprendre les autorisations spéciales."),
        58 to arrayOf("0. Sua decisão vem primeiro", "0. Your decision comes first", "0. Tu decisión es lo primero", "0. Votre décision passe avant tout"),
        59 to arrayOf("Você escolhe se o Guardian pode consultar acessibilidade, acesso a notificações e disponibilidade do Shizuku. As opções começam desligadas; podem ser alteradas a qualquer momento em Ajustes. Autorizar a consulta não concede nem restaura permissões de outros aplicativos.", "You decide whether Guardian may check accessibility, notification access and Shizuku availability. These options are off initially and can be changed in Settings at any time. Allowing checks does not grant or restore permissions for other apps.", "Tú decides si Guardian puede consultar accesibilidad, acceso a notificaciones y disponibilidad de Shizuku. Las opciones están inicialmente desactivadas; puedes cambiarlas en Ajustes. Permitir consultas no concede ni restaura permisos de otras aplicaciones.", "Vous décidez si Guardian peut vérifier l’accessibilité, l’accès aux notifications et la disponibilité de Shizuku. Ces options sont désactivées au départ et modifiables à tout moment dans les paramètres. Autoriser ces vérifications n’accorde ni ne rétablit les droits d’autres applications."),
        60 to arrayOf("1. Escolher aplicativos", "1. Choose apps", "1. Elegir aplicaciones", "1. Choisir les applications"),
        61 to arrayOf("Abra Serviços e marque o quadradinho com X ao lado dos aplicativos que deseja acompanhar. O filtro de selecionados ajuda a encontrar sua lista. A seleção fica salva neste aparelho.", "Open Services and mark the box with an X next to the apps you want to monitor. Filter to selected apps to find your list. The selection is saved on this device.", "Abre Servicios y marca con una X la casilla de las aplicaciones que quieras supervisar. Usa el filtro de seleccionados para encontrar tu lista. Se guarda en este dispositivo.", "Ouvrez Services et cochez d’une croix les applications à suivre. Le filtre de sélection affiche votre liste. Elle reste enregistrée sur cet appareil."),
        62 to arrayOf("2. Acessibilidade", "2. Accessibility", "2. Accesibilidad", "2. Accessibilité"),
        63 to arrayOf("Um serviço de acessibilidade pode ajudar na leitura de tela, interação assistida ou automação, conforme as capacidades declaradas pelo desenvolvedor. Autorizar o serviço não prova que ele está conectado ou funcionando.", "An accessibility service may assist with screen reading, interactions or automation, depending on the capabilities declared by its developer. Authorization does not prove it is connected or working.", "Un servicio de accesibilidad puede ayudar a leer la pantalla, interactuar o automatizar según las capacidades declaradas por el desarrollador. La autorización no demuestra que el servicio esté conectado o funcione.", "Un service d’accessibilité peut faciliter la lecture de l’écran, les interactions ou l’automatisation selon les capacités déclarées par son développeur. L’autorisation ne prouve pas qu’il est connecté ou fonctionne."),
        64 to arrayOf("3. Acesso a notificações", "3. Notification access", "3. Acceso a notificaciones", "3. Accès aux notifications"),
        65 to arrayOf("Permite que um serviço autorizado receba informações sobre notificações e suas alterações. Dependendo do serviço, também pode permitir ações sobre elas. É diferente da autorização para o aplicativo enviar as próprias notificações.", "An authorized service can receive notification information and changes, and depending on the service may act on notifications. This differs from permission to send its own notifications.", "Un servicio autorizado puede recibir información de notificaciones y sus cambios, y según el servicio puede actuar sobre ellas. Es distinto del permiso para enviar sus propias notificaciones.", "Un service autorisé peut recevoir des informations sur les notifications et leurs changements et, selon le service, agir sur elles. Cela diffère du droit d’envoyer ses propres notifications."),
        66 to arrayOf("4. Interpretar os estados", "4. Understand statuses", "4. Interpretar los estados", "4. Comprendre les états"),
        67 to arrayOf("Autorizado: consta nas configurações de permissões. Não autorizado: não consta. Desconhecido: não foi possível consultar. Se um aplicativo autorizado não funciona, consulte suas configurações e as de bateria do aparelho.", "Authorized: listed in permission settings. Not authorized: not listed. Unknown: unavailable to check. If an authorized app fails, check its settings and the device’s battery settings.", "Autorizado: figura en los ajustes de permisos. No autorizado: no figura. Desconocido: no se pudo consultar. Si una aplicación autorizada falla, revisa sus ajustes y los de batería del dispositivo.", "Autorisé : présent dans les paramètres d’autorisation. Non autorisé : absent. Inconnu : vérification impossible. Si une application autorisée ne fonctionne pas, vérifiez ses paramètres et ceux de la batterie."),
        68 to arrayOf("5. Shizuku", "5. Shizuku", "5. Shizuku", "5. Shizuku"),
        69 to arrayOf("É uma ponte para acesso autorizado a certas APIs do Android. Quando aparece conectado, o Guardian detectou o serviço; isso não significa que tenha privilégios de root. Esta versão apenas consulta estados e não executa comandos privilegiados.", "Shizuku provides authorized access to certain Android APIs. Connected means Guardian detected the service, not that it has root privileges. This version only checks states and runs no privileged commands.", "Shizuku permite acceso autorizado a ciertas API de Android. Conectado indica que Guardian detectó el servicio, no que tenga privilegios root. Esta versión solo consulta estados y no ejecuta comandos privilegiados.", "Shizuku permet un accès autorisé à certaines API Android. Connecté signifie que Guardian a détecté le service, pas qu’il dispose de droits root. Cette version vérifie uniquement les états et n’exécute aucune commande privilégiée."),
        70 to arrayOf("6. Segurança e limites", "6. Safety and limitations", "6. Seguridad y límites", "6. Sécurité et limites"),
        71 to arrayOf("O Guardian não lê o conteúdo de mensagens, não registra toques, não altera permissões e não impede desativações do sistema. O monitoramento opcional em segundo plano exibe uma notificação e pode ser interrompido por você ou pelo Android.", "Guardian does not read message contents, record touches, change permissions or prevent system deactivations. Optional background monitoring displays a notification and can be stopped by you or Android.", "Guardian no lee mensajes, registra toques, modifica permisos ni impide desactivaciones del sistema. La supervisión en segundo plano es opcional, muestra una notificación y puedes detenerla tú o Android.", "Guardian ne lit pas le contenu des messages, n’enregistre pas les touches, ne modifie pas les droits et n’empêche pas les désactivations système. Le suivi facultatif en arrière-plan affiche une notification et peut être interrompu par vous ou Android."),
        72 to arrayOf("7. Exemplo prático", "7. Practical example", "7. Ejemplo práctico", "7. Exemple pratique"),
        73 to arrayOf("Se o painel de volume ou um leitor de tela parar de funcionar, consulte o respectivo serviço. Se estiver autorizado, o problema também pode envolver a conexão do serviço, uma falha do aplicativo ou restrições de bateria. O estado da autorização sozinho não identifica a causa.", "If a volume panel or screen reader stops working, check its service. Even if authorized, a service connection, app crash or battery restriction may be the cause. Authorization status alone does not identify the cause.", "Si el panel de volumen o lector de pantalla deja de funcionar, consulta su servicio. Aunque esté autorizado, la causa puede ser la conexión, un fallo o restricciones de batería. El estado de autorización no identifica por sí solo la causa.", "Si un panneau de volume ou lecteur d’écran cesse de fonctionner, vérifiez son service. Même autorisé, la cause peut être la connexion, une panne ou une restriction de batterie. L’état de l’autorisation seul ne permet pas d’identifier la cause."),
        74 to arrayOf("Abrir lista de serviços", "Open service list", "Abrir lista de servicios", "Ouvrir la liste des services"),
        75 to arrayOf("Abrir ajustes do Guardian", "Open Guardian settings", "Abrir ajustes de Guardian", "Ouvrir les paramètres de Guardian"),
        77 to arrayOf("Autorizado", "Authorized", "Autorizado", "Autorisé"),
        78 to arrayOf("Não autorizado", "Not authorized", "No autorizado", "Non autorisé"),
        79 to arrayOf("Desconhecido", "Unknown", "Desconocido", "Inconnu"),
        81 to arrayOf("Serviços encontrados", "Services found", "Servicios encontrados", "Services trouvés"),
        82 to arrayOf("Nenhum serviço identificado.", "No service identified.", "No se identificó ningún servicio.", "Aucun service identifié."),
        83 to arrayOf("Consultar conteúdo das janelas", "Read window content", "Consultar contenido de ventanas", "Lire le contenu des fenêtres"),
        84 to arrayOf("Solicitar filtragem de teclas", "Request key filtering", "Solicitar filtrado de teclas", "Demander le filtrage des touches"),
        85 to arrayOf("Executar gestos na tela", "Perform screen gestures", "Realizar gestos en pantalla", "Effectuer des gestes à l’écran"),
        86 to arrayOf("Controlar ampliação de tela", "Control screen magnification", "Controlar ampliación de pantalla", "Contrôler le grossissement de l’écran"),
        87 to arrayOf("Solicitar exploração por toque", "Request touch exploration", "Solicitar exploración táctil", "Demander l’exploration tactile"),
        88 to arrayOf("Capturar imagem da tela, conforme limites do Android", "Capture the screen within Android limits", "Capturar pantalla según los límites de Android", "Capturer l’écran dans les limites d’Android"),
        90 to arrayOf("Descrição do desenvolvedor", "Developer description", "Descripción del desarrollador", "Description du développeur"),
        91 to arrayOf("Este serviço não disponibilizou uma descrição ao Guardian. Consulte o aplicativo para informações específicas.", "This service did not provide a description to Guardian. See the app for specific information.", "Este servicio no proporcionó una descripción a Guardian. Consulta la aplicación para obtener información específica.", "Ce service n’a pas fourni de description à Guardian. Consultez l’application pour plus d’informations."),
        92 to arrayOf("O que pode fazer", "What it can do", "Qué puede hacer", "Ce qu’il peut faire"),
        94 to arrayOf("Nenhuma das capacidades verificadas foi identificada. Isso não significa que o serviço não tenha outras funções.", "None of the checked capabilities were identified. This does not mean the service has no other functions.", "No se identificaron las capacidades verificadas. Esto no significa que el servicio no tenga otras funciones.", "Aucune des capacités vérifiées n’a été identifiée. Cela ne signifie pas que le service n’a pas d’autres fonctions."),
        95 to arrayOf("Um serviço de notificações autorizado pode receber informações sobre notificações disponíveis ao sistema e suas alterações. O funcionamento exato depende do aplicativo.", "An authorized notification service can receive information on notifications available to the system and changes to them. Exact behavior depends on the app.", "Un servicio de notificaciones autorizado puede recibir información de las notificaciones disponibles en el sistema y sus cambios. El funcionamiento exacto depende de la aplicación.", "Un service de notifications autorisé peut recevoir des informations sur les notifications disponibles et leurs changements. Le comportement exact dépend de l’application."),
        96 to arrayOf("O que não podemos confirmar", "What we cannot confirm", "Qué no podemos confirmar", "Ce que nous ne pouvons pas confirmer"),
        97 to arrayOf("O Guardian não verifica todas as funções internas deste aplicativo, nem se ele está executando cada capacidade. Autorização não comprova que o serviço esteja funcionando. Não é uma auditoria de segurança do aplicativo.", "Guardian does not verify all internal functions of this app or whether it is performing every capability. Authorization does not prove the service is working. This is not an app security audit.", "Guardian no verifica todas las funciones internas de esta aplicación ni si ejecuta cada capacidad. La autorización no demuestra que funcione. No es una auditoría de seguridad.", "Guardian ne vérifie pas toutes les fonctions internes de cette application ni l’exécution de chaque capacité. Une autorisation ne prouve pas le fonctionnement du service. Ce n’est pas un audit de sécurité."),
        98 to arrayOf("Fechar", "Close", "Cerrar", "Fermer"),
        99 to arrayOf("Configurações da permissão", "Permission settings", "Ajustes del permiso", "Paramètres d’autorisation"),
        100 to arrayOf("Informações do aplicativo", "App information", "Información de la aplicación", "Informations sur l’application"),
        102 to arrayOf("Configuração indisponível", "Setting unavailable", "Ajuste no disponible", "Paramètre indisponible"),
        103 to arrayOf("%s aplicativo(s) selecionado(s)", "Selected apps: %s", "Aplicaciones seleccionadas: %s", "Applications sélectionnées : %s"),
        104 to arrayOf("Você está no controle", "You are in control", "Tú tienes el control", "Vous avez le contrôle"),
        105 to arrayOf("Escolha o que o Android Guardian pode consultar. Nenhuma opção é obrigatória.", "Choose what Android Guardian may check. No option is mandatory.", "Elige qué puede consultar Android Guardian. Ninguna opción es obligatoria.", "Choisissez ce qu’Android Guardian peut vérifier. Aucune option n’est obligatoire."),
        106 to arrayOf("Nosso objetivo", "Our purpose", "Nuestro objetivo", "Notre objectif"),
        107 to arrayOf("Acompanhar aplicativos que dependem de permissões especiais e identificar quando uma autorização muda. A consulta é local; você pode ativar separadamente o acompanhamento em segundo plano com notificação visível. Ele não intercepta decisões de segurança do Android nem reativa permissões automaticamente.", "Monitor apps that depend on special permissions and identify authorization changes. Checks are local; you can separately enable background monitoring with a visible notification. Guardian does not intercept Android security decisions or automatically reactivate permissions.", "Supervisar aplicaciones que dependen de permisos especiales e identificar cambios de autorización. La consulta es local; puedes activar por separado la supervisión en segundo plano con una notificación visible. Guardian no intercepta decisiones de seguridad de Android ni reactiva permisos automáticamente.", "Suivre les applications dépendant d’autorisations spéciales et détecter les changements. La vérification est locale ; vous pouvez activer séparément le suivi en arrière-plan avec une notification visible. Guardian n’intercepte pas les décisions de sécurité d’Android et ne réactive pas automatiquement les droits."),
        108 to arrayOf("Consulta quais serviços estão instalados e autorizados. Quando autorizada a um aplicativo, a acessibilidade pode permitir ler elementos da tela, gestos e outras interações conforme as capacidades do serviço. O Guardian não solicita acesso à sua tela, não grava toques e não ativa outros serviços.", "Checks installed and authorized services. If granted to an app, accessibility can allow reading screen elements, gestures and other interactions, depending on the service. Guardian does not request screen access, record touches or activate other services.", "Consulta servicios instalados y autorizados. Si se concede a una aplicación, la accesibilidad puede permitir leer elementos de pantalla, gestos y otras interacciones según el servicio. Guardian no solicita acceso a tu pantalla, ni registra toques ni activa otros servicios.", "Vérifie les services installés et autorisés. Accordée à une application, l’accessibilité peut permettre la lecture d’éléments de l’écran, les gestes et autres interactions selon le service. Guardian ne demande pas d’accès à l’écran, n’enregistre pas les touches et n’active pas d’autres services."),
        109 to arrayOf("Acesso a notificações", "Notification access", "Acceso a notificaciones", "Accès aux notifications"),
        110 to arrayOf("Consulta a lista de serviços que têm acesso a notificações. Um aplicativo autorizado pelo Android pode receber informações de notificações, inclusive dados sensíveis quando disponíveis. O Guardian não solicita acesso ao conteúdo das notificações nem lê suas mensagens.", "Checks which services have notification access. An app authorized by Android may receive notification information, including sensitive data when available. Guardian does not request access to notification contents or read your messages.", "Consulta los servicios con acceso a notificaciones. Una aplicación autorizada por Android puede recibir información de notificaciones, incluidos datos sensibles disponibles. Guardian no solicita acceso al contenido de las notificaciones ni lee tus mensajes.", "Vérifie les services ayant accès aux notifications. Une application autorisée par Android peut recevoir des informations de notification, y compris des données sensibles si disponibles. Guardian ne demande pas accès au contenu et ne lit pas vos messages."),
        112 to arrayOf("Consulta somente se o serviço Shizuku está disponível. O Shizuku pode permitir operações com privilégios adicionais, se o usuário autorizar. Esta versão não solicita autorização privilegiada, não executa comandos e não obtém root.", "Checks only whether Shizuku is available. Shizuku may allow operations with additional privileges if the user authorizes them. This version requests no privileged authorization, executes no commands and does not obtain root.", "Solo comprueba si Shizuku está disponible. Shizuku puede permitir operaciones con privilegios adicionales si el usuario lo autoriza. Esta versión no solicita autorización privilegiada, no ejecuta comandos ni obtiene root.", "Vérifie uniquement la disponibilité de Shizuku. Shizuku peut permettre des opérations avec des privilèges supplémentaires si l’utilisateur l’autorise. Cette version ne demande aucun privilège, n’exécute aucune commande et n’obtient pas de droits root."),
        113 to arrayOf("Respeito às suas escolhas", "Respecting your choices", "Respeto a tus decisiones", "Respect de vos choix"),
        114 to arrayOf("Você pode recusar tudo, continuar usando o manual e voltar a esta tela a qualquer momento. Os estados consultados não são enviados a terceiros. Marcar um aplicativo com X apenas salva sua seleção local.", "You can decline everything, continue using the guide and return here any time. Checked states are not sent to third parties. Marking an app with X only saves your local selection.", "Puedes rechazar todo, seguir usando la guía y volver aquí cuando quieras. Los estados consultados no se envían a terceros. Marcar una aplicación con X solo guarda la selección local.", "Vous pouvez tout refuser, continuer à utiliser le guide et revenir ici à tout moment. Les états vérifiés ne sont pas transmis à des tiers. Cocher une application ne fait qu’enregistrer votre sélection locale."),
        115 to arrayOf("Continuar com minhas escolhas", "Continue with my choices", "Continuar con mis opciones", "Continuer avec mes choix"),
        116 to arrayOf("Recusar todas as consultas", "Decline all checks", "Rechazar todas las consultas", "Refuser toutes les vérifications"),
        117 to arrayOf("Permitir consulta de %s", "Allow checks: %s", "Permitir consulta: %s", "Autoriser la vérification : %s"),
        118 to arrayOf("MONITORAMENTO EM SEGUNDO PLANO", "BACKGROUND MONITORING", "SUPERVISIÓN EN SEGUNDO PLANO", "SUIVI EN ARRIÈRE-PLAN"),
        119 to arrayOf("Acompanha apenas os aplicativos marcados e as categorias autorizadas. Exibe uma notificação permanente enquanto está ativo; não restaura permissões.", "Monitors only selected apps and authorized categories. Displays a persistent notification while active; does not restore permissions.", "Supervisa solo las aplicaciones marcadas y las categorías autorizadas. Muestra una notificación permanente mientras está activo; no restaura permisos.", "Suit uniquement les applications sélectionnées et les catégories autorisées. Affiche une notification persistante pendant son activité ; ne rétablit aucun droit."),
        120 to arrayOf("Iniciar monitoramento", "Start monitoring", "Iniciar supervisión", "Démarrer le suivi"),
        121 to arrayOf("●  Monitoramento ativo", "●  Monitoring active", "●  Supervisión activa", "●  Suivi actif"),
        122 to arrayOf("○  Monitoramento parado", "○  Monitoring stopped", "○  Supervisión detenida", "○  Suivi arrêté"),
        123 to arrayOf("Parar monitoramento", "Stop monitoring", "Detener supervisión", "Arrêter le suivi"),
        124 to arrayOf("Autorize uma consulta e marque pelo menos um aplicativo.", "Allow a check and select at least one app.", "Permite una consulta y marca al menos una aplicación.", "Autorisez une vérification et sélectionnez au moins une application."),
        125 to arrayOf("Iniciar acompanhamento", "Start monitoring", "Iniciar seguimiento", "Démarrer le suivi"),
        126 to arrayOf("O Guardian consultará apenas estados de autorização dos aplicativos marcados, mesmo com a tela fechada. A notificação de acompanhamento estará visível e poderá ser usada para parar. Nenhuma permissão será concedida ou restaurada. O Android pode interromper o serviço.", "Guardian will check only authorization states for marked apps, even with the screen off. A visible notification can be used to stop it. No permission will be granted or restored. Android may stop the service.", "Guardian solo consultará los estados de autorización de las aplicaciones marcadas, incluso con la pantalla apagada. Habrá una notificación visible para detenerlo. No se concederá ni restaurará ningún permiso. Android puede interrumpir el servicio.", "Guardian vérifiera uniquement les états d’autorisation des applications cochées, même écran éteint. Une notification visible permettra de l’arrêter. Aucun droit ne sera accordé ni rétabli. Android peut interrompre le service."),
        127 to arrayOf("Não permitir", "Do not allow", "No permitir", "Ne pas autoriser"),
        128 to arrayOf("Permitir monitoramento", "Allow monitoring", "Permitir supervisión", "Autoriser le suivi"),
        129 to arrayOf("Sem notificações, o acompanhamento em segundo plano não será iniciado.", "Background monitoring cannot start without notifications.", "Sin notificaciones no se iniciará la supervisión en segundo plano.", "Le suivi en arrière-plan ne peut pas démarrer sans notifications."),
        130 to arrayOf("Ative as notificações do Guardian para usar esta função.", "Enable Guardian notifications to use this feature.", "Activa las notificaciones de Guardian para usar esta función.", "Activez les notifications de Guardian pour utiliser cette fonction."),
        131 to arrayOf("O Android não permitiu iniciar o acompanhamento.", "Android did not allow monitoring to start.", "Android no permitió iniciar la supervisión.", "Android n’a pas autorisé le démarrage du suivi."),
        132 to arrayOf("Acompanhamento desativado por sua escolha.", "Monitoring disabled by your choice.", "Seguimiento desactivado por tu elección.", "Suivi désactivé selon votre choix."),
        133 to arrayOf("Nenhuma perda de autorização detectada nesta sessão.", "No authorization loss detected in this session.", "No se detectaron pérdidas de autorización en esta sesión.", "Aucune perte d’autorisation détectée pendant cette session."),
        134 to arrayOf("ACOMPANHAMENTO", "MONITORING", "SEGUIMIENTO", "SUIVI"),
        135 to arrayOf("Revisar autorizações", "Review authorizations", "Revisar autorizaciones", "Revoir les autorisations"),
        136 to arrayOf("Dependendo do aplicativo, essa permissão pode permitir acesso a elementos da tela e ações em seu nome. Autorize somente aplicativos de confiança.", "Depending on the app, this permission may allow access to screen elements and actions on your behalf. Authorize only apps you trust.", "Según la aplicación, este permiso puede permitir acceso a elementos de pantalla y acciones en tu nombre. Autoriza solo aplicaciones de confianza.", "Selon l’application, cette autorisation peut permettre l’accès aux éléments de l’écran et des actions en votre nom. N’autorisez que des applications de confiance."),
        137 to arrayOf("Um serviço autorizado pode receber informações de notificações, que podem conter dados pessoais. Autorize somente aplicativos de confiança.", "An authorized service can receive notification information that may contain personal data. Authorize only apps you trust.", "Un servicio autorizado puede recibir información de notificaciones que contenga datos personales. Autoriza solo aplicaciones de confianza.", "Un service autorisé peut recevoir des informations de notification contenant des données personnelles. N’autorisez que des applications de confiance."),
        138 to arrayOf("%s\n\nVocê decide no Android. O Guardian apenas abre as configurações; não concede nem restaura a autorização.", "%s\n\nYou decide in Android. Guardian only opens settings; it does not grant or restore authorization.", "%s\n\nTú decides en Android. Guardian solo abre los ajustes; no concede ni restaura la autorización.", "%s\n\nVous décidez dans Android. Guardian ouvre uniquement les paramètres ; il n’accorde ni ne rétablit l’autorisation."),
        139 to arrayOf("Não agora", "Not now", "Ahora no", "Pas maintenant"),
        140 to arrayOf("Abrir configurações", "Open settings", "Abrir ajustes", "Ouvrir les paramètres"),
        141 to arrayOf("Controle e transparência.", "Control and transparency.", "Control y transparencia.", "Contrôle et transparence."),
        142 to arrayOf("●  Disponível", "●  Available", "●  Disponible", "●  Disponible"),
        143 to arrayOf("○  Não conectado", "○  Not connected", "○  No conectado", "○  Non connecté"),
        144 to arrayOf("Esta versão não executa comandos privilegiados.", "This version does not run privileged commands.", "Esta versión no ejecuta comandos privilegiados.", "Cette version n’exécute aucune commande privilégiée."),
        145 to arrayOf("Tema claro", "Light theme", "Tema claro", "Thème clair"),
        146 to arrayOf("Tema escuro", "Dark theme", "Tema oscuro", "Thème sombre"),
        147 to arrayOf("Configurações de acessibilidade", "Accessibility settings", "Ajustes de accesibilidad", "Paramètres d’accessibilité"),
        148 to arrayOf("Privacidade e segurança", "Privacy and security", "Privacidad y seguridad", "Confidentialité et sécurité"),
        149 to arrayOf("Sem envio de dados. Sem alteração automática de permissões. As novas compilações devem passar por análise de segurança antes da publicação.", "No data is sent. No automatic permission changes. New builds must undergo security analysis before publication.", "No se envían datos. No se modifican permisos automáticamente. Las nuevas compilaciones deben someterse a un análisis de seguridad antes de publicarse.", "Aucune donnée transmise. Aucune modification automatique des droits. Les nouvelles versions doivent être analysées avant publication."),
        150 to arrayOf("Android Guardian  •  Interface de diagnóstico", "Android Guardian  •  Diagnostic interface", "Android Guardian  •  Interfaz de diagnóstico", "Android Guardian  •  Interface de diagnostic"),
        151 to arrayOf("Configuração indisponível neste aparelho", "Setting unavailable on this device", "Ajuste no disponible en este dispositivo", "Paramètre indisponible sur cet appareil"),
        152 to arrayOf("%1\$s: autorização de %2\$s desativada. Revise nas configurações.", "%1\$s: %2\$s authorization disabled. Review settings.", "%1\$s: autorización de %2\$s desactivada. Revisa los ajustes.", "%1\$s : autorisation %2\$s désactivée. Vérifiez les paramètres."),
        153 to arrayOf("Consultas não permitidas", "Checks not allowed", "Consultas no permitidas", "Vérifications non autorisées"),
        154 to arrayOf("Aguardando diagnóstico…", "Waiting for diagnostics…", "Esperando diagnóstico…", "En attente du diagnostic…"),
        155 to arrayOf("Atualizado às %s", "Updated at %s", "Actualizado a las %s", "Mis à jour à %s"),
        156 to arrayOf(" • leitura parcial", " • partial reading", " • lectura parcial", " • lecture partielle"),
        160 to arrayOf("Acompanhamento do Guardian", "Guardian monitoring", "Seguimiento de Guardian", "Suivi Guardian"),
        161 to arrayOf("Alterações de autorizações", "Authorization changes", "Cambios de autorización", "Modifications d’autorisation"),
        163 to arrayOf("Autorização alterada", "Authorization changed", "Autorización modificada", "Autorisation modifiée"),
        164 to arrayOf("Revise os aplicativos selecionados", "Review selected apps", "Revisa las aplicaciones seleccionadas", "Vérifiez les applications sélectionnées"),
        165 to arrayOf("Autorização deixou de constar:\n%s\nAbra o Guardian para revisar.", "Authorization is no longer listed:\n%s\nOpen Guardian to review.", "La autorización ya no figura:\n%s\nAbre Guardian para revisar.", "L’autorisation n’est plus répertoriée :\n%s\nOuvrez Guardian pour vérifier."),
        166 to arrayOf("Acompanhamento de autorizações ativo", "Authorization monitoring active", "Seguimiento de autorizaciones activo", "Suivi des autorisations actif"),
        167 to arrayOf("Parar", "Stop", "Detener", "Arrêter"),
        168 to arrayOf("Idioma do aplicativo", "App language", "Idioma de la aplicación", "Langue de l’application"),
        169 to arrayOf("Idioma do sistema", "System default", "Idioma del sistema", "Langue du système"),
        170 to arrayOf("Cancelar", "Cancel", "Cancelar", "Annuler"),
    )
}

