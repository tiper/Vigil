package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFRelease
import platform.VideoToolbox.VTDecompressionSessionCreate
import platform.VideoToolbox.VTDecompressionSessionDecodeFrameWithOutputHandler
import platform.VideoToolbox.VTDecompressionSessionInvalidate
import platform.VideoToolbox.VTDecompressionSessionRefVar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A 64×64 H.265 keyframe from libx265, decoded the way the camera view sets VideoToolbox up. */
@OptIn(ExperimentalForeignApi::class, ExperimentalStdlibApi::class)
class HevcDecodingTest {
    private val vps = "40010c01ffff0408000003009e0800000300001e959809".hexToByteArray()
    private val sps = "4201010408000003009e0800000300001e90041020b2cacd24995e02dc080800100000030010000003001080".hexToByteArray()
    private val pps = "4401c172860c4224".hexToByteArray()
    private val keyframe = (
        "2801af13803af0085fffe738acff9ccd248d9ff5147fc26afaabe6278a1567adce7c19d1eb339473facf0fed3dabb4c450851749ff25d8" +
            "4f6305acb869d0015455f888d14b8eaf172870f463336707860ff2de6726f0fa8ecf4caeb4d4cc4c094aead44126fce40cbf9e4d999499" +
            "cf0402ee5c76d107a9e81089d4c9d3fda3d515673cc7fbd4971104d11f83f1c621cddde04d57384d623d0ee6358df968de09aab6cea4a5" +
            "a1f067f9015a3cc48eb5b932c0027c3050ebd2e904f4cffd953de85b2ac4ebcbf8a1a7b7cade7315d25b9285af3cf3da53adb0d7c3e1ad" +
            "0b8391fb9512a094a90fb84d8376a0c70eb403f8809d43179cfb7dbebaa9e58ca19079f661500f51e5daf423ab66cdb8d8d7391202b24a" +
            "e31af5591468ca6bec6e94aaeaaf5342ca3d6a7018f44f67fba7ffdfdf23d8408f699a4e5c81b6e0d355e943e5ba91f8e5301efd7be5e5" +
            "cf3af816e4c28d9870a780ae532587f0f94db29f7bd05233abce08c13bbd14012280850f0b7ffbc3febe485e0c1bd0c69f60956e6c7cff" +
            "60acaa11708244578e488983ee0ee80a3fdb740ac80bddfd7d371f2b9e08c5569913a80271b50d2dee4ce6d5d840a0a155c9db5a697454" +
            "0ad922d87724d96dd40a6d073edcdd6663fd2be88d1cb5ca4e9b9c6779851df14ea7efed98db2cf0497d40a017c90d5000040f418ec5da" +
            "0243bf900d6c1fa0b2311310e6bd98c9fa6fbcda318d69675a5ee8e237d5739efd2a4008830402124e20f523bb5fde443c9d06c5d1e5a9" +
            "1bfd9dfe71be2e6bf72a5586c2a25a1e316147077952bbebab82f06646466e3b444b914d94f9ce404cfbec0dc5a9cfd8f3d513510dc87d" +
            "451918f7699b6ea21e1f1705663ac16e203409b0831aaae53f9b7c7c89d7d31cf4a47f653dd3924f3b79b89d9e6a2ff252cc8cfff14262" +
            "03c6ea4ca131719fcaab2e129ab85cc66048a3e8abfdb6cf3f026a7da5d469dc56162876ad755f3c1084e44c6f8b0f52439f6864030b46" +
            "4c5510c0285a05514e716636ddf47e1f1fb4b618895895538b075bd0253094455eb463e5973f6b1a0af94340780c5d5cc27fffd5df2eed" +
            "157e656f2eac8a0cc562302bf17830e1e4a437c7c56925db127f45c312adc4413e7fe27f3c35d43b7acb6726e489e7a879e1e0dfcfcfaa" +
            "d4568b278d77cc7b7b6791564ec08a87d895b32f069f09c268e2d503e093eaa3374b768d86e3544a6fc7276266873ac12ca6241abe03f5" +
            "f416bcd1db03ba5637ebd55f4fc268fe4f034a54f18f2713e495049c83650fb84d78e5946d6629ce3a8bfd0dd636bc30978460b417de7f" +
            "f82eedd298a2fd64f68de795974e07a059617fc1aae0c8427f7fc521b4085ce1a4d5c77c826552c3"
        ).hexToByteArray()

    @Test
    fun decodesAnH265Keyframe() {
        val format = assertNotNull(VideoFormat.create(VideoCodec.H265, listOf(vps, sps, pps)))
        val frame = VideoFrame(listOf(vps, sps, pps, keyframe), 0, isKeyframe = true, VideoCodec.H265)
        val sample = assertNotNull(sampleBuffer(frame, format))
        memScoped {
            val session = alloc<VTDecompressionSessionRefVar>()
            assertEquals(0, VTDecompressionSessionCreate(null, format.description, null, null, null, session.ptr))
            var decoded = false
            var status = -1
            // Without the asynchronous flag, the handler runs before the call returns.
            val result = VTDecompressionSessionDecodeFrameWithOutputHandler(session.value, sample, 0u, null) { frameStatus, _, image, _, _ ->
                status = frameStatus
                decoded = image != null
            }
            assertEquals(0, result)
            assertEquals(0, status)
            assertTrue(decoded)
            VTDecompressionSessionInvalidate(session.value)
            CFRelease(session.value)
        }
        CFRelease(sample)
        format.release()
    }
}
