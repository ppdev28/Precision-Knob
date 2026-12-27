package com.precisevolumedial.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {
    @Test fun comparesNumerically() {
        assertTrue(isNewerVersion("1.1.1", "1.1.0"))
        assertTrue(isNewerVersion("1.10.0", "1.9.9"))
        assertTrue(isNewerVersion("v2.0", "1.9.9"))
    }

    @Test fun sameOrOlderIsNotNewer() {
        assertFalse(isNewerVersion("1.1.0", "1.1.0"))
        assertFalse(isNewerVersion("1.1", "1.1.0"))
        assertFalse(isNewerVersion("1.0.9", "1.1.0"))
    }

    @Test fun unknownFormatsAreIgnored() {
        assertFalse(isNewerVersion("nightly", "1.1.0"))
        assertFalse(isNewerVersion("2.0.0-beta", "1.1.0"))
        assertFalse(isNewerVersion("", "1.1.0"))
    }
}
