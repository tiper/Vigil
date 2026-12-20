package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals

class RtspLogTest {
    private fun logged(vararg secrets: String?, message: String): String {
        val log = mutableListOf<String>()
        RtspLog.sink = { log += it }
        try {
            RtspLog.log(*secrets) { message }
        } finally {
            RtspLog.sink = null
        }
        return log.single()
    }

    @Test
    fun theClientsPlaceholdersStayWhenTheSignInIsTheirWord() {
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live?<hidden>={user}&pwd={password}", logged("user", "password", message = "-> DESCRIBE rtsp://192.0.2.5/live?user={user}&pwd={password}"))
        // Only the placeholder itself stays: a field's name before it may be anything the camera wrote.
        assertEquals("Session: <hidden>={user}", logged("operator", "EchoSecret42", message = "Session: EchoSecret42={user}"))
        assertEquals("Session: <hidden>, pwd=<hidden>", logged("user", "password", message = "Session: user, pwd=password"))
        // A sign-in that's itself spelled as one isn't taken for the client's.
        assertEquals("a=control:<hidden>", logged("operator", "{user}", message = "a=control:{user}"))
    }

    @Test
    fun aShortPasswordGoesFromItsFieldButTheWordsStay() {
        assertEquals(
            "-> DESCRIBE rtsp://192.0.2.5/user=<hidden>_password=<hidden>_channel=1?pwd=<hidden>&ch=ab1",
            logged("ad", "ab", message = "-> DESCRIBE rtsp://192.0.2.5/user=ad_password=ab_channel=1?pwd=ab&ch=ab1"),
        )
        assertEquals("Trying again with ab in mind", logged("ad", "ab", message = "Trying again with ab in mind"))
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live/<hidden>/stream", logged("ad", "xy", message = "-> DESCRIBE rtsp://192.0.2.5/live/xy/stream"))
        assertEquals("<- 200 OK, Content-Base: rtsp://192.0.2.5/live/<hidden>, CSeq: 2", logged("ad", "xy", message = "<- 200 OK, Content-Base: rtsp://192.0.2.5/live/xy, CSeq: 2"))
        assertEquals("<- 200 OK, Content-Base: rtsp://192.0.2.5/live/xy,z", logged("ad", "xy", message = "<- 200 OK, Content-Base: rtsp://192.0.2.5/live/xy,z"))
        assertEquals("Content-Base: rtsp://192.0.2.5/live?pwd=<hidden> then\tpwd=<hidden>\n", logged("ad", "ab", message = "Content-Base: rtsp://192.0.2.5/live?pwd=ab then\tpwd=ab\n"))
    }

    @Test
    fun aPasswordThatLooksLikeASignInBeforeAHostGoesWhole() {
        assertEquals(
            "-> DESCRIBE rtsp://192.0.2.5/live/<hidden>",
            logged("admin", "long//part@tail", message = "-> DESCRIBE rtsp://192.0.2.5/live/long//part@tail"),
        )
    }

    @Test
    fun aShortPasswordPercentEncodedGoesOnlyFromItsField() {
        assertEquals("?pwd=<hidden>&route=a%2Fb", logged("ad", "/", message = "?pwd=%2F&route=a%2Fb"))
    }

    @Test
    fun percentEncodingInMixedCaseGoesToo() {
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live?pwd=<hidden>", logged("admin", "a/b?c", message = "-> DESCRIBE rtsp://192.0.2.5/live?pwd=a%2Fb%3fc"))
        // And one that holds what looks like an escape, as it is.
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live/<hidden>", logged("admin", "a%2fb", message = "-> DESCRIBE rtsp://192.0.2.5/live/a%2fb"))
    }

    @Test
    fun aPasswordPartlyPercentEncodedGoesToo() {
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live?p=<hidden>", logged("admin", "a/b?c", message = "-> DESCRIBE rtsp://192.0.2.5/live?p=a%2Fb?c"))
    }

    @Test
    fun aUserNameAndPasswordThatOverlapGoTogether() {
        assertEquals(
            "-> DESCRIBE rtsp://192.0.2.5/live/<hidden>",
            logged("administrator", "orSecret", message = "-> DESCRIBE rtsp://192.0.2.5/live/administratorSecret"),
        )
    }

    @Test
    fun aPercentEncodedPasswordGoesToo() {
        assertEquals(
            "-> DESCRIBE rtsp://192.0.2.5/live?pwd=<hidden>&b=<hidden>&c=<hidden>",
            logged("admin", "p@ss w*", message = "-> DESCRIBE rtsp://192.0.2.5/live?pwd=p%40ss%20w%2A&b=p%40ss%20w%2a&c=p@ss w*"),
        )
    }

    @Test
    fun repeatsOfAPasswordThatOverlapGoTogether() {
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live/<hidden>", logged("admin", "ababa", message = "-> DESCRIBE rtsp://192.0.2.5/live/abababa"))
    }

    @Test
    fun aPasswordThatLooksEncodedGoesWholeWhenEncoded() {
        assertEquals("-> DESCRIBE rtsp://192.0.2.5/live/<hidden>", logged("admin", "%25", message = "-> DESCRIBE rtsp://192.0.2.5/live/%2525"))
    }

    @Test
    fun aPasswordThatRunsPastAnotherSignInGoesWithIt() {
        assertEquals("Content-Base: rtsp://<hidden>am.lan/live", logged("admin", "t@c", message = "Content-Base: rtsp://joe:abct@cam.lan/live"))
    }

    @Test
    fun aPasswordWithAnAtGoesWhole() {
        val log = mutableListOf<String>()
        RtspLog.sink = { log += it }
        try {
            RtspLog.log { "-> OPTIONS rtsp://admin:p@ss@192.0.2.5/live" }
        } finally {
            RtspLog.sink = null
        }
        assertEquals(listOf("-> OPTIONS rtsp://192.0.2.5/live"), log)
    }
}
