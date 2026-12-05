package io.github.tiper.vigil.domain.model

/**
 * How to turn a camera's picture the right way up, for cameras mounted sideways or upside down:
 * rotate it clockwise by [rotation], then mirror it left to right if [mirrored].
 */
data class PictureOrientation(val rotation: Rotation = Rotation.None, val mirrored: Boolean = false) {
    /** Whether width and height swap, i.e. a portrait picture from a landscape camera. */
    val isSideways: Boolean get() = rotation == Rotation.Quarter || rotation == Rotation.ThreeQuarters
}

enum class Rotation(val degrees: Int) {
    None(0),
    Quarter(90),
    Half(180),
    ThreeQuarters(270),
    ;

    /** A quarter further clockwise, back round to [None] after [ThreeQuarters]. */
    val clockwise: Rotation get() = entries[(ordinal + 1) % entries.size]
}
