package com.example

import android.content.Context
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.example.data.model.AgentTask
import com.example.data.model.AgentToolType
import com.example.data.model.AnalyzedFileRecord
import android.util.Base64
import com.example.data.model.CreditTransaction
import com.example.data.model.DomainRecord
import com.example.data.model.GeneratedImageRecord
import com.example.data.model.PlatformConfig
import com.example.data.model.ProjectItem
import com.example.data.model.StoreOrder
import com.example.data.model.StoreProduct
import com.example.data.model.StoreProject
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportTicket
import com.example.data.model.TaskStatus
import com.example.data.model.UsageLog
import com.example.data.model.UserProfile
import com.example.data.model.UserRole
import com.example.data.model.WebsiteProject
import com.example.data.model.WebsiteStatus
import com.example.data.model.slugifyDomain
import com.example.data.network.EntitlementDecision
import com.example.data.network.JwtClaims
import com.example.data.network.JwtSessionState
import com.example.data.network.JwtTokenParser
import com.example.data.network.NetworkAdapters
import com.example.data.network.SubscriptionEntitlementGate
import com.example.data.repository.FirestoreRepository
import com.example.ui.screens.AdminPanelScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DomainsScreen
import com.example.ui.screens.FileAnalyzerScreen
import com.example.ui.screens.HomeAgentScreen
import com.example.ui.screens.ImageStudioScreen
import com.example.ui.screens.SettingsAndProfileScreen
import com.example.ui.screens.StoreBuilderScreen
import com.example.ui.screens.SubscriptionPlansScreen
import com.example.ui.screens.SupportScreen
import com.example.ui.screens.UsageLogsScreen
import com.example.ui.screens.WebsiteStudioScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.AgentLiveProgress
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class SaaSPlatformRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUpFirebase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
    }

    @Test
    fun `domain slugify and model enums work reliably`() {
        assertEquals("smart-tech-2026", slugifyDomain("Smart Tech 2026!@#"))
        assertTrue(slugifyDomain("موقع شركة", "site").startsWith("site-"))

        assertEquals(AgentToolType.WEBSITE, AgentToolType.safeFrom("website"))
        assertEquals(AgentToolType.GENERAL, AgentToolType.safeFrom("UNKNOWN_VALUE"))
        assertEquals(TaskStatus.COMPLETED, TaskStatus.safeFrom("COMPLETED"))
        assertEquals(TaskStatus.PLANNING, TaskStatus.safeFrom(null))
        assertEquals(WebsiteStatus.PUBLISHED, WebsiteStatus.safeFrom("published"))
        assertEquals(WebsiteStatus.DRAFT, WebsiteStatus.safeFrom("invalid"))
    }

    @Test
    fun `default plans catalog contains four ascending tiers`() {
        val plans = FirestoreRepository.defaultPlansCatalog()
        assertEquals(listOf("free", "starter", "pro", "business"), plans.map { it.code })
        assertEquals(0.0, plans[0].priceMonthlyUsd, 0.01)
        assertTrue(plans[2].popular)
        assertTrue(plans.all { it.monthlyCredits > 0L && it.features.isNotEmpty() })
    }

    @Test
    fun `network adapters enforce strict domain validation and webhook verification`() = runTest {
        val adapters = NetworkAdapters()
        val badDomain = adapters.checkDomainDnsAndAvailability("not valid domain", "edge.enjaz.cloud", "txt")
        assertTrue(badDomain.isFailure)

        val unconfiguredWebhook = adapters.verifyPaymentViaWebhook(
            webhookVerifyUrl = "",
            checkoutSessionId = "cs_test_123",
            userId = "u1",
            planId = "pro"
        )
        assertFalse(unconfiguredWebhook.verified)
        assertEquals("PENDING_VERIFICATION", unconfiguredWebhook.status)
    }

    @Test
    fun `theme enforces Arabic RTL layout direction`() {
        var detectedDirection: LayoutDirection? = null
        composeTestRule.setContent {
            MyApplicationTheme {
                detectedDirection = LocalLayoutDirection.current
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(LayoutDirection.Rtl, detectedDirection)
    }

    @Test
    fun `auth screen renders Google sign-in and support buttons without exposing raw URLs or phone numbers`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                AuthScreen(onAuthSuccess = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("whatsapp_support_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("facebook_support_button").performScrollTo().assertIsDisplayed()

        // Ensure raw phone number and Facebook URL never render as visible text
        composeTestRule.onNodeWithText("966506070878", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("1CFb9wHRsC", substring = true).assertDoesNotExist()
    }

    @Test
    fun `home agent screen accepts free prompt and triggers pipeline execution`() {
        var capturedPrompt = ""
        composeTestRule.setContent {
            MyApplicationTheme {
                HomeAgentScreen(
                    isTaskOnlyMode = false,
                    profile = UserProfile(userId = "u1", displayName = "أحمد", creditsBalance = 100L),
                    tasks = listOf(
                        AgentTask(
                            id = "t1",
                            userId = "u1",
                            prompt = "أنشئ لي موقع شركة",
                            detectedTool = AgentToolType.WEBSITE.name,
                            status = TaskStatus.COMPLETED.name,
                            resultSummary = "تم إنشاء الموقع بنجاح"
                        )
                    ),
                    projects = listOf(ProjectItem(id = "p1", name = "موقع تقنية", type = "WEBSITE")),
                    websites = emptyList(),
                    agentProgress = AgentLiveProgress(
                        active = false,
                        currentStage = 7,
                        detectedTool = AgentToolType.WEBSITE,
                        planSummary = "1. التخطيط 2. البناء",
                        statusText = "تم تسليم المهمة بنجاح"
                    ),
                    onExecutePrompt = { capturedPrompt = it },
                    onResetAgent = {},
                    onNavigate = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("agent_pipeline_stepper"))
        composeTestRule.onNodeWithTag("agent_pipeline_stepper").assertIsDisplayed()

        composeTestRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("execute_agent_button"))
        composeTestRule.onNodeWithTag("execute_agent_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("agent_prompt_input")
            .performTextInput("أنشئ لي متجر إلكتروني لبيع العطور")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("execute_agent_button").assertIsEnabled().performClick()
        composeTestRule.waitForIdle()

        assertEquals("أنشئ لي متجر إلكتروني لبيع العطور", capturedPrompt)
    }

    @Test
    fun `website studio hides public URL for draft site and shows publish controls`() {
        var publishedCalled = false
        val draftSite = WebsiteProject(
            id = "w1",
            userId = "u1",
            name = "شركة النخبة",
            slug = "elite-co",
            tagline = "حلول رقمية متقدمة",
            htmlContent = "<html><body><h1>Elite</h1></body></html>",
            status = WebsiteStatus.DRAFT.name,
            publicUrl = ""
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                WebsiteStudioScreen(
                    websites = listOf(draftSite),
                    livePublicSite = null,
                    onPublish = { _, _ -> publishedCalled = true },
                    onUnpublish = {},
                    onEditSave = { _, _, _, _, _ -> },
                    onOpenPublishedSite = {},
                    onClosePublishedSite = {},
                    onCreateWithAiClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("published_url_box").assertDoesNotExist()
        composeTestRule.onNodeWithTag("edit_website_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("publish_website_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertTrue(publishedCalled)
    }

    @Test
    fun `website studio displays real public URL and republish or unpublish actions when published`() {
        var openedSlug = ""
        var unpublished = false
        val liveSite = WebsiteProject(
            id = "w2",
            userId = "u1",
            name = "منصة السحاب",
            slug = "sahab-cloud",
            tagline = "خدمات سحابية",
            htmlContent = "<html><body><h1>Sahab</h1></body></html>",
            status = WebsiteStatus.PUBLISHED.name,
            publicUrl = "https://sahab-cloud.enjaz.cloud",
            version = 2L
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                WebsiteStudioScreen(
                    websites = listOf(liveSite),
                    livePublicSite = null,
                    onPublish = { _, _ -> },
                    onUnpublish = { unpublished = true },
                    onEditSave = { _, _, _, _, _ -> },
                    onOpenPublishedSite = { openedSlug = it },
                    onClosePublishedSite = {},
                    onCreateWithAiClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("published_url_box").assertIsDisplayed()
        composeTestRule.onNodeWithText("https://sahab-cloud.enjaz.cloud").assertIsDisplayed()
        composeTestRule.onNodeWithTag("copy_site_url_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("republish_website_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_site_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("sahab-cloud", openedSlug)

        composeTestRule.onNodeWithTag("unpublish_website_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(unpublished)
    }

    @Test
    fun `store builder renders products and supports adding to cart`() {
        var addedProduct: StoreProduct? = null
        val store = StoreProject(id = "s1", name = "متجر الأصالة", currency = "SAR")
        val product = StoreProduct(
            id = "pr1",
            storeId = "s1",
            name = "عود ملكي فاخر",
            category = "العطور",
            price = 250.0,
            stock = 12L,
            sku = "OUD-001"
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                StoreBuilderScreen(
                    stores = listOf(store),
                    selectedStoreId = "s1",
                    products = listOf(product),
                    orders = listOf(
                        StoreOrder(
                            id = "o1",
                            customerName = "سعيد",
                            customerPhone = "0500000000",
                            totalAmount = 250.0,
                            paymentStatus = "PENDING_VERIFICATION"
                        )
                    ),
                    cart = emptyList(),
                    onSelectStore = {},
                    onCreateStore = { _, _, _ -> },
                    onAddProduct = { _, _, _, _, _, _ -> },
                    onDeleteProduct = {},
                    onAddToCart = { addedProduct = it },
                    onRemoveFromCart = {},
                    onCheckoutCart = { _, _, _, _ -> },
                    onUpdateOrderStatus = { _, _ -> },
                    onConfigureGateway = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("new_store_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("عود ملكي فاخر").assertIsDisplayed()
        composeTestRule.onNodeWithText("أضف للسلة").performClick()
        composeTestRule.waitForIdle()
        assertEquals("pr1", addedProduct?.id)
    }

    @Test
    fun `image studio surfaces real errors and does not show fake success`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ImageStudioScreen(
                    images = listOf(
                        GeneratedImageRecord(
                            id = "img1",
                            prompt = "شعار تقني",
                            status = "FAILED",
                            errorMessage = "فشل الاتصال بالخادم (App Check)"
                        )
                    ),
                    isLoading = false,
                    errorMessage = "فشل توليد الصورة: تحقق من تفعيل الخدمة",
                    loadBitmap = { null },
                    onRunImageOp = { _, _, _, _ -> },
                    onDeleteImage = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("image_prompt_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("generate_image_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("فشل توليد الصورة: تحقق من تفعيل الخدمة").assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("فشل"))
        composeTestRule.onNodeWithText("فشل").assertIsDisplayed()
    }

    @Test
    fun `file analyzer renders upload button and extracted insights`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                FileAnalyzerScreen(
                    files = listOf(
                        AnalyzedFileRecord(
                            id = "f1",
                            fileName = "contract.pdf",
                            fileType = "application/pdf",
                            fileSizeBytes = 20480,
                            extractedInsights = "ملخص العقد البنود الأساسية"
                        )
                    ),
                    isAnalyzing = false,
                    onAnalyzeUri = { _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("upload_file_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("contract.pdf").assertIsDisplayed()
    }

    @Test
    fun `domains screen renders search input check button and DNS status`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                DomainsScreen(
                    domains = listOf(
                        DomainRecord(
                            id = "d1",
                            domainName = "brand.sa",
                            availabilityStatus = "REGISTERED",
                            dnsVerified = false,
                            sslStatus = "PENDING_DNS",
                            linkedSlug = "brand-site"
                        )
                    ),
                    websites = emptyList(),
                    platformConfig = PlatformConfig(),
                    onLookupDomain = { _, _ -> },
                    onReverifyDns = {},
                    onDeleteDomain = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("domain_search_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("domain_check_button").assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("brand.sa"))
        composeTestRule.onNodeWithText("brand.sa").assertIsDisplayed()
    }

    @Test
    fun `subscription plans screen displays all plan tiers`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                SubscriptionPlansScreen(
                    profile = UserProfile(planId = "free", creditsBalance = 100L),
                    plans = FirestoreRepository.defaultPlansCatalog(),
                    onStartCheckout = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("مجاني (Free)").assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("الاحترافية (Pro)"))
        composeTestRule.onNodeWithText("الاحترافية (Pro)").assertIsDisplayed()
    }

    @Test
    fun `admin panel restricts access for non-admin users`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                AdminPanelScreen(
                    isAdmin = false,
                    plans = FirestoreRepository.defaultPlansCatalog(),
                    users = emptyList(),
                    tickets = emptyList(),
                    platformConfig = PlatformConfig(),
                    onSeedPlans = {},
                    onUpdatePlan = {},
                    onSaveConfig = {},
                    onAdjustUser = { _, _, _, _, _ -> },
                    onReplyTicket = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("صلاحيات مقيدة").assertIsDisplayed()
    }

    @Test
    fun `admin panel renders management controls for verified admins`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                AdminPanelScreen(
                    isAdmin = true,
                    plans = FirestoreRepository.defaultPlansCatalog(),
                    users = listOf(UserProfile(userId = "u1", displayName = "عمر", email = "omar@example.com")),
                    tickets = listOf(SupportTicket(id = "tk1", subject = "استفسار", message = "أهلاً")),
                    platformConfig = PlatformConfig(),
                    onSeedPlans = {},
                    onUpdatePlan = {},
                    onSaveConfig = {},
                    onAdjustUser = { _, _, _, _, _ -> },
                    onReplyTicket = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("مزامنة الخطط الافتراضية في Firestore").assertIsDisplayed()
    }

    @Test
    fun `support screen renders WhatsApp and Facebook buttons without exposing raw phone or URL`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                SupportScreen(tickets = emptyList(), onSubmitTicket = { _, _ -> })
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("whatsapp_support_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("facebook_support_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("966506070878", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("1CFb9wHRsC", substring = true).assertDoesNotExist()
    }

    @Test
    fun `jwt token parser decodes role and subscription claims and rejects malformed tokens`() {
        val header = Base64.encodeToString(
            """{"alg":"HS256","typ":"JWT"}""".toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val expFuture = (System.currentTimeMillis() / 1000L) + 900L
        val payload = Base64.encodeToString(
            """{"sub":"usr_99","email":"admin@enjaz.cloud","role":"ADMIN","planId":"pro","subscriptionStatus":"ACTIVE","exp":$expFuture}""".toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val parsed = JwtTokenParser.parseClaimsOrNull("$header.$payload.fakesig")
        assertNotNull(parsed)
        assertEquals("usr_99", parsed?.sub)
        assertEquals(UserRole.ADMIN, parsed?.role)
        assertEquals("pro", parsed?.planId)
        assertEquals(SubscriptionStatus.ACTIVE, parsed?.subscriptionStatus)
        assertFalse(parsed!!.isExpired())

        assertNull(JwtTokenParser.parseClaimsOrNull("not.a.valid.jwt.token"))
        assertNull(JwtTokenParser.parseClaimsOrNull("badformat"))
    }

    @Test
    fun `subscription entitlement gate blocks unpaid or unverified Stripe subscriptions before AI execution`() {
        val now = 1_750_000_000L

        // Free user with sufficient credits is allowed
        val freeOk = SubscriptionEntitlementGate.evaluatePreAiExecution(
            profile = UserProfile(userId = "u1", planId = "free", creditsBalance = 20L, subscriptionStatus = "FREE"),
            requiredCredits = 10L,
            nowEpochSec = now
        )
        assertTrue(freeOk is EntitlementDecision.Allowed)

        // Paid plan with ACTIVE webhook verification and valid period is allowed
        val proActive = SubscriptionEntitlementGate.evaluatePreAiExecution(
            profile = UserProfile(
                userId = "u1",
                planId = "pro",
                creditsBalance = 100L,
                subscriptionStatus = "ACTIVE",
                subscriptionPeriodEndEpochSec = now + 3600L
            ),
            requiredCredits = 15L,
            nowEpochSec = now
        )
        assertTrue(proActive is EntitlementDecision.Allowed)

        // Paid plan stuck in PENDING_WEBHOOK must be blocked before running AI
        val pendingBlocked = SubscriptionEntitlementGate.evaluatePreAiExecution(
            profile = UserProfile(userId = "u1", planId = "pro", creditsBalance = 100L, subscriptionStatus = "PENDING_WEBHOOK"),
            requiredCredits = 15L,
            nowEpochSec = now
        )
        assertTrue(pendingBlocked is EntitlementDecision.Denied)

        // PAST_DUE or CANCELED subscription must be blocked before running AI
        val pastDueBlocked = SubscriptionEntitlementGate.evaluatePreAiExecution(
            profile = UserProfile(userId = "u1", planId = "starter", creditsBalance = 500L, subscriptionStatus = "PAST_DUE"),
            requiredCredits = 5L,
            nowEpochSec = now
        )
        assertTrue(pastDueBlocked is EntitlementDecision.Denied)

        // Expired period must be blocked
        val expiredBlocked = SubscriptionEntitlementGate.evaluatePreAiExecution(
            profile = UserProfile(
                userId = "u1",
                planId = "pro",
                creditsBalance = 500L,
                subscriptionStatus = "ACTIVE",
                subscriptionPeriodEndEpochSec = now - 60L
            ),
            requiredCredits = 5L,
            nowEpochSec = now
        )
        assertTrue(expiredBlocked is EntitlementDecision.Denied)

        // Insufficient credits must be blocked
        val lowCreditsBlocked = SubscriptionEntitlementGate.evaluatePreAiExecution(
            profile = UserProfile(userId = "u1", planId = "free", creditsBalance = 4L, subscriptionStatus = "FREE"),
            requiredCredits = 10L,
            nowEpochSec = now
        )
        assertTrue(lowCreditsBlocked is EntitlementDecision.Denied)
    }

    @Test
    fun `usage logs screen displays role, Stripe subscription status, and credit ledger entries`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                UsageLogsScreen(
                    profile = UserProfile(
                        userId = "u1",
                        role = "admin",
                        planId = "pro",
                        creditsBalance = 4985L,
                        creditsUsed = 15L,
                        subscriptionStatus = "ACTIVE"
                    ),
                    logs = listOf(
                        UsageLog(
                            id = "l1",
                            actionType = "WEBSITE",
                            modelUsed = "gemini-3.8-flash",
                            creditsDelta = -15L,
                            description = "موقع شركة"
                        )
                    ),
                    creditTransactions = listOf(
                        CreditTransaction(
                            id = "tx1",
                            delta = -15L,
                            balanceAfter = 4985L,
                            operationType = "WEBSITE",
                            reason = "بناء موقع شركة",
                            actorRole = "USER"
                        )
                    )
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("الدور: مشرف", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("اشتراك نشط", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("بناء موقع شركة").assertIsDisplayed()
    }

    @Test
    fun `settings screen shows active JWT session claims`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                SettingsAndProfileScreen(
                    profile = UserProfile(userId = "u1", displayName = "عمر", email = "omar@enjaz.cloud", role = "admin", planId = "pro", subscriptionStatus = "ACTIVE"),
                    jwtSession = JwtSessionState(
                        connected = true,
                        backendUrl = "https://auth.enjaz.cloud",
                        accessToken = "tok",
                        refreshToken = "ref",
                        claims = JwtClaims(
                            sub = "usr_1",
                            email = "omar@enjaz.cloud",
                            role = UserRole.ADMIN,
                            planId = "pro",
                            subscriptionStatus = SubscriptionStatus.ACTIVE,
                            expEpochSec = (System.currentTimeMillis() / 1000L) + 900L
                        )
                    ),
                    jwtBackendConfigured = true,
                    onSaveProfile = { _, _, _ -> },
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("جلسة JWT مفعلة ومشفرة"))
        composeTestRule.onNodeWithText("جلسة JWT مفعلة ومشفرة").assertIsDisplayed()
    }
}
