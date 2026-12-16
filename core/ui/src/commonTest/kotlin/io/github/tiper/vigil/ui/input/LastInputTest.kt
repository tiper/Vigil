package io.github.tiper.vigil.ui.input

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LastInputTest {
    @Test
    fun aPhonesOwnButtonsAreNoRemote() {
        for (key in listOf(Key.Back, Key.VolumeUp, Key.VolumeDown, Key.Backspace, Key.Enter)) assertFalse(key.movesFocus, "$key")
    }

    @Test
    fun aRemoteIsKnownByItsArrows() {
        for (key in listOf(Key.DirectionUp, Key.DirectionLeft, Key.DirectionCenter, Key.Tab)) assertTrue(key.movesFocus, "$key")
    }
}
