package com.reelspro.ai

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reelspro.ai.ui.editor.EditorScreen
import com.reelspro.ai.ui.theme.ReelsTheme
import com.reelspro.core.Clip
import com.reelspro.core.Timeline
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Opens the real editor and taps through its tools, so a tool that crashes fails here first. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class EditorUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context

    private fun asset(name: String): File {
        val out = File(context.filesDir, "ui-$name")
        testContext.assets.open(name).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        return out
    }

    private fun project(): Long {
        val gap = asset("gap.mp4")
        val green = asset("green.mp4")
        val r = MediaMetadataRetriever()
        val greenMs = try {
            r.setDataSource(green.absolutePath); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        } finally {
            r.release()
        }
        val t = Timeline(
            clips = listOf(
                Clip("a", Uri.fromFile(gap).toString(), 3500, 320, 240),
                Clip("b", Uri.fromFile(green).toString(), greenMs, 320, 240),
            ),
            aspectId = "9:16",
            modeId = "fit",
        )
        val app = context.applicationContext as ReelsApp
        return kotlinx.coroutines.runBlocking { app.repository.createFromTimeline(t, "ui-test") }!!
    }

    private fun waitTag(tag: String, timeoutMs: Long = 20_000) {
        android.util.Log.i("EditorUiTree", "step: wait for $tag")
        try {
            rule.waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMs)
        } catch (e: Throwable) {
            rule.onRoot(useUnmergedTree = true).printToLog("EditorUiTree")
            throw e
        }
    }

    /** Scrolls a node into view when it sits in a scrolling row or column. */
    private fun scrollTo(tag: String): SemanticsNodeInteraction {
        val node = rule.onNodeWithTag(tag)
        try { node.performScrollTo() } catch (_: AssertionError) {}
        return node
    }

    private fun tap(tag: String) {
        waitTag(tag)
        scrollTo(tag).performClick()
        rule.waitForIdle()
    }

    /** Presses a button by its action, for buttons a message may be covering. */
    private fun press(tag: String) {
        waitTag(tag)
        scrollTo(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun gone(tag: String, timeoutMs: Long = 5_000) {
        rule.waitUntil(timeoutMs) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun capCutStyleEditorReachesEveryToolAndThePreciseCutWorksByTouch() {
        val id = project()
        rule.setContent { ReelsTheme { EditorScreen(projectId = id, onBack = {}) } }
        waitTag("trackTimeline", 30_000)
        waitTag("editorToolbar")
        waitTag("trackClip1")
        waitTag("laneText"); waitTag("laneMusic"); waitTag("laneVoice")
        Thread.sleep(1_500)

        // Scrub and zoom the track timeline by touch.
        val tracks = rule.onNodeWithTag("trackTimeline")
        tracks.performTouchInput { swipeLeft() }
        rule.waitForIdle()
        tracks.performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f)) }
        rule.waitForIdle()
        repeat(3) { tracks.performTouchInput { swipeRight() }; rule.waitForIdle() }

        // The precise cut from the bottom toolbar.
        press("barCut")
        waitTag("cutScrubber", 10_000)
        Thread.sleep(1_000) // the sound wave loads
        val scrubber = rule.onNodeWithTag("cutScrubber")
        scrubber.performTouchInput { swipeLeft() }
        rule.waitForIdle()
        scrubber.performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f)) }
        rule.waitForIdle()
        repeat(3) { scrubber.performTouchInput { swipeRight() }; rule.waitForIdle() }
        tap("cutFwdSec")
        tap("cutStartHere")
        tap("cutFrameFwd")
        tap("cutFwdSec")
        tap("cutEndHere")
        press("cutDelete")
        gone("cutDelete")
        press("panelDone")
        gone("cutScrubber")
        waitTag("trackTimeline")

        // Every tool on the bottom toolbar opens its panel, and Done closes it.
        for (bar in listOf("barSplitScreen", "barText", "barVoice", "barColor", "barCanvas", "barLogo", "barAssist", "barSilence")) {
            press(bar)
            waitTag("toolPanel")
            Thread.sleep(300)
            press("panelDone")
            gone("toolPanel")
        }
        // An empty lane opens its tool.
        tap("laneTextAdd")
        waitTag("toolPanel")
        press("panelDone")
        gone("toolPanel")

        // Tapping a clip on its track swaps the toolbar for the clip's own tools.
        rule.onNodeWithTag("trackClip0").performClick()
        rule.waitForIdle()
        waitTag("barClipSplit")
        press("barClipEdit")
        waitTag("toolPanel")
        press("openCut")
        waitTag("cutScrubber", 10_000)
        press("panelDone")
        gone("cutScrubber")
        press("barClipDuplicate")
        waitTag("trackClip2")
        press("barClipRotate")
        press("barBack")
        waitTag("barEdit")
        rule.waitForIdle()
    }
}
