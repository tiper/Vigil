package io.github.tiper.vigil.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CrashReportTest {
    private val trace = "java.lang.IllegalStateException: Gone\n\tat io.github.tiper.vigil.Wall.show(Wall.kt:12)\n"

    @Test
    fun aReportHoldsTheVersionPlatformTraceAndLastSteps() {
        val report = CrashReport.describe(trace, "0.1.0", "Android 14", (1..50).map { "step $it" })

        assertTrue(report.startsWith("Vigil 0.1.0 on Android 14\n\njava.lang.IllegalStateException: Gone\n"))
        assertTrue("step 11\n" in report && "step 10\n" !in report, "only the last 40 steps")
        assertTrue(report.endsWith("step 50"))
    }

    @Test
    fun theTitleIsTheErrorsType() {
        assertEquals("Crash: IllegalStateException", CrashReport.title(CrashReport.describe(trace, null, "iOS 18", emptyList())))
    }

    @Test
    fun theReportIsFilledIntoTheCrashForm() {
        val url = CrashReport.issueUrl("Vigil on iOS\n\nError: a & b = ç")

        assertTrue(url.startsWith("https://github.com/tiper/Vigil/issues/new?template=crash.yml&title=Crash%3A%20Error&report="))
        assertTrue(url.endsWith("report=Vigil%20on%20iOS%0A%0AError%3A%20a%20%26%20b%20%3D%20%C3%A7"))
    }

    @Test
    fun aLongReportIsCutToFit() {
        val url = CrashReport.issueUrl("Vigil on web\n\nError: x\n" + "é".repeat(5_000))

        assertTrue(url.length <= CrashReport.MAX_URL)
        assertTrue(url.endsWith("%0A%28cut%29"))
    }
}
