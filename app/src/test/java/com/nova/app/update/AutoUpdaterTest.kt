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
    fun diskSpacePreflightRequiresOnlyNewApkAndReserveWhenNoOldApkExists() {
        assertEquals(
            1_104_857_600L,
            AutoUpdater.requiredDownloadSpaceBytes(1_000_000_000L, 0L)
        )
    }

    @Test
    fun diskSpacePreflightAccountsForThePreviousApkUntilReplacementIsVerified() {
        assertEquals(
            2_004_857_600L,
            AutoUpdater.requiredDownloadSpaceBytes(1_000_000_000L, 900_000_000L)
        )
    }

    @Test
    fun diskSpacePreflightSkipsUnknownAssetSizeUntilHttpResponse() {
        assertNull(AutoUpdater.requiredDownloadSpaceBytes(null, 0L))
    }

    @Test
    fun diskSpacePreflightSaturatesInsteadOfOverflowing() {
        assertEquals(
            Long.MAX_VALUE,
            AutoUpdater.requiredDownloadSpaceBytes(Long.MAX_VALUE, 1L)
        )
    }

    @Test
    fun downloadProgressHandlesUnknownAndZeroTotalsAndClampsFraction() {
        assertNull(AutoUpdater.DownloadProgress(12, null).fraction)
        assertNull(AutoUpdater.DownloadProgress(0, 0).fraction)
        assertEquals(0.5f, AutoUpdater.DownloadProgress(50, 100).fraction!!, 0.0001f)
        assertEquals(1.0f, AutoUpdater.DownloadProgress(125, 100).fraction!!, 0.0001f)
    }

    @Test
    fun parsesGitHubSha256AssetDigest() {
        val digest = "aB".repeat(32)

        assertEquals(digest.lowercase(), AutoUpdater.parseGitHubSha256Digest("sha256:$digest"))
    }

    @Test(expected = IOException::class)
    fun rejectsMissingOrMalformedGitHubDigest() {
        AutoUpdater.parseGitHubSha256Digest("sha256:not-a-hash")
    }

    @Test
    fun parsesChecksumSidecarOnlyForExpectedApk() {
        val digest = "cD".repeat(32)

        assertEquals(
            digest.lowercase(),
            AutoUpdater.parseSha256Checksum("$digest  Nova-1.2.3.apk\n", "Nova-1.2.3.apk")
        )
    }

    @Test(expected = IOException::class)
    fun rejectsChecksumSidecarForDifferentApk() {
        AutoUpdater.parseSha256Checksum("${"12".repeat(32)}  other.apk\n", "Nova-1.2.3.apk")
    }
}
