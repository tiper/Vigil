package io.github.tiper.vigil.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertTrue

class DiagnosticsTest {
    @Test
    fun notesAndProblemsKeepNoSignIns() {
        Diagnostics.note("rtsp", "-> DESCRIBE rtsp://192.0.2.5/user=admin_password=notedsecret_channel=1")
        Diagnostics.problem(IllegalStateException("Timeout [url=http://192.0.2.5/cgi-bin/snap?pwd=thrownsecret]"), "stream")
        val recent = Diagnostics.recent.takeLast(2).joinToString("\n")
        assertTrue("notedsecret" !in recent && "thrownsecret" !in recent, recent)
        assertTrue("192.0.2.5" in recent, "the address stays: $recent")
    }
}
