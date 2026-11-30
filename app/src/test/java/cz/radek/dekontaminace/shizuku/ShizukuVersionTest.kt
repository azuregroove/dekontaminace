package cz.radek.dekontaminace.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuVersionTest {

    @Test
    fun autostartFrom13_6() {
        assertTrue(ShizukuVersion.supportsAutostart("13.6.0.r1234.abcdef"))
        assertTrue(ShizukuVersion.supportsAutostart("13.10.1"))
        assertTrue(ShizukuVersion.supportsAutostart("14.0.0"))
        assertFalse(ShizukuVersion.supportsAutostart("13.5.4.r1049.0e53409"))
        assertFalse(ShizukuVersion.supportsAutostart("12.9"))
        assertFalse(ShizukuVersion.supportsAutostart(null))
        assertFalse(ShizukuVersion.supportsAutostart("neznámá"))
    }

    @Test
    fun shortVersionDropsBuildSuffix() {
        assertEquals("13.6.0", ShizukuVersion.short("13.6.0.r1234.abcdef"))
        assertEquals("13.5.4", ShizukuVersion.short("13.5.4"))
        assertEquals("beta", ShizukuVersion.short("beta"))
        assertNull(ShizukuVersion.short(null))
    }
}
