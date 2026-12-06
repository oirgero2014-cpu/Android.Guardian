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
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else flags, flags)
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
        identity.addView(txt("CENTRAL DE PERMISSÕES", 10, green, true).apply { letterSpacing = 0.1f })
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
        listOf("Painel", "Serviços", "Ajustes", "Ajuda").forEachIndexed { index, name ->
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
        title("Seu painel", "Acompanhe as permissões que você escolheu.")
        overview = txt("", 13, muted)
        val hero = card()
        hero.addView(txt("CONEXÃO SHIZUKU", 11, green, true).apply { letterSpacing = 0.08f })
        hero.addView(txt(if (!allowShizukuStatus) "Consulta Shizuku desativada" else if (shizuku) "Shizuku conectado" else "Shizuku desconectado", 23, primary, true))
        hero.addView(txt(if (!allowShizukuStatus) "Você pode autorizar a consulta em Ajustes." else if (shizuku) "Serviço disponível para integração." else "O diagnóstico básico continua disponível.", 13, muted))
        hero.addView(overview)
        body.addView(hero, gap())
        addMonitorPanel()
        addAlertPanel()
        val grid = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val acc = items.filter { it.type == "Acessibilidade" }
        val not = items.filter { it.type == "Notificações" }
        grid.addView(metric("Acessibilidade", acc), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        grid.addView(metric("Notificações", not), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        body.addView(grid, gap())
        val chosen = card()
        chosen.addView(txt("APLICATIVOS SELECIONADOS", 11, green, true))
        chosen.addView(txt("${selectedApps.size}", 28, primary, true))
        chosen.addView(txt("Lista pessoal de acompanhamento", 13, muted))
        chosen.addView(action("Gerenciar aplicativos") { page = 1; renderPage() })
        body.addView(chosen, gap())
        body.addView(action("Atualizar diagnóstico", false) { refresh() }, gap())
        body.addView(action("Minhas escolhas de privacidade", false) { page = 4; renderPage() }, gap())
        val note = card()
        note.addView(txt("Modo de diagnóstico", 17, primary, true))
        note.addView(txt("O diagnóstico atualiza as autorizações ao abrir o app. O monitoramento em segundo plano é opcional. Autorizado não significa que o serviço está funcionando. Nenhuma permissão é modificada.", 14, muted))
        body.addView(note, gap())
        overview?.text = timeText()
    }

    private fun metric(label: String, values: List<ServiceItem>): LinearLayout = card().apply {
        addView(txt(label, 13, muted, true))
        val allowed = if (label == "Acessibilidade") allowAccessibility else allowNotifications
        val unknown = !allowed || readFailed || values.any { it.enabled == null }
        addView(txt(if (unknown) "—" else "${values.count { it.enabled == true }}/${values.size}", 28, green, true))
        addView(txt(if (!allowed) "Consulta não permitida" else if (unknown) "Leitura indisponível" else "Autorizados", 12, muted))
    }

    private fun servicesPage() {
        title("Serviços especiais", "Marque com X os aplicativos que deseja acompanhar. A seleção não altera permissões.")
        addAlertPanel()
        if (!allowAccessibility || !allowNotifications) {
            body.addView(txt("Uma ou mais consultas estão desativadas por sua escolha.", 13, muted))
            body.addView(action("Revisar minhas escolhas", false) { page = 4; renderPage() }, gap())
        }
        val input = EditText(this).apply {
            hint = "Buscar aplicativo ou pacote"
            setHintTextColor(muted); setTextColor(primary); textSize = 15f
            setSingleLine(true); setText(search)
            setPadding(dp(14), dp(10), dp(14), dp(10)); background = glass(14)
        }
        body.addView(input, gap())
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Todos", "Acessibilidade", "Notificações").forEachIndexed { index, label ->
            tabs.addView(action(label, filter == index) { filter = index; renderFilters(tabs); renderList() },
                LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(tabs, gap())
        val only = CheckBox(this).apply {
            text = "Mostrar apenas selecionados"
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
            (filter == 0 || it.type == if (filter == 1) "Acessibilidade" else "Notificações") &&
                (!selectedOnly || it.component.packageName in selectedApps) &&
                (it.label.contains(search, true) || it.component.flattenToShortString().contains(search, true))
        }.sortedWith(compareByDescending<ServiceItem> { it.enabled == true }.thenBy { it.label.lowercase() })
        if (shown.isEmpty()) container.addView(txt(if (readFailed) "Não foi possível consultar todos os serviços." else if (selectedOnly) "Nenhum aplicativo selecionado neste filtro." else "Nenhum serviço encontrado.", 15, muted))
        shown.forEach { item ->
            val tile = card()
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val pkg = item.component.packageName
            val check = CheckBox(this).apply {
                buttonDrawable = selectionDrawable()
                buttonTintList = null
                contentDescription = "Acompanhar ${item.label}"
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
                try { setImageDrawable(packageManager.getApplicationIcon(item.component.packageName)) } catch (_: Exception) { setImageResource(android.R.drawable.sym_def_app_icon) }
                contentDescription = null
            }
            line.addView(icon, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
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
            val label = when (item.enabled) { true -> "●  Autorizado"; false -> "○  Não autorizado"; null -> "—  Estado desconhecido" }
            tile.addView(txt("${item.type}  •  $label", 13, if (item.enabled == true) green else amber, true).apply { setPadding(0, dp(10), 0, 0) })
            tile.addView(txt(item.component.className, 11, muted))
            tile.addView(action("ⓘ  Entender este aplicativo", false) { showAppGuide(item) })
            container.addView(tile, gap())
        }
    }

    private fun helpPage() {
        title("Central de ajuda", "Aprenda a usar o Guardian e entenda as permissões especiais.")
        helpCard("0. Sua decisão vem primeiro",
            "Você escolhe se o Guardian pode consultar acessibilidade, acesso a notificações e disponibilidade do Shizuku. As opções começam desligadas; podem ser alteradas a qualquer momento em Ajustes. Autorizar a consulta não concede nem restaura permissões de outros aplicativos.")
        helpCard("1. Escolher aplicativos",
            "Abra Serviços e marque o quadradinho com X ao lado dos aplicativos que deseja acompanhar. O filtro de selecionados ajuda a encontrar sua lista. A seleção fica salva neste aparelho.")
        helpCard("2. Acessibilidade",
            "Um serviço de acessibilidade pode ajudar na leitura de tela, interação assistida ou automação, conforme as capacidades declaradas pelo desenvolvedor. Autorizar o serviço não prova que ele está conectado ou funcionando.")
        helpCard("3. Acesso a notificações",
            "Permite que um serviço autorizado receba informações sobre notificações e suas alterações. Dependendo do serviço, também pode permitir ações sobre elas. É diferente da autorização para o aplicativo enviar as próprias notificações.")
        helpCard("4. Interpretar os estados",
            "Autorizado: consta nas configurações de permissões. Não autorizado: não consta. Desconhecido: não foi possível consultar. Se um aplicativo autorizado não funciona, consulte suas configurações e as de bateria do aparelho.")
        helpCard("5. Shizuku",
            "É uma ponte para acesso autorizado a certas APIs do Android. Quando aparece conectado, o Guardian detectou o serviço; isso não significa que tenha privilégios de root. Esta versão apenas consulta estados e não executa comandos privilegiados.")
        helpCard("6. Segurança e limites",
            "O Guardian não lê o conteúdo de mensagens, não registra toques, não altera permissões e não impede desativações do sistema. O monitoramento opcional em segundo plano exibe uma notificação e pode ser interrompido por você ou pelo Android.")
        helpCard("7. Exemplo prático",
            "Se o painel de volume ou um leitor de tela parar de funcionar, consulte o respectivo serviço. Se estiver autorizado, o problema também pode envolver a conexão do serviço, uma falha do aplicativo ou restrições de bateria. O estado da autorização sozinho não identifica a causa.")
        body.addView(action("Abrir lista de serviços") { page = 1; renderPage() }, gap())
        body.addView(action("Abrir ajustes do Guardian", false) { page = 2; renderPage() }, gap())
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
            val state = when (service.enabled) { true -> "Autorizado"; false -> "Não autorizado"; null -> "Desconhecido" }
            "${service.label} • ${service.type}: $state"
        }
        section("Serviços encontrados", states.ifBlank { "Nenhum serviço identificado." })
        var description: String? = null
        val capabilities = mutableListOf<String>()
        if (item.type == "Acessibilidade") {
            try {
                val manager = getSystemService(AccessibilityManager::class.java)
                val service = manager?.installedAccessibilityServiceList?.firstOrNull {
                    val info = it.resolveInfo.serviceInfo
                    info != null && ComponentName(info.packageName, info.name) == item.component
                }
                description = service?.loadDescription(pm)?.takeIf { it.isNotBlank() }
                if (service != null) {
                    val bits = service.capabilities
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0) capabilities.add("Consultar conteúdo das janelas")
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS != 0) capabilities.add("Solicitar filtragem de teclas")
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0) capabilities.add("Executar gestos na tela")
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_CONTROL_MAGNIFICATION != 0) capabilities.add("Controlar ampliação de tela")
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION != 0) capabilities.add("Solicitar exploração por toque")
                    if (bits and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0) capabilities.add("Capturar imagem da tela, conforme limites do Android")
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
        section("Descrição do desenvolvedor", description ?: "Este serviço não disponibilizou uma descrição ao Guardian. Consulte o aplicativo para informações específicas.")
        if (item.type == "Acessibilidade") {
            section("O que pode fazer", if (capabilities.isNotEmpty()) capabilities.joinToString("\n") { "• $it" } else "Nenhuma das capacidades verificadas foi identificada. Isso não significa que o serviço não tenha outras funções.")
        } else {
            section("O que pode fazer", "Um serviço de notificações autorizado pode receber informações sobre notificações disponíveis ao sistema e suas alterações. O funcionamento exato depende do aplicativo.")
        }
        section("O que não podemos confirmar", "O Guardian não verifica todas as funções internas deste aplicativo, nem se ele está executando cada capacidade. Autorização não comprova que o serviço esteja funcionando. Não é uma auditoria de segurança do aplicativo.")
        val dialog = AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setView(scroll).setPositiveButton("Fechar", null).create()
        panel.addView(action("Configurações da permissão", false) {
            dialog.dismiss()
            reviewSystemPermission(item.type == "Acessibilidade")
        }, gap())
        panel.addView(action("Informações do aplicativo", false) {
            dialog.dismiss()
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
            catch (_: Exception) { android.widget.Toast.makeText(this, "Configuração indisponível", android.widget.Toast.LENGTH_SHORT).show() }
        }, gap())
        dialog.show()
    }

    private fun updateSelectionSummary() {
        selectionSummary?.text = "${selectedApps.size} aplicativo(s) selecionado(s)"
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
        title("Você está no controle", "Escolha o que o Android Guardian pode consultar. Nenhuma opção é obrigatória.")
        helpCard("Nosso objetivo", "Acompanhar aplicativos que dependem de permissões especiais e identificar quando uma autorização muda. A consulta é local; você pode ativar separadamente o acompanhamento em segundo plano com notificação visível. Ele não intercepta decisões de segurança do Android nem reativa permissões automaticamente.")
        consentCard("Acessibilidade", "Consulta quais serviços estão instalados e autorizados. Quando autorizada a um aplicativo, a acessibilidade pode permitir ler elementos da tela, gestos e outras interações conforme as capacidades do serviço. O Guardian não solicita acesso à sua tela, não grava toques e não ativa outros serviços.", allowAccessibility) { allowAccessibility = it }
        consentCard("Acesso a notificações", "Consulta a lista de serviços que têm acesso a notificações. Um aplicativo autorizado pelo Android pode receber informações de notificações, inclusive dados sensíveis quando disponíveis. O Guardian não solicita acesso ao conteúdo das notificações nem lê suas mensagens.", allowNotifications) { allowNotifications = it }
        consentCard("Shizuku", "Consulta somente se o serviço Shizuku está disponível. O Shizuku pode permitir operações com privilégios adicionais, se o usuário autorizar. Esta versão não solicita autorização privilegiada, não executa comandos e não obtém root.", allowShizukuStatus) { allowShizukuStatus = it }
        helpCard("Respeito às suas escolhas", "Você pode recusar tudo, continuar usando o manual e voltar a esta tela a qualquer momento. Os estados consultados não são enviados a terceiros. Marcar um aplicativo com X apenas salva sua seleção local.")
        body.addView(action("Continuar com minhas escolhas") {
            prefs.edit().putBoolean("consent_seen", true).apply()
            page = 0; refresh()
        }, gap())
        body.addView(action("Recusar todas as consultas", false) {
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
            text = "Permitir consulta de $name"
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
        box.addView(txt("MONITORAMENTO EM SEGUNDO PLANO", 11, green, true))
        monitorLabel = txt("", 14, primary, true)
        box.addView(monitorLabel)
        box.addView(txt("Acompanha apenas os aplicativos marcados e as categorias autorizadas. Exibe uma notificação permanente enquanto está ativo; não restaura permissões.", 13, muted))
        monitorButton = action("Iniciar monitoramento") {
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
        monitorLabel?.text = if (active) "●  Monitoramento ativo" else "○  Monitoramento parado"
        monitorLabel?.setTextColor(if (active) green else muted)
        monitorButton?.text = if (active) "Parar monitoramento" else "Iniciar monitoramento"
    }

    private fun confirmMonitor() {
        if ((!allowAccessibility && !allowNotifications) || selectedApps.isEmpty()) {
            android.widget.Toast.makeText(this, "Autorize uma consulta e marque pelo menos um aplicativo.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Iniciar acompanhamento")
            .setMessage("O Guardian consultará apenas estados de autorização dos aplicativos marcados, mesmo com a tela fechada. A notificação de acompanhamento estará visível e poderá ser usada para parar. Nenhuma permissão será concedida ou restaurada. O Android pode interromper o serviço.")
            .setNegativeButton("Não permitir", null)
            .setPositiveButton("Permitir monitoramento") { _, _ ->
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
                else startMonitor()
            }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 71 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startMonitor()
        else if (requestCode == 71) android.widget.Toast.makeText(this, "Sem notificações, o acompanhamento em segundo plano não será iniciado.", android.widget.Toast.LENGTH_LONG).show()
    }

    private fun startMonitor() {
        if ((!allowAccessibility && !allowNotifications) || selectedApps.isEmpty()) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager?.areNotificationsEnabled() != true) {
            android.widget.Toast.makeText(this, "Ative as notificações do Guardian para usar esta função.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
            startForegroundService(Intent(this, GuardianMonitorService::class.java))
            Handler(Looper.getMainLooper()).postDelayed({ updateMonitorPanel() }, 800)
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "O Android não permitiu iniciar o acompanhamento.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun addAlertPanel() {
        alertText = txt(lastAlert ?: if (!allowAccessibility && !allowNotifications) "Acompanhamento desativado por sua escolha." else "Nenhuma perda de autorização detectada nesta sessão.", 14, if (lastAlert == null) muted else amber, true)
        val box = card()
        box.addView(txt("ACOMPANHAMENTO", 11, green, true))
        box.addView(alertText)
        box.addView(action("Revisar autorizações", false) { page = 2; renderPage() })
        body.addView(box, gap())
    }

    private fun reviewSystemPermission(accessibility: Boolean) {
        val title = if (accessibility) "Acessibilidade" else "Acesso a notificações"
        val explanation = if (accessibility) "Dependendo do aplicativo, essa permissão pode permitir acesso a elementos da tela e ações em seu nome. Autorize somente aplicativos de confiança." else "Um serviço autorizado pode receber informações de notificações, que podem conter dados pessoais. Autorize somente aplicativos de confiança."
        AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(title)
            .setMessage("$explanation\n\nVocê decide no Android. O Guardian apenas abre as configurações; não concede nem restaura a autorização.")
            .setNegativeButton("Não agora", null)
            .setPositiveButton("Abrir configurações") { _, _ -> openSettings(if (accessibility) Settings.ACTION_ACCESSIBILITY_SETTINGS else Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
            .show()
    }

    private fun settingsPage() {
        title("Ajustes", "Controle e transparência.")
        val state = card()
        state.addView(txt("Shizuku", 18, primary, true))
        state.addView(txt(if (!allowShizukuStatus) "Consulta não permitida" else if (shizuku) "●  Disponível" else "○  Não conectado", 14, if (shizuku) green else amber))
        state.addView(txt("Esta versão não executa comandos privilegiados.", 13, muted))
        body.addView(state, gap())
        body.addView(action(if (dark) "Tema claro" else "Tema escuro", false) {
            dark = !dark; prefs.edit().putBoolean("dark", dark).apply(); build()
        }, gap())
        addMonitorPanel()
        body.addView(action("Minhas escolhas de privacidade") { page = 4; renderPage() }, gap())
        body.addView(action("Configurações de acessibilidade", false) { reviewSystemPermission(true) }, gap())
        body.addView(action("Acesso a notificações", false) { reviewSystemPermission(false) }, gap())
        val privacy = card()
        privacy.addView(txt("Privacidade e segurança", 17, primary, true))
        privacy.addView(txt("Sem envio de dados. Sem alteração automática de permissões. As novas compilações devem passar por análise de segurança antes da publicação.", 14, muted))
        body.addView(privacy, gap())
        body.addView(txt("Android Guardian  •  Interface de diagnóstico", 12, muted))
    }

    private fun openSettings(action: String) {
        try { startActivity(Intent(action)) } catch (_: Exception) {
            android.widget.Toast.makeText(this, "Configuração indisponível neste aparelho", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun refresh() {
        if (!::root.isInitialized) return
        // Do not scan installed services or query Shizuku without the user's independent choices.
        if (page == 4) return
        shizuku = allowShizukuStatus && try { Shizuku.pingBinder() } catch (_: Exception) { false }
        readFailed = false
        val previous = items.associateBy { it.component to it.type }
        items = (if (allowAccessibility) query(AccessibilityService.SERVICE_INTERFACE, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "Acessibilidade") else emptyList()) +
                (if (allowNotifications) query(NotificationListenerService.SERVICE_INTERFACE, "enabled_notification_listeners", "Notificações") else emptyList())
        val lost = items.filter { it.component.packageName in selectedApps && it.enabled == false && previous[it.component to it.type]?.enabled == true }
        if (lost.isNotEmpty()) lastAlert = lost.joinToString("\n") { "${it.label}: autorização de ${it.type} desativada. Revise nas configurações." }
        checkedAt = if (allowAccessibility || allowNotifications || allowShizukuStatus) System.currentTimeMillis() else 0L
        if (page == 1) {
            renderList(); overview?.text = timeText()
            alertText?.text = lastAlert ?: if (!allowAccessibility && !allowNotifications) "Acompanhamento desativado por sua escolha." else "Nenhuma perda de autorização detectada nesta sessão."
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

    private fun timeText() = if (!allowAccessibility && !allowNotifications && !allowShizukuStatus) "Consultas não permitidas" else if (checkedAt == 0L) "Aguardando diagnóstico…" else
        "Atualizado às ${DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(checkedAt))}" +
            if (readFailed) " • leitura parcial" else ""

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
    private val baseline = mutableMapOf<String, Set<ComponentName>>()
    private var initialized = false
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { if (running) inspect() }
    }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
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
            manager.createNotificationChannel(NotificationChannel(STATUS_CHANNEL, "Acompanhamento do Guardian", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Alterações de autorizações", NotificationManager.IMPORTANCE_DEFAULT))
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

    private fun settingsToWatch(): List<Pair<String, String>> = buildList {
        if (prefs.getBoolean("allow_accessibility_diagnosis", false)) add(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES to "Acessibilidade")
        if (prefs.getBoolean("allow_notification_diagnosis", false)) add("enabled_notification_listeners" to "Notificações")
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
                .setContentTitle("Autorização alterada")
                .setContentText("Revise os aplicativos selecionados")
                .setStyle(Notification.BigTextStyle().bigText("Autorização deixou de constar:\n$message\nAbra o Guardian para revisar."))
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
            .setContentText("Acompanhamento de autorizações ativo")
            .setContentIntent(openApp())
            .setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Parar", stop).build())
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

