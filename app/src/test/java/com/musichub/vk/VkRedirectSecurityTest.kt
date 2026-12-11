package com.musichub.vk

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class VkRedirectSecurityTest {
    @Test fun `credentials are not sent to a redirect target`() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 1500
        val followed = AtomicBoolean(false)
        val worker = thread(isDaemon = true) {
            server.accept().use { socket ->
                socket.getInputStream().read(ByteArray(4096))
                socket.getOutputStream().write("HTTP/1.1 307 Temporary Redirect\r\nLocation: http://127.0.0.1:${server.localPort}/redirected\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
            try { server.accept().use { followed.set(true) } } catch (_: SocketTimeoutException) { }
        }
        try {
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/login")
                .post(FormBody.Builder().add("password", "synthetic-password").build()).build()
            vkSafeClient(OkHttpClient()).newCall(request).execute().use { assertEquals(307, it.code) }
            worker.join(3000)
            assertFalse(followed.get())
        } finally { server.close() }
    }
}
