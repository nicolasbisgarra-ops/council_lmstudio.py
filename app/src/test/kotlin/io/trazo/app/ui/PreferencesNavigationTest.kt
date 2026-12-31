package io.trazo.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.trazo.app.TrazoApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TrazoApp::class, sdk = [34])
class PreferencesNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var left = 0

    private fun open() = StateRestorationTester(compose).also {
        it.setContent { TrazoTheme { SettingsScreen(onBack = { left++ }) } }
    }

    @Test
    @Config(qualifiers = "w1204dp-h753dp-land")
    fun tabletShowsListAndSectionAndKeepsTheChoiceAfterRecreation() {
        val restoration = open()
        compose.onNodeWithText("Tono de hoja").assertExists()
        compose.onNodeWithText("Hoja").performClick()
        compose.onNodeWithText("Cuadernos nuevos").assertExists()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Cuadernos nuevos").assertExists()
        compose.onNodeWithText("Papel de los cuadernos nuevos e imágenes").assertIsSelected()
        // En dos paneles, volver sale de las preferencias sin pasar por la lista.
        compose.onNodeWithContentDescription("Volver").performClick()
        assertEquals(1, left)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phoneGoesBackFromASectionToTheListKeepingItsScroll() {
        open()
        compose.onNodeWithText("Sincronización").performScrollTo()
        val before = compose.onNodeWithText("Sincronización").fetchSemanticsNode().positionInRoot
        compose.onNodeWithText("Sincronización").performClick()
        compose.onNodeWithText("Vincular un dispositivo").assertExists()
        compose.onNodeWithContentDescription("Volver").performClick()

        assertEquals(before, compose.onNodeWithText("Sincronización").fetchSemanticsNode().positionInRoot)
        assertEquals(0, left)
    }
}
