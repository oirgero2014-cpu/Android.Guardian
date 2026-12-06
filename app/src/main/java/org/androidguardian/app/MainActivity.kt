package org.androidguardian.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlertDialog
import android.net.Uri
import android.view.accessibility.AccessibilityManager
import android.app.Activity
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
        page = savedInstanceState?.getInt("page") ?: 0
        build()
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        try {
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer)
            contentResolver.registerContentObserver(Settings.Secure.getUriFor("enabled_notification_listeners"), false, observer)
        } catch (_: SecurityException) { }
    }

    override fun onResume() { super.onResume(); if (::root.isInitialized) refresh() }
    override fun onStop() { contentResolver.unregisterContentObserver(observer); super.onStop() }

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
        header.addView(txt("◆  ANDROID GUARDIAN", 21, green, true))
        header.addView(txt("CENTRAL DE PERMISSÕES", 11, muted, true))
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
        body.removeAllViews(); nav.removeAllViews(); list = null; overview = null; selectionSummary = null; visibleChecks.clear()
        listOf("Painel", "Serviços", "Ajustes", "Ajuda").forEachIndexed { index, name ->
            val selected = page == index
            val b = Button(this).apply {
                text = name; isAllCaps = false; textSize = 14f
                setTextColor(if (selected) this@MainActivity.background else muted)
                backgroundTintList = ColorStateList.valueOf(if (selected) green else surface)
                minHeight = dp(48)
                setOnClickListener { page = index; renderPage() }
            }
            nav.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        when (page) {
            0 -> panel()
            1 -> servicesPage()
            2 -> settingsPage()
            else -> helpPage()
        }
    }

    private fun panel() {
        title("Visão geral", "Seu painel de diagnóstico local.")
        overview = txt("", 13, muted)
        val hero = card()
        hero.addView(txt("ESTADO DO DISPOSITIVO", 11, green, true))
        hero.addView(txt(if (shizuku) "Shizuku conectado" else "Shizuku desconectado", 23, primary, true))
        hero.addView(txt(if (shizuku) "Serviço disponível para integração." else "O diagnóstico básico continua disponível.", 13, muted))
        hero.addView(overview)
        body.addView(hero, gap())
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
        body.addView(chosen, gap())
        body.addView(action("Atualizar diagnóstico") { refresh() }, gap())
        body.addView(action("Ver todos os serviços", false) { page = 1; renderPage() }, gap())
        val note = card()
        note.addView(txt("Modo de diagnóstico", 17, primary, true))
        note.addView(txt("As autorizações são atualizadas enquanto o app está aberto. Habilitado não significa que o serviço está funcionando. Nenhuma permissão é modificada.", 14, muted))
        body.addView(note, gap())
        overview?.text = timeText()
    }

    private fun metric(label: String, values: List<ServiceItem>): LinearLayout = card().apply {
        addView(txt(label, 13, muted, true))
        val unknown = readFailed || values.any { it.enabled == null }
        addView(txt(if (unknown) "—" else "${values.count { it.enabled == true }}/${values.size}", 28, green, true))
        addView(txt(if (unknown) "Leitura indisponível" else "Autorizados", 12, muted))
    }

    private fun servicesPage() {
        title("Serviços especiais", "Marque com X os aplicativos que deseja acompanhar. A seleção não altera permissões.")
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
            backgroundTintList = ColorStateList.valueOf(if (filter == i) green else surface)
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
            "O Guardian não lê o conteúdo de mensagens, não registra toques, não altera permissões e não impede desativações do sistema. O diagnóstico é atualizado enquanto o Guardian está aberto; ainda não há monitoramento contínuo em segundo plano.")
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
            openSettings(if (item.type == "Acessibilidade") Settings.ACTION_ACCESSIBILITY_SETTINGS else Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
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

    private fun settingsPage() {
        title("Ajustes", "Controle e transparência.")
        val state = card()
        state.addView(txt("Shizuku", 18, primary, true))
        state.addView(txt(if (shizuku) "●  Disponível" else "○  Não conectado", 14, if (shizuku) green else amber))
        state.addView(txt("Esta versão não executa comandos privilegiados.", 13, muted))
        body.addView(state, gap())
        body.addView(action(if (dark) "Tema claro" else "Tema escuro", false) {
            dark = !dark; prefs.edit().putBoolean("dark", dark).apply(); build()
        }, gap())
        body.addView(action("Configurações de acessibilidade", false) { openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }, gap())
        body.addView(action("Acesso a notificações", false) { openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }, gap())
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
        shizuku = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        readFailed = false
        items = query(AccessibilityService.SERVICE_INTERFACE, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "Acessibilidade") +
                query(NotificationListenerService.SERVICE_INTERFACE, "enabled_notification_listeners", "Notificações")
        checkedAt = System.currentTimeMillis()
        if (page == 1) { renderList(); overview?.text = timeText() } else renderPage()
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

    private fun timeText() = if (checkedAt == 0L) "Aguardando diagnóstico…" else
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
    private fun action(label: String, highlighted: Boolean = true, click: () -> Unit) = Button(this).apply {
        text = label; textSize = 13f; isAllCaps = false; minHeight = dp(48)
        setTextColor(if (highlighted) this@MainActivity.background else primary)
        backgroundTintList = ColorStateList.valueOf(if (highlighted) green else surface)
        setOnClickListener { click() }
    }
}
