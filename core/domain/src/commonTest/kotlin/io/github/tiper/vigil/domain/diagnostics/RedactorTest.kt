package io.github.tiper.vigil.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals

class RedactorTest {
    private val redact = Redactor(listOf("Garage", "Garage door", "Up"))

    @Test
    fun addressesAndSignInsGo() {
        assertEquals(
            "Connect timeout [url=rtsp://<address>] then http://<address>",
            redact("Connect timeout [url=rtsp://admin:s3cret@192.0.2.5:554/Streaming/Channels/101] then http://cam.home.lan/snap?pwd=x"),
        )
    }

    @Test
    fun bareAddressesGo() {
        assertEquals(
            "No route to <address> or <address> (<mac>), from <email>",
            redact("No route to 192.168.1.20:8080 or fe80::1c2b:3a4d:5e6f:7a8b (A4:5E:60:12:34:56), from me@example.com"),
        )
    }

    @Test
    fun bracketedAddressesGo() {
        assertEquals("Failed (rtsp://<address>) at 12:30:45", redact("Failed (rtsp://u:p@[fe80::1]:554/live) at 12:30:45"))
    }

    @Test
    fun cameraNamesGoWholeFirst() {
        assertEquals("<camera> stopped; <camera> too", redact("Garage door stopped; garage too"))
    }

    @Test
    fun shortNamesAndOrdinaryTextStay() {
        val text = "Up to 3 frames dropped in H.264 at 1.5 Mbit/s, version 2.4.21"
        assertEquals(text, redact(text))
    }

    @Test
    fun signInFieldsOutsideAnAddressGoToo() {
        assertEquals("Refused /user=<hidden>_password=<hidden>_channel=1", redact("Refused /user=admin_password=s3cr3t_channel=1"))
    }

    @Test
    fun signInsInAPathOrQueryGoButTheAddressStays() {
        assertEquals(
            "-> DESCRIBE rtsp://192.0.2.5:554/user=<hidden>_password=<hidden>_channel=1_stream=0.sdp",
            withoutSignIns("-> DESCRIBE rtsp://192.0.2.5:554/user=admin_password=pa_ss_channel=1_stream=0.sdp"),
        )
        assertEquals(
            "<- 200 OK, Content-Base: rtsp://192.0.2.5/live?Usr=<hidden>&PWD=<hidden>&ch=1/",
            withoutSignIns("<- 200 OK, Content-Base: rtsp://192.0.2.5/live?Usr=admin&PWD=s3cr3t&ch=1/"),
        )
    }

    @Test
    fun cheapCamerasSignInsGo() {
        assertEquals(
            // A closing bracket goes with the password, since one could end with it.
            "Timeout [url=http://192.0.2.5/videostream.cgi?loginuse=<hidden>&loginpas=<hidden>",
            withoutSignIns("Timeout [url=http://192.0.2.5/videostream.cgi?loginuse=admin&loginpas=s3cr3t]"),
        )
    }

    @Test
    fun aQueryValueRunsToTheNextField() {
        assertEquals("rtsp://192.0.2.5/live?pwd=<hidden>&ch=1", withoutSignIns("rtsp://192.0.2.5/live?pwd=ab/c?d_e=f&ch=1"))
    }

    @Test
    fun aLongValueGoesWithoutOverflowing() {
        assertEquals("token=<hidden>", withoutSignIns("token=" + "ab_".repeat(20_000)))
    }

    @Test
    fun signInsBeforeTheHostGoWhole() {
        assertEquals("-> OPTIONS rtsp://192.0.2.5/live", withoutSignIns("-> OPTIONS rtsp://admin:p@ss@192.0.2.5/live"))
    }

    @Test
    fun theRestOfAnRtspExchangeStays() {
        val line = "<- 200 OK, Transport: RTP/AVP;unicast;client_port=5000-5001, Session: 1234;timeout=60\n   a=control:trackID=1"
        assertEquals(line, withoutSignIns(line))
    }

    @Test
    fun aPasswordGoesWholeWhateverPunctuationItHolds() {
        assertEquals(
            "http://192.0.2.5/snap?user=<hidden>&pwd=<hidden>&res=1",
            withoutSignIns("http://192.0.2.5/snap?user=admin&pwd=pa'ss\"<x>[y]&res=1"),
        )
        assertEquals(
            "rtsp://192.0.2.5/user=<hidden>_password=<hidden>_channel=1",
            withoutSignIns("rtsp://192.0.2.5/user=admin_password=pa'ss\"<x>]_channel=1"),
        )
        assertEquals("Failed: http://<address> then", redact("Failed: http://192.0.2.5/snap?user=admin&pwd=pa'ss then"))
    }

    @Test
    fun aPathPasswordEndsOnlyAtAFieldItCouldBeFollowedBy() {
        assertEquals(
            "rtsp://192.0.2.5/user=<hidden>_password=<hidden>_channel=1_stream=0.sdp",
            withoutSignIns("rtsp://192.0.2.5/user=admin_password=pa_x=secret_channel=1_stream=0.sdp"),
        )
        assertEquals(
            "rtsp://192.0.2.5/user=<hidden>_password=<hidden>",
            withoutSignIns("rtsp://192.0.2.5/user=admin_password=pa_x=secret_y=more"),
        )
    }

    @Test
    fun aPathPasswordWithASlashGoesWhole() {
        assertEquals(
            "rtsp://192.0.2.5/user=<hidden>_password=<hidden>_channel=1",
            withoutSignIns("rtsp://192.0.2.5/user=admin_password=pa/secret_channel=1"),
        )
        // With no field after it, it can't be told from the path, so that goes too.
        assertEquals(
            "rtsp://192.0.2.5/user=<hidden>_password=<hidden> then",
            withoutSignIns("rtsp://192.0.2.5/user=admin_password=pa/secret#x then"),
        )
    }

    @Test
    fun aQueryPasswordWithAHashGoesWhole() {
        assertEquals("rtsp://192.0.2.5/live?pwd=<hidden>&ch=1", withoutSignIns("rtsp://192.0.2.5/live?pwd=pa#secret&ch=1"))
        assertEquals("rtsp://192.0.2.5/live?pwd=<hidden> then", withoutSignIns("rtsp://192.0.2.5/live?pwd=pa#secret then"))
    }

    @Test
    fun aSignInThatHoldsAnAddressGoesWithAllOfIt() {
        val line = "a=control:track1?token=rtsp://198.51.100.7/live&sid=8f3a2c then"
        assertEquals("a=control:track1?token=<hidden> then", withoutSignIns(line))
        assertEquals("a=control:track1?token=<hidden> then", Redactor()(withoutSignIns(line)))
        // Its scheme already hidden, as a user name of `rtsp` in the RTSP client's log would leave it.
        assertEquals("a=control:track1?token=<hidden> then", withoutSignIns("a=control:track1?token=<hidden>://198.51.100.7/live&sid=8f3a2c then"))
    }

    @Test
    fun anAddressGoesWholeWhateverItsPathHolds() {
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://192.0.2.5/live/pa)ss then"))
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://192.0.2.5/live/pa[x]/secretpath then"))
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://<hidden>2001:db8::1]:554/live?session=private then"))
        // What closes a bracket or quote opened before it stays.
        assertEquals("Failed url=\"rtsp://<address>\" then", redact("Failed url=\"rtsp://192.0.2.5/live\" then"))
    }

    @Test
    fun manyFieldsGoWithoutOverflowing() {
        val fields = 200_000
        assertEquals(
            "rtsp://192.0.2.5/" + "user=<hidden>_".repeat(fields - 1) + "user=<hidden>",
            withoutSignIns("rtsp://192.0.2.5/" + "user=a_".repeat(fields)),
        )
    }

    @Test
    fun anAmpersandInAPathPasswordGoesWithIt() {
        assertEquals(
            "rtsp://192.0.2.5/user=<hidden>_password=<hidden>_channel=1?ch=1&pwd=<hidden>&res=1",
            withoutSignIns("rtsp://192.0.2.5/user=admin_password=pa&tailsecret_channel=1?ch=1&pwd=x&res=1"),
        )
    }

    @Test
    fun anAddressAlreadyPartlyHiddenGoesWhole() {
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://192.0.2.5/<hidden>/live?id=garage then"))
    }

    @Test
    fun anAddressWithItsHostOrSchemeHiddenGoesWhole() {
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://[2001:db8::<hidden>]:554/live?session=private then"))
        assertEquals("Failed <hidden>://<address> then", redact("Failed <hidden>://cam.home.lan/live then"))
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://[2001:db8::1]:554/live then"))
        assertEquals("Failed rtsp://<address> then", redact("Failed rtsp://[2001:db8:1234:abcd:<hidden>:bbbb:cccc:dddd] then"))
    }

    @Test
    fun homeFoldersBecomeATilde() {
        assertEquals(
            "Can't read ~/Library/Application Support/Vigil/cameras.json (No such file)",
            withoutHomes("Can't read /Users/alice/Library/Application Support/Vigil/cameras.json (No such file)"),
        )
        assertEquals("open ~/.local/share/vigil failed", withoutHomes("open /home/alice/.local/share/vigil failed"))
        assertEquals("open ~/.config", withoutHomes("open /var/home/alice/.config"))
        assertEquals("""at ~\AppData\Roaming\Vigil""", withoutHomes("""at C:\Users\Alice Smith\AppData\Roaming\Vigil"""))
        assertEquals("""at ~\\AppData and ~/x""", withoutHomes("""at c:\\users\\alice\\AppData and C:/Users/alice/x"""))
        assertEquals("""~\AppData and ~\x""", withoutHomes("""C:\Users\O'Brien\AppData and C:\Users\John (Work)\x"""))
        assertEquals("~/AppData", withoutHomes("C:/Users/Alice Smith/AppData"))
        assertEquals("~ could not read /etc/x\n~/y", withoutHomes("C:\\Users\\bob could not read /etc/x\nC:/Users/carol/y"))
        assertEquals("""at ~:\x and "~\x" then""", withoutHomes("""at C:\Users\bob:\x and "C:\Users\al\x" then"""))
        assertEquals("""open "~" then""", withoutHomes("""open "C:\Users\Alice Smith" then"""))
        assertEquals("?file=~&next=/etc/x", withoutHomes("?file=C:/Users/alice&next=/etc/x"))
        assertEquals("?file=~#next/x", withoutHomes("?file=C:/Users/alice#next/x"))
        assertEquals("?file=~&next=/etc/x", withoutHomes("?file=C:/Users/Alice Smith&next=/etc/x"))
        assertEquals("?file=~#next/x", withoutHomes("?file=C:/Users/Alice Smith#next/x"))
        assertEquals("""~\AppData and ~\x""", withoutHomes("""C:\Users\Alice#Smith\AppData and C:\Users\Tom & Jerry\x"""))
        assertEquals("""no C:\Users\ or ~ here""", withoutHomes("""no C:\Users\ or C:\Users\alice here"""))
        assertEquals("file://~/clip.mp4", withoutHomes("file:///Users/alice/clip.mp4"))
        assertEquals("[in ~, ~]", withoutHomes("[in /Users/alice, /home/alice]"))
        assertEquals(
            "(~/Documents/clips)",
            withoutHomes("(/private/var/mobile/Containers/Data/Application/0B9F2C1E-4A5D-4E6F-8A7B-1C2D3E4F5A6B/Documents/clips)"),
        )
    }

    @Test
    fun aLongLineWithSpacedWindowsNamesEnds() {
        val spaced = "C:\\Users\\" + "a b ".repeat(50_000)
        assertEquals("~" + spaced.removePrefix("C:\\Users\\a"), withoutHomes(spaced))
        assertEquals("~ b ".repeat(20_000), withoutHomes("C:\\Users\\a b ".repeat(20_000)))
    }

    @Test
    fun cameraPathsThatLookLikeHomesStay() {
        val text = "rtsp://192.0.2.5/home/live, http://cam.lan:8080/Users/list, rtsp://[fe80::1]/home/x, /data/home/x"
        assertEquals(text, withoutHomes(text))
    }
}
