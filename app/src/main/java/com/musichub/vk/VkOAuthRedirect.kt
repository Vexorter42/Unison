package com.musichub.vk

import java.net.URI
import java.net.URLDecoder

/** Only accept the OAuth token from VK's exact HTTPS callback, never from arbitrary pages. */
internal fun vkOAuthToken(url: String): String? = runCatching {
    val uri = URI(url)
    if (!uri.scheme.equals("https", true) || !uri.host.equals("oauth.vk.com", true) ||
        uri.userInfo != null || (uri.port != -1 && uri.port != 443) || uri.path != "/blank.html") return null
    val value = uri.rawFragment?.split('&')?.firstOrNull { it.startsWith("access_token=") }
        ?.substringAfter('=')?.takeIf { it.isNotBlank() } ?: return null
    URLDecoder.decode(value.replace("+", "%2B"), "UTF-8").takeIf { it.isNotBlank() }
}.getOrNull()
