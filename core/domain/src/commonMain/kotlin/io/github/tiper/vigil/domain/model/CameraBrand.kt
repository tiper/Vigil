package io.github.tiper.vigil.domain.model

/** Where a brand's cameras serve RTSP, for cameras that don't answer ONVIF. */
data class CameraBrand(
    val name: String,
    val mainPath: String,
    val subPath: String? = null,
    val port: Int = DEFAULT_RTSP_PORT,
) {
    companion object {
        /** The most common brands first: detection tries them in this order. */
        val all: List<CameraBrand> = listOf(
            CameraBrand("Hikvision, Annke, HiLook", "/Streaming/Channels/101", "/Streaming/Channels/102"),
            CameraBrand("Dahua, Amcrest, Lorex, Imou", "/cam/realmonitor?channel=1&subtype=0", "/cam/realmonitor?channel=1&subtype=1"),
            CameraBrand("Reolink", "/h264Preview_01_main", "/h264Preview_01_sub"),
            CameraBrand("Reolink (4K, H.265)", "/h265Preview_01_main", "/h264Preview_01_sub"),
            CameraBrand("TP-Link Tapo, VIGI", "/stream1", "/stream2"),
            CameraBrand("EZVIZ", "/h264/ch1/main/av_stream", "/h264/ch1/sub/av_stream"),
            CameraBrand("YI (with yi-hack firmware)", "/ch0_0.h264", "/ch0_1.h264"),
            CameraBrand("Thingino firmware", "/ch0", "/ch1"),
            CameraBrand("Thingino firmware (Raptor)", "/stream0", "/stream1"),
            CameraBrand("Wyze (with RTSP firmware)", "/live"),
            CameraBrand("Xiaomi Dafang, Xiaofang (with Dafang Hacks)", "/unicast", port = 8554),
            CameraBrand("Vigil (a phone being a camera)", DEVICE_CAMERA_PATH, port = DEVICE_CAMERA_PORT),
            CameraBrand("Uniview", "/unicast/c1/s0/live", "/unicast/c1/s1/live"),
            CameraBrand("Hanwha, Wisenet", "/profile2/media.smp", "/profile3/media.smp"),
            CameraBrand("Axis", "/axis-media/media.amp"),
            CameraBrand("Eufy (with RTSP turned on)", "/live0"),
            CameraBrand("Foscam", "/videoMain", "/videoSub", port = 88),
            CameraBrand("Swann, Night Owl", "/ch01/0", "/ch01/1"),
            CameraBrand("Ubiquiti UniFi (standalone)", "/s0", "/s1"),
            CameraBrand("Honeywell", "/VideoInput/1/h264/1", "/VideoInput/1/h264/2"),
            CameraBrand("Trendnet", "/play1.sdp", "/play2.sdp"),
            CameraBrand("Mobotix", "/mobotix.h264"),
            CameraBrand("Bosch", "/?inst=1", "/?inst=2"),
            CameraBrand("Sonoff", "/av_stream/ch0", "/av_stream/ch1"),
            CameraBrand("Wansview", "/live/ch0", "/live/ch1"),
            CameraBrand("Milesight", "/main", "/sub"),
            CameraBrand("Vivotek", "/live.sdp", "/live2.sdp"),
            CameraBrand("D-Link", "/live1.sdp", "/live2.sdp"),
            CameraBrand("Grandstream", "/0", "/4"),
            CameraBrand("Panasonic", "/MediaInput/h264"),
            CameraBrand("Sony", "/media/video1", "/media/video2"),
        )

        /** Paths many other cameras use, tried after the brands'. */
        val commonPaths: List<String> = listOf("/unicast", "/live", "/h264", "/h264_aac.sdp", "/live/ch00_0", "/11", "/onvif1", "/live/main", "/")

        /** Ports detection tries when the user gives none. */
        val commonPorts: List<Int> = (all.map { it.port } + 10554).distinct()

        const val DEFAULT_RTSP_PORT = 554

        /**
         * Every path of the brands that use [path], which is first. Some share one: a camera
         * answering `/stream1` may have its main stream there, or only its smaller one.
         */
        fun pathsSharing(path: String): List<String> =
            (listOf(path) + all.filter { it.mainPath == path || it.subPath == path }.flatMap { listOfNotNull(it.mainPath, it.subPath) }).distinct()

        /** The camera at [url]'s smaller stream, when its path says which brand's it is; otherwise `null`. */
        fun subStreamOf(url: String): String? {
            val host = url.indexOf("://").takeIf { it >= 0 } ?: return null
            val at = url.indexOf('/', host + 3).takeIf { it >= 0 } ?: return null
            val path = url.substring(at)
            // Hikvision and its kind: <n>01 is channel n's main stream, <n>02 its sub.
            if (HIKVISION_MAIN.matches(path)) return url.dropLast(2) + "02"
            return all.firstOrNull { it.mainPath == path }?.subPath?.let { url.substring(0, at) + it }
        }

        private val HIKVISION_MAIN = Regex("/Streaming/Channels/\\d+01", RegexOption.IGNORE_CASE)
    }
}
