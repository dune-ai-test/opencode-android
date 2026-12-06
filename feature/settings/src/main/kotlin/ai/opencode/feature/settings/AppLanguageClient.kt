package ai.opencode.feature.settings

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.res.XmlResourceParser
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import org.xmlpull.v1.XmlPullParser
import java.text.Normalizer
import java.util.Locale

/**
 * The app's own language, through Android's per-app language setting, so Settings › Apps › OpenCode ›
 * Language shows the same choice.
 */
class AppLanguageClient(
    /** The languages the app is translated into, from its generated locale config. */
    val supported: () -> List<Locale> = { emptyList() },
    /** The app's language, or null when it follows the system. */
    val current: () -> Locale? = { null },
    /** The phone's languages, in the order set in Android's settings. */
    val systemLocales: () -> List<Locale> = { listOf(Locale.ENGLISH) },
    /** Null follows the system again. Android recreates the activity when the language changes. */
    val set: (Locale?) -> Unit = {},
) {
    companion object Key : DependencyKey<AppLanguageClient> {
        override val liveValue: AppLanguageClient by lazy {
            val context = dependency(AppContext)
            AppLanguageClient(
                supported = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val locales = LocaleConfig(context).supportedLocales
                        val list = mutableListOf<Locale>()
                        if (locales != null) {
                            for (index in 0 until locales.size()) list.add(locales.get(index))
                        }
                        list
                    } else {
                        supportedFromLocaleConfig(context)
                    }
                },
                current = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val locales = checkNotNull(context.getSystemService(LocaleManager::class.java)).applicationLocales
                        if (locales.isEmpty) null else locales.get(0)
                    } else {
                        null
                    }
                },
                systemLocales = {
                    val locales: LocaleList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        checkNotNull(context.getSystemService(LocaleManager::class.java)).systemLocales
                    } else {
                        LocaleList.getDefault()
                    }
                    val list = mutableListOf<Locale>()
                    for (index in 0 until locales.size()) list.add(locales.get(index))
                    if (list.isEmpty()) list.add(Locale.getDefault())
                    list
                },
                set = { locale ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        checkNotNull(context.getSystemService(LocaleManager::class.java)).applicationLocales =
                            if (locale == null) LocaleList.getEmptyLocaleList() else LocaleList(locale)
                    }
                },
            )
        }
        override val testValue: AppLanguageClient = AppLanguageClient()
    }
}

/** The language's name in itself (“Deutsch”, “日本語”, “简体中文”). */
val Locale.nativeName: String get() = languageName(this)

fun Locale.languageName(display: Locale): String {
    if (language == "zh") {
        val script = ULocale.addLikelySubtags(ULocale.forLocale(this)).script
        return Locale.Builder().setLanguage(language).setScript(script).build().getDisplayScript(display)
    }
    return getDisplayName(display).replaceFirstChar { it.titlecase(display) }
}

object AppLanguages {
    fun suggested(system: List<Locale>, supported: List<Locale>): List<Locale> {
        val result = mutableListOf<Locale>()
        for (wanted in system) {
            for (language in supported) {
                if (covers(language, wanted)) {
                    if (language !in result) result.add(language)
                    break
                }
            }
        }
        return result
    }

    fun matching(languages: List<Locale>, query: String, appLocale: Locale): List<Locale> {
        val wanted = folded(query.trim())
        if (wanted.isEmpty()) return languages
        val result = mutableListOf<Locale>()
        for (language in languages) {
            val names = listOf(
                language.nativeName,
                language.languageName(appLocale),
                language.languageName(Locale.ENGLISH),
                language.getDisplayLanguage(appLocale),
                language.getDisplayLanguage(Locale.ENGLISH),
                language.toLanguageTag(),
            )
            for (name in names) {
                if (folded(name).contains(wanted)) {
                    result.add(language)
                    break
                }
            }
        }
        return result
    }

    private fun covers(supported: Locale, wanted: Locale): Boolean {
        val full = ULocale.addLikelySubtags(ULocale.forLocale(supported))
        val wantedFull = ULocale.addLikelySubtags(ULocale.forLocale(wanted))
        if (full.language != wantedFull.language || full.script != wantedFull.script) return false
        return supported.country.isEmpty() || supported.country == wanted.country
    }

    private fun folded(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
}

/** The generated locale config's languages, for systems without the per-app language APIs. */
private fun supportedFromLocaleConfig(context: android.content.Context): List<Locale> {
    val resources = context.resources
    val id = resources.getIdentifier("locales_config", "xml", context.packageName)
    if (id == 0) return emptyList()
    val parser: XmlResourceParser = runCatching { resources.getXml(id) }.getOrNull() ?: return emptyList()
    val list = mutableListOf<Locale>()
    try {
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "locale") {
                val name = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "name")
                if (!name.isNullOrEmpty()) list.add(Locale.forLanguageTag(name))
            }
            event = parser.next()
        }
    } catch (_: Exception) {
        // An unreadable config leaves the language list to the system default alone.
    } finally {
        parser.close()
    }
    return list
}
