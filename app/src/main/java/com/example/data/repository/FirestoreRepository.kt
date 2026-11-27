package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.example.data.model.AgentTask
import com.example.data.model.AnalyzedFileRecord
import com.example.data.model.BillingInvoice
import com.example.data.model.CreditTransaction
import com.example.data.model.DomainRecord
import com.example.data.model.GeneratedImageRecord
import com.example.data.model.PlatformConfig
import com.example.data.model.ProjectItem
import com.example.data.model.PublishedSite
import com.example.data.model.StoreOrder
import com.example.data.model.StoreProduct
import com.example.data.model.StoreProject
import com.example.data.model.SubscriptionPlan
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportTicket
import com.example.data.model.UsageLog
import com.example.data.model.UserProfile
import com.example.data.model.UserRole
import com.example.data.model.WebsiteProject
import com.example.data.model.WebsiteStatus
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("يجب تسجيل الدخول بحساب Google أولاً.")
    }

    private fun <T> safeSnapshotsFlow(
        path: String,
        uid: String,
        flowFactory: () -> Flow<T>
    ): Flow<T> = flow {
        emitAll(
            flowFactory().catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                }
                throw error
            }
        )
    }

    // --- USER PROFILE & CREDITS ---

    suspend fun ensureUserProfile(user: FirebaseUser): Result<Unit> {
        val path = "users/${user.uid}"
        return try {
            val docRef = db.collection("users").document(user.uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to user.uid,
                    "displayName" to (user.displayName?.take(80)?.ifBlank { "مستخدم إنجاز" } ?: "مستخدم إنجاز"),
                    "email" to (user.email.orEmpty().take(120)),
                    "photoUrl" to (user.photoUrl?.toString().orEmpty().take(500)),
                    "planId" to "free",
                    "creditsBalance" to 1000L,
                    "creditsUsed" to 0L,
                    "role" to "user",
                    "subscriptionStatus" to SubscriptionStatus.FREE.name,
                    "stripeCustomerId" to "",
                    "stripeSubscriptionId" to "",
                    "lastWebhookEventId" to "",
                    "subscriptionPeriodEndEpochSec" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeUserProfile(uid: String): Flow<UserProfile?> = safeSnapshotsFlow("users/$uid", uid) {
        db.collection("users").document(uid)
            .snapshots()
            .map { it.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun updateUserProfile(
        uid: String,
        displayName: String,
        companyName: String,
        bio: String
    ): Result<Unit> {
        val path = "users/$uid"
        return try {
            require(requireUserId() == uid)
            db.collection("users").document(uid).update(
                mapOf(
                    "displayName" to displayName.trim().take(80),
                    "companyName" to companyName.trim().take(100),
                    "bio" to bio.trim().take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deductCredits(
        uid: String,
        cost: Long,
        actionType: String,
        modelUsed: String,
        description: String,
        referenceId: String = "",
        freeLaunchMode: Boolean = false
    ): Result<Unit> {
        val userPath = "users/$uid"
        return try {
            require(requireUserId() == uid)
            val userRef = db.collection("users").document(uid)
            val (balanceAfter, actorRole, actualDebit) = db.runTransaction { tx ->
                val snap = tx.get(userRef)
                val currentBalance = snap.getLong("creditsBalance") ?: 0L
                val currentUsed = snap.getLong("creditsUsed") ?: 0L
                val role = UserRole.safeFrom(snap.getString("role")).name
                if (!freeLaunchMode && currentBalance < cost) {
                    throw IllegalStateException("رصيد الـ Credits غير كافٍ (المتاح: $currentBalance، المطلوب: $cost).")
                }
                val debit = if (freeLaunchMode) minOf(cost, currentBalance) else cost
                val newBalance = (currentBalance - debit).coerceAtLeast(0L)
                tx.update(
                    userRef,
                    mapOf(
                        "creditsBalance" to newBalance,
                        "creditsUsed" to (currentUsed + cost),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                Triple(newBalance, role, debit)
            }.await()

            val logRef = db.collection("users").document(uid).collection("usage_logs").document()
            logRef.set(
                mapOf(
                    "userId" to uid,
                    "actionType" to actionType.take(60),
                    "modelUsed" to modelUsed.take(60),
                    "creditsDelta" to -actualDebit,
                    "description" to description.take(300),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()

            val ledgerRef = db.collection("users").document(uid).collection("credit_transactions").document()
            ledgerRef.set(
                mapOf(
                    "userId" to uid,
                    "delta" to -actualDebit,
                    "balanceAfter" to balanceAfter,
                    "operationType" to actionType.take(60),
                    "reason" to description.take(300),
                    "referenceId" to referenceId.take(128),
                    "actorRole" to actorRole,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, userPath)
            Result.failure(e)
        }
    }

    // --- AI TASKS ---

    fun observeTasks(uid: String): Flow<List<AgentTask>> = safeSnapshotsFlow("users/$uid/tasks", uid) {
        db.collection("users").document(uid).collection("tasks")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(AgentTask::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun createTask(uid: String, prompt: String, detectedTool: String): Result<String> {
        val docRef = db.collection("users").document(uid).collection("tasks").document()
        return try {
            require(requireUserId() == uid)
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "prompt" to prompt.trim().take(4000),
                    "detectedTool" to detectedTool,
                    "status" to "PLANNING",
                    "currentStage" to 1L,
                    "stageLogs" to listOf("فهم الطلب وتحليل الهدف"),
                    "planSummary" to "",
                    "resultSummary" to "",
                    "resultContent" to "",
                    "creditsCost" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateTask(
        uid: String,
        taskId: String,
        fields: Map<String, Any?>
    ): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
        return try {
            require(requireUserId() == uid)
            val payload = fields.filterValues { it != null }.toMutableMap()
            payload["updatedAt"] = FieldValue.serverTimestamp()
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteTask(uid: String, taskId: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
        return try {
            require(requireUserId() == uid)
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- PROJECTS ---

    fun observeProjects(uid: String): Flow<List<ProjectItem>> = safeSnapshotsFlow("users/$uid/projects", uid) {
        db.collection("users").document(uid).collection("projects")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(ProjectItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun createProject(
        uid: String,
        name: String,
        type: String,
        description: String,
        status: String = "ACTIVE",
        linkedResourceId: String? = null
    ): Result<String> {
        val docRef = db.collection("users").document(uid).collection("projects").document()
        return try {
            require(requireUserId() == uid)
            val payload = mapOf(
                "userId" to uid,
                "name" to name.take(120),
                "type" to type,
                "description" to description.take(1000),
                "status" to status,
                "linkedResourceId" to linkedResourceId,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteProject(uid: String, projectId: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("projects").document(projectId)
        return try {
            require(requireUserId() == uid)
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- WEBSITES & REAL PUBLISHING ---

    fun observeWebsites(uid: String): Flow<List<WebsiteProject>> = safeSnapshotsFlow("users/$uid/websites", uid) {
        db.collection("users").document(uid).collection("websites")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(WebsiteProject::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun saveWebsite(uid: String, website: WebsiteProject): Result<String> {
        val docRef = db.collection("users").document(uid).collection("websites").document()
        return try {
            require(requireUserId() == uid)
            val payload = mapOf(
                "userId" to uid,
                "projectId" to website.projectId.ifBlank { null },
                "name" to website.name.take(120),
                "slug" to website.slug.take(80),
                "tagline" to website.tagline.take(300),
                "htmlContent" to website.htmlContent.take(195_000),
                "seoTitle" to website.seoTitle.take(160),
                "seoDescription" to website.seoDescription.take(400),
                "seoKeywords" to website.seoKeywords.take(400),
                "ogTitle" to website.ogTitle.take(160),
                "ogDescription" to website.ogDescription.take(400),
                "sitemapXml" to website.sitemapXml.take(19_000),
                "robotsTxt" to website.robotsTxt.take(4_500),
                "schemaJsonLd" to website.schemaJsonLd.take(19_000),
                "faqContent" to website.faqContent.take(19_000),
                "status" to WebsiteStatus.DRAFT.name,
                "publicUrl" to "",
                "version" to 1L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateWebsiteContent(
        uid: String,
        websiteId: String,
        name: String,
        htmlContent: String,
        seoTitle: String,
        seoDescription: String
    ): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("websites").document(websiteId)
        return try {
            require(requireUserId() == uid)
            docRef.update(
                mapOf(
                    "name" to name.take(120),
                    "htmlContent" to htmlContent.take(195_000),
                    "seoTitle" to seoTitle.take(160),
                    "seoDescription" to seoDescription.take(400),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun publishWebsite(
        uid: String,
        website: WebsiteProject,
        platformDomain: String,
        isRepublish: Boolean = false
    ): Result<String> {
        val sitePath = "published_sites/${website.slug}"
        val webRef = db.collection("users").document(uid).collection("websites").document(website.id)
        val pubRef = db.collection("published_sites").document(website.slug)
        return try {
            require(requireUserId() == uid)
            val newVersion = if (isRepublish) website.version + 1L else website.version.coerceAtLeast(1L)
            val publicUrl = "https://${website.slug}.$platformDomain"

            val existingPub = pubRef.get().await()
            if (existingPub.exists()) {
                val existingOwner = existingPub.getString("ownerId")
                if (existingOwner != uid) {
                    return Result.failure(IllegalStateException("الرابط المختار (${website.slug}) مستخدم لموقع آخر. قم بتعديل اسم الرابط."))
                }
                pubRef.update(
                    mapOf(
                        "name" to website.name.take(120),
                        "htmlContent" to website.htmlContent.take(195_000),
                        "seoTitle" to website.seoTitle.take(160),
                        "seoDescription" to website.seoDescription.take(400),
                        "publicUrl" to publicUrl,
                        "live" to true,
                        "version" to newVersion,
                        "publishedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                pubRef.set(
                    mapOf(
                        "ownerId" to uid,
                        "websiteId" to website.id,
                        "name" to website.name.take(120),
                        "slug" to website.slug,
                        "htmlContent" to website.htmlContent.take(195_000),
                        "seoTitle" to website.seoTitle.take(160),
                        "seoDescription" to website.seoDescription.take(400),
                        "publicUrl" to publicUrl,
                        "live" to true,
                        "version" to newVersion,
                        "publishedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            webRef.update(
                mapOf(
                    "status" to WebsiteStatus.PUBLISHED.name,
                    "publicUrl" to publicUrl,
                    "version" to newVersion,
                    "publishedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(publicUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, sitePath)
            Result.failure(e)
        }
    }

    suspend fun unpublishWebsite(uid: String, website: WebsiteProject): Result<Unit> {
        val sitePath = "published_sites/${website.slug}"
        val webRef = db.collection("users").document(uid).collection("websites").document(website.id)
        val pubRef = db.collection("published_sites").document(website.slug)
        return try {
            require(requireUserId() == uid)
            val snap = pubRef.get().await()
            if (snap.exists()) {
                pubRef.delete().await()
            }
            webRef.update(
                mapOf(
                    "status" to WebsiteStatus.UNPUBLISHED.name,
                    "publicUrl" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, sitePath)
            Result.failure(e)
        }
    }

    suspend fun fetchPublishedSiteBySlug(slug: String): Result<PublishedSite?> {
        val path = "published_sites/$slug"
        return try {
            val snap = db.collection("published_sites").document(slug).get().await()
            Result.success(snap.toObject(PublishedSite::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    // --- STORES, PRODUCTS & ORDERS ---

    fun observeStores(uid: String): Flow<List<StoreProject>> = safeSnapshotsFlow("users/$uid/stores", uid) {
        db.collection("users").document(uid).collection("stores")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(StoreProject::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun createStore(uid: String, store: StoreProject): Result<String> {
        val docRef = db.collection("users").document(uid).collection("stores").document()
        return try {
            require(requireUserId() == uid)
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "name" to store.name.take(120),
                    "slug" to store.slug.take(80),
                    "currency" to store.currency.take(12),
                    "description" to store.description.take(1000),
                    "paymentGateway" to store.paymentGateway,
                    "paymentWebhookConfigured" to store.paymentWebhookConfigured,
                    "status" to "ACTIVE",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateStoreGateway(uid: String, storeId: String, gateway: String, webhookConfigured: Boolean): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("stores").document(storeId)
        return try {
            require(requireUserId() == uid)
            docRef.update(
                mapOf(
                    "paymentGateway" to gateway,
                    "paymentWebhookConfigured" to webhookConfigured,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeProducts(uid: String, storeId: String): Flow<List<StoreProduct>> =
        safeSnapshotsFlow("users/$uid/stores/$storeId/products", uid) {
            db.collection("users").document(uid).collection("stores").document(storeId)
                .collection("products")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { it.toObjects(StoreProduct::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        }

    suspend fun addProduct(uid: String, storeId: String, product: StoreProduct): Result<String> {
        val docRef = db.collection("users").document(uid).collection("stores").document(storeId)
            .collection("products").document()
        return try {
            require(requireUserId() == uid)
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "storeId" to storeId,
                    "name" to product.name.take(150),
                    "category" to product.category.ifBlank { "عام" }.take(80),
                    "description" to product.description.take(1000),
                    "price" to product.price.coerceAtLeast(0.0),
                    "stock" to product.stock.coerceAtLeast(0L),
                    "sku" to product.sku.take(64),
                    "active" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteProduct(uid: String, storeId: String, productId: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("stores").document(storeId)
            .collection("products").document(productId)
        return try {
            require(requireUserId() == uid)
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeOrders(uid: String, storeId: String): Flow<List<StoreOrder>> =
        safeSnapshotsFlow("users/$uid/stores/$storeId/orders", uid) {
            db.collection("users").document(uid).collection("stores").document(storeId)
                .collection("orders")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { it.toObjects(StoreOrder::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        }

    suspend fun createOrder(uid: String, storeId: String, order: StoreOrder): Result<String> {
        val docRef = db.collection("users").document(uid).collection("stores").document(storeId)
            .collection("orders").document()
        return try {
            require(requireUserId() == uid)
            val safePayStatus = if (order.paymentStatus == "COD_PENDING") "COD_PENDING" else "PENDING_VERIFICATION"
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "storeId" to storeId,
                    "customerName" to order.customerName.take(120),
                    "customerEmail" to order.customerEmail.take(120),
                    "customerPhone" to order.customerPhone.take(40),
                    "totalAmount" to order.totalAmount.coerceAtLeast(0.0),
                    "itemsSummary" to order.itemsSummary.take(2000),
                    "paymentStatus" to safePayStatus,
                    "orderStatus" to "NEW",
                    "paymentReference" to order.paymentReference.take(128),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateOrderStatus(uid: String, storeId: String, orderId: String, status: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("stores").document(storeId)
            .collection("orders").document(orderId)
        return try {
            require(requireUserId() == uid)
            docRef.update(
                mapOf(
                    "orderStatus" to status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    // --- IMAGES ---

    fun observeImages(uid: String): Flow<List<GeneratedImageRecord>> = safeSnapshotsFlow("users/$uid/images", uid) {
        db.collection("users").document(uid).collection("images")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(GeneratedImageRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun saveImageRecord(uid: String, record: GeneratedImageRecord): Result<String> {
        val docRef = db.collection("users").document(uid).collection("images").document()
        return try {
            require(requireUserId() == uid)
            val payload = mapOf(
                "userId" to uid,
                "prompt" to record.prompt.take(1000),
                "operationType" to record.operationType,
                "aspectRatio" to record.aspectRatio.take(16),
                "localFilePath" to record.localFilePath.take(500),
                "status" to record.status,
                "errorMessage" to record.errorMessage.ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteImageRecord(uid: String, imageId: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("images").document(imageId)
        return try {
            require(requireUserId() == uid)
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- ANALYZED FILES ---

    fun observeFiles(uid: String): Flow<List<AnalyzedFileRecord>> = safeSnapshotsFlow("users/$uid/files", uid) {
        db.collection("users").document(uid).collection("files")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(AnalyzedFileRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun saveFileRecord(uid: String, record: AnalyzedFileRecord): Result<String> {
        val docRef = db.collection("users").document(uid).collection("files").document()
        return try {
            require(requireUserId() == uid)
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "fileName" to record.fileName.take(255),
                    "fileType" to record.fileType.take(60),
                    "fileSizeBytes" to record.fileSizeBytes.coerceAtLeast(0L),
                    "analysisSummary" to record.analysisSummary.take(4000),
                    "extractedInsights" to record.extractedInsights.take(75_000),
                    "status" to record.status,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    // --- DOMAINS ---

    fun observeDomains(uid: String): Flow<List<DomainRecord>> = safeSnapshotsFlow("users/$uid/domains", uid) {
        db.collection("users").document(uid).collection("domains")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(DomainRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun saveDomainRecord(uid: String, domain: DomainRecord): Result<String> {
        val docRef = db.collection("users").document(uid).collection("domains").document()
        return try {
            require(requireUserId() == uid)
            val payload = mapOf(
                "userId" to uid,
                "domainName" to domain.domainName.take(120),
                "availabilityStatus" to domain.availabilityStatus,
                "dnsVerified" to domain.dnsVerified,
                "sslStatus" to domain.sslStatus,
                "linkedWebsiteId" to domain.linkedWebsiteId.ifBlank { null },
                "linkedSlug" to domain.linkedSlug.ifBlank { null },
                "cnameTarget" to domain.cnameTarget.take(150),
                "txtVerification" to domain.txtVerification.take(150),
                "registrarStatus" to domain.registrarStatus,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateDomainRecord(
        uid: String,
        domainId: String,
        availabilityStatus: String,
        dnsVerified: Boolean,
        sslStatus: String,
        linkedWebsiteId: String?,
        linkedSlug: String?
    ): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("domains").document(domainId)
        return try {
            require(requireUserId() == uid)
            val payload = mapOf(
                "availabilityStatus" to availabilityStatus,
                "dnsVerified" to dnsVerified,
                "sslStatus" to sslStatus,
                "linkedWebsiteId" to linkedWebsiteId?.ifBlank { null },
                "linkedSlug" to linkedSlug?.ifBlank { null },
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }.toMutableMap()
            payload["updatedAt"] = FieldValue.serverTimestamp()
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteDomainRecord(uid: String, domainId: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("domains").document(domainId)
        return try {
            require(requireUserId() == uid)
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- USAGE, INVOICES, PLANS, CONFIG, SUPPORT & ADMIN ---

    fun observeUsageLogs(uid: String): Flow<List<UsageLog>> = safeSnapshotsFlow("users/$uid/usage_logs", uid) {
        db.collection("users").document(uid).collection("usage_logs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(UsageLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    fun observeCreditTransactions(uid: String): Flow<List<CreditTransaction>> =
        safeSnapshotsFlow("users/$uid/credit_transactions", uid) {
            db.collection("users").document(uid).collection("credit_transactions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { it.toObjects(CreditTransaction::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        }

    fun observeInvoices(uid: String): Flow<List<BillingInvoice>> = safeSnapshotsFlow("users/$uid/invoices", uid) {
        db.collection("users").document(uid).collection("invoices")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { it.toObjects(BillingInvoice::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
    }

    suspend fun createPendingInvoice(uid: String, plan: SubscriptionPlan, provider: String): Result<BillingInvoice> {
        val docRef = db.collection("users").document(uid).collection("invoices").document()
        return try {
            require(requireUserId() == uid)
            val sessionId = "cs_${System.currentTimeMillis()}_${docRef.id.take(6)}"
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "planId" to plan.code,
                    "planName" to plan.nameAr.ifBlank { plan.name },
                    "amountUsd" to plan.priceMonthlyUsd,
                    "paymentProvider" to provider,
                    "checkoutSessionId" to sessionId,
                    "paymentStatus" to "PENDING_VERIFICATION",
                    "webhookVerified" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(
                BillingInvoice(
                    id = docRef.id,
                    userId = uid,
                    planId = plan.code,
                    planName = plan.nameAr.ifBlank { plan.name },
                    amountUsd = plan.priceMonthlyUsd,
                    paymentProvider = provider,
                    checkoutSessionId = sessionId,
                    paymentStatus = "PENDING_VERIFICATION",
                    webhookVerified = false
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun cancelInvoice(uid: String, invoiceId: String): Result<Unit> {
        val docRef = db.collection("users").document(uid).collection("invoices").document(invoiceId)
        return try {
            require(requireUserId() == uid)
            docRef.update(
                mapOf(
                    "paymentStatus" to "CANCELLED",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    fun observePlans(uid: String): Flow<List<SubscriptionPlan>> = safeSnapshotsFlow("plans", uid) {
        db.collection("plans")
            .orderBy("sortOrder", Query.Direction.ASCENDING)
            .snapshots()
            .map { snapshot ->
                val list = snapshot.toObjects(SubscriptionPlan::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                list.ifEmpty { defaultPlansCatalog() }
            }
    }

    fun observePlatformConfig(uid: String): Flow<PlatformConfig> = safeSnapshotsFlow("platform_config/settings", uid) {
        db.collection("platform_config").document("settings")
            .snapshots()
            .map { snap ->
                snap.toObject(PlatformConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: PlatformConfig(id = "settings", platformDomain = "enjaz.cloud", defaultFreeCredits = 1000L, freeLaunchMode = true)
            }
    }

    fun observeSupportTickets(uid: String, isAdmin: Boolean): Flow<List<SupportTicket>> =
        safeSnapshotsFlow("support_tickets", uid) {
            val query = if (isAdmin) {
                db.collection("support_tickets").orderBy("createdAt", Query.Direction.DESCENDING)
            } else {
                db.collection("support_tickets")
                    .whereEqualTo("userId", uid)
                    .orderBy("createdAt", Query.Direction.DESCENDING)
            }
            query.snapshots().map {
                it.toObjects(SupportTicket::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        }

    suspend fun createSupportTicket(uid: String, email: String, subject: String, message: String): Result<String> {
        val docRef = db.collection("support_tickets").document()
        return try {
            require(requireUserId() == uid)
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "userEmail" to email.take(120),
                    "subject" to subject.trim().take(150),
                    "message" to message.trim().take(2000),
                    "status" to "OPEN",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    // --- ADMIN OPERATIONS ---

    suspend fun checkIsAdmin(uid: String, email: String?): Boolean {
        if (email.equals("waalidaahmd@gmail.com", ignoreCase = true) && auth.currentUser?.isEmailVerified == true) {
            return true
        }
        return try {
            db.collection("admins").document(uid).get().await().exists()
        } catch (_: Exception) {
            false
        }
    }

    fun observeAllUsersForAdmin(uid: String): Flow<List<UserProfile>> = safeSnapshotsFlow("users", uid) {
        db.collection("users").snapshots().map {
            it.toObjects(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }
    }

    suspend fun adminSavePlan(plan: SubscriptionPlan): Result<Unit> {
        val docRef = db.collection("plans").document(plan.code)
        return try {
            docRef.set(
                mapOf(
                    "code" to plan.code,
                    "name" to plan.name.take(60),
                    "nameAr" to plan.nameAr.take(60),
                    "priceMonthlyUsd" to plan.priceMonthlyUsd.coerceAtLeast(0.0),
                    "monthlyCredits" to plan.monthlyCredits.coerceAtLeast(0L),
                    "features" to plan.features.take(15),
                    "popular" to plan.popular,
                    "active" to plan.active,
                    "sortOrder" to plan.sortOrder,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun adminSeedPlans(): Result<Unit> {
        return try {
            for (plan in defaultPlansCatalog()) {
                adminSavePlan(plan).getOrThrow()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminSavePlatformConfig(config: PlatformConfig): Result<Unit> {
        val docRef = db.collection("platform_config").document("settings")
        return try {
            docRef.set(
                mapOf(
                    "platformDomain" to config.platformDomain.trim().ifBlank { "enjaz.cloud" },
                    "defaultFreeCredits" to config.defaultFreeCredits.coerceIn(0L, 10000L),
                    "freeLaunchMode" to config.freeLaunchMode,
                    "maintenanceMode" to config.maintenanceMode,
                    "stripeCheckoutBaseUrl" to config.stripeCheckoutBaseUrl.trim().take(300),
                    "paymentWebhookVerifyUrl" to config.paymentWebhookVerifyUrl.trim().take(300),
                    "domainRegistrarApiUrl" to config.domainRegistrarApiUrl.trim().take(300),
                    "jwtAuthBackendUrl" to config.jwtAuthBackendUrl.trim().take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun adminUpdateUserCreditsAndPlan(
        targetUid: String,
        newPlanId: String,
        newCreditsBalance: Long,
        newRole: String = "user",
        newSubscriptionStatus: String = SubscriptionStatus.FREE.name,
        reason: String = "تحديث إداري للصلاحية والرصيد"
    ): Result<Unit> {
        val docRef = db.collection("users").document(targetUid)
        return try {
            val normalizedRole = UserRole.safeFrom(newRole).code
            val normalizedStatus = SubscriptionStatus.safeFrom(newSubscriptionStatus).name
            val clampedBalance = newCreditsBalance.coerceAtLeast(0L)

            val delta = db.runTransaction { tx ->
                val snap = tx.get(docRef)
                val previous = snap.getLong("creditsBalance") ?: 0L
                tx.update(
                    docRef,
                    mapOf(
                        "planId" to newPlanId,
                        "role" to normalizedRole,
                        "subscriptionStatus" to normalizedStatus,
                        "creditsBalance" to clampedBalance,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                clampedBalance - previous
            }.await()

            val ledgerRef = db.collection("users").document(targetUid).collection("credit_transactions").document()
            ledgerRef.set(
                mapOf(
                    "userId" to targetUid,
                    "delta" to delta,
                    "balanceAfter" to clampedBalance,
                    "operationType" to "ADMIN_ADJUSTMENT",
                    "reason" to "${reason.take(200)} ($newPlanId / $normalizedStatus)",
                    "referenceId" to "",
                    "actorRole" to "ADMIN",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun adminVerifyAndActivateInvoice(
        targetUid: String,
        invoiceId: String,
        planCode: String,
        planCredits: Long
    ): Result<Unit> {
        val invRef = db.collection("users").document(targetUid).collection("invoices").document(invoiceId)
        val userRef = db.collection("users").document(targetUid)
        return try {
            invRef.update(
                mapOf(
                    "paymentStatus" to "VERIFIED",
                    "webhookVerified" to true,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            userRef.update(
                mapOf(
                    "planId" to planCode,
                    "subscriptionStatus" to SubscriptionStatus.ACTIVE.name,
                    "creditsBalance" to FieldValue.increment(planCredits),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, invRef.path)
            Result.failure(e)
        }
    }

    suspend fun adminReplySupportTicket(ticketId: String, status: String, reply: String): Result<Unit> {
        val docRef = db.collection("support_tickets").document(ticketId)
        return try {
            docRef.update(
                mapOf(
                    "status" to status,
                    "adminReply" to reply.trim().take(2000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    companion object {
        fun defaultPlansCatalog(): List<SubscriptionPlan> = listOf(
            SubscriptionPlan(
                id = "free",
                code = "free",
                name = "Free",
                nameAr = "مجاني",
                priceMonthlyUsd = 0.0,
                monthlyCredits = 100L,
                features = listOf("100 رصيد ذكاء اصطناعي", "بناء موقع واحد", "معاينة ونشر فوري"),
                popular = false,
                active = true,
                sortOrder = 1L
            ),
            SubscriptionPlan(
                id = "starter",
                code = "starter",
                name = "Starter",
                nameAr = "البداية",
                priceMonthlyUsd = 19.0,
                monthlyCredits = 1000L,
                features = listOf("1,000 رصيد شهرياً", "مواقع ومتاجر متعددة", "حزمة SEO و Sitemap كاملة", "تحليل ملفات PDF و Word"),
                popular = false,
                active = true,
                sortOrder = 2L
            ),
            SubscriptionPlan(
                id = "pro",
                code = "pro",
                name = "Pro",
                nameAr = "الاحترافية",
                priceMonthlyUsd = 49.0,
                monthlyCredits = 5000L,
                features = listOf("5,000 رصيد شهرياً", "استوديو الصور وتعديلها", "ربط الدومينات المخصصة + SSL", "أولوية التنفيذ المتوازي"),
                popular = true,
                active = true,
                sortOrder = 3L
            ),
            SubscriptionPlan(
                id = "business",
                code = "business",
                name = "Business",
                nameAr = "الأعمال",
                priceMonthlyUsd = 129.0,
                monthlyCredits = 20000L,
                features = listOf("20,000 رصيد شهرياً", "متاجر غير محدودة + بوابات دفع", "لوحة تحكم شاملة وتصدير كامل", "دعم فني مباشر مخصص"),
                popular = false,
                active = true,
                sortOrder = 4L
            )
        )
    }
}
