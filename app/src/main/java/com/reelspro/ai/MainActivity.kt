package com.reelspro.ai

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.reelspro.ai.ui.AppNav
import com.reelspro.ai.ui.theme.ReelsTheme

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyArabicOnFirstLaunch()
        setContent {
            ReelsTheme {
                AppNav()
            }
        }
    }

    /** The app is Arabic-first: on the very first launch use Arabic. Changeable in Settings. */
    private fun applyArabicOnFirstLaunch() {
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        if (prefs.getBoolean(KEY_LOCALE_INITIALIZED, false)) return
        prefs.edit().putBoolean(KEY_LOCALE_INITIALIZED, true).apply()
        if (AppCompatDelegate.getApplicationLocales().isEmpty) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("ar"))
        }
    }

    private companion object {
        const val KEY_LOCALE_INITIALIZED = "locale_initialized"
    }
}
