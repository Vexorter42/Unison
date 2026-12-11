package com.musichub.vk

import okhttp3.OkHttpClient

/** VK authentication and API requests carry credentials, so never follow redirects. */
internal fun vkSafeClient(base: OkHttpClient): OkHttpClient =
    base.newBuilder().followRedirects(false).followSslRedirects(false).build()
