package app.featherlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun countedUrlSendsOnlyVersionBetaAndroidAndKind() {
        assertEquals("https://featherlauncher.com/api/releases?v=1.8&beta=0&sdk=30&auto=1",
            Updates.countedUrl("https://featherlauncher.com", "1.8", 30, true))
        assertEquals("http://10.0.2.2:8787/api/releases?v=1.9+beta+212&beta=1&sdk=35&auto=0",
            Updates.countedUrl("http://10.0.2.2:8787", "1.9 beta 212", 35, false))
    }

    @Test fun versionsCompareNumberByNumber() {
        assertTrue(Updates.isNewer("1.10", "1.9"))
        assertFalse(Updates.isNewer("1.8 beta 200", "1.8"))
    }
}
