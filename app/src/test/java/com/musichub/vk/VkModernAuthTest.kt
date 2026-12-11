package com.musichub.vk

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.FormBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import java.net.ServerSocket
import java.net.InetAddress
import java.net.URLDecoder
import java.io.DataInputStream
import kotlin.concurrent.thread

class VkModernAuthTest {
    @Test fun errorMessagesExposeOnlyKnownIdentifiers() {
        assertEquals("ВК отклонил вход: проверка пароля (invalid_grant)", vkAuthErrorMessage("oauth/token?success_token=private", "invalid_grant", null))
        assertEquals("ВК отклонил вход: проверка пароля (код 5)", vkAuthErrorMessage("oauth/token", "sensitive-account-data", 5))
    }
    @Test fun signsTheEncodedQueryWithoutChangingItsBytes() {
        assertEquals("09d7ab9dfa4ba66bf0a6e679c436f554", vkRequestSignature("/method/audio.search", "v=8.143&access_token=test&device_id=abc&q=rock%20%26%20roll", "example"))
    }
    @Test fun challengeMustBeVkHttpsOrigin() {
        assertTrue(isTrustedVkChallenge("https://id.vk.com/challenge"))
        assertFalse(isTrustedVkChallenge("https://vk.com.evil.example/challenge"))
        assertFalse(isTrustedVkChallenge("http://vk.com/challenge"))
        assertFalse(isTrustedVkChallenge("https://user@vk.com/challenge"))
    }
    @Test fun parsesLoginChallenge() {
        val result = vkLoginChallenge(Json.parseToJsonElement("""{"response":{"sid":"abc","next_step":{"verification_method":"codegen"}}}""").jsonObject)
        assertEquals("abc", result.sid)
        assertEquals(true, result.requiresCode)
        assertEquals("codegen", result.verificationMethod)
    }

    @Test fun distinguishesPasswordFromSentCodes() {
        val password = vkLoginChallenge(Json.parseToJsonElement("""{"response":{"sid":"abc","next_step":{"verification_method":"password"}}}""").jsonObject)
        assertFalse(password.requiresCode)
        val noNextStep = vkLoginChallenge(Json.parseToJsonElement("""{"response":{"sid":"abc","next_step":null}}""").jsonObject)
        assertFalse(noNextStep.requiresCode)
        val sms = vkLoginChallenge(Json.parseToJsonElement("""{"response":{"sid":"abc","next_step":{"verification_method":"sms"}}}""").jsonObject)
        assertTrue(sms.requiresCode)
        assertEquals("sms", sms.verificationMethod)
    }

    @Test fun rejectsMissingOrErrorResponse() {
        assertThrows(VkModernAuthException::class.java) { vkLoginChallenge(Json.parseToJsonElement("""{"error":{"error_code":5}}""").jsonObject) }
        assertThrows(VkModernAuthException::class.java) { vkLoginChallenge(Json.parseToJsonElement("""{"response":{}}""").jsonObject) }
    }

    @Test fun resumesLoginAfterUserCompletesVkChallenge() {
        val requests = mutableListOf<Request>()
        val factory = Call.Factory { request -> object : Call {
            override fun request() = request
            override fun execute(): Response {
                requests += request
                val json = when (request.url.encodedPath) {
                    "/oauth/get_anonym_token" -> """{"token":"temporary"}"""
                    "/method/account.registerDevice" -> """{"response":1}"""
                    "/method/auth.validateAccount" -> if (request.url.queryParameter("success_token") == null)
                        """{"error":{"redirect_uri":"https://id.vk.com/check"}}"""
                    else """{"response":{"sid":"verified"}}"""
                    else -> error("unexpected path")
                }
                return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(json.toResponseBody()).build()
            }
            override fun enqueue(responseCallback: Callback) = error("not used")
            override fun cancel() = Unit
            override fun isExecuted() = false
            override fun isCanceled() = false
            override fun timeout(): Timeout = Timeout.NONE
            public override fun clone(): Call = this
        } }
        val auth = VkModernAuth(factory, "test-secret")
        val challenge = assertThrows(VkModernBrowserChallenge::class.java) { auth.begin("example@example.org") }
        assertEquals("https://id.vk.com/check", challenge.url)
        val pending = auth.resumeChallenge(challenge.anonymousToken!!, "example@example.org", "accepted")
        assertEquals("verified", pending.sid)
        assertEquals("accepted", requests.last().url.queryParameter("success_token"))
    }

    @Test fun sendsAndChecksOnlyTheSelectedConfirmationMethod() {
        val requests = mutableListOf<Request>()
        val factory = Call.Factory { request -> object : Call {
            override fun request() = request
            override fun execute(): Response {
                requests += request
                val json = when (request.url.encodedPath) {
                    "/method/ecosystem.getVerificationMethods" -> """{"response":{"methods":[{"name":"sms"},{"name":"codegen"},{"name":"password"}]}}"""
                    "/method/ecosystem.sendOtpSms" -> """{"response":{"status":"ok"}}"""
                    "/method/ecosystem.checkOtp" -> """{"response":{"sid":"verified"}}"""
                    else -> error("unexpected path")
                }
                return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(json.toResponseBody()).build()
            }
            override fun enqueue(responseCallback: Callback) = error("not used")
            override fun cancel() = Unit
            override fun isExecuted() = false
            override fun isCanceled() = false
            override fun timeout(): Timeout = Timeout.NONE
            public override fun clone(): Call = this
        } }
        val auth = VkModernAuth(factory, "test-secret")
        val pending = VkPendingLogin("temporary", "challenge", true, "sms", true)
        assertEquals(listOf("sms", "codegen"), auth.verificationMethods(pending))
        auth.sendCode(pending, "sms")
        assertEquals("verified", auth.verifyCode(pending, "123456", "sms").sid)
        val body = requests.last().body as FormBody
        val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
        assertEquals("sms", fields["verification_method"])
        assertEquals("123456", fields["code"])
        assertEquals(listOf("/method/ecosystem.getVerificationMethods", "/method/ecosystem.sendOtpSms", "/method/ecosystem.checkOtp"), requests.map { it.url.encodedPath })
    }

    @Test fun authenticatesThroughExpectedStagesAndUsesOneDeviceId() {
        val requests = mutableListOf<Pair<String, Map<String, String>>>()
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
          repeat(6) {
            server.accept().use { socket ->
            val input = DataInputStream(socket.getInputStream().buffered())
            fun line(): String {
                val chars = StringBuilder()
                while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) chars.append(c.toChar()) }
                return chars.toString()
            }
            val path = line().split(' ')[1]
            var size = 0
            while (true) { val header = line(); if (header.isEmpty()) break; if (header.startsWith("Content-Length:", true)) size = header.substringAfter(':').trim().toInt() }
            val bytes = ByteArray(size).also { input.readFully(it) }
            val fields = bytes.toString(Charsets.UTF_8).split('&').associate { entry ->
                val parts = entry.split('=', limit = 2)
                URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts.getOrElse(1) { "" }, "UTF-8")
            }
            requests += path to fields
            val body = when (path) {
                "/oauth/get_anonym_token" -> """{"token":"temporary"}"""
                "/method/account.registerDevice" -> """{"response":1}"""
                "/method/auth.validateAccount" -> """{"response":{"sid":"challenge","next_step":{"verification_method":"codegen"}}}"""
                "/method/ecosystem.checkOtp" -> """{"response":{"sid":"verified"}}"""
                "/oauth/token" -> """{"user_id":42,"access_token":"first"}"""
                "/method/auth.refreshToken" -> """{"response":{"token":"final"}}"""
                else -> "{}"
            }.toByteArray()
            socket.getOutputStream().use { output ->
                output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                output.write(body)
            }
            }
          }
        }
        try {
            val auth = VkModernAuth(OkHttpClient(), "test-client-secret", "http://127.0.0.1:${server.localPort}/")
            val pending = auth.begin("example@example.org")
            val confirmed = auth.verifyCode(pending, "123456")
            val session = auth.finish(confirmed, "example@example.org", "test-password")
            assertEquals(42L, session.userId)
            assertEquals("final", session.token)
            assertEquals(6, requests.size)
            assertEquals(1, requests.mapNotNull { it.second["device_id"] }.distinct().size)
            assertEquals("verified", requests[4].second["sid"])
            assertEquals("audio,offline", requests[4].second["scope"])
            assertEquals("test-password", requests[4].second["password"])
        } finally { server.close(); worker.join(1000) }
    }
}
