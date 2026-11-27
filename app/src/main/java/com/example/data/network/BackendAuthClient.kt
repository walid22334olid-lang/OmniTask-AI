package com.example.data.network

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.model.SubscriptionStatus
import com.example.data.model.UserProfile
import com.example.data.model.UserRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class JwtClaims(
    val sub: String,
    val email: String,
    val role: UserRole,
    val planId: String,
    val subscriptionStatus: SubscriptionStatus,
    val expEpochSec: Long
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        expEpochSec <= nowEpochSec
}

data class JwtSessionState(
    val connected: Boolean = false,
    val backendUrl: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val claims: JwtClaims? = null,
    val lastError: String? = null
)

sealed interface EntitlementDecision {
    data class Allowed(
        val effectiveRole: UserRole,
        val subscriptionStatus: SubscriptionStatus,
        val serverAuthorized: Boolean
    ) : EntitlementDecision

    data class Denied(
        val reason: String,
        val status: SubscriptionStatus
    ) : EntitlementDecision
}

object JwtTokenParser {
    fun parseClaimsOrNull(jwt: String): JwtClaims? {
        return try {
            val parts = jwt.trim().split(".")
            if (parts.size != 3) return null
            val payloadBytes = Base64.decode(
                parts[1],
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            val json = JSONObject(String(payloadBytes, Charsets.UTF_8))
            val sub = json.optString("sub")
            val exp = json.optLong("exp", 0L)
            if (sub.isBlank() || exp <= 0L) return null
            JwtClaims(
                sub = sub,
                email = json.optString("email"),
                role = UserRole.safeFrom(json.optString("role")),
                planId = json.optString("planId", "free"),
                subscriptionStatus = SubscriptionStatus.safeFrom(json.optString("subscriptionStatus")),
                expEpochSec = exp
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Subscription & Stripe Webhook Gate enforced before executing ANY AI task.
 */
object SubscriptionEntitlementGate {
    fun evaluatePreAiExecution(
        profile: UserProfile?,
        requiredCredits: Long,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): EntitlementDecision {
        if (profile == null) {
            return EntitlementDecision.Denied(
                reason = "يجب تحميل ملف المستخدم والتحقق من الصلاحية قبل تنفيذ مهام الذكاء الاصطناعي.",
                status = SubscriptionStatus.UNPAID
            )
        }

        val role = UserRole.safeFrom(profile.role)
        val status = SubscriptionStatus.safeFrom(profile.subscriptionStatus)
        val plan = profile.planId.lowercase()

        // Paid plans (starter, pro, business) require webhook-verified ACTIVE/TRIALING status and non-expired period
        if (plan != "free") {
            val activePaid = (status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.TRIALING) &&
                (profile.subscriptionPeriodEndEpochSec == 0L || profile.subscriptionPeriodEndEpochSec > nowEpochSec)

            if (!activePaid) {
                return EntitlementDecision.Denied(
                    reason = "اشتراك الخطة المدفوعة غير مفعل حالياً (${status.labelAr}). يرجى إتمام التحقق عبر Stripe Webhook قبل تنفيذ مهمة AI.",
                    status = status
                )
            }
        } else if (
            status == SubscriptionStatus.PAST_DUE ||
            status == SubscriptionStatus.UNPAID ||
            status == SubscriptionStatus.CANCELED ||
            status == SubscriptionStatus.PENDING_WEBHOOK
        ) {
            return EntitlementDecision.Denied(
                reason = "حالة الدفع الحالية (${status.labelAr}) تمنع تنفيذ مهام الذكاء الاصطناعي حتى تسوية الاشتراك.",
                status = status
            )
        }

        if (profile.creditsBalance < requiredCredits) {
            return EntitlementDecision.Denied(
                reason = "رصيد الـ Credits غير كافٍ (المتاح: ${profile.creditsBalance}، المطلوب: $requiredCredits).",
                status = status
            )
        }

        return EntitlementDecision.Allowed(
            effectiveRole = role,
            subscriptionStatus = status,
            serverAuthorized = false
        )
    }
}

/**
 * Encrypts JWT tokens at rest using Android KeyStore AES-256-GCM before persisting locally.
 */
class SecureJwtSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("enjaz_jwt_vault", Context.MODE_PRIVATE)
    private val keyAlias = "enjaz_jwt_aes_key_v1"

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = ks.getKey(keyAlias, null) as? SecretKey
            if (existing != null) return existing

            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            gen.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    fun saveSession(backendUrl: String, accessToken: String, refreshToken: String) {
        val rawJson = JSONObject().apply {
            put("backendUrl", backendUrl)
            put("accessToken", accessToken)
            put("refreshToken", refreshToken)
        }.toString()

        val key = getOrCreateKey()
        if (key == null) {
            // In-memory fallback only if AndroidKeyStore is unavailable (e.g., JVM unit tests)
            inMemoryFallback = JwtSessionState(
                connected = accessToken.isNotBlank(),
                backendUrl = backendUrl,
                accessToken = accessToken,
                refreshToken = refreshToken,
                claims = JwtTokenParser.parseClaimsOrNull(accessToken)
            )
            return
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(rawJson.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit()
            .putString("iv", ivB64)
            .putString("ciphertext", dataB64)
            .apply()
    }

    fun loadSession(): JwtSessionState {
        val key = getOrCreateKey() ?: return inMemoryFallback
        val ivB64 = prefs.getString("iv", null) ?: return JwtSessionState()
        val dataB64 = prefs.getString("ciphertext", null) ?: return JwtSessionState()
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP))
            )
            val plain = cipher.doFinal(Base64.decode(dataB64, Base64.NO_WRAP))
            val json = JSONObject(String(plain, Charsets.UTF_8))
            val access = json.optString("accessToken")
            val refresh = json.optString("refreshToken")
            val url = json.optString("backendUrl")
            JwtSessionState(
                connected = access.isNotBlank(),
                backendUrl = url,
                accessToken = access,
                refreshToken = refresh,
                claims = JwtTokenParser.parseClaimsOrNull(access)
            )
        } catch (_: Exception) {
            clearSession()
            JwtSessionState()
        }
    }

    fun clearSession() {
        inMemoryFallback = JwtSessionState()
        prefs.edit().clear().apply()
    }

    companion object {
        private var inMemoryFallback: JwtSessionState = JwtSessionState()
    }
}

/**
 * OkHttp client communicating with the Argon2id + JWT + Stripe Webhook Backend API.
 */
class BackendAuthClient {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun authenticate(
        backendBaseUrl: String,
        isRegister: Boolean,
        email: String,
        password: String,
        displayName: String
    ): Result<JwtSessionState> = withContext(Dispatchers.IO) {
        val cleanBase = backendBaseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("https://") && !cleanBase.startsWith("http://10.0.2.2")) {
            return@withContext Result.failure(IllegalArgumentException("رابط خادم JWT غير صالح. يجب أن يبدأ بـ https://"))
        }
        try {
            val endpoint = if (isRegister) "$cleanBase/api/auth/register" else "$cleanBase/api/auth/login"
            val payload = JSONObject().apply {
                put("email", email.trim())
                put("password", password)
                if (isRegister) put("displayName", displayName.trim())
            }
            val req = Request.Builder()
                .url(endpoint)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw.ifBlank { "{}" })
                if (!resp.isSuccessful) {
                    return@use Result.failure(IllegalStateException(json.optString("error", "فشل المصادقة (HTTP ${resp.code})")))
                }
                val access = json.optString("accessToken")
                val refresh = json.optString("refreshToken")
                val claims = JwtTokenParser.parseClaimsOrNull(access)
                    ?: return@use Result.failure(IllegalStateException("رمز JWT المستلم غير صالح"))
                Result.success(
                    JwtSessionState(
                        connected = true,
                        backendUrl = cleanBase,
                        accessToken = access,
                        refreshToken = refresh,
                        claims = claims
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshSession(session: JwtSessionState): Result<JwtSessionState> = withContext(Dispatchers.IO) {
        if (session.backendUrl.isBlank() || session.refreshToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("لا توجد جلسة تحديث صالحة"))
        }
        try {
            val req = Request.Builder()
                .url("${session.backendUrl.trimEnd('/')}/api/auth/refresh")
                .post(
                    JSONObject().put("refreshToken", session.refreshToken)
                        .toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType())
                )
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw.ifBlank { "{}" })
                if (!resp.isSuccessful) {
                    return@use Result.failure(IllegalStateException(json.optString("error", "فشل تجديد الجلسة (HTTP ${resp.code})")))
                }
                val access = json.optString("accessToken")
                val refresh = json.optString("refreshToken")
                Result.success(
                    session.copy(
                        connected = true,
                        accessToken = access,
                        refreshToken = refresh,
                        claims = JwtTokenParser.parseClaimsOrNull(access),
                        lastError = null
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun authorizeAiExecutionWithBackend(
        session: JwtSessionState,
        requiredCredits: Long,
        taskType: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!session.connected || session.backendUrl.isBlank() || session.accessToken.isBlank()) {
            return@withContext Result.success(false)
        }
        try {
            val payload = JSONObject().apply {
                put("requiredCredits", requiredCredits)
                put("taskType", taskType)
            }
            val req = Request.Builder()
                .url("${session.backendUrl.trimEnd('/')}/api/ai/authorize")
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw.ifBlank { "{}" })
                if (!resp.isSuccessful) {
                    val err = json.optString("error", "تم رفض المهمة من خادم التحقق (HTTP ${resp.code})")
                    return@use Result.failure(IllegalStateException(err))
                }
                Result.success(json.optBoolean("authorized", false))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createStripeCheckoutSession(
        session: JwtSessionState,
        planId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!session.connected || session.backendUrl.isBlank() || session.accessToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("لا توجد جلسة JWT نشطة"))
        }
        try {
            val payload = JSONObject().put("planId", planId)
            val req = Request.Builder()
                .url("${session.backendUrl.trimEnd('/')}/api/payments/create-checkout-session")
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw.ifBlank { "{}" })
                if (!resp.isSuccessful) {
                    return@use Result.failure(
                        IllegalStateException(json.optString("error", "تعذر إنشاء جلسة الدفع (HTTP ${resp.code})"))
                    )
                }
                val checkoutUrl = json.optString("checkoutUrl")
                if (!checkoutUrl.startsWith("https://")) {
                    return@use Result.failure(IllegalStateException("رابط الدفع المستلم غير صالح"))
                }
                Result.success(checkoutUrl)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun publishSiteToBackend(
        session: JwtSessionState,
        websiteId: String,
        slug: String,
        name: String,
        htmlContent: String,
        seoTitle: String,
        seoDescription: String,
        sitemapXml: String,
        robotsTxt: String,
        publicUrl: String,
        version: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!session.connected || session.backendUrl.isBlank() || session.accessToken.isBlank()) {
            return@withContext Result.success(Unit)
        }
        try {
            val payload = JSONObject().apply {
                put("websiteId", websiteId)
                put("slug", slug)
                put("name", name)
                put("htmlContent", htmlContent)
                put("seoTitle", seoTitle)
                put("seoDescription", seoDescription)
                put("sitemapXml", sitemapXml)
                put("robotsTxt", robotsTxt)
                put("publicUrl", publicUrl)
                put("version", version)
            }
            val req = Request.Builder()
                .url("${session.backendUrl.trimEnd('/')}/api/sites/publish")
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                    return@use Result.failure(IllegalStateException(json.optString("error", "فشل نشر الموقع على الخادم")))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun unpublishSiteFromBackend(
        session: JwtSessionState,
        slug: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!session.connected || session.backendUrl.isBlank() || session.accessToken.isBlank()) {
            return@withContext Result.success(Unit)
        }
        try {
            val req = Request.Builder()
                .url("${session.backendUrl.trimEnd('/')}/api/sites/$slug")
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .delete()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                    return@use Result.failure(IllegalStateException(json.optString("error", "فشل إلغاء النشر على الخادم")))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
