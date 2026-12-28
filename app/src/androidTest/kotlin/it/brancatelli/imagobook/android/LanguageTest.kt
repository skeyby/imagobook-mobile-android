package it.brancatelli.imagobook.android

import android.app.LocaleManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.runner.AndroidJUnitRunner
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

class ImagoRunner : AndroidJUnitRunner() {
    override fun onStart() {
        // Existing navigation tests exercise the Italian product copy.
        if (Build.VERSION.SDK_INT >= 33) {
            targetContext.getSystemService(LocaleManager::class.java).applicationLocales =
                LocaleList.forLanguageTags("it")
        }
        super.onStart()
    }
}

class LanguageTest {
    @get:Rule val ui = createComposeRule()

    @Test fun signInFollowsLanguageAndFallsBackToEnglish() {
        var language by mutableStateOf("it")
        ui.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                setLocale(Locale.forLanguageTag(language))
            }
            val context = LocalContext.current.createConfigurationContext(configuration)
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalContext provides context,
                LocalResources provides context.resources) {
                MaterialTheme { LoginScreen(Screen(starting = false), {}, {}) }
            }
        }
        for ((code, label) in listOf("it" to "Accedi con OpenBook", "fi" to "Kirjaudu OpenBookilla",
            "en" to "Sign in with OpenBook", "fr" to "Sign in with OpenBook")) {
            ui.runOnIdle { language = code }
            ui.onNodeWithText(label).assertIsDisplayed()
            ui.waitForIdle()
            if (code != "fr") snapshot("login-$code")
        }
    }
}
