package io.github.tiper.vigil.data.media

import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fixtures are made with libjpeg's cjpeg from an image of uniform 8×8 blocks whose brightness is
 * 20 + 40·column + 10·row.
 */
class JpegLumaDecoderTest {
    private fun decode(base64: String) = Base64.decode(base64)

    private val c420 = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoK" +
            "CgoKBggLDAsKDAkKCgr/2wBDAQICAgICAgUDAwUKBwYHCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoK" +
            "CgoKCgoKCgr/wAARCAAgADADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF" +
            "BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVW" +
            "V1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi" +
            "4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAEC" +
            "AxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVm" +
            "Z2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq" +
            "8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8T6+oK8Hr6goA94r6grwevqCgD3ivqCvB6+oKAP5B6+oK8Hr6goA94r6grwevqCgD3ivq" +
            "CvB6+oKAP//Z",
    )

    private val c444 = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoK" +
            "CgoKBggLDAsKDAkKCgr/2wBDAQICAgICAgUDAwUKBwYHCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoK" +
            "CgoKCgoKCgr/wAARCAAgADADAREAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF" +
            "BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVW" +
            "V1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi" +
            "4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAEC" +
            "AxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVm" +
            "Z2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq" +
            "8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8T6APqCgD6goA+oKAPqCgD6goA/kHoA+oKAPqCgD6goA+oKAPqCgD+QegD6goA+oKAPqC" +
            "gD6goA+oKAP5B6APqCgD6goA+oKAPqCgD6goA//Z",
    )

    private val gray = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoK" +
            "CgoKBggLDAsKDAkKCgr/wAALCAAgADABAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF" +
            "BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVW" +
            "V1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi" +
            "4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEBAAA/APxPr6gr6gr6gr6gr6gr+QevqCvqCvqCvqCvqCv5B6+oK+oK+oK+oK+oK/kHr6gr" +
            "6gr6gr6gr6gr/9k=",
    )

    private val restart = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoK" +
            "CgoKBggLDAsKDAkKCgr/2wBDAQICAgICAgUDAwUKBwYHCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoK" +
            "CgoKCgoKCgr/wAARCAAgADADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF" +
            "BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVW" +
            "V1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi" +
            "4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAEC" +
            "AxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVm" +
            "Z2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq" +
            "8vP09fb3+Pn6/90ABAAB/9oADAMBAAIRAxEAPwD8T6+oK8Hr6goA/9Dw+vqCvB6+oKAP/9H7Qr6grwevqCgD/9L8n6+oK8Hr6goA" +
            "/9Pn6+oK8Hr6goA//9T9IK+oK8Hr6goA/9k=",
    )

    private val odd = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoK" +
            "CgoKBggLDAsKDAkKCgr/2wBDAQICAgICAgUDAwUKBwYHCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoK" +
            "CgoKCgoKCgr/wAARCAAeADIDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF" +
            "BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVW" +
            "V1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi" +
            "4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAEC" +
            "AxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVm" +
            "Z2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq" +
            "8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8T6+oK8Hr6goA94r6grwevqCgD3ivqCvB6+oKAPZKKKKAP4o6+oK8Hr6goA94r6grwevq" +
            "CgD3ivqCvB6+oKANSiiigD//2Q==",
    )

    private val progressive = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoK" +
            "CgoKBggLDAsKDAkKCgr/2wBDAQICAgICAgUDAwUKBwYHCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoK" +
            "CgoKCgoKCgr/wgARCAAgADADASIAAhEBAxEB/8QAFwABAQEBAAAAAAAAAAAAAAAABwYICf/EABQBAQAAAAAAAAAAAAAAAAAAAAD/" +
            "2gAMAwEAAhADEAAAAcTqEGoF4oQagXihBqByDUINQLxQg1AvFCDUD//EABQQAQAAAAAAAAAAAAAAAAAAAED/2gAIAQEAAQUCR//E" +
            "ABQRAQAAAAAAAAAAAAAAAAAAACD/2gAIAQMBAT8BX//EABQRAQAAAAAAAAAAAAAAAAAAACD/2gAIAQIBAT8BX//EABQQAQAAAAAA" +
            "AAAAAAAAAAAAAED/2gAIAQEABj8CR//EABQQAQAAAAAAAAAAAAAAAAAAAED/2gAIAQEAAT8hR//aAAwDAQACAAMAAAAQAAAAAA//" +
            "xAAUEQEAAAAAAAAAAAAAAAAAAAAg/9oACAEDAQE/EF//xAAUEQEAAAAAAAAAAAAAAAAAAAAg/9oACAECAQE/EF//xAAUEAEAAAAA" +
            "AAAAAAAAAAAAAABA/9oACAEBAAE/EEf/2Q==",
    )

    private val textured = decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoKCgoK" +
            "BggLDAsKDAkKCgr/2wBDAQICAgICAgUDAwUKBwYHCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoK" +
            "Cgr/wAARCAAgADADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQID" +
            "AAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlq" +
            "c3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3" +
            "+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEI" +
            "FEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImK" +
            "kpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8" +
            "d/DWp7dvz4x74xj8RjG32xt/h2/ufozw1pu3bxjH4Yx+Ixjb7Y2/w7f3PjfhrU9u358Y98Yx+Ixjb7Y2/wAO39z9GeGtN27eMY/DGPxG" +
            "MbfbG3+Hb+5APZPDWp7dvz4x74xj8RjG32xt/h2/ufozw1pu3bxjH4Yx+Ixjb7Y2/wAO39z434a1Pbt+fGPfGMfiMY2+2Nv8O39z9GeG" +
            "tN27eMY/DGPxGMbfbG3+Hb+5APZPDWp7dvz4x74xj8RjG32xt/h2/ufozw1pu3bxjH4Yx+Ixjb7Y2/w7f3PjfhrU9u358Y98Yx+Ixjb7" +
            "Y2/w7f3P0Z4a03bt4xj8MY/EYxt9sbf4dv7kA/lr8Nant2/PjHvjGPxGMbfbG3+Hb+5+jPDWm7dvGMfhjH4jGNvtjb/Dt/c+N+GtT27f" +
            "nxj3xjH4jGNvtjb/AA7f3P0Z4a03bt4xj8MY/EYxt9sbf4dv7kA9k8Nant2/PjHvjGPxGMbfbG3+Hb+5+jPDWm7dvGMfhjH4jGNvtjb/" +
            "AA7f3PjfhrU9u358Y98Yx+Ixjb7Y2/w7f3P0Z4a03bt4xj8MY/EYxt9sbf4dv7kA9k8Nant2/PjHvjGPxGMbfbG3+Hb+5+jPDWm7dvGM" +
            "fhjH4jGNvtjb/Dt/c+N+GtT27fnxj3xjH4jGNvtjb/Dt/c/RnhrTdu3jGPwxj8RjG32xt/h2/uQD/9k=",
    )

    private val decoder = JpegLumaDecoder()

    private fun assertBlocks(jpeg: ByteArray, columns: Int, rows: Int) {
        val frame = assertNotNullFrame(jpeg)
        assertEquals(columns, frame.width)
        assertEquals(rows, frame.height)
        for (y in 0 until rows) for (x in 0 until columns) {
            val expected = minOf(20 + 40 * x + 10 * y, 255)
            val actual = frame.values[y * columns + x]
            assertTrue(abs(expected - actual) <= 3, "block ($x, $y): expected ~$expected, got $actual")
        }
    }

    private fun assertNotNullFrame(jpeg: ByteArray) = decoder.decode(jpeg) ?: error("Couldn't decode")

    @Test
    fun decodesChromaSubsampled420() = assertBlocks(c420, 6, 4)

    @Test
    fun decodesFullChroma444() = assertBlocks(c444, 6, 4)

    @Test
    fun decodesGreyscale() = assertBlocks(gray, 6, 4)

    @Test
    fun followsRestartMarkers() = assertBlocks(restart, 6, 4)

    @Test
    fun cropsBlocksPastTheImageEdge() = assertBlocks(odd, 7, 4)

    @Test
    fun aPictureTooBigForAnyCameraIsLeftOut() {
        // 65535×65535 would take a grid of 270 MB, all of it over padding the file doesn't have.
        val huge = c420.copyOf()
        val frame = (0 until huge.size - 1).first { huge[it] == 0xFF.toByte() && huge[it + 1] == 0xC0.toByte() }
        for (at in frame + 5..frame + 8) huge[at] = 0xFF.toByte() // height, then width, two bytes each
        assertNull(decoder.decode(huge))
    }

    @Test
    fun aPictureWithSamplingNoJpegUsesIsLeftOut() {
        // Each component's sampling is 1 to 4 each way, and an MCU holds at most 10 blocks: more
        // lets a big picture take hundreds of millions of blocks, and none at all divides by zero.
        for (sampling in listOf(intArrayOf(0x55, 0x11, 0x11), intArrayOf(0x44, 0x11, 0x11), intArrayOf(0, 0, 0))) {
            val bad = c420.copyOf()
            val frame = (0 until bad.size - 1).first { bad[it] == 0xFF.toByte() && bad[it + 1] == 0xC0.toByte() }
            // After the marker, length, precision, size and count: id, sampling and table for each.
            sampling.forEachIndexed { i, value -> bad[frame + 11 + 3 * i] = value.toByte() }
            assertNull(decoder.decode(bad), "sampling ${sampling.joinToString { it.toString(16) }}")
        }
    }

    @Test
    fun readsPastBlocksWithDetail() {
        // Detail that averages out over each block, coded with long and short codes alike.
        val frame = assertNotNullFrame(textured)
        assertEquals(6 to 4, frame.width to frame.height)
        for (y in 0 until 4) for (x in 0 until 6) {
            val expected = 30 + 35 * x + 10 * y
            assertTrue(abs(expected - frame.values[y * 6 + x]) <= 3, "block ($x, $y): expected ~$expected, got ${frame.values[y * 6 + x]}")
        }
    }

    @Test
    fun readsCodesLongerThanTheLookahead() = assertBlocks(longCodes(restartInterval = 0), 6, 4)

    @Test
    fun readsLongCodesUpToEachRestartMarker() {
        // Every block, and every fifth: the lookahead runs into a marker mid-row and at a row's end.
        assertBlocks(longCodes(restartInterval = 1), 6, 4)
        assertBlocks(longCodes(restartInterval = 5), 6, 4)
    }

    /**
     * A greyscale baseline JPEG of the test image whose every Huffman code is longer than the
     * decoder's 9-bit lookahead (12 bits for DC, 10 for AC), so none of them can be looked up whole.
     */
    private fun longCodes(restartInterval: Int): ByteArray {
        val out = ArrayList<Byte>()
        fun bytes(vararg values: Int) = values.forEach { out += it.toByte() }
        fun segment(marker: Int, body: List<Int>) {
            bytes(0xFF, marker, (body.size + 2) shr 8, (body.size + 2) and 0xFF)
            body.forEach { bytes(it) }
        }
        bytes(0xFF, 0xD8)
        segment(0xDB, listOf(0x00) + List(64) { 1 })
        segment(0xC0, listOf(8, 0, 32, 0, 48, 1, 1, 0x11, 0))
        // DC: categories 0 to 11, all 12 bits long. AC: only the end of block, 10 bits long.
        segment(0xC4, listOf(0x00) + List(16) { if (it == 11) 12 else 0 } + (0..11).toList())
        segment(0xC4, listOf(0x10) + List(16) { if (it == 9) 1 else 0 } + listOf(0x00))
        if (restartInterval > 0) segment(0xDD, listOf(restartInterval shr 8, restartInterval and 0xFF))
        segment(0xDA, listOf(1, 1, 0x00, 0, 63, 0))

        var buffer = 0L
        var count = 0
        fun put(value: Int, length: Int) {
            buffer = (buffer shl length) or (value.toLong() and ((1L shl length) - 1))
            count += length
            while (count >= 8) {
                val byte = ((buffer ushr (count - 8)) and 0xFF).toInt()
                bytes(byte)
                if (byte == 0xFF) bytes(0x00)
                count -= 8
            }
        }
        fun pad() {
            if (count > 0) put((1 shl (8 - count)) - 1, 8 - count)
        }
        var prediction = 0
        var restarts = 0
        for (block in 0 until 24) {
            if (restartInterval > 0 && block > 0 && block % restartInterval == 0) {
                pad()
                bytes(0xFF, 0xD0 + restarts++ % 8)
                prediction = 0
            }
            val dc = 8 * (minOf(20 + 40 * (block % 6) + 10 * (block / 6), 255) - 128)
            val diff = dc - prediction
            prediction = dc
            val category = if (diff == 0) 0 else 32 - abs(diff).countLeadingZeroBits()
            put(category, 12)
            if (category > 0) put(if (diff < 0) diff + (1 shl category) - 1 else diff, category)
            put(0, 10)
        }
        pad()
        bytes(0xFF, 0xD9)
        return out.toByteArray()
    }

    @Test
    fun rejectsWhatItCantRead() {
        assertNull(decoder.decode(progressive))
        assertNull(decoder.decode(byteArrayOf(1, 2, 3)))
        assertNull(decoder.decode(c420.copyOf(c420.size / 2)))
    }
}
