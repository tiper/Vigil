package io.github.tiper.vigil.ui.motion

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ThumbnailMemoryTest {
    private val memory = ThumbnailMemory(capacity = 2)

    private fun thumbnail() = ImageBitmap(10, 10)

    @Test
    fun keepsEachSizeOfAnEventApart() {
        val small = thumbnail()
        memory["a", 100] = small
        assertSame(small, memory["a", 100])
        assertNull(memory["a", 200])
    }

    @Test
    fun forgetsTheLongestUnseenWhenFull() {
        memory["a", 100] = thumbnail()
        memory["b", 100] = thumbnail()
        // Seen again, so b is now the oldest.
        memory["a", 100]
        memory["c", 100] = thumbnail()
        assertNotNull(memory["a", 100])
        assertNull(memory["b", 100])
        assertNotNull(memory["c", 100])
    }

    @Test
    fun countsAThumbnailPutAgainOnce() {
        repeat(5) { memory["a", 100] = thumbnail() }
        memory["b", 100] = thumbnail()
        assertNotNull(memory["a", 100])
        assertNotNull(memory["b", 100])
    }
}
