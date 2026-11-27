package com.example.data.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class DomainDnsCheckResult(
    val domainName: String,
    val availabilityStatus: String,
    val dnsVerified: Boolean,
    val hasARecord: Boolean,
    val hasCnameOrTxtMatch: Boolean,
    val detailsMessage: String
)

data class PaymentWebhookVerificationResult(
    val verified: Boolean,
    val status: String,
    val message: String
)

data class ExtractedFilePayload(
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val textContent: String?,
    val pdfBytes: ByteArray?,
    val bitmap: Bitmap?
)

class NetworkAdapters {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /**
     * Real DNS-over-HTTPS verification via Google Public DNS (dns.google/resolve).
     * Never returns fake/random availability.
     */
    suspend fun checkDomainDnsAndAvailability(
        domain: String,
        expectedCname: String,
        expectedTxt: String
    ): Result<DomainDnsCheckResult> = withContext(Dispatchers.IO) {
        try {
            val clean = domain.trim().lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore("/")
            if (!clean.matches(Regex("^[a-z0-9][a-z0-9\\-\\.]{1,115}\\.[a-z]{2,12}$"))) {
                return@withContext Result.failure(IllegalArgumentException("صيغة الدومين غير صالحة (مثال: mybrand.com)"))
            }

            val aReq = Request.Builder()
                .url("https://dns.google/resolve?name=$clean&type=A")
                .get()
                .build()
            val nsReq = Request.Builder()
                .url("https://dns.google/resolve?name=$clean&type=NS")
                .get()
                .build()
            val txtReq = Request.Builder()
                .url("https://dns.google/resolve?name=$clean&type=TXT")
                .get()
                .build()

            val aJson = httpClient.newCall(aReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("فشل فحص DNS (HTTP ${resp.code})")
                JSONObject(resp.body?.string() ?: "{}")
            }
            val nsJson = httpClient.newCall(nsReq).execute().use { resp ->
                if (!resp.isSuccessful) JSONObject("{}") else JSONObject(resp.body?.string() ?: "{}")
            }
            val txtJson = httpClient.newCall(txtReq).execute().use { resp ->
                if (!resp.isSuccessful) JSONObject("{}") else JSONObject(resp.body?.string() ?: "{}")
            }

            val aStatus = aJson.optInt("Status", -1)
            val nsHasAnswers = nsJson.has("Answer") && nsJson.getJSONArray("Answer").length() > 0
            val aHasAnswers = aJson.has("Answer") && aJson.getJSONArray("Answer").length() > 0

            val answerStrings = mutableListOf<String>()
            if (aHasAnswers) {
                val arr = aJson.getJSONArray("Answer")
                for (i in 0 until arr.length()) {
                    answerStrings.add(arr.getJSONObject(i).optString("data"))
                }
            }
            if (txtJson.has("Answer")) {
                val arr = txtJson.getJSONArray("Answer")
                for (i in 0 until arr.length()) {
                    answerStrings.add(arr.getJSONObject(i).optString("data"))
                }
            }

            val hasCnameOrTxt = answerStrings.any {
                it.contains(expectedCname, ignoreCase = true) ||
                    (expectedTxt.isNotBlank() && it.contains(expectedTxt, ignoreCase = true))
            }

            val availability = when {
                hasCnameOrTxt -> "DNS_ACTIVE"
                aStatus == 3 && !nsHasAnswers -> "AVAILABLE"
                aHasAnswers || nsHasAnswers -> "REGISTERED"
                else -> "UNKNOWN"
            }

            val msg = when (availability) {
                "AVAILABLE" -> "النطاق يظهر غير مسجل في DNS (NXDOMAIN) — يتطلب ربط Registrar API للشراء الفعلي."
                "DNS_ACTIVE" -> "تم التحقق من سجلات DNS بنجاح والدومين موجه للمنصة."
                "REGISTERED" -> "النطاق مسجل حالياً في DNS. إذا كنت تملكه، أضف سجل CNAME/TXT ثم أعد الفحص."
                else -> "حالة DNS غير حاسمة (Status=$aStatus)."
            }

            Result.success(
                DomainDnsCheckResult(
                    domainName = clean,
                    availabilityStatus = availability,
                    dnsVerified = hasCnameOrTxt,
                    hasARecord = aHasAnswers,
                    hasCnameOrTxtMatch = hasCnameOrTxt,
                    detailsMessage = msg
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Real Backend/Webhook payment verification call.
     * Never reports verified=true unless the configured backend webhook confirms payment.
     */
    suspend fun verifyPaymentViaWebhook(
        webhookVerifyUrl: String,
        checkoutSessionId: String,
        userId: String,
        planId: String
    ): PaymentWebhookVerificationResult = withContext(Dispatchers.IO) {
        if (webhookVerifyUrl.isBlank() || !webhookVerifyUrl.startsWith("https://")) {
            return@withContext PaymentWebhookVerificationResult(
                verified = false,
                status = "PENDING_VERIFICATION",
                message = "لم يتم ربط عنوان Webhook للتحقق من الدفع في إعدادات الإدارة (paymentWebhookVerifyUrl). لا يمكن تأكيد الدفع بدون تحقق الخادم."
            )
        }

        return@withContext try {
            val payload = JSONObject().apply {
                put("checkoutSessionId", checkoutSessionId)
                put("userId", userId)
                put("planId", planId)
            }
            val request = Request.Builder()
                .url(webhookVerifyUrl)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@use PaymentWebhookVerificationResult(
                        verified = false,
                        status = "PENDING_VERIFICATION",
                        message = "فشل التحقق من الخادم (HTTP ${response.code})."
                    )
                }
                val json = JSONObject(rawBody.ifBlank { "{}" })
                val isVerified = json.optBoolean("verified", false)
                PaymentWebhookVerificationResult(
                    verified = isVerified,
                    status = if (isVerified) "VERIFIED" else "PENDING_VERIFICATION",
                    message = json.optString(
                        "message",
                        if (isVerified) "تم التحقق من الدفع عبر Webhook بنجاح." else "الدفعة قيد الانتظار لدى بوابة الدفع."
                    )
                )
            }
        } catch (e: Exception) {
            PaymentWebhookVerificationResult(
                verified = false,
                status = "PENDING_VERIFICATION",
                message = "تعذر الاتصال بخادم التحقق: ${e.localizedMessage ?: "خطأ شبكة"}"
            )
        }
    }

    /**
     * Extracts real content from PDF, Word (.docx XML), TXT, CSV, Code files, and Images via SAF/Photo Picker URI.
     */
    suspend fun extractFileContent(context: Context, uri: Uri): Result<ExtractedFilePayload> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            var fileName = "document"
            var sizeBytes = 0L

            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex >= 0) fileName = cursor.getString(nameIndex) ?: fileName
                    if (sizeIndex >= 0) sizeBytes = cursor.getLong(sizeIndex)
                }
            }

            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(IllegalStateException("تعذر قراءة الملف المحدد"))

            if (bytes.size > 18 * 1024 * 1024) {
                return@withContext Result.failure(IllegalArgumentException("حجم الملف يتجاوز 18 ميجابايت المسموح بها للتحليل المباشر"))
            }

            val lowerName = fileName.lowercase()
            return@withContext when {
                mimeType.startsWith("image/") || lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".webp") -> {
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    Result.success(ExtractedFilePayload(fileName, mimeType, bytes.size.toLong(), null, null, bmp))
                }
                mimeType == "application/pdf" || lowerName.endsWith(".pdf") -> {
                    Result.success(ExtractedFilePayload(fileName, "application/pdf", bytes.size.toLong(), null, bytes, null))
                }
                lowerName.endsWith(".docx") || mimeType.contains("wordprocessingml") -> {
                    val extractedDocx = extractDocxPlainText(bytes)
                    Result.success(ExtractedFilePayload(fileName, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes.size.toLong(), extractedDocx, null, null))
                }
                else -> {
                    val text = bytes.toString(Charsets.UTF_8)
                    Result.success(ExtractedFilePayload(fileName, mimeType, bytes.size.toLong(), text.take(60_000), null, null))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractDocxPlainText(bytes: ByteArray): String {
        val sb = StringBuilder()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    val clean = xml
                        .replace(Regex("</w:p>"), "\n")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("[ \\t]+"), " ")
                        .trim()
                    sb.append(clean)
                    break
                }
                entry = zis.nextEntry
            }
        }
        return sb.toString().ifBlank { "لم يتم العثور على نص قابل للقراءة داخل ملف Word." }
    }
}
