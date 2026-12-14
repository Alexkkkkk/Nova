package com.nova.app.update

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoUpdaterTest {
    @Test
    fun compareVersionsUsesNumericComponents() {
        assertEquals(1, AutoUpdater.compareVersions("0.3.10", "0.3.9"))
        assertEquals(-1, AutoUpdater.compareVersions("1.9.0", "1.10.0"))
    }

    @Test
    fun compareVersionsAcceptsPrefixAndTrailingZeroComponents() {
        assertEquals(0, AutoUpdater.compareVersions("v0.3.4", "0.3.4.0"))
        assertEquals(1, AutoUpdater.compareVersions("V1.0", "0.99.99"))
    }

    @Test(expected = IOException::class)
    fun compareVersionsRejectsMalformedVersions() {
        AutoUpdater.compareVersions("0.3.4-beta.1", "0.3.3")
    }

    @Test
    fun downloadProgressHandlesUnknownAndZeroTotalsAndClampsFraction() {
        assertNull(AutoUpdater.DownloadProgress(12, null).fraction)
        assertNull(AutoUpdater.DownloadProgress(0, 0).fraction)
        assertEquals(0.5f, AutoUpdater.DownloadProgress(50, 100).fraction!!, 0.0001f)
        assertEquals(1.0f, AutoUpdater.DownloadProgress(125, 100).fraction!!, 0.0001f)
    }
}
