package com.musichub.vk

import com.musichub.util.long
import com.musichub.util.arr
import com.musichub.util.bool
import com.musichub.util.obj
import com.musichub.util.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.Request
import java.io.IOException
import java.util.UUID

internal open class VkModernAuthException(message: String) : IOException(message)
internal class VkModernNeedsCode(val sid: String) : VkModernAuthException("ВК запросил код подтверждения")
internal class VkModernBrowserChallenge(val url: String, val anonymousToken: String? = null) : VkModernAuthException("ВК запросил проверку в браузере")
internal data class VkLoginChallenge(val sid: String, val requiresCode: Boolean, val verificationMethod: String?, val hasOtherMethods: Boolean)
internal data class VkPendingLogin(val anonymousToken: String, val sid: String, val requiresCode: Boolean, val verificationMethod: String? = null, val hasOtherMethods: Boolean = false) {
    override fun toString(): String = "VkPendingLogin(requiresCode=$requiresCode)"
}
internal data class VkModernSession(val token: String, val userId: Long) {
    override fun toString(): String = "VkModernSession(userId=$userId)"
}

internal fun isTrustedVkChallenge(url: String): Boolean = runCatching {
    val uri = java.net.URI(url)
    val host = uri.host?.lowercase() ?: return false
    uri.scheme.equals("https", true) && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
        (host == "vk.com" || host.endsWith(".vk.com"))
}.getOrDefault(false)

internal fun vkRequestSignature(path: String, query: String, secret: String): String =
    java.security.MessageDigest.getInstance("MD5").digest("$path?$query$secret".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

/** Expose only a small, known set of protocol error identifiers, never the server's raw response. */
internal fun vkAuthErrorMessage(path: String, errorName: String?, errorCode: Long?): String {
    val stage = when (path.substringBefore('?')) {
        "oauth/get_anonym_token" -> "подготовка сессии"
        "method/account.registerDevice" -> "регистрация устройства"
        "method/auth.validateAccount" -> "проверка аккаунта"
        "method/ecosystem.checkOtp" -> "подтверждение кода"
        "method/ecosystem.getVerificationMethods" -> "способы подтверждения"
        "method/ecosystem.sendOtpSms", "method/ecosystem.sendOtpEmail", "method/ecosystem.sendOtpPush", "method/ecosystem.sendOtpCallReset" -> "отправка кода"
        "oauth/token" -> "проверка пароля"
        "method/auth.refreshToken" -> "получение сессии"
        else -> "вход"
    }
    val safeName = errorName?.takeIf { it in setOf("invalid_grant", "invalid_client", "invalid_request", "need_validation", "need_captcha", "access_denied", "invalid_token", "rate_limit", "server_error") }
    val detail = listOfNotNull(safeName, errorCode?.toString()?.let { "код $it" }).joinToString(", ")
    return "ВК отклонил вход: $stage" + if (detail.isEmpty()) "" else " ($detail)"
}

internal fun vkLoginChallenge(root: JsonObject): VkLoginChallenge {
    val response = root["response"].obj() ?: throw VkModernAuthException("ВК не принял запрос входа")
    val sid = response.str("sid")?.takeIf { it.isNotBlank() } ?: throw VkModernAuthException("ВК не вернул данные для входа")
    val nextStep = response["next_step"].obj()
    val method = nextStep?.str("verification_method")
    val nextStepPresent = response["next_step"]?.let { it !is JsonNull } ?: false
    return VkLoginChallenge(sid, nextStepPresent && method != "password", method, nextStep?.bool("has_another_verification_methods") ?: false)
}

/** Experimental mobile-client authentication. Passwords and confirmation codes are never stored. */
internal class VkModernAuth(private val http: Call.Factory, private val clientSecret: String, private val baseUrl: String = "https://api.vk.com/") {
    private val deviceId = UUID.randomUUID().toString().replace("-", "")

    private fun post(path: String, values: Map<String, String>, screen: String): JsonObject {
        val body = FormBody.Builder().apply { values.forEach { (key, value) -> add(key, value) } }.build()
        val req = Request.Builder().url(baseUrl + path)
            .header("User-Agent", AUTH_USER_AGENT)
            .header("X-VK-Android-Client", "new")
            .header("X-Screen", screen)
            .post(body).build()
        return http.newCall(req).execute().use { response ->
            val root = runCatching { Json.parseToJsonElement(response.body?.string().orEmpty()).obj() }.getOrNull()
                ?: throw VkModernAuthException("ВК вернул некорректный ответ")
            val err = root["error"].obj()
            if (err != null || root.str("error") != null) {
                if (root.str("error") == "need_validation") {
                    root.str("validation_sid")?.let { throw VkModernNeedsCode(it) }
                }
                val code = err?.long("error_code")
                val redirect = err?.str("redirect_uri") ?: root.str("redirect_uri")
                if (redirect != null) {
                    if (!isTrustedVkChallenge(redirect)) throw VkModernAuthException("ВК вернул неподдерживаемый адрес проверки")
                    throw VkModernBrowserChallenge(redirect)
                }
                throw VkModernAuthException(vkAuthErrorMessage(path, root.str("error"), code))
            }
            if (!response.isSuccessful) throw VkModernAuthException("ВК ответил с ошибкой ${response.code}")
            root
        }
    }

    private fun common() = mapOf("device_id" to deviceId, "api_id" to CLIENT_ID, "https" to "1", "lang" to "ru", "v" to VERSION)

    fun begin(login: String): VkPendingLogin {
        require(login.isNotBlank()) { "Введите телефон или почту" }
        if (clientSecret.isBlank()) throw VkModernAuthException("Для тестового входа не настроены параметры VK")
        val anonymous = post("oauth/get_anonym_token", common() + mapOf("client_id" to CLIENT_ID, "client_secret" to clientSecret), "nowhere")
            .str("token") ?: throw VkModernAuthException("ВК не выдал временную сессию")
        post("method/account.registerDevice", common() + mapOf(
            "access_token" to anonymous, "system_version" to "16", "token" to "none", "device_model" to "Android",
            "app_version" to "40891", "type" to "4", "pushes_granted" to "0", "push_provider" to "fcm",
            "has_google_services" to "1", "companion_apps" to "vk_client", "app_id" to CLIENT_ID,
        ), "auth_start_with_phone")
        return validateAccount(anonymous, login, null)
    }

    fun resumeChallenge(anonymous: String, login: String, successToken: String): VkPendingLogin =
        validateAccount(anonymous, login, successToken)

    private fun validateAccount(anonymous: String, login: String, successToken: String?): VkPendingLogin {
        val suffix = successToken?.let { "?success_token=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val response = try { post("method/auth.validateAccount$suffix", common() + mapOf(
            "access_token" to anonymous, "login" to login, "supported_ways" to "push,email,sms,callreset,password,reserve_code,codegen,passkey",
            "force_password" to "0", "sak_version" to "1.123", "flow_type" to "auth_without_password",
        ), "auth_start_with_phone") } catch (e: VkModernBrowserChallenge) { throw VkModernBrowserChallenge(e.url, anonymous) }
        val challenge = vkLoginChallenge(response)
        return VkPendingLogin(anonymous, challenge.sid, challenge.requiresCode, challenge.verificationMethod, challenge.hasOtherMethods)
    }

    fun verificationMethods(pending: VkPendingLogin): List<String> {
        val result = post("method/ecosystem.getVerificationMethods", common() + mapOf(
            "sid" to pending.sid, "client_id" to CLIENT_ID, "anonymous_token" to pending.anonymousToken, "access_token" to pending.anonymousToken,
        ), "auth")
        return result["response"].obj()?.get("methods").arr().mapNotNull { it.obj()?.str("name") }
            .filter { it in VERIFICATION_METHODS }.distinct()
    }

    fun sendCode(pending: VkPendingLogin, method: String) {
        val suffix = when (method) { "sms" -> "Sms"; "email" -> "Email"; "push" -> "Push"; "callreset" -> "CallReset"; else -> null }
            ?: throw VkModernAuthException("Для этого способа отправка кода не требуется")
        post("method/ecosystem.sendOtp$suffix", common() + mapOf(
            "sid" to pending.sid, "client_id" to CLIENT_ID, "anonymous_token" to pending.anonymousToken, "access_token" to pending.anonymousToken,
        ), "auth")
    }

    fun verifyCode(pending: VkPendingLogin, code: String, method: String = pending.verificationMethod ?: "codegen"): VkPendingLogin {
        require(code.isNotBlank()) { "Введите код подтверждения" }
        require(method in VERIFICATION_METHODS) { "Выберите доступный способ подтверждения" }
        val result = post("method/ecosystem.checkOtp", common() + mapOf(
            "sid" to pending.sid, "code" to code, "verification_method" to method, "access_token" to pending.anonymousToken,
            "anonymous_token" to pending.anonymousToken, "client_id" to CLIENT_ID,
        ), "auth")
        val sid = result["response"].obj()?.str("sid") ?: throw VkModernAuthException("Не удалось подтвердить код")
        return pending.copy(sid = sid, requiresCode = false)
    }

    fun finish(pending: VkPendingLogin, login: String, password: String, successToken: String? = null): VkModernSession {
        require(login.isNotBlank() && password.isNotEmpty()) { "Введите логин и пароль" }
        val suffix = successToken?.let { "?success_token=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val response = post("oauth/token$suffix", common() + mapOf(
            "libverify_support" to "1", "scope" to "audio,offline", "sid" to pending.sid, "grant_type" to "phone_confirmation_sid",
            "password" to password, "username" to login, "anonymous_token" to pending.anonymousToken,
            "client_secret" to clientSecret, "device_trusted_hash_supported" to "1", "2fa_supported" to "1",
            "supported_ways" to "push,email", "sak_version" to "1.123", "flow_type" to "tg_flow",
        ), "auth_password")
        val userId = response.long("user_id") ?: throw VkModernAuthException("ВК не вернул идентификатор пользователя")
        val token = response.str("access_token") ?: throw VkModernAuthException("ВК не выдал токен")
        val refreshed = post("method/auth.refreshToken", mapOf("lang" to "ru", "access_token" to token, "device_id" to deviceId, "v" to VERSION), "auth_password")
            .get("response").obj()?.str("token") ?: throw VkModernAuthException("ВК не обновил сессию")
        return VkModernSession(refreshed, userId)
    }

    companion object {
        const val CLIENT_ID = "2274003"
        const val VERSION = "8.143"
        val VERIFICATION_METHODS = setOf("codegen", "sms", "email", "push", "callreset", "reserve_code")
        const val AUTH_USER_AGENT = "VKAndroidApp/8.143-40891 (Android 16; SDK 36; arm64-v8a; Android; ru)"
        const val USER_AGENT = "VKAndroidApp/4.13.1-1206 (Android 4.4.3; SDK 19; armeabi; ; ru)"
    }
}
