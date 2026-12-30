package local.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun `only copies of this version or older are removed`() {
        assertTrue(isOld("MyuOnly-1.23.apk", "1.23"))
        assertTrue(isOld("MyuOnly-1.9.apk", "1.23"))
        assertTrue(isOld("MyuOnly-1.22 (1).apk", "1.23"))
        assertFalse(isOld("MyuOnly-1.24.apk", "1.23"))
        assertFalse(isOld("MyuOnly-notes.apk", "1.23"))
        assertFalse(isOld("Other-1.0.apk", "1.23"))
    }
}
