package com.musichub.ui.screens

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.musichub.App
import com.musichub.BuildConfig
import com.musichub.vk.VkModernAuth
import com.musichub.vk.VkModernNeedsCode
import com.musichub.vk.VkModernBrowserChallenge
import com.musichub.vk.VkModernAuthException
import com.musichub.vk.VkException
import com.musichub.vk.VkChallengeActivity
import com.musichub.vk.VkPendingLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun VkModernLogin(onDone: () -> Unit, onBack: () -> Unit) {
    val graph = App.graph
    val auth = remember { VkModernAuth(graph.router.callFactory, BuildConfig.VK_TEST_CLIENT_SECRET) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<VkPendingLogin?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var challengeAnonymous by remember { mutableStateOf<String?>(null) }
    var challengeResult by remember { mutableStateOf<String?>(null) }
    var methods by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedMethod by remember { mutableStateOf<String?>(null) }
    var loadingMethods by remember { mutableStateOf(false) }
    var codeSent by remember { mutableStateOf(false) }
    val challengeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val token = result.data?.getStringExtra(VkChallengeActivity.EXTRA_SUCCESS)
        if (result.resultCode == Activity.RESULT_OK && !token.isNullOrBlank()) challengeResult = token
        else status = "Проверка ВК не завершена"
    }

    fun submit(successToken: String? = null) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                val current = pending
                if (current == null) {
                    pending = withContext(Dispatchers.IO) {
                        if (successToken != null && challengeAnonymous != null) auth.resumeChallenge(challengeAnonymous!!, login.trim(), successToken)
                        else auth.begin(login.trim())
                    }
                    challengeAnonymous = null
                } else if (current.requiresCode) {
                    pending = withContext(Dispatchers.IO) { auth.verifyCode(current, code.trim(), requireNotNull(selectedMethod)) }
                    code = ""
                } else {
                    val session = withContext(Dispatchers.IO) { auth.finish(current, login.trim(), password, successToken) }
                    password = ""
                    val (id, name) = graph.vk.profile(session.token, modern = true)
                    check(id == session.userId) { "ВК вернул другой аккаунт" }
                    val encrypted = graph.vkTokenVault.encrypt(session.token)
                    // This isolated build must prove VK playback, not a fallback from another service.
                    graph.settings.update { it.copy(vkToken = encrypted, vkUserId = id, vkName = name, vkModern = true, fallbackToOthers = false) }
                    onDone()
                }
            } catch (e: VkModernBrowserChallenge) {
                challengeAnonymous = e.anonymousToken
                challengeLauncher.launch(Intent(context, VkChallengeActivity::class.java).putExtra(VkChallengeActivity.EXTRA_URL, e.url))
            } catch (e: VkModernNeedsCode) {
                pending = pending?.copy(sid = e.sid, requiresCode = true, verificationMethod = null, hasOtherMethods = true)
                status = null
            } catch (e: Exception) {
                status = when (e) {
                    is VkModernAuthException -> e.message ?: "Не удалось выполнить вход"
                    is VkException -> "Не удалось проверить профиль ВК (код ${e.code})"
                    is IllegalArgumentException -> "Проверьте заполнение полей входа"
                    else -> "Не удалось выполнить вход. Проверьте подключение и повторите попытку."
                }
            } finally { busy = false }
        }
    }

    LaunchedEffect(challengeResult) {
        challengeResult?.let { token -> challengeResult = null; submit(token) }
    }

    LaunchedEffect(pending?.sid, pending?.requiresCode) {
        val current = pending?.takeIf { it.requiresCode } ?: return@LaunchedEffect
        loadingMethods = true
        codeSent = false
        val suggested = current.verificationMethod?.takeIf { it in VkModernAuth.VERIFICATION_METHODS }
        val available = if (current.hasOtherMethods || suggested == null) {
            try { withContext(Dispatchers.IO) { auth.verificationMethods(current) } }
            catch (_: java.io.IOException) { emptyList() }
        } else emptyList()
        methods = (listOfNotNull(suggested) + available).distinct()
        selectedMethod = suggested ?: methods.firstOrNull()
        if (methods.isEmpty()) status = "ВК не сообщил доступный способ подтверждения. Попробуйте войти снова."
        loadingMethods = false
    }

    fun sendCode() {
        val current = pending ?: return
        val method = selectedMethod ?: return
        busy = true
        status = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { auth.sendCode(current, method) }
                codeSent = true
                status = "Запрос отправлен. Проверьте выбранный способ подтверждения."
            } catch (e: VkModernAuthException) { status = e.message ?: "Не удалось запросить код" }
            catch (_: java.io.IOException) { status = "Не удалось связаться с ВК" }
            finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Вход ВК — тест")
        Text("Это неофициальный вход. Логин, пароль и код вводятся в Unison и отправляются непосредственно VK; пароль не сохраняется.")
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (pending == null) OutlinedTextField(login, { login = it }, label = { Text("Телефон или почта") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        else if (pending?.requiresCode == true) {
            Text("Выберите способ подтверждения, который доступен для вашего аккаунта.")
            if (loadingMethods) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                methods.forEach { method ->
                    FilterChip(selected = selectedMethod == method, onClick = { selectedMethod = method; codeSent = false; code = "" }, label = { Text(vkVerificationLabel(method)) }, enabled = !busy)
                }
            }
            if (selectedMethod in setOf("sms", "email", "push", "callreset")) {
                OutlinedButton(onClick = ::sendCode, enabled = !busy && !codeSent) { Text(if (codeSent) "Код запрошен" else "Запросить код") }
            } else if (selectedMethod == "codegen") Text("Введите код из приложения-аутентификатора; SMS не отправляется.")
            OutlinedTextField(code, { code = it }, label = { Text("Код подтверждения") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        }
        else OutlinedTextField(password, { password = it }, label = { Text("Пароль ВК") }, visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(), singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
            trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Скрыть пароль" else "Показать пароль") } })
        status?.let { Text(it) }
        Button(onClick = { submit() }, enabled = !busy && !loadingMethods && (pending?.requiresCode != true || (selectedMethod != null && (selectedMethod !in setOf("sms", "email", "push", "callreset") || codeSent)))) { Text(if (pending == null) "Продолжить" else if (pending?.requiresCode == true) "Подтвердить" else "Войти") }
        OutlinedButton(onClick = onBack, enabled = !busy) { Text("Назад") }
    }
}

internal fun vkVerificationLabel(method: String): String = when (method) {
    "sms" -> "SMS"; "email" -> "Почта"; "push" -> "Уведомление"; "callreset" -> "Звонок"; "reserve_code" -> "Резервный код"; "codegen" -> "Аутентификатор"; else -> method
}
