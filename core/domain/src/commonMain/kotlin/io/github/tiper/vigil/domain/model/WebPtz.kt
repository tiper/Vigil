package io.github.tiper.vigil.domain.model

/** Pan, tilt and zoom through a camera's own web interface, for cameras without ONVIF. */
data class WebPtz(
    val brand: WebPtzBrand,
    /** Where the camera's web interface is, such as `http://192.168.1.20`. */
    val url: String,
)

/** The web interfaces Vigil knows how to turn a camera through. */
enum class WebPtzBrand(
    /** Where the brand's web interface usually is. */
    val port: Int = 80,
) {
    /** ISAPI: Hikvision, Annke, HiLook and other Hikvision-made cameras. */
    Hikvision,

    /** Dahua's CGI API: Dahua, Amcrest, Lorex and Imou. */
    Dahua,

    /** Reolink's JSON API. */
    Reolink,

    /** VAPIX. */
    Axis,

    /** The HD models' CGI API. */
    Foscam(port = 88),

    /** `decoder_control.cgi`: older Foscam cameras and the many clones of them (Wanscam, Tenvis, Apexis…). */
    FoscamLegacy,
}
