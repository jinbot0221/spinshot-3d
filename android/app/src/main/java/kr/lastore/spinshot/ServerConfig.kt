package kr.lastore.spinshot

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 서버 접속 설정: 주소는 일반 저장, 직원 인증 토큰은 Android Keystore AES-GCM으로 암호화. */
class ServerConfig(context: Context) {
    private val preferences = context.getSharedPreferences("spinshot_secure", Context.MODE_PRIVATE)
    private val keyAlias = "LASTORE_SPINSHOT_API_TOKEN"

    fun url() = preferences.getString("base_url", "")!!.trimEnd('/')

    fun saveUrl(raw: String) {
        val value = raw.trim().trimEnd('/')
        val uri = java.net.URI(value)
        val allowed = uri.scheme == "https" ||
            (BuildConfig.DEBUG && uri.scheme == "http" && uri.host in setOf("127.0.0.1", "10.0.2.2"))
        // Quick Tunnel URL은 포트/추가 경로가 없는 HTTPS 루트 주소입니다.
        // 개발용 에뮬레이터만 로컬 HTTP 포트(8000/8006)를 허용합니다.
        val portAllowed = if (uri.scheme == "https") uri.port in setOf(-1, 443)
            else BuildConfig.DEBUG && uri.scheme == "http" && uri.port in setOf(-1, 8000, 8006)
        require(allowed && portAllowed && uri.host != null && uri.userInfo == null
                && uri.query == null && uri.fragment == null
                && (uri.path.isNullOrEmpty() || uri.path == "/")) {
            "포트·경로 없는 HTTPS 주소를 입력해 주세요 (예: https://xxxxx.trycloudflare.com). Debug 에뮬레이터 HTTP 예외"
        }
        preferences.edit().putString("base_url", value).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return gen.generateKey()
    }

    fun saveToken(token: String) {
        require(token.length >= 24) { "서버 인증 토큰을 24자 이상 입력하세요" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        preferences.edit().putString("encrypted_token", Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
    }

    fun token(): String {
        val saved = preferences.getString("encrypted_token", null) ?: return ""
        return try {
            val payload = Base64.decode(saved, Base64.DEFAULT)
            if (payload.size < 28) return ""
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
            String(cipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }

    fun ready() = url().isNotBlank() && token().length >= 24
}
