package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AgentToolType(val labelAr: String, val credits: Int) {
    WEBSITE("بناء موقع متكامل", 15),
    STORE("إنشاء متجر إلكتروني", 18),
    IMAGE("توليد وتعديل الصور", 10),
    WRITING("كتابة ومحتوى SEO", 5),
    CODING("برمجة وتطوير أدوات", 10),
    FILE_ANALYSIS("تحليل ملفات ومستندات", 8),
    SEO("تحسين محركات البحث SEO", 6),
    RESEARCH("بحث وتحليل معمق", 6),
    GENERAL("مهمة ذكية عامة", 5);

    companion object {
        fun safeFrom(raw: String?): AgentToolType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: GENERAL
    }
}

enum class TaskStatus(val labelAr: String) {
    PLANNING("جاري التخطيط"),
    EXECUTING("قيد التنفيذ"),
    REVIEWING("المراجعة وإصلاح الأخطاء"),
    TESTING("الاختبار والتحقق"),
    COMPLETED("تم التسليم"),
    FAILED("فشلت المهمة");

    companion object {
        fun safeFrom(raw: String?): TaskStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PLANNING
    }
}

enum class WebsiteStatus(val labelAr: String) {
    DRAFT("مسودة"),
    PUBLISHED("منشور"),
    UNPUBLISHED("غير منشور");

    companion object {
        fun safeFrom(raw: String?): WebsiteStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DRAFT
    }
}

enum class UserRole(val code: String, val labelAr: String) {
    USER("user", "مستخدم"),
    ADMIN("admin", "مشرف");

    companion object {
        fun safeFrom(raw: String?): UserRole =
            entries.firstOrNull {
                it.name.equals(raw, ignoreCase = true) || it.code.equals(raw, ignoreCase = true)
            } ?: USER
    }
}

enum class SubscriptionStatus(val labelAr: String, val isPaidActive: Boolean) {
    FREE("خطة مجانية", true),
    PENDING_WEBHOOK("بانتظار تأكيد Stripe Webhook", false),
    ACTIVE("اشتراك نشط (Stripe Verified)", true),
    TRIALING("فترة تجريبية نشطة", true),
    PAST_DUE("متأخر السداد — معلق", false),
    CANCELED("اشتراك ملغى", false),
    UNPAID("غير مدفوع — محظور", false);

    companion object {
        fun safeFrom(raw: String?): SubscriptionStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FREE
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val companyName: String = "",
    val bio: String = "",
    val photoUrl: String = "",
    val planId: String = "free",
    val creditsBalance: Long = 100L,
    val creditsUsed: Long = 0L,
    val role: String = "user",
    val subscriptionStatus: String = SubscriptionStatus.FREE.name,
    val stripeCustomerId: String = "",
    val stripeSubscriptionId: String = "",
    val lastWebhookEventId: String = "",
    val subscriptionPeriodEndEpochSec: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentTask(
    @DocumentId val id: String = "",
    val userId: String = "",
    val prompt: String = "",
    val detectedTool: String = AgentToolType.GENERAL.name,
    val status: String = TaskStatus.PLANNING.name,
    val currentStage: Long = 0L,
    val stageLogs: List<String> = emptyList(),
    val planSummary: String = "",
    val resultSummary: String = "",
    val resultContent: String = "",
    val errorMessage: String = "",
    val creditsCost: Long = 0L,
    val projectId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ProjectItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val type: String = "WEBSITE",
    val description: String = "",
    val status: String = "ACTIVE",
    val linkedResourceId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WebsiteProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val name: String = "",
    val slug: String = "",
    val tagline: String = "",
    val htmlContent: String = "",
    val seoTitle: String = "",
    val seoDescription: String = "",
    val seoKeywords: String = "",
    val ogTitle: String = "",
    val ogDescription: String = "",
    val sitemapXml: String = "",
    val robotsTxt: String = "",
    val schemaJsonLd: String = "",
    val faqContent: String = "",
    val status: String = WebsiteStatus.DRAFT.name,
    val publicUrl: String = "",
    val version: Long = 1L,
    val publishedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PublishedSite(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val websiteId: String = "",
    val name: String = "",
    val slug: String = "",
    val htmlContent: String = "",
    val seoTitle: String = "",
    val seoDescription: String = "",
    val publicUrl: String = "",
    val live: Boolean = true,
    val version: Long = 1L,
    val publishedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StoreProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val slug: String = "",
    val currency: String = "SAR",
    val description: String = "",
    val paymentGateway: String = "UNCONFIGURED",
    val paymentWebhookConfigured: Boolean = false,
    val status: String = "ACTIVE",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StoreProduct(
    @DocumentId val id: String = "",
    val userId: String = "",
    val storeId: String = "",
    val name: String = "",
    val category: String = "",
    val description: String = "",
    val price: Double = 0.0,
    val stock: Long = 0L,
    val sku: String = "",
    val active: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StoreOrder(
    @DocumentId val id: String = "",
    val userId: String = "",
    val storeId: String = "",
    val customerName: String = "",
    val customerEmail: String = "",
    val customerPhone: String = "",
    val totalAmount: Double = 0.0,
    val itemsSummary: String = "",
    val paymentStatus: String = "PENDING_VERIFICATION",
    val orderStatus: String = "NEW",
    val paymentReference: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class GeneratedImageRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val prompt: String = "",
    val operationType: String = "GENERATE",
    val aspectRatio: String = "1:1",
    val localFilePath: String = "",
    val status: String = "SUCCESS",
    val errorMessage: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AnalyzedFileRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val fileName: String = "",
    val fileType: String = "",
    val fileSizeBytes: Long = 0L,
    val analysisSummary: String = "",
    val extractedInsights: String = "",
    val status: String = "COMPLETED",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DomainRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val domainName: String = "",
    val availabilityStatus: String = "UNKNOWN",
    val dnsVerified: Boolean = false,
    val sslStatus: String = "NONE",
    val linkedWebsiteId: String = "",
    val linkedSlug: String = "",
    val cnameTarget: String = "edge.enjaz.cloud",
    val txtVerification: String = "",
    val registrarStatus: String = "API_NOT_CONNECTED",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UsageLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val actionType: String = "",
    val modelUsed: String = "",
    val creditsDelta: Long = 0L,
    val description: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CreditTransaction(
    @DocumentId val id: String = "",
    val userId: String = "",
    val delta: Long = 0L,
    val balanceAfter: Long = 0L,
    val operationType: String = "",
    val reason: String = "",
    val referenceId: String = "",
    val actorRole: String = "USER",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class BillingInvoice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val planId: String = "free",
    val planName: String = "",
    val amountUsd: Double = 0.0,
    val paymentProvider: String = "STRIPE",
    val checkoutSessionId: String = "",
    val paymentStatus: String = "PENDING_VERIFICATION",
    val webhookVerified: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SubscriptionPlan(
    @DocumentId val id: String = "",
    val code: String = "free",
    val name: String = "",
    val nameAr: String = "",
    val priceMonthlyUsd: Double = 0.0,
    val monthlyCredits: Long = 100L,
    val features: List<String> = emptyList(),
    val popular: Boolean = false,
    val active: Boolean = true,
    val sortOrder: Long = 1L,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PlatformConfig(
    @DocumentId val id: String = "",
    val platformDomain: String = "enjaz.cloud",
    val defaultFreeCredits: Long = 1000L,
    val freeLaunchMode: Boolean = true,
    val maintenanceMode: Boolean = false,
    val stripeCheckoutBaseUrl: String = "",
    val paymentWebhookVerifyUrl: String = "",
    val domainRegistrarApiUrl: String = "",
    val jwtAuthBackendUrl: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SupportTicket(
    @DocumentId val id: String = "",
    val userId: String = "",
    val userEmail: String = "",
    val subject: String = "",
    val message: String = "",
    val status: String = "OPEN",
    val adminReply: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class CartItem(
    val product: StoreProduct,
    val quantity: Int
)

fun slugifyDomain(input: String, fallbackPrefix: String = "site"): String {
    val ascii = input.lowercase()
        .replace(Regex("[^a-z0-9\\-]"), "-")
        .replace(Regex("-+"), "-")
        .trim('-')
    val base = if (ascii.length >= 3) ascii else "$fallbackPrefix-${System.currentTimeMillis() % 100000}"
    return base.take(50).trim('-')
}
