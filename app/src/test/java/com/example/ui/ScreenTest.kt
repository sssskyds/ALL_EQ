package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.audio.AudioGraph
import com.example.audio.DspState
import com.example.audio.ViperEngineHolder
import com.example.audio.forgetProcess
import com.example.audio.storeSettings
import com.example.data.StoredDspState
import com.example.model.DspConfig
import com.example.model.OutputRoute
import org.junit.After
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream

/**
 * Runs the real app on a common phone size: 360 dp wide, with texts measured as on a phone.
 *
 * Dialogs with a text field are not opened here, because Robolectric never finishes their layout. They are part of the
 * tests that run on a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi")
abstract class ScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    protected val app: Application = ApplicationProvider.getApplicationContext()
    protected var scenario: ActivityScenario<MainActivity>? = null
    protected lateinit var viewModel: ViperViewModel
    protected val graph: AudioGraph get() = ViperEngineHolder.get(app)
    protected val controller get() = graph.controller
    protected val state: DspState get() = controller.state.value
    protected val config: DspConfig get() = state.config

    @After
    fun tearDown() {
        scenario?.close()
        forgetProcess()
    }

    protected fun open(stored: StoredDspState? = null, intent: Intent = Intent(app, MainActivity::class.java)) {
        if (stored != null) storeSettings(app, stored)
        scenario = ActivityScenario.launch<MainActivity>(intent).onActivity { viewModel = ViewModelProvider(it)[ViperViewModel::class.java] }
        until("settings are loaded") { state.loaded }
    }

    /** Settings of an earlier start for the output that Robolectric has: the speaker. */
    protected fun speaker(config: DspConfig) = StoredDspState(routeConfigs = mapOf(OutputRoute.SPEAKER to config))

    protected fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag)
    protected fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    protected fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    protected fun description(tag: String) = node(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()

    /** Storage, imports and the player have their own threads. */
    protected fun until(what: String, condition: () -> Boolean) = compose.waitUntil(what, 5_000) {
        compose.waitForIdle()
        condition()
    }

    protected fun edit(change: (DspConfig) -> DspConfig) {
        compose.runOnIdle { controller.edit(change = change) }
        compose.waitForIdle()
    }

    protected fun file(name: String, content: ByteArray): Uri = Uri.parse("content://files/$name").also { uri ->
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(content) }
    }
}
