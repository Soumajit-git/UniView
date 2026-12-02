package com.example.uniview

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MinifiedFormatSmokeTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    companion object {
        private const val TAG = "MinifiedFormatSmokeTest"
        private lateinit var fixturesByExt: Map<String, FormatFixture>

        @JvmStatic
        @BeforeClass
        fun setUpFixtures() {
            val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
            fixturesByExt = TestFixtureGenerator.generateAll(targetContext)
                .associateBy { it.extension }
        }
    }

    @Test fun format01_docx() = verifyFormat("docx")
    @Test fun format02_xlsx() = verifyFormat("xlsx")
    @Test fun format03_pptx() = verifyFormat("pptx")
    @Test fun format04_doc() = verifyFormat("doc")
    @Test fun format05_xls() = verifyFormat("xls")
    @Test fun format06_ppt() = verifyFormat("ppt")
    @Test fun format07_odt() = verifyFormat("odt")
    @Test fun format08_ods() = verifyFormat("ods")
    @Test fun format09_odp() = verifyFormat("odp")
    @Test fun format10_epub() = verifyFormat("epub")
    @Test fun format11_pdf() = verifyFormat("pdf")
    @Test fun format12_csv() = verifyFormat("csv")
    @Test fun format13_tsv() = verifyFormat("tsv")
    @Test fun format14_txt() = verifyFormat("txt")
    @Test fun format15_md() = verifyFormat("md")
    @Test fun format16_json() = verifyFormat("json")
    @Test fun format17_xml() = verifyFormat("xml")
    @Test fun format18_rtf() = verifyFormat("rtf")

    private fun verifyFormat(extension: String) {
        val fixture = fixturesByExt[extension]
            ?: error("Missing fixture for extension .$extension")
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val authority = "${targetContext.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(targetContext, authority, fixture.file)

        val uncaughtErrors = CopyOnWriteArrayList<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaughtErrors.add(throwable)
            Log.e(TAG, "Uncaught exception on thread ${thread.name} for .$extension", throwable)
            if (thread == Looper.getMainLooper().thread) {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }

        try {
            // Pass 1: Standard MIME type + Top Bar + Rendered Content + Details Sheet + Print Adapter
            runSingleFormatPass(
                fixture = fixture,
                uri = uri,
                mimeType = fixture.primaryMimeType,
                verifyDetailsAndPrint = true,
                uncaughtErrors = uncaughtErrors
            )

            // Pass 2: application/octet-stream fallback verification
            runSingleFormatPass(
                fixture = fixture,
                uri = uri,
                mimeType = "application/octet-stream",
                verifyDetailsAndPrint = false,
                uncaughtErrors = uncaughtErrors
            )

            Log.i(TAG, "PASS: ${fixture.file.name} (${fixture.extension})")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    private fun runSingleFormatPass(
        fixture: FormatFixture,
        uri: android.net.Uri,
        mimeType: String,
        verifyDetailsAndPrint: Boolean,
        uncaughtErrors: List<Throwable>
    ) {
        val errorCountBefore = uncaughtErrors.size
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val intent = Intent(targetContext, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val scenario = ActivityScenario.launch<MainActivity>(intent)
        try {
            // Wait for Viewer Top Bar with exact fixture file name and 3 action icons
            composeRule.waitUntil(timeoutMillis = 15_000) {
                uncaughtErrors.size > errorCountBefore ||
                    composeRule.onAllNodesWithText(fixture.file.name, useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
            }
            checkUncaught(fixture, mimeType, uncaughtErrors, errorCountBefore)

            composeRule.onAllNodesWithText(fixture.file.name, useUnmergedTree = true)
                .onFirst()
                .assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Share document").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Document details").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Print or Save as PDF").assertIsDisplayed()

            // Wait for background Dispatchers.IO parsing/rendering to finish (loading indicator gone)
            composeRule.waitUntil(timeoutMillis = 20_000) {
                uncaughtErrors.size > errorCountBefore ||
                    composeRule.onAllNodesWithText("Opening document...", useUnmergedTree = true)
                        .fetchSemanticsNodes().isEmpty()
            }
            checkUncaught(fixture, mimeType, uncaughtErrors, errorCountBefore)

            // Ensure no error fallback state was rendered
            val errorNodes = composeRule.onAllNodesWithText("Back to Recent Files", useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (errorNodes.isNotEmpty()) {
                val visibleTexts = collectVisibleTexts()
                fail("Error state rendered for ${fixture.file.name} (mime=$mimeType): $visibleTexts")
            }

            // Verify non-empty rendered content markers
            for (marker in fixture.expectedContentMarkers) {
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    uncaughtErrors.size > errorCountBefore ||
                        composeRule.onAllNodesWithText(marker, substring = true, useUnmergedTree = true)
                            .fetchSemanticsNodes().isNotEmpty()
                }
                checkUncaught(fixture, mimeType, uncaughtErrors, errorCountBefore)
            }

            if (verifyDetailsAndPrint) {
                // Verify Details Bottom Sheet
                composeRule.onNodeWithContentDescription("Document details").performClick()
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    composeRule.onAllNodesWithText("Document Details", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithText("File Size", useUnmergedTree = true).assertIsDisplayed()
                composeRule.onNodeWithText("Type & Extension", useUnmergedTree = true).assertIsDisplayed()
                composeRule.onAllNodesWithText(".${fixture.extension}  (", substring = true, useUnmergedTree = true)
                    .onFirst()
                    .assertIsDisplayed()

                // Dismiss Details Bottom Sheet
                instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    composeRule.onAllNodesWithText("Document Details", useUnmergedTree = true)
                        .fetchSemanticsNodes().isEmpty()
                }

                // Trigger Print / Save as PDF to verify PrintDocumentAdapter initializes cleanly under R8
                composeRule.onNodeWithContentDescription("Print or Save as PDF").performClick()
                val waitForSpoolerDeadline = SystemClock.uptimeMillis() + 3_000
                while (SystemClock.uptimeMillis() < waitForSpoolerDeadline &&
                    scenario.state == Lifecycle.State.RESUMED
                ) {
                    SystemClock.sleep(100)
                }
                SystemClock.sleep(400)

                val returnDeadline = SystemClock.uptimeMillis() + 8_000
                while (scenario.state != Lifecycle.State.RESUMED &&
                    SystemClock.uptimeMillis() < returnDeadline
                ) {
                    instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    SystemClock.sleep(450)
                }
                SystemClock.sleep(250)
                composeRule.waitForIdle()
            }

            checkUncaught(fixture, mimeType, uncaughtErrors, errorCountBefore)
        } finally {
            scenario.close()
        }
    }

    private fun checkUncaught(
        fixture: FormatFixture,
        mimeType: String,
        uncaughtErrors: List<Throwable>,
        errorCountBefore: Int
    ) {
        if (uncaughtErrors.size > errorCountBefore) {
            fail(
                "Uncaught exception during ${fixture.file.name} (mime=$mimeType): " +
                    uncaughtErrors[errorCountBefore].stackTraceToString()
            )
        }
    }

    private fun collectVisibleTexts(): List<String> {
        return runCatching {
            val roots = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
            val out = mutableListOf<String>()
            fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
                if (SemanticsProperties.Text in node.config) {
                    node.config[SemanticsProperties.Text].forEach { out += it.text }
                }
                node.children.forEach(::walk)
            }
            roots.forEach(::walk)
            out
        }.getOrDefault(emptyList())
    }
}
