package ar.com.flowupdater.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Filas reales de APKMirror (31/12/2026). */
class VarianteTest {
    private val v115arm64 = "4.115.2 BUNDLE 4 S 905150002 December 29, 2026 GMT-0300 arm64-v8a Android 10+ 320dpi"
    private val v115arm32 = "4.115.2 BUNDLE 4 S 905150002 December 29, 2026 GMT-0300 armeabi-v7a Android 12L+ 320dpi"
    private val v114 = "4.114.4 BUNDLE 5 S 905140004 December 11, 2026 GMT-0300 arm64-v8a + armeabi-v7a Android 8.1+ 320dpi"

    private val box32 = listOf("armeabi-v7a", "armeabi")
    private val arm64 = listOf("arm64-v8a", "armeabi-v7a", "armeabi")

    @Test fun androidMinimo() {
        assertEquals(29, ApkMirrorClient.minSdkOf(v115arm64))
        assertEquals(32, ApkMirrorClient.minSdkOf(v115arm32))
        assertEquals(27, ApkMirrorClient.minSdkOf(v114))
        assertEquals(26, ApkMirrorClient.minSdkOf("x86 Android 8.0+ nodpi"))
    }

    @Test fun boxDe32BitsConAndroid9() {
        assertEquals(-1, ApkMirrorClient.score(v115arm64, box32, 28))
        assertEquals(-1, ApkMirrorClient.score(v115arm32, box32, 28))
        assertTrue(ApkMirrorClient.score(v114, box32, 28) > 0)
    }

    @Test fun fireTvDe64BitsConAndroid9() {
        assertEquals(-1, ApkMirrorClient.score(v115arm64, arm64, 28))
        assertTrue(ApkMirrorClient.score(v114, arm64, 28) > 0)
    }

    @Test fun arm64ConAndroid11EligeLaDe64() {
        val s64 = ApkMirrorClient.score(v115arm64, arm64, 30)
        val s32 = ApkMirrorClient.score(v115arm32, arm64, 30)
        assertTrue(s64 > 0)
        assertEquals(-1, s32)
    }

    @Test fun arm64ConAndroid13PrefiereLaDe64() {
        assertTrue(ApkMirrorClient.score(v115arm64, arm64, 33) > ApkMirrorClient.score(v115arm32, arm64, 33))
    }

    @Test fun box32ConAndroid12L() {
        assertEquals(-1, ApkMirrorClient.score(v115arm64, box32, 32))
        assertTrue(ApkMirrorClient.score(v115arm32, box32, 32) > 0)
    }

    @Test fun emuladorX86NoBajaArm() {
        assertEquals(-1, ApkMirrorClient.score(v114, listOf("x86_64", "x86"), 28))
    }
}
