package com.example.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.ai.AiAgentService
import com.example.data.model.AgentTask
import com.example.data.model.AgentToolType
import com.example.data.model.AnalyzedFileRecord
import com.example.data.model.BillingInvoice
import com.example.data.model.CartItem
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
import com.example.data.model.TaskStatus
import com.example.data.model.UiState
import com.example.data.model.UsageLog
import com.example.data.model.UserProfile
import com.example.data.model.UserRole
import com.example.data.model.WebsiteProject
import com.example.data.model.slugifyDomain
import com.example.data.network.BackendAuthClient
import com.example.data.network.EntitlementDecision
import com.example.data.network.JwtSessionState
import com.example.data.network.NetworkAdapters
import com.example.data.network.SecureJwtSessionStore
import com.example.data.network.SubscriptionEntitlementGate
import com.example.data.repository.FirestoreRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.ai.type.AspectRatio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "MainViewModel"

enum class DashboardSection(val route: String, val labelAr: String) {
    HOME("home", "الرئيسية"),
    EXECUTE_TASK("execute_task", "إنجاز مهمة"),
    PROJECTS("projects", "مشاريعي"),
    WEBSITES("websites", "المواقع"),
    STORES("stores", "المتاجر"),
    IMAGES("images", "الصور"),
    FILES("files", "الملفات"),
    DOMAINS("domains", "الدومينات"),
    SUBSCRIPTION("subscription", "الاشتراك"),
    INVOICES("invoices", "الفواتير"),
    USAGE("usage", "الاستخدام"),
    SETTINGS("settings", "الإعدادات"),
    SUPPORT("support", "الدعم"),
    ADMIN("admin", "لوحة الإدارة")
}

data class AgentLiveProgress(
    val active: Boolean = false,
    val taskId: String = "",
    val prompt: String = "",
    val detectedTool: AgentToolType? = null,
    val currentStage: Int = 0, // 1..7
    val statusText: String = "",
    val streamingText: String = "",
    val planSummary: String = "",
    val completedWebsiteId: String? = null,
    val completedStoreId: String? = null,
    val completedImagePath: String? = null,
    val errorMessage: String? = null
)

class MainViewModel(
    private val repository: FirestoreRepository,
    private val aiService: AiAgentService,
    private val networkAdapters: NetworkAdapters,
    private val currentUserId: String,
    private val jwtSessionStore: SecureJwtSessionStore? = null,
    private val backendAuthClient: BackendAuthClient = BackendAuthClient()
) : ViewModel() {

    private fun <T> Flow<T>.toUiState(defaultMessage: String): StateFlow<UiState<T>> =
        this.map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, defaultMessage, rootError)
                emit(UiState.Error(rootError.localizedMessage ?: defaultMessage))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val userProfile: StateFlow<UiState<UserProfile?>> =
        repository.observeUserProfile(currentUserId).toUiState("تعذر تحميل الملف الشخصي")

    val tasks: StateFlow<UiState<List<AgentTask>>> =
        repository.observeTasks(currentUserId).toUiState("تعذر تحميل المهام")

    val projects: StateFlow<UiState<List<ProjectItem>>> =
        repository.observeProjects(currentUserId).toUiState("تعذر تحميل المشاريع")

    val websites: StateFlow<UiState<List<WebsiteProject>>> =
        repository.observeWebsites(currentUserId).toUiState("تعذر تحميل المواقع")

    val stores: StateFlow<UiState<List<StoreProject>>> =
        repository.observeStores(currentUserId).toUiState("تعذر تحميل المتاجر")

    val images: StateFlow<UiState<List<GeneratedImageRecord>>> =
        repository.observeImages(currentUserId).toUiState("تعذر تحميل الصور")

    val files: StateFlow<UiState<List<AnalyzedFileRecord>>> =
        repository.observeFiles(currentUserId).toUiState("تعذر تحميل الملفات")

    val domains: StateFlow<UiState<List<DomainRecord>>> =
        repository.observeDomains(currentUserId).toUiState("تعذر تحميل الدومينات")

    val usageLogs: StateFlow<UiState<List<UsageLog>>> =
        repository.observeUsageLogs(currentUserId).toUiState("تعذر تحميل سجل الاستخدام")

    val creditTransactions: StateFlow<UiState<List<CreditTransaction>>> =
        repository.observeCreditTransactions(currentUserId).toUiState("تعذر تحميل سجل حركات الرصيد")

    val invoices: StateFlow<UiState<List<BillingInvoice>>> =
        repository.observeInvoices(currentUserId).toUiState("تعذر تحميل الفواتير")

    val plans: StateFlow<UiState<List<SubscriptionPlan>>> =
        repository.observePlans(currentUserId).toUiState("تعذر تحميل الخطط")

    val platformConfig: StateFlow<PlatformConfig> =
        repository.observePlatformConfig(currentUserId)
            .catch { emit(PlatformConfig()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PlatformConfig())

    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val supportTickets: StateFlow<UiState<List<SupportTicket>>> =
        _isAdmin.flatMapLatest { adminFlag ->
            repository.observeSupportTickets(currentUserId, adminFlag)
        }.toUiState("تعذر تحميل تذاكر الدعم")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val adminUsers: StateFlow<List<UserProfile>> =
        _isAdmin.flatMapLatest { adminFlag ->
            if (adminFlag) repository.observeAllUsersForAdmin(currentUserId) else flowOf(emptyList())
        }.catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Store sub-selections
    private val _selectedStoreId = MutableStateFlow<String?>(null)
    val selectedStoreId: StateFlow<String?> = _selectedStoreId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val selectedStoreProducts: StateFlow<List<StoreProduct>> =
        _selectedStoreId.flatMapLatest { storeId ->
            if (storeId.isNullOrBlank()) flowOf(emptyList())
            else repository.observeProducts(currentUserId, storeId)
        }.catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val selectedStoreOrders: StateFlow<List<StoreOrder>> =
        _selectedStoreId.flatMapLatest { storeId ->
            if (storeId.isNullOrBlank()) flowOf(emptyList())
            else repository.observeOrders(currentUserId, storeId)
        }.catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _cart = MutableStateFlow<List<CartItem>>(emptyList())
    val cart: StateFlow<List<CartItem>> = _cart.asStateFlow()

    // Agent live state
    private val _agentProgress = MutableStateFlow(AgentLiveProgress())
    val agentProgress: StateFlow<AgentLiveProgress> = _agentProgress.asStateFlow()

    // Image Studio live state
    private val _imageStudioLoading = MutableStateFlow(false)
    val imageStudioLoading: StateFlow<Boolean> = _imageStudioLoading.asStateFlow()

    private val _imageStudioError = MutableStateFlow<String?>(null)
    val imageStudioError: StateFlow<String?> = _imageStudioError.asStateFlow()

    // File Analyzer live state
    private val _fileAnalyzing = MutableStateFlow(false)
    val fileAnalyzing: StateFlow<Boolean> = _fileAnalyzing.asStateFlow()

    // Published site preview viewer
    private val _livePublicSite = MutableStateFlow<PublishedSite?>(null)
    val livePublicSite: StateFlow<PublishedSite?> = _livePublicSite.asStateFlow()

    // Global transient snackbar / banner message
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    // Backend Argon2 + JWT session state
    private val _jwtSessionState = MutableStateFlow(jwtSessionStore?.loadSession() ?: JwtSessionState())
    val jwtSessionState: StateFlow<JwtSessionState> = _jwtSessionState.asStateFlow()

    init {
        viewModelScope.launch {
            Firebase.auth.currentUser?.let { user ->
                repository.ensureUserProfile(user)
                _isAdmin.value = repository.checkIsAdmin(user.uid, user.email)
            }
        }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    fun showFeedback(msg: String) {
        _feedbackMessage.value = msg
    }

    fun selectStore(storeId: String?) {
        _selectedStoreId.value = storeId
        _cart.value = emptyList()
    }

    // --- PRE-AI SUBSCRIPTION & STRIPE WEBHOOK GATE ---

    private suspend fun verifyPreAiExecutionGate(requiredCredits: Long, taskType: String): String? {
        val profile = (userProfile.value as? UiState.Success)?.data
        if (profile != null) {
            when (val decision = SubscriptionEntitlementGate.evaluatePreAiExecution(profile, requiredCredits)) {
                is EntitlementDecision.Denied -> return decision.reason
                is EntitlementDecision.Allowed -> Unit
            }
        }

        val currentJwt = _jwtSessionState.value
        val backendUrl = platformConfig.value.jwtAuthBackendUrl.trim()
        if (currentJwt.connected && backendUrl.isNotBlank()) {
            var activeSession = currentJwt
            if (activeSession.claims?.isExpired() == true && activeSession.refreshToken.isNotBlank()) {
                val refreshed = backendAuthClient.refreshSession(activeSession)
                refreshed.onSuccess { updated ->
                    activeSession = updated
                    _jwtSessionState.value = updated
                    jwtSessionStore?.saveSession(updated.backendUrl, updated.accessToken, updated.refreshToken)
                }
            }
            val serverAuth = backendAuthClient.authorizeAiExecutionWithBackend(activeSession, requiredCredits, taskType)
            if (serverAuth.isFailure) {
                return serverAuth.exceptionOrNull()?.localizedMessage
                    ?: "تعذر التحقق من صلاحية الاشتراك على الخادم قبل تشغيل الذكاء الاصطناعي."
            }
        }
        return null
    }

    // --- AUTONOMOUS AI AGENT PIPELINE ---

    fun executeAgentPrompt(context: Context, rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isBlank()) {
            _feedbackMessage.value = "يرجى كتابة طلبك أولاً."
            return
        }
        val profile = (userProfile.value as? UiState.Success)?.data
        if (profile != null) {
            val initialGate = SubscriptionEntitlementGate.evaluatePreAiExecution(profile, 5L)
            if (initialGate is EntitlementDecision.Denied) {
                _feedbackMessage.value = initialGate.reason
                return
            }
        }

        viewModelScope.launch {
            _agentProgress.value = AgentLiveProgress(
                active = true,
                prompt = prompt,
                currentStage = 1,
                statusText = "جاري التحقق من الاشتراك وفهم الطلب..."
            )

            val initialServerDenial = verifyPreAiExecutionGate(5L, AgentToolType.GENERAL.name)
            if (initialServerDenial != null) {
                _agentProgress.value = AgentLiveProgress(active = false, errorMessage = initialServerDenial)
                _feedbackMessage.value = initialServerDenial
                return@launch
            }

            val taskIdResult = repository.createTask(currentUserId, prompt, AgentToolType.GENERAL.name)
            val taskId = taskIdResult.getOrNull() ?: run {
                _agentProgress.value = AgentLiveProgress(
                    active = false,
                    errorMessage = taskIdResult.exceptionOrNull()?.localizedMessage ?: "تعذر حفظ المهمة في قاعدة البيانات"
                )
                return@launch
            }

            try {
                // Stage 1 & 2 & 3: Understand, Plan, Choose Tools
                val plan = aiService.understandAndPlan(prompt).getOrThrow()
                val cost = plan.estimatedCredits.toLong()

                val gateDenial = verifyPreAiExecutionGate(cost, plan.detectedTool.name)
                if (gateDenial != null) {
                    repository.updateTask(
                        currentUserId, taskId, mapOf(
                            "status" to TaskStatus.FAILED.name,
                            "errorMessage" to gateDenial
                        )
                    )
                    _agentProgress.value = AgentLiveProgress(active = false, taskId = taskId, errorMessage = gateDenial)
                    _feedbackMessage.value = gateDenial
                    return@launch
                }

                _agentProgress.value = _agentProgress.value.copy(
                    taskId = taskId,
                    detectedTool = plan.detectedTool,
                    currentStage = 4,
                    planSummary = plan.planSummary,
                    statusText = "تم اختيار أداة (${plan.detectedTool.labelAr}) — جاري التنفيذ..."
                )

                repository.updateTask(
                    currentUserId, taskId, mapOf(
                        "detectedTool" to plan.detectedTool.name,
                        "status" to TaskStatus.EXECUTING.name,
                        "currentStage" to 4L,
                        "stageLogs" to listOf("فهم الطلب", "إنشاء الخطة", "اختيار أداة ${plan.detectedTool.labelAr}"),
                        "planSummary" to plan.planSummary
                    )
                )

                var resultSummary = ""
                var resultContent = ""
                var createdWebsiteId: String? = null
                var createdStoreId: String? = null
                var createdImagePath: String? = null
                var createdProjectId = ""

                when (plan.detectedTool) {
                    AgentToolType.WEBSITE -> {
                        val domain = platformConfig.value.platformDomain
                        val bundle = aiService.generateWebsiteBundle(prompt, domain).getOrThrow()

                        _agentProgress.value = _agentProgress.value.copy(
                            currentStage = 5,
                            statusText = "جاري مراجعة الموقع وفحص أكواد HTML و SEO..."
                        )
                        val review = aiService.reviewAndTestContent(prompt, AgentToolType.WEBSITE, bundle.htmlContent).getOrNull()
                        val finalHtml = if (review != null && review.refinedContent.isNotBlank() && review.refinedContent.contains("<html", ignoreCase = true)) {
                            review.refinedContent
                        } else bundle.htmlContent

                        _agentProgress.value = _agentProgress.value.copy(
                            currentStage = 6,
                            statusText = "جاري اختبار المخرجات وحفظ الموقع في قاعدة البيانات..."
                        )

                        val projId = repository.createProject(
                            currentUserId, bundle.name, "WEBSITE", bundle.tagline, "ACTIVE"
                        ).getOrNull().orEmpty()
                        createdProjectId = projId

                        val webId = repository.saveWebsite(
                            currentUserId,
                            WebsiteProject(
                                userId = currentUserId,
                                projectId = projId,
                                name = bundle.name,
                                slug = bundle.slug,
                                tagline = bundle.tagline,
                                htmlContent = finalHtml,
                                seoTitle = bundle.seoTitle,
                                seoDescription = bundle.seoDescription,
                                seoKeywords = bundle.seoKeywords,
                                ogTitle = bundle.ogTitle,
                                ogDescription = bundle.ogDescription,
                                sitemapXml = bundle.sitemapXml,
                                robotsTxt = bundle.robotsTxt,
                                schemaJsonLd = bundle.schemaJsonLd,
                                faqContent = bundle.faqContent
                            )
                        ).getOrThrow()
                        createdWebsiteId = webId
                        resultSummary = "تم إنشاء الموقع (${bundle.name}) مع صفحات متجاوبة و SEO و Sitemap و Robots.txt و Schema و FAQ. جاهز للمعاينة والنشر."
                        resultContent = finalHtml
                    }

                    AgentToolType.STORE -> {
                        val storeBundle = aiService.generateStoreBundle(prompt).getOrThrow()
                        _agentProgress.value = _agentProgress.value.copy(
                            currentStage = 5,
                            statusText = "جاري مراجعة هيكل المتجر والمنتجات والأسعار..."
                        )
                        val storeId = repository.createStore(
                            currentUserId,
                            StoreProject(
                                userId = currentUserId,
                                name = storeBundle.name,
                                slug = storeBundle.slug,
                                currency = storeBundle.currency,
                                description = storeBundle.description,
                                paymentGateway = "STRIPE",
                                paymentWebhookConfigured = false
                            )
                        ).getOrThrow()

                        for (p in storeBundle.products) {
                            repository.addProduct(
                                currentUserId,
                                storeId,
                                StoreProduct(
                                    userId = currentUserId,
                                    storeId = storeId,
                                    name = p.name,
                                    category = p.category,
                                    description = p.description,
                                    price = p.price,
                                    stock = p.stock,
                                    sku = p.sku
                                )
                            )
                        }
                        createdStoreId = storeId
                        _selectedStoreId.value = storeId
                        createdProjectId = repository.createProject(
                            currentUserId, storeBundle.name, "STORE", storeBundle.description, "ACTIVE", storeId
                        ).getOrNull().orEmpty()
                        resultSummary = "تم إنشاء المتجر (${storeBundle.name}) وإضافة ${storeBundle.products.size} منتجات بتصنيفاتها وأسعارها."
                        resultContent = storeBundle.products.joinToString("\n") { "• ${it.name} (${it.category}) — ${it.price} ${storeBundle.currency}" }
                    }

                    AgentToolType.IMAGE -> {
                        val (bitmap, filePath) = aiService.generateOrEditImage(
                            context = context,
                            prompt = prompt,
                            inputBitmap = null,
                            operationType = "GENERATE",
                            aspectRatio = AspectRatio.SQUARE_1x1
                        ).getOrThrow()
                        createdImagePath = filePath
                        repository.saveImageRecord(
                            currentUserId,
                            GeneratedImageRecord(
                                userId = currentUserId,
                                prompt = prompt,
                                operationType = "GENERATE",
                                aspectRatio = "1:1",
                                localFilePath = filePath,
                                status = "SUCCESS"
                            )
                        )
                        createdProjectId = repository.createProject(
                            currentUserId, plan.projectName, "IMAGE", prompt.take(200), "ACTIVE"
                        ).getOrNull().orEmpty()
                        resultSummary = "تم توليد الصورة فعلياً (${bitmap.width}×${bitmap.height}) وحفظها في استوديو الصور."
                        resultContent = "ملف الصورة: $filePath"
                    }

                    else -> {
                        val accumulated = StringBuilder()
                        aiService.streamWritingOrCode(prompt, plan.detectedTool).collect { partial ->
                            accumulated.clear()
                            accumulated.append(partial)
                            _agentProgress.value = _agentProgress.value.copy(streamingText = partial)
                        }
                        val draft = accumulated.toString()

                        _agentProgress.value = _agentProgress.value.copy(
                            currentStage = 5,
                            statusText = "جاري مراجعة المخرجات وإصلاح أي ملاحظات..."
                        )
                        val review = aiService.reviewAndTestContent(prompt, plan.detectedTool, draft).getOrNull()
                        val finalOut = if (review != null && review.refinedContent.isNotBlank()) review.refinedContent else draft

                        val projType = if (plan.detectedTool == AgentToolType.CODING) "CODING" else "WRITING"
                        createdProjectId = repository.createProject(
                            currentUserId, plan.projectName, projType, plan.planSummary.take(300), "ACTIVE"
                        ).getOrNull().orEmpty()

                        resultSummary = review?.reviewNotes ?: "تم إنجاز المهمة ومراجعتها بنجاح."
                        resultContent = finalOut
                    }
                }

                // Stage 7: Deduct credits & Deliver
                repository.deductCredits(
                    uid = currentUserId,
                    cost = cost,
                    actionType = plan.detectedTool.name,
                    modelUsed = if (plan.detectedTool == AgentToolType.IMAGE) "gemini-nano-banana-2.1" else "gemini-3.8-flash",
                    description = plan.projectName,
                    referenceId = taskId
                ).getOrThrow()

                repository.updateTask(
                    currentUserId, taskId, mapOf(
                        "status" to TaskStatus.COMPLETED.name,
                        "currentStage" to 7L,
                        "stageLogs" to listOf("فهم الطلب", "إنشاء الخطة", "اختيار الأدوات", "التنفيذ", "المراجعة", "الاختبار", "التسليم"),
                        "resultSummary" to resultSummary,
                        "resultContent" to resultContent,
                        "creditsCost" to cost,
                        "projectId" to createdProjectId
                    )
                )

                _agentProgress.value = _agentProgress.value.copy(
                    active = false,
                    currentStage = 7,
                    statusText = "تم التسليم بنجاح!",
                    streamingText = resultContent,
                    completedWebsiteId = createdWebsiteId,
                    completedStoreId = createdStoreId,
                    completedImagePath = createdImagePath
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "executeAgentPrompt failed", e)
                val errMsg = e.localizedMessage ?: "حدث خطأ غير متوقع أثناء تنفيذ المهمة."
                repository.updateTask(
                    currentUserId, taskId, mapOf(
                        "status" to TaskStatus.FAILED.name,
                        "errorMessage" to errMsg
                    )
                )
                _agentProgress.value = _agentProgress.value.copy(
                    active = false,
                    errorMessage = errMsg
                )
            }
        }
    }

    fun resetAgentProgress() {
        _agentProgress.value = AgentLiveProgress()
    }

    // --- WEBSITE ACTIONS ---

    fun publishWebsite(website: WebsiteProject, isRepublish: Boolean = false) {
        viewModelScope.launch {
            val domain = platformConfig.value.platformDomain.ifBlank { "enjaz.cloud" }
            val result = repository.publishWebsite(currentUserId, website, domain, isRepublish)
            result.onSuccess { url ->
                val nextVersion = if (isRepublish) website.version + 1L else website.version.coerceAtLeast(1L)
                val jwt = _jwtSessionState.value
                if (jwt.connected && platformConfig.value.jwtAuthBackendUrl.isNotBlank()) {
                    backendAuthClient.publishSiteToBackend(
                        session = jwt,
                        websiteId = website.id,
                        slug = website.slug,
                        name = website.name,
                        htmlContent = website.htmlContent,
                        seoTitle = website.seoTitle,
                        seoDescription = website.seoDescription,
                        sitemapXml = website.sitemapXml,
                        robotsTxt = website.robotsTxt,
                        publicUrl = url,
                        version = nextVersion
                    )
                }
                _feedbackMessage.value = "تم نشر الموقع فعلياً على: $url"
            }.onFailure { err ->
                _feedbackMessage.value = "فشل النشر: ${err.localizedMessage}"
            }
        }
    }

    fun unpublishWebsite(website: WebsiteProject) {
        viewModelScope.launch {
            repository.unpublishWebsite(currentUserId, website)
                .onSuccess {
                    val jwt = _jwtSessionState.value
                    if (jwt.connected && platformConfig.value.jwtAuthBackendUrl.isNotBlank()) {
                        backendAuthClient.unpublishSiteFromBackend(jwt, website.slug)
                    }
                    _feedbackMessage.value = "تم إلغاء نشر الموقع وإزالة الرابط العام."
                }
                .onFailure { _feedbackMessage.value = "تعذر إلغاء النشر: ${it.localizedMessage}" }
        }
    }

    fun updateWebsite(websiteId: String, name: String, html: String, seoTitle: String, seoDesc: String) {
        viewModelScope.launch {
            repository.updateWebsiteContent(currentUserId, websiteId, name, html, seoTitle, seoDesc)
                .onSuccess { _feedbackMessage.value = "تم حفظ تعديلات الموقع. يمكنك إعادة النشر لتحديث الرابط العام." }
                .onFailure { _feedbackMessage.value = "فشل التعديل: ${it.localizedMessage}" }
        }
    }

    fun openPublishedSite(slug: String) {
        viewModelScope.launch {
            repository.fetchPublishedSiteBySlug(slug)
                .onSuccess { site ->
                    if (site != null && site.live) {
                        _livePublicSite.value = site
                    } else {
                        _feedbackMessage.value = "هذا الموقع غير منشور حالياً على الرابط العام."
                    }
                }
                .onFailure {
                    _feedbackMessage.value = "تعذر فتح الموقع المنشور: ${it.localizedMessage}"
                }
        }
    }

    fun closePublishedSite() {
        _livePublicSite.value = null
    }

    // --- STORE & CART ACTIONS ---

    fun createNewStore(name: String, currency: String, description: String) {
        viewModelScope.launch {
            val slug = slugifyDomain(name, "store")
            repository.createStore(
                currentUserId,
                StoreProject(
                    userId = currentUserId,
                    name = name,
                    slug = slug,
                    currency = currency,
                    description = description,
                    paymentGateway = "STRIPE"
                )
            ).onSuccess { id ->
                _selectedStoreId.value = id
                _feedbackMessage.value = "تم إنشاء المتجر بنجاح."
            }.onFailure {
                _feedbackMessage.value = "تعذر إنشاء المتجر: ${it.localizedMessage}"
            }
        }
    }

    fun addProductToSelectedStore(name: String, category: String, description: String, price: Double, stock: Long, sku: String) {
        val storeId = _selectedStoreId.value ?: return
        viewModelScope.launch {
            repository.addProduct(
                currentUserId,
                storeId,
                StoreProduct(
                    userId = currentUserId,
                    storeId = storeId,
                    name = name,
                    category = category,
                    description = description,
                    price = price,
                    stock = stock,
                    sku = sku
                )
            ).onSuccess { _feedbackMessage.value = "تمت إضافة المنتج." }
                .onFailure { _feedbackMessage.value = "فشل إضافة المنتج: ${it.localizedMessage}" }
        }
    }

    fun deleteProduct(productId: String) {
        val storeId = _selectedStoreId.value ?: return
        viewModelScope.launch {
            repository.deleteProduct(currentUserId, storeId, productId)
        }
    }

    fun configureStoreGateway(storeId: String, gateway: String, webhookConfigured: Boolean) {
        viewModelScope.launch {
            repository.updateStoreGateway(currentUserId, storeId, gateway, webhookConfigured)
                .onSuccess { _feedbackMessage.value = "تم تحديث إعدادات الدفع الإلكتروني للمتجر." }
                .onFailure { _feedbackMessage.value = "خطأ: ${it.localizedMessage}" }
        }
    }

    fun addToCart(product: StoreProduct) {
        val current = _cart.value.toMutableList()
        val idx = current.indexOfFirst { it.product.id == product.id }
        if (idx >= 0) {
            current[idx] = current[idx].copy(quantity = current[idx].quantity + 1)
        } else {
            current.add(CartItem(product, 1))
        }
        _cart.value = current
    }

    fun removeFromCart(productId: String) {
        _cart.value = _cart.value.filterNot { it.product.id == productId }
    }

    fun checkoutCart(customerName: String, customerEmail: String, customerPhone: String, isCod: Boolean) {
        val storeId = _selectedStoreId.value ?: return
        val items = _cart.value
        if (items.isEmpty()) return
        viewModelScope.launch {
            val total = items.sumOf { it.product.price * it.quantity }
            val summary = items.joinToString(" | ") { "${it.product.name} × ${it.quantity}" }
            val payStatus = if (isCod) "COD_PENDING" else "PENDING_VERIFICATION"
            repository.createOrder(
                currentUserId,
                storeId,
                StoreOrder(
                    userId = currentUserId,
                    storeId = storeId,
                    customerName = customerName,
                    customerEmail = customerEmail,
                    customerPhone = customerPhone,
                    totalAmount = total,
                    itemsSummary = summary,
                    paymentStatus = payStatus,
                    orderStatus = "NEW",
                    paymentReference = "ORD-${System.currentTimeMillis() % 1000000}"
                )
            ).onSuccess {
                _cart.value = emptyList()
                _feedbackMessage.value = if (isCod) "تم تسجيل الطلب (الدفع عند الاستلام)." else "تم إنشاء الطلب وحالته: بانتظار تحقق الدفع من الخادم (Webhook)."
            }.onFailure {
                _feedbackMessage.value = "تعذر إتمام الطلب: ${it.localizedMessage}"
            }
        }
    }

    fun updateOrderStatus(orderId: String, status: String) {
        val storeId = _selectedStoreId.value ?: return
        viewModelScope.launch {
            repository.updateOrderStatus(currentUserId, storeId, orderId, status)
        }
    }

    // --- IMAGE STUDIO ---

    fun runImageStudio(
        context: Context,
        prompt: String,
        inputBitmap: Bitmap?,
        operationType: String,
        aspectRatio: AspectRatio
    ) {
        val cost = 10L
        val profile = (userProfile.value as? UiState.Success)?.data
        if (profile != null) {
            val gate = SubscriptionEntitlementGate.evaluatePreAiExecution(profile, cost)
            if (gate is EntitlementDecision.Denied) {
                _imageStudioError.value = gate.reason
                return
            }
        }

        val aspectRatioLabel = when (aspectRatio) {
            AspectRatio.SQUARE_1x1 -> "1:1"
            AspectRatio.LANDSCAPE_16x9 -> "16:9"
            AspectRatio.PORTRAIT_3x4 -> "3:4"
            AspectRatio.LANDSCAPE_4x3 -> "4:3"
            else -> "1:1"
        }

        viewModelScope.launch {
            _imageStudioLoading.value = true
            _imageStudioError.value = null
            val gateDenial = verifyPreAiExecutionGate(cost, "IMAGE_$operationType")
            if (gateDenial != null) {
                _imageStudioLoading.value = false
                _imageStudioError.value = gateDenial
                return@launch
            }
            val res = aiService.generateOrEditImage(context, prompt, inputBitmap, operationType, aspectRatio)
            _imageStudioLoading.value = false

            res.onSuccess { (_, path) ->
                repository.deductCredits(currentUserId, cost, "IMAGE_$operationType", "gemini-nano-banana-2.1", prompt.take(100))
                repository.saveImageRecord(
                    currentUserId,
                    GeneratedImageRecord(
                        userId = currentUserId,
                        prompt = prompt,
                        operationType = operationType,
                        aspectRatio = aspectRatioLabel,
                        localFilePath = path,
                        status = "SUCCESS"
                    )
                )
                _feedbackMessage.value = "تم إنشاء وحفظ الصورة بنجاح."
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "فشل توليد الصورة عبر Gemini Nano Banana."
                _imageStudioError.value = msg
                repository.saveImageRecord(
                    currentUserId,
                    GeneratedImageRecord(
                        userId = currentUserId,
                        prompt = prompt,
                        operationType = operationType,
                        aspectRatio = aspectRatioLabel,
                        localFilePath = "",
                        status = "FAILED",
                        errorMessage = msg
                    )
                )
            }
        }
    }

    fun deleteImageRecord(imageId: String) {
        viewModelScope.launch {
            repository.deleteImageRecord(currentUserId, imageId)
        }
    }

    // --- FILE ANALYZER ---

    fun analyzeUploadedFile(context: Context, uri: Uri, question: String) {
        val cost = 8L
        val profile = (userProfile.value as? UiState.Success)?.data
        if (profile != null) {
            val gate = SubscriptionEntitlementGate.evaluatePreAiExecution(profile, cost)
            if (gate is EntitlementDecision.Denied) {
                _feedbackMessage.value = gate.reason
                return
            }
        }
        viewModelScope.launch {
            _fileAnalyzing.value = true
            val gateDenial = verifyPreAiExecutionGate(cost, "FILE_ANALYSIS")
            if (gateDenial != null) {
                _fileAnalyzing.value = false
                _feedbackMessage.value = gateDenial
                return@launch
            }
            val extractedRes = networkAdapters.extractFileContent(context, uri)
            extractedRes.onFailure {
                _fileAnalyzing.value = false
                _feedbackMessage.value = "فشل قراءة الملف: ${it.localizedMessage}"
                return@launch
            }
            val payload = extractedRes.getOrThrow()
            val aiRes = aiService.analyzeFile(
                fileName = payload.fileName,
                mimeType = payload.mimeType,
                textContent = payload.textContent,
                pdfBytes = payload.pdfBytes,
                bitmap = payload.bitmap,
                userQuestion = question
            )
            _fileAnalyzing.value = false

            aiRes.onSuccess { analysis ->
                repository.deductCredits(currentUserId, cost, "FILE_ANALYSIS", "gemini-3.8-flash", payload.fileName)
                repository.saveFileRecord(
                    currentUserId,
                    AnalyzedFileRecord(
                        userId = currentUserId,
                        fileName = payload.fileName,
                        fileType = payload.mimeType,
                        fileSizeBytes = payload.sizeBytes,
                        analysisSummary = analysis.take(350),
                        extractedInsights = analysis,
                        status = "COMPLETED"
                    )
                )
                _feedbackMessage.value = "تم تحليل الملف (${payload.fileName}) وحفظ التقرير."
            }.onFailure { err ->
                _feedbackMessage.value = "فشل التحليل: ${err.localizedMessage}"
            }
        }
    }

    // --- DOMAINS ---

    fun lookupAndSaveDomain(domainName: String, linkedWebsite: WebsiteProject?) {
        viewModelScope.launch {
            val platformDomain = platformConfig.value.platformDomain.ifBlank { "enjaz.cloud" }
            val cnameTarget = if (linkedWebsite != null) "${linkedWebsite.slug}.$platformDomain" else "edge.$platformDomain"
            val txtToken = "enjaz-verify=${currentUserId.take(10)}"

            val dnsRes = networkAdapters.checkDomainDnsAndAvailability(domainName, cnameTarget, txtToken)
            dnsRes.onSuccess { check ->
                val ssl = if (check.dnsVerified) "ACTIVE_HTTPS" else if (linkedWebsite != null) "PENDING_DNS" else "NONE"
                val registrarStatus = if (platformConfig.value.domainRegistrarApiUrl.isNotBlank()) "READY_FOR_REGISTRAR" else "API_NOT_CONNECTED"
                repository.saveDomainRecord(
                    currentUserId,
                    DomainRecord(
                        userId = currentUserId,
                        domainName = check.domainName,
                        availabilityStatus = check.availabilityStatus,
                        dnsVerified = check.dnsVerified,
                        sslStatus = ssl,
                        linkedWebsiteId = linkedWebsite?.id.orEmpty(),
                        linkedSlug = linkedWebsite?.slug.orEmpty(),
                        cnameTarget = cnameTarget,
                        txtVerification = txtToken,
                        registrarStatus = registrarStatus
                    )
                )
                _feedbackMessage.value = check.detailsMessage
            }.onFailure { err ->
                _feedbackMessage.value = err.localizedMessage ?: "تعذر فحص الدومين."
            }
        }
    }

    fun reverifyDomainDns(domain: DomainRecord) {
        viewModelScope.launch {
            val dnsRes = networkAdapters.checkDomainDnsAndAvailability(
                domain.domainName, domain.cnameTarget, domain.txtVerification
            )
            dnsRes.onSuccess { check ->
                val ssl = if (check.dnsVerified) "ACTIVE_HTTPS" else "PENDING_DNS"
                repository.updateDomainRecord(
                    currentUserId,
                    domain.id,
                    check.availabilityStatus,
                    check.dnsVerified,
                    ssl,
                    domain.linkedWebsiteId.ifBlank { null },
                    domain.linkedSlug.ifBlank { null }
                )
                _feedbackMessage.value = check.detailsMessage
            }.onFailure {
                _feedbackMessage.value = "فشل إعادة الفحص: ${it.localizedMessage}"
            }
        }
    }

    fun deleteDomain(domainId: String) {
        viewModelScope.launch {
            repository.deleteDomainRecord(currentUserId, domainId)
        }
    }

    // --- BILLING & SUBSCRIPTIONS ---

    fun startSubscriptionCheckout(plan: SubscriptionPlan, provider: String, onOpenUrl: (String) -> Unit) {
        if (plan.priceMonthlyUsd <= 0.0) {
            _feedbackMessage.value = "أنت بالفعل مؤهل للخطة المجانية."
            return
        }
        viewModelScope.launch {
            repository.createPendingInvoice(currentUserId, plan, provider)
                .onSuccess { invoice ->
                    val jwt = _jwtSessionState.value
                    if (jwt.connected && platformConfig.value.jwtAuthBackendUrl.isNotBlank()) {
                        val sessionRes = backendAuthClient.createStripeCheckoutSession(jwt, plan.code)
                        if (sessionRes.isSuccess) {
                            onOpenUrl(sessionRes.getOrThrow())
                            _feedbackMessage.value = "تم إنشاء جلسة Stripe Checkout الرسمية. لن يتم تفعيل الخطة إلا بعد التحقق عبر Stripe Webhook."
                            return@launch
                        }
                    }

                    val baseCheckout = platformConfig.value.stripeCheckoutBaseUrl
                    if (baseCheckout.startsWith("https://")) {
                        val separator = if (baseCheckout.contains("?")) "&" else "?"
                        onOpenUrl("${baseCheckout}${separator}session=${invoice.checkoutSessionId}&plan=${plan.code}")
                        _feedbackMessage.value = "تم فتح بوابة الدفع. لن يتم تفعيل الخطة إلا بعد التحقق من الخادم (Webhook)."
                    } else {
                        _feedbackMessage.value = "تم إنشاء فاتورة معلّقة (${invoice.checkoutSessionId}). يرجى ربط رابط خادم الدفع أو Stripe Checkout في لوحة الإدارة لإتمام التحقق الحقيقي."
                    }
                }
                .onFailure {
                    _feedbackMessage.value = "تعذر إنشاء الفاتورة: ${it.localizedMessage}"
                }
        }
    }

    fun verifyInvoicePayment(invoice: BillingInvoice) {
        viewModelScope.launch {
            val webhookUrl = platformConfig.value.paymentWebhookVerifyUrl
            val res = networkAdapters.verifyPaymentViaWebhook(
                webhookUrl, invoice.checkoutSessionId, currentUserId, invoice.planId
            )
            _feedbackMessage.value = res.message
        }
    }

    fun cancelInvoice(invoiceId: String) {
        viewModelScope.launch {
            repository.cancelInvoice(currentUserId, invoiceId)
        }
    }

    // --- PROFILE & SUPPORT ---

    fun updateProfile(displayName: String, companyName: String, bio: String) {
        viewModelScope.launch {
            repository.updateUserProfile(currentUserId, displayName, companyName, bio)
                .onSuccess { _feedbackMessage.value = "تم تحديث الملف الشخصي." }
                .onFailure { _feedbackMessage.value = "فشل التحديث: ${it.localizedMessage}" }
        }
    }

    fun submitSupportTicket(subject: String, message: String) {
        val email = Firebase.auth.currentUser?.email.orEmpty()
        viewModelScope.launch {
            repository.createSupportTicket(currentUserId, email, subject, message)
                .onSuccess { _feedbackMessage.value = "تم إرسال تذكرة الدعم الفني بنجاح." }
                .onFailure { _feedbackMessage.value = "فشل الإرسال: ${it.localizedMessage}" }
        }
    }

    // --- ADMIN ACTIONS ---

    fun adminSeedPlans() {
        viewModelScope.launch {
            repository.adminSeedPlans()
                .onSuccess { _feedbackMessage.value = "تمت مزامنة خطط الأسعار في قاعدة البيانات." }
                .onFailure { _feedbackMessage.value = "فشل الحفظ: ${it.localizedMessage}" }
        }
    }

    fun adminUpdatePlan(plan: SubscriptionPlan) {
        viewModelScope.launch {
            repository.adminSavePlan(plan)
                .onSuccess { _feedbackMessage.value = "تم تحديث الخطة (${plan.nameAr})." }
                .onFailure { _feedbackMessage.value = "فشل التحديث: ${it.localizedMessage}" }
        }
    }

    fun adminSaveConfig(config: PlatformConfig) {
        viewModelScope.launch {
            repository.adminSavePlatformConfig(config)
                .onSuccess { _feedbackMessage.value = "تم حفظ إعدادات المنصة." }
                .onFailure { _feedbackMessage.value = "فشل الحفظ: ${it.localizedMessage}" }
        }
    }

    fun connectBackendJwtSession(
        isRegister: Boolean,
        email: String,
        password: String,
        displayName: String
    ) {
        val backendUrl = platformConfig.value.jwtAuthBackendUrl.trim()
        if (backendUrl.isBlank()) {
            _feedbackMessage.value = "يرجى ضبط رابط خادم JWT (jwtAuthBackendUrl) في لوحة الإدارة أولاً."
            return
        }
        viewModelScope.launch {
            backendAuthClient.authenticate(
                backendBaseUrl = backendUrl,
                isRegister = isRegister,
                email = email,
                password = password,
                displayName = displayName
            ).onSuccess { session ->
                jwtSessionStore?.saveSession(session.backendUrl, session.accessToken, session.refreshToken)
                _jwtSessionState.value = session
                _feedbackMessage.value = "تم ربط جلسة JWT الآمنة بنجاح (${session.claims?.role?.labelAr})."
            }.onFailure { err ->
                _jwtSessionState.value = _jwtSessionState.value.copy(lastError = err.localizedMessage)
                _feedbackMessage.value = err.localizedMessage ?: "فشل الاتصال بخادم JWT"
            }
        }
    }

    fun refreshBackendJwtSession() {
        val current = _jwtSessionState.value
        viewModelScope.launch {
            backendAuthClient.refreshSession(current)
                .onSuccess { updated ->
                    jwtSessionStore?.saveSession(updated.backendUrl, updated.accessToken, updated.refreshToken)
                    _jwtSessionState.value = updated
                    _feedbackMessage.value = "تم تجديد رمز JWT وتحديث حالة الاشتراك."
                }
                .onFailure { err ->
                    _feedbackMessage.value = err.localizedMessage ?: "تعذر تجديد رمز JWT."
                }
        }
    }

    fun disconnectBackendJwtSession() {
        jwtSessionStore?.clearSession()
        _jwtSessionState.value = JwtSessionState()
        _feedbackMessage.value = "تم إنهاء جلسة JWT المحلية."
    }

    fun adminAdjustUser(
        targetUid: String,
        planId: String,
        creditsBalance: Long,
        role: String = "user",
        subscriptionStatus: String = SubscriptionStatus.FREE.name
    ) {
        viewModelScope.launch {
            repository.adminUpdateUserCreditsAndPlan(
                targetUid = targetUid,
                newPlanId = planId,
                newCreditsBalance = creditsBalance,
                newRole = role,
                newSubscriptionStatus = subscriptionStatus
            )
                .onSuccess { _feedbackMessage.value = "تم تحديث صلاحية واشتراك ورصيد المستخدم." }
                .onFailure { _feedbackMessage.value = "فشل التحديث: ${it.localizedMessage}" }
        }
    }

    fun adminReplyTicket(ticketId: String, status: String, reply: String) {
        viewModelScope.launch {
            repository.adminReplySupportTicket(ticketId, status, reply)
                .onSuccess { _feedbackMessage.value = "تم تحديث التذكرة." }
                .onFailure { _feedbackMessage.value = "فشل التحديث: ${it.localizedMessage}" }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repository.deleteProject(currentUserId, projectId)
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            repository.deleteTask(currentUserId, taskId)
        }
    }

    fun loadBitmapFromPath(path: String): Bitmap? = aiService.loadBitmapFromPath(path)

    companion object {
        fun provideFactory(currentUserId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
                MainViewModel(
                    repository = FirestoreRepository(app),
                    aiService = AiAgentService(),
                    networkAdapters = NetworkAdapters(),
                    currentUserId = currentUserId,
                    jwtSessionStore = SecureJwtSessionStore(app.applicationContext),
                    backendAuthClient = BackendAuthClient()
                )
            }
        }
    }
}
