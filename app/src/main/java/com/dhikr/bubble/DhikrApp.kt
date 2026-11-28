package com.dhikr.bubble

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import java.io.PrintWriter
import java.io.StringWriter

class DhikrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            CrashLog.record(this, error)
            previous?.uncaughtException(thread, error)
        }
        // Push messages for pokes can wake the app; Firebase must be ready before they arrive.
        com.dhikr.bubble.poke.Push.initFromCache(this)
    }
}

/** Keeps the last error so the app can show it (and the user can send it) on next open. */
object CrashLog {
    fun record(ctx: Context, t: Throwable) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        val info = "App ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL}\n\n$sw"
        Prefs.setLastCrash(ctx, info.take(6000))
    }
}

/**
 * Applies the in-app language to a non-activity context (the bubble service).
 * On Android 13+ the system already does this; on older versions AppCompat only covers activities.
 */
fun Context.withAppLocale(): Context {
    if (Build.VERSION.SDK_INT >= 33) return this
    val tag = Prefs.language(this)
    if (tag.isEmpty()) return this
    val config = Configuration(resources.configuration)
    config.setLocale(java.util.Locale.forLanguageTag(tag))
    return createConfigurationContext(config)
}

/** "" = follow the phone, otherwise a language tag such as "en" or "ar". */
fun applyLanguage(ctx: Context, tag: String) {
    Prefs.setLanguage(ctx, tag)
    AppCompatDelegate.setApplicationLocales(
        if (tag.isEmpty()) androidx.core.os.LocaleListCompat.getEmptyLocaleList()
        else androidx.core.os.LocaleListCompat.forLanguageTags(tag)
    )
}
