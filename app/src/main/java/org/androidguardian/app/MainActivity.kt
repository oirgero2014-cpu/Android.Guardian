package org.androidguardian.app

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.service.notification.NotificationListenerService
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.Typeface
import android.graphics.Color
import android.view.ViewGroup
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var shizukuStatus: TextView
    private lateinit var accessibilitySummary: TextView
    private lateinit var notificationSummary: TextView
    private lateinit var accessibilityList: LinearLayout
    private lateinit var notificationList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(13, 27, 42)
        window.navigationBarColor = Color.rgb(13, 27, 42)
        buildScreen()
        refreshDiagnostics()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) refreshDiagnostics()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(242, 246, 250))
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
        }
        scroll.addView(content)
        setContentView(scroll)
        val header = TextView(this).apply {
            text = "🛡  ANDROID GUARDIAN"
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), dp(22), dp(18), dp(8))
            setBackgroundColor(Color.rgb(13, 27, 42))
        }
        val subtitle = TextView(this).apply {
            text = "Central de diagnóstico e monitoramento Android"
            textSize = 14f
            setTextColor(Color.rgb(210, 224, 237))
            setPadding(dp(18), 0, dp(18), dp(22))
            setBackgroundColor(Color.rgb(13, 27, 42))
        }
        content.addView(header)
        content.addView(subtitle)
        addSectionTitle("VISÃO GERAL")
        shizukuStatus = addInfoCard("Shizuku", "Verificando disponibilidade…")
        accessibilitySummary = addInfoCard("Acessibilidade", "Aguardando diagnóstico…")
        notificationSummary = addInfoCard("Acesso a notificações", "Aguardando diagnóstico…")
        val refresh = Button(this).apply {
            text = "ATUALIZAR DIAGNÓSTICO"
            textSize = 14f
            setOnClickListener { refreshDiagnostics() }
        }
        val refreshParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) }
        content.addView(refresh, refreshParams)
        addSectionTitle("SERVIÇOS DE ACESSIBILIDADE")
        addText("Lista de serviços declarados pelos aplicativos instalados. O estado habilitado é lido das configurações seguras do Android.")
        accessibilityList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(accessibilityList)
        addSectionTitle("SERVIÇOS DE NOTIFICAÇÃO")
        addText("Lista de serviços de notificação encontrados e indicação de quais aparecem autorizados.")
        notificationList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(notificationList)
        addSectionTitle("IMPORTANTE")
        addText("Esta versão é somente de leitura. Ela não altera permissões, não impede encerramentos do sistema e não promete recuperação automática. Alguns fabricantes podem limitar ou apresentar estados diferentes. Use o botão de atualização após mudar uma configuração.")
        addText("Android Guardian 0.1 • Diagnóstico local • Sem envio de dados")
    }

    private fun refreshDiagnostics() {
        if (!::shizukuStatus.isInitialized) return
        val shizukuAvailable = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        shizukuStatus.text = if (shizukuAvailable) {
            "Shizuku disponível • serviço encontrado"
        } else {
            "Shizuku não conectado • funções básicas continuam disponíveis"
        }
        val enabledAccessibility = readEnabledComponents(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val accessibilityServices = queryServices(AccessibilityService.SERVICE_INTERFACE)
        val enabledAccessibilityCount = accessibilityServices.count { componentKey(it) in enabledAccessibility }
        accessibilitySummary.text = "${accessibilityServices.size} serviço(s) encontrado(s) • $enabledAccessibilityCount habilitado(s)"
        val enabledNotification = readEnabledComponents("enabled_notification_listeners")
        val notificationServices = queryServices(NotificationListenerService.SERVICE_INTERFACE)
        val enabledNotificationCount = notificationServices.count { componentKey(it) in enabledNotification }
        notificationSummary.text = "${notificationServices.size} serviço(s) encontrado(s) • $enabledNotificationCount autorizado(s)"
        renderServiceList(accessibilityList, accessibilityServices, enabledAccessibility)
        renderServiceList(notificationList, notificationServices, enabledNotification)
    }

    private fun renderServiceList(container: LinearLayout, services: List<ResolveInfo>, enabled: Set<String>) {
        container.removeAllViews()
        if (services.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "Nenhum serviço compatível foi encontrado."
                setTextColor(Color.rgb(75, 89, 105))
            })
            return
        }
        services.sortedBy { it.loadLabel(packageManager).toString().lowercase() }.forEach { resolveInfo ->
            val component = ComponentName(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.name)
            val isEnabled = componentKey(component) in enabled
            val label = resolveInfo.loadLabel(packageManager)?.toString() ?: resolveInfo.serviceInfo.packageName
            val status = if (isEnabled) "HABILITADO / AUTORIZADO" else "NÃO HABILITADO"
            val card = TextView(this).apply {
                text = "$label\n${resolveInfo.serviceInfo.packageName}\n$status"
                textSize = 13f
                setTextColor(if (isEnabled) Color.rgb(22, 105, 69) else Color.rgb(130, 75, 35))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundColor(Color.WHITE)
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) }
            container.addView(card, params)
        }
    }

    private fun queryServices(action: String): List<ResolveInfo> {
        return try {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(Intent(action), PackageManager.MATCH_ALL)
        } catch (_: Throwable) { emptyList() }
    }

    private fun readEnabledComponents(settingName: String): Set<String> {
        val raw = try { Settings.Secure.getString(contentResolver, settingName) } catch (_: Throwable) { null } ?: return emptySet()
        return raw.split(':').mapNotNull { ComponentName.unflattenFromString(it)?.let(::componentKey) }.toSet()
    }

    private fun componentKey(component: ComponentName): String = "${component.packageName}/${component.className}"
    private fun componentKey(resolveInfo: ResolveInfo): String = componentKey(ComponentName(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.name))

    private fun addSectionTitle(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(13, 27, 42))
            setPadding(0, dp(22), 0, dp(8))
        })
    }

    private fun addInfoCard(title: String, value: String): TextView {
        val card = TextView(this).apply {
            text = "$title\n$value"
            textSize = 14f
            setTextColor(Color.rgb(35, 51, 68))
            setPadding(dp(15), dp(14), dp(15), dp(14))
            setBackgroundColor(Color.WHITE)
        }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        content.addView(card, params)
        return card
    }

    private fun addText(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(Color.rgb(75, 89, 105))
            setPadding(dp(2), dp(5), dp(2), dp(10))
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
