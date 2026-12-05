package io.github.tiper.vigil.rtsp.server

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A setting viewers that signed in read with `GET_PARAMETER` and change with `SET_PARAMETER`,
 * one `name: value` a line in the body, such as `light: on`.
 *
 * @param values what it can be set to, at first.
 * @param whenAlone what it goes back to once the last viewer leaves, if anything: a light isn't
 * left on for nobody.
 * @param onSet runs as a viewer sets it, before the viewer hears back, for what depends on it to
 * be ready when the viewer asks again: a lens's light, say, which the viewer asks about at once.
 */
class RtspParameter(
    val name: String,
    values: Set<String>,
    initial: String,
    internal val whenAlone: String? = null,
    internal val onSet: (String) -> Unit = {},
) {
    init {
        require(initial in values && (whenAlone == null || whenAlone in values))
    }

    /** What it can be set to now, which the device may change, as when what it offers depends on another. */
    val values = MutableStateFlow(values)

    /** What it is now, which the device changes too. */
    val value = MutableStateFlow(initial)

    /** Whether viewers are offered it right now; one that isn't is as good as unknown. */
    val offered = MutableStateFlow(true)
}
