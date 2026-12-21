package io.github.tiper.vigil.relay

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageOriginsTest {
    private val origins = PageOrigins(listOf("https://vigil.example/"))

    @Test
    fun answersPagesServedFromThisMachine() {
        assertTrue("http://localhost:8080" in origins)
        assertTrue("http://127.0.0.1:8080" in origins)
        assertTrue("http://[::1]:8080" in origins)
        assertTrue("https://localhost" in origins)
    }

    @Test
    fun answersTheOriginsItWasStartedWith() {
        assertTrue("https://vigil.example" in origins)
    }

    @Test
    fun refusesEveryOtherPage() {
        assertFalse(null in origins)
        assertFalse("null" in origins)
        assertFalse("https://attacker.example" in origins)
        assertFalse("http://localhost.attacker.example" in origins)
        assertFalse("http://127.0.0.1.attacker.example:8555" in origins)
        assertFalse("http://198.51.100.7:8080" in origins)
        assertFalse("https://vigil.example.attacker.example" in origins)
    }
}
