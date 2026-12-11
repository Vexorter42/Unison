package com.musichub.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioSeedTest {
    @Test fun `results attach only while the original seed is still the sole track`() {
        assertTrue(canAttachRadioSeed("vk:1", "vk:1", 1, true))
        assertFalse(canAttachRadioSeed("vk:1", "vk:2", 1, true))
        assertFalse(canAttachRadioSeed("vk:1", "vk:1", 2, true))
        assertFalse(canAttachRadioSeed("vk:1", "vk:1", 1, false))
    }
}
