package com.iptvhub.tv.util

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.iptvhub.tv.data.repository.PreferencesManager
import java.util.Locale

object LocaleHelper {

    const val LANG_FR = "fr"
    const val LANG_EN = "en"
    const val LANG_ES = "es"
    const val LANG_DE = "de"

    fun getSupportedLanguages(): List<Pair<String, String>> = listOf(
        LANG_FR to "Français",
        LANG_EN to "English",
        LANG_ES to "Español",
        LANG_DE to "Deutsch"
    )

    fun wrap(context: Context): Context {
        val lang = PreferencesManager.getAppLanguage()
        return updateLocale(context, lang)
    }

    fun setAppLanguage(context: Context, langCode: String): Context {
        PreferencesManager.setAppLanguage(langCode)
        return updateLocale(context, langCode)
    }

    private fun updateLocale(context: Context, languageCode: String): Context {
        val locale = when (languageCode.lowercase()) {
            LANG_EN -> Locale.ENGLISH
            LANG_ES -> Locale("es")
            LANG_DE -> Locale.GERMAN
            else -> Locale.FRENCH
        }
        Locale.setDefault(locale)

        val config = Configuration(context.resources.configuration)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(LocaleList(locale))
            return context.createConfigurationContext(config)
        } else {
            @Suppress("DEPRECATION")
            config.locale = locale
            @Suppress("DEPRECATION")
            context.resources.updateConfiguration(config, context.resources.displayMetrics)
            return context
        }
    }

    fun formatFullDate(rawDate: String?): String {
        if (rawDate.isNullOrBlank()) return ""
        val trimmed = rawDate.trim()
        val lang = PreferencesManager.getAppLanguage().lowercase()

        // 1. Si c'est un timestamp UNIX (ex: "1589283742" ou "1678892340000")
        val ts = trimmed.toLongOrNull()
        if (ts != null && ts > 100000000L) {
            val millis = if (ts < 100000000000L) ts * 1000L else ts
            val date = java.util.Date(millis)
            val pattern = when (lang) {
                LANG_EN -> "MM/dd/yyyy"
                LANG_DE -> "dd.MM.yyyy"
                else -> "dd/MM/yyyy"
            }
            return java.text.SimpleDateFormat(pattern, Locale.US).format(date)
        }

        // 2. Format ISO YYYY-MM-DD (ex: "2018-04-13" ou "2018-04-13 14:30:00")
        val isoMatch = Regex("""^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""").find(trimmed)
        if (isoMatch != null) {
            val y = isoMatch.groupValues[1]
            val m = isoMatch.groupValues[2].padStart(2, '0')
            val d = isoMatch.groupValues[3].padStart(2, '0')
            return when (lang) {
                LANG_EN -> "$m/$d/$y"
                LANG_DE -> "$d.$m.$y"
                else -> "$d/$m/$y"
            }
        }

        // 3. Format DD-MM-YYYY ou MM-DD-YYYY
        val dmyMatch = Regex("""^(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})""").find(trimmed)
        if (dmyMatch != null) {
            val first = dmyMatch.groupValues[1].padStart(2, '0')
            val second = dmyMatch.groupValues[2].padStart(2, '0')
            val y = dmyMatch.groupValues[3]
            val (d, m) = if (first.toInt() > 12) {
                first to second
            } else if (second.toInt() > 12) {
                second to first
            } else {
                first to second
            }
            return when (lang) {
                LANG_EN -> "$m/$d/$y"
                LANG_DE -> "$d.$m.$y"
                else -> "$d/$m/$y"
            }
        }

        // 4. Si c'est juste une année (ex: "2024")
        if (Regex("""^\d{4}$""").matches(trimmed)) {
            return trimmed
        }

        // 5. Extraction d'année entre parenthèses dans un titre si présent
        val yearInParen = Regex("""\((\d{4})\)""").find(trimmed)?.groupValues?.get(1)
        if (yearInParen != null) {
            return yearInParen
        }

        return trimmed
    }
}
