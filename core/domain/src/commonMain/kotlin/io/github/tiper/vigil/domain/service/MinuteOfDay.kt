package io.github.tiper.vigil.domain.service

/** The time on this device's clock, in minutes since midnight. */
fun interface MinuteOfDay {
    fun now(): Int
}
