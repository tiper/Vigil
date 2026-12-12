package io.github.tiper.vigil.domain.model

/**
 * Where a brand's cameras serve RTSP, for cameras that don't answer ONVIF or give addresses that
 * don't play. This list is also the catalog of models: paths only some of a maker's cameras use
 * go in an entry of their own with [models], and people add theirs through the "Stream paths"
 * issue form, the app's "Share this camera's stream paths", and a pull request.
 *
 * @param makers what its cameras call their maker over ONVIF, or part of it, ignoring case:
 *   a camera that says so has these paths tried before anything else is guessed.
 * @param models the models, as they name themselves over ONVIF, these paths are for; empty for
 *   every camera of [makers].
 */
data class CameraBrand(
    val name: String,
    val mainPath: String,
    val subPath: String? = null,
    val port: Int = DEFAULT_RTSP_PORT,
    val makers: List<String> = emptyList(),
    val models: List<String> = emptyList(),
) {
    /** These paths, as a camera of the brand has them. */
    val paths: StreamPaths get() = StreamPaths(mainPath, subPath, port.takeIf { it != DEFAULT_RTSP_PORT })

    companion object {
        /** The most common brands first: detection tries them in this order. */
        val all: List<CameraBrand> = listOf(
            CameraBrand("Hikvision, Annke, HiLook", "/Streaming/Channels/101", "/Streaming/Channels/102", makers = listOf("Hikvision", "Annke", "HiLook")),
            CameraBrand("Dahua, Amcrest, Lorex, Imou", "/cam/realmonitor?channel=1&subtype=0", "/cam/realmonitor?channel=1&subtype=1", makers = listOf("Dahua", "Amcrest", "Lorex", "Imou")),
            CameraBrand("Reolink", "/h264Preview_01_main", "/h264Preview_01_sub", makers = listOf("Reolink")),
            CameraBrand("Reolink (4K, H.265)", "/h265Preview_01_main", "/h264Preview_01_sub", makers = listOf("Reolink")),
            CameraBrand("TP-Link Tapo, VIGI", "/stream1", "/stream2", makers = listOf("TP-Link", "Tapo")),
            CameraBrand("EZVIZ", "/h264/ch1/main/av_stream", "/h264/ch1/sub/av_stream", makers = listOf("EZVIZ")),
            CameraBrand("YI (with yi-hack firmware)", "/ch0_0.h264", "/ch0_1.h264"),
            CameraBrand("Thingino firmware", "/ch0", "/ch1"),
            CameraBrand("Thingino firmware (Raptor)", "/stream0", "/stream1"),
            CameraBrand("Wyze (with RTSP firmware)", "/live"),
            CameraBrand("Xiaomi Dafang, Xiaofang (with Dafang Hacks)", "/unicast", port = 8554),
            CameraBrand("Vigil (a phone being a camera)", DEVICE_CAMERA_PATH, port = DEVICE_CAMERA_PORT),
            CameraBrand("Uniview", "/unicast/c1/s0/live", "/unicast/c1/s1/live", makers = listOf("Uniview")),
            CameraBrand("Hanwha, Wisenet", "/profile2/media.smp", "/profile3/media.smp", makers = listOf("Hanwha", "Wisenet", "Samsung Techwin")),
            CameraBrand("Axis", "/axis-media/media.amp", makers = listOf("Axis")),
            CameraBrand("Eufy (with RTSP turned on)", "/live0"),
            CameraBrand("Foscam", "/videoMain", "/videoSub", port = 88, makers = listOf("Foscam")),
            CameraBrand("Swann, Night Owl", "/ch01/0", "/ch01/1"),
            CameraBrand("Ubiquiti UniFi (standalone)", "/s0", "/s1"),
            CameraBrand("Honeywell", "/VideoInput/1/h264/1", "/VideoInput/1/h264/2"),
            CameraBrand("Trendnet", "/play1.sdp", "/play2.sdp"),
            CameraBrand("Mobotix", "/mobotix.h264"),
            CameraBrand("Bosch", "/?inst=1", "/?inst=2", makers = listOf("Bosch")),
            CameraBrand("Sonoff", "/av_stream/ch0", "/av_stream/ch1"),
            CameraBrand("Wansview", "/live/ch0", "/live/ch1"),
            CameraBrand("Milesight", "/main", "/sub", makers = listOf("Milesight")),
            CameraBrand("Vivotek", "/live.sdp", "/live2.sdp", makers = listOf("Vivotek")),
            CameraBrand("D-Link", "/live1.sdp", "/live2.sdp"),
            CameraBrand("Grandstream", "/0", "/4"),
            CameraBrand("Panasonic", "/MediaInput/h264"),
            CameraBrand("Sony", "/media/video1", "/media/video2", makers = listOf("Sony")),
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

        /**
         * The paths known for [camera], in the order to try them: its model's own, then its
         * maker's. Empty for a camera that doesn't say who made it.
         */
        fun pathsFor(camera: CameraModel, catalog: List<CameraBrand> = all): List<StreamPaths> {
            val makers = catalog.filter { brand -> brand.makers.any { camera.manufacturer.contains(it, ignoreCase = true) } }
            val (models, whole) = makers.partition { it.models.isNotEmpty() }
            val mine = models.filter { brand -> camera.model != null && brand.models.any { sameModel(it, camera.model) } }
            return (mine + whole).map { it.paths }.distinct()
        }

        /** Models as cameras name them, which varies in case, spaces and dashes between firmware. */
        private fun sameModel(a: String, b: String): Boolean = a.modelKey() == b.modelKey()

        private fun String.modelKey(): String = filter(Char::isLetterOrDigit).lowercase()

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
