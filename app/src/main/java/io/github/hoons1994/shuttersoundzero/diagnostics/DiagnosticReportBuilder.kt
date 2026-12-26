package io.github.hoons1994.shuttersoundzero.diagnostics

import android.content.res.Configuration
import android.os.LocaleList
import io.github.hoons1994.shuttersoundzero.data.AppLanguage
import io.github.hoons1994.shuttersoundzero.data.withAppLanguage
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DiagnosticReportBuilder {
    const val SUPPORT_EMAIL = "hoons1994@naver.com"
    internal const val MAX_EMAIL_EVENTS = 100
    const val MAX_DIAGNOSTIC_CHARS = 54_000

    data class Report(
        val subject: String,
        val diagnosticText: String,
        val languageTags: String = "",
        // Only the app-language report carries an alternate rendering of the same readings.
        val korean: Report? = null
    ) {
        init {
            require(diagnosticText.length <= MAX_DIAGNOSTIC_CHARS) { "Diagnostic report exceeds text limit" }
        }
    }

    suspend fun build(context: Context): Report = build(context, DiagnosticLogger::read)

    internal suspend fun build(
        context: Context,
        readEvents: suspend (Context) -> Result<List<String>>,
        now: () -> ZonedDateTime = { ZonedDateTime.now() }
    ): Report = withContext(Dispatchers.IO) {
        val locales = context.withAppLanguage().resources.configuration.locales
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }
        val prefs = PreferencesRepository.getInstance(context)
        val eventResult = readEvents(context).map(DiagnosticLogger::trimForStorage)
        val retainedEvents = eventResult.getOrNull()
        val events = retainedEvents?.takeLast(MAX_EMAIL_EVENTS).orEmpty()
        val generatedAt = now()
        val model = Build.MODEL.take(128)

        // Snapshot mutable state once. Changing the preview language must not refresh the log or device state.
        val oneUi = detectOneUiVersion()
        val writePermission = CscMuteManager.hasWritePermission(context)
        val cscMuted = CscMuteManager.readCscMutedState(context)
        val developerOptions = DeveloperOptionsManager.isDeveloperOptionsEnabled(context)
        val wirelessDebugging = DeveloperOptionsManager.readWirelessDebuggingEnabled(context)
        val networkAccess = LocalNetworkAccess.isGranted(context)
        val hasPort = prefs.lastConnectPort in 1..65535
        val audio = AudioDiagnosticSnapshot.read(context)

        fun render(languages: LocaleList, korean: Report? = null): Report {
            val config = Configuration().apply { setLocales(languages) }
            val strings = context.createConfigurationContext(config).resources
            val unknown = strings.getString(R.string.diag_unknown)
            val versionName = (packageInfo.versionName ?: unknown).take(128)
            val securityPatch = Build.VERSION.SECURITY_PATCH.ifBlank { unknown }.take(128)
            fun yesNo(value: Boolean?) = strings.getString(diagnosticBooleanResource(value))

            val diagnosticText = buildString {
                appendLine(strings.getString(R.string.diag_title))
                appendLine()
                appendLine(strings.getString(R.string.diag_generated, generatedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), generatedAt.zone.id))
                appendLine(strings.getString(R.string.diag_current_hint))
                appendLine(strings.getString(R.string.diag_history_hint))
                appendLine()
                appendLine(strings.getString(R.string.diag_device_section))
                appendLine(strings.getString(R.string.diag_version, versionName, versionCode))
                appendLine(strings.getString(R.string.diag_device, Build.MANUFACTURER.take(128), model))
                appendLine("Android: ${Build.VERSION.RELEASE.take(128)} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("One UI: ${oneUi ?: unknown}")
                appendLine(strings.getString(R.string.diag_patch, securityPatch))
                appendLine(strings.getString(R.string.diag_build, Build.DISPLAY.take(128)))
                appendLine()
                appendLine(strings.getString(R.string.diag_state_section))
                appendLine("WRITE_SECURE_SETTINGS: ${yesNo(writePermission)}")
                appendLine(strings.getString(R.string.diag_csc, yesNo(cscMuted)))
                appendLine(strings.getString(R.string.diag_shutter))
                appendLine(strings.getString(R.string.diag_developer, yesNo(developerOptions)))
                appendLine(strings.getString(R.string.diag_wireless, yesNo(wirelessDebugging)))
                appendLine(strings.getString(R.string.diag_network, yesNo(networkAccess)))
                appendLine(strings.getString(R.string.diag_port, strings.getString(if (hasPort) R.string.diag_saved else R.string.diag_not_saved)))
                appendLine()
                appendLine(audio.format(strings::getString))
                appendLine()
                appendLine(strings.getString(R.string.diag_events))
                appendLine(strings.getString(R.string.diag_capacity, DiagnosticLogger.MAX_EVENTS, MAX_EMAIL_EVENTS))
                if (retainedEvents == null) {
                    appendLine(strings.getString(R.string.diag_read_failed))
                } else if (events.isEmpty()) {
                    appendLine(strings.getString(R.string.diag_empty))
                } else {
                    appendLine(strings.getString(R.string.diag_included, retainedEvents.size, events.size))
                    events.forEach(::appendLine)
                }
                appendLine()
                appendLine(strings.getString(R.string.diag_privacy))
                appendLine(strings.getString(R.string.diag_privacy_detail))
            }.trimEnd()

            return Report(
                subject = strings.getString(R.string.diag_subject, versionName, model),
                diagnosticText = diagnosticText,
                languageTags = languages.toLanguageTags(),
                korean = korean
            )
        }

        val korean = when (locales[0]?.language) {
            AppLanguage.English.tag, AppLanguage.Japanese.tag -> render(LocaleList.forLanguageTags(AppLanguage.Korean.tag))
            else -> null
        }
        render(locales, korean)
    }

    /**
     * 삼성의 SEM_PLATFORM_INT는 One UI 세대별 플랫폼 번호가 10000씩 증가한다.
     * 값을 읽을 수 없는 기기에서는 추측하지 않고 '알 수 없음'으로 둔다.
     */
    private fun detectOneUiVersion(): String? {
        val semPlatformInt = runCatching {
            Build.VERSION::class.java.getField("SEM_PLATFORM_INT").getInt(null)
        }.getOrNull() ?: return null

        val major = semPlatformInt / 10_000 - 9
        val minor = (semPlatformInt % 10_000) / 100
        return if (major in 1..20 && minor in 0..9) "$major.$minor" else null
    }
}
