package com.musichub.vk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VkOAuthRedirectTest {
    @Test fun acceptsOnlyVkHttpsCallback() {
        assertEquals("abc+123", vkOAuthToken("https://oauth.vk.com/blank.html#access_token=abc%2B123&expires_in=0"))
        assertNull(vkOAuthToken("https://oauth.vk.com.evil.example/blank.html#access_token=secret"))
        assertNull(vkOAuthToken("http://oauth.vk.com/blank.html#access_token=secret"))
        assertNull(vkOAuthToken("https://oauth.vk.com/other#access_token=secret"))
        assertNull(vkOAuthToken("https://oauth.vk.com/blank.html#error=access_denied"))
    }
}
