package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.signOutUser
import com.example.data.model.UiState
import com.example.ui.components.CreditsBadge
import com.example.ui.viewmodel.DashboardSection
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainDashboardScaffold(
    currentUserId: String,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val viewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = MainViewModel.provideFactory(currentUserId)
    )

    val profileState by viewModel.userProfile.collectAsStateWithLifecycle()
    val tasksState by viewModel.tasks.collectAsStateWithLifecycle()
    val projectsState by viewModel.projects.collectAsStateWithLifecycle()
    val websitesState by viewModel.websites.collectAsStateWithLifecycle()
    val storesState by viewModel.stores.collectAsStateWithLifecycle()
    val imagesState by viewModel.images.collectAsStateWithLifecycle()
    val filesState by viewModel.files.collectAsStateWithLifecycle()
    val domainsState by viewModel.domains.collectAsStateWithLifecycle()
    val usageState by viewModel.usageLogs.collectAsStateWithLifecycle()
    val creditTxState by viewModel.creditTransactions.collectAsStateWithLifecycle()
    val invoicesState by viewModel.invoices.collectAsStateWithLifecycle()
    val plansState by viewModel.plans.collectAsStateWithLifecycle()
    val ticketsState by viewModel.supportTickets.collectAsStateWithLifecycle()
    val platformConfig by viewModel.platformConfig.collectAsStateWithLifecycle()
    val jwtSession by viewModel.jwtSessionState.collectAsStateWithLifecycle()
    val isAdmin by viewModel.isAdmin.collectAsStateWithLifecycle()
    val adminUsers by viewModel.adminUsers.collectAsStateWithLifecycle()

    val selectedStoreId by viewModel.selectedStoreId.collectAsStateWithLifecycle()
    val storeProducts by viewModel.selectedStoreProducts.collectAsStateWithLifecycle()
    val storeOrders by viewModel.selectedStoreOrders.collectAsStateWithLifecycle()
    val cart by viewModel.cart.collectAsStateWithLifecycle()

    val agentProgress by viewModel.agentProgress.collectAsStateWithLifecycle()
    val imageLoading by viewModel.imageStudioLoading.collectAsStateWithLifecycle()
    val imageError by viewModel.imageStudioError.collectAsStateWithLifecycle()
    val fileAnalyzing by viewModel.fileAnalyzing.collectAsStateWithLifecycle()
    val livePublicSite by viewModel.livePublicSite.collectAsStateWithLifecycle()
    val feedback by viewModel.feedbackMessage.collectAsStateWithLifecycle()

    var currentSection by rememberSaveable { mutableStateOf(DashboardSection.HOME) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(feedback) {
        feedback?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearFeedback()
        }
    }

    if (currentSection != DashboardSection.HOME) {
        BackHandler {
            currentSection = DashboardSection.HOME
        }
    }

    val profile = (profileState as? UiState.Success)?.data
    val tasks = (tasksState as? UiState.Success)?.data.orEmpty()
    val projects = (projectsState as? UiState.Success)?.data.orEmpty()
    val websites = (websitesState as? UiState.Success)?.data.orEmpty()
    val stores = (storesState as? UiState.Success)?.data.orEmpty()
    val images = (imagesState as? UiState.Success)?.data.orEmpty()
    val files = (filesState as? UiState.Success)?.data.orEmpty()
    val domains = (domainsState as? UiState.Success)?.data.orEmpty()
    val usageLogs = (usageState as? UiState.Success)?.data.orEmpty()
    val creditTransactions = (creditTxState as? UiState.Success)?.data.orEmpty()
    val invoices = (invoicesState as? UiState.Success)?.data.orEmpty()
    val plans = (plansState as? UiState.Success)?.data.orEmpty()
    val tickets = (ticketsState as? UiState.Success)?.data.orEmpty()

    val allSections = remember(isAdmin) {
        DashboardSection.entries.filter { it != DashboardSection.ADMIN || isAdmin }
    }

    val bottomPrimarySections = listOf(
        DashboardSection.HOME,
        DashboardSection.WEBSITES,
        DashboardSection.STORES,
        DashboardSection.IMAGES,
        DashboardSection.SUBSCRIPTION
    )

    fun sectionIcon(sec: DashboardSection): ImageVector = when (sec) {
        DashboardSection.HOME -> Icons.Filled.Home
        DashboardSection.EXECUTE_TASK -> Icons.Filled.AutoAwesome
        DashboardSection.PROJECTS -> Icons.Filled.Folder
        DashboardSection.WEBSITES -> Icons.Filled.Language
        DashboardSection.STORES -> Icons.Filled.ShoppingBag
        DashboardSection.IMAGES -> Icons.Filled.Image
        DashboardSection.FILES -> Icons.Filled.Description
        DashboardSection.DOMAINS -> Icons.Filled.Dns
        DashboardSection.SUBSCRIPTION -> Icons.Filled.WorkspacePremium
        DashboardSection.INVOICES -> Icons.Filled.ReceiptLong
        DashboardSection.USAGE -> Icons.Filled.Analytics
        DashboardSection.SETTINGS -> Icons.Filled.Settings
        DashboardSection.SUPPORT -> Icons.Filled.SupportAgent
        DashboardSection.ADMIN -> Icons.Filled.AdminPanelSettings
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(290.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "إنجاز AI — لوحة التحكم",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                    allSections.forEach { sec ->
                        NavigationDrawerItem(
                            selected = currentSection == sec,
                            onClick = {
                                currentSection = sec
                                scope.launch { drawerState.close() }
                            },
                            icon = { Icon(sectionIcon(sec), contentDescription = sec.labelAr) },
                            label = { Text(sec.labelAr) },
                            modifier = Modifier.testTag("nav_${sec.route}")
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideScreen = maxWidth >= 700.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        navigationIcon = {
                            if (!isWideScreen) {
                                IconButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("open_drawer_button")
                                ) {
                                    Icon(Icons.Filled.Menu, contentDescription = "فتح القائمة")
                                }
                            }
                        },
                        title = {
                            Text(
                                text = currentSection.labelAr,
                                style = MaterialTheme.typography.titleMedium
                            )
                        },
                        actions = {
                            CreditsBadge(
                                credits = profile?.creditsBalance ?: 0L,
                                planId = profile?.planId ?: "free",
                                modifier = Modifier.padding(end = 10.dp)
                            )
                        }
                    )
                },
                bottomBar = {
                    if (!isWideScreen) {
                        NavigationBar {
                            bottomPrimarySections.forEach { sec ->
                                NavigationBarItem(
                                    selected = currentSection == sec,
                                    onClick = { currentSection = sec },
                                    icon = { Icon(sectionIcon(sec), contentDescription = sec.labelAr) },
                                    label = { Text(sec.labelAr, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isWideScreen) {
                        NavigationRail(
                            modifier = Modifier
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .background(MaterialTheme.colorScheme.surface)
                        ) {
                            allSections.forEach { sec ->
                                NavigationRailItem(
                                    selected = currentSection == sec,
                                    onClick = { currentSection = sec },
                                    icon = { Icon(sectionIcon(sec), contentDescription = sec.labelAr) },
                                    label = { Text(sec.labelAr, maxLines = 1) }
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        when (currentSection) {
                            DashboardSection.HOME -> HomeAgentScreen(
                                isTaskOnlyMode = false,
                                profile = profile,
                                tasks = tasks,
                                projects = projects,
                                websites = websites,
                                agentProgress = agentProgress,
                                onExecutePrompt = { viewModel.executeAgentPrompt(context, it) },
                                onResetAgent = { viewModel.resetAgentProgress() },
                                onNavigate = { currentSection = it }
                            )
                            DashboardSection.EXECUTE_TASK -> {
                                var taskTab by rememberSaveable { mutableStateOf(0) }
                                Column(modifier = Modifier.fillMaxSize()) {
                                    androidx.compose.material3.TabRow(selectedTabIndex = taskTab) {
                                        androidx.compose.material3.Tab(
                                            selected = taskTab == 0,
                                            onClick = { taskTab = 0 },
                                            text = { Text("تنفيذ مهمة جديدة") }
                                        )
                                        androidx.compose.material3.Tab(
                                            selected = taskTab == 1,
                                            onClick = { taskTab = 1 },
                                            text = { Text("سجل المهام (${tasks.size})") }
                                        )
                                    }
                                    if (taskTab == 0) {
                                        HomeAgentScreen(
                                            isTaskOnlyMode = true,
                                            profile = profile,
                                            tasks = tasks,
                                            projects = projects,
                                            websites = websites,
                                            agentProgress = agentProgress,
                                            onExecutePrompt = { viewModel.executeAgentPrompt(context, it) },
                                            onResetAgent = { viewModel.resetAgentProgress() },
                                            onNavigate = { currentSection = it }
                                        )
                                    } else {
                                        TasksHistoryScreen(
                                            tasks = tasks,
                                            onDeleteTask = { viewModel.deleteTask(it) }
                                        )
                                    }
                                }
                            }
                            DashboardSection.PROJECTS -> ProjectsScreen(
                                projects = projects,
                                onDeleteProject = { viewModel.deleteProject(it) }
                            )
                            DashboardSection.WEBSITES -> WebsiteStudioScreen(
                                websites = websites,
                                livePublicSite = livePublicSite,
                                onPublish = { site, repub -> viewModel.publishWebsite(site, repub) },
                                onUnpublish = { viewModel.unpublishWebsite(it) },
                                onEditSave = { id, name, html, st, sd -> viewModel.updateWebsite(id, name, html, st, sd) },
                                onOpenPublishedSite = { viewModel.openPublishedSite(it) },
                                onClosePublishedSite = { viewModel.closePublishedSite() },
                                onCreateWithAiClick = { currentSection = DashboardSection.HOME }
                            )
                            DashboardSection.STORES -> StoreBuilderScreen(
                                stores = stores,
                                selectedStoreId = selectedStoreId,
                                products = storeProducts,
                                orders = storeOrders,
                                cart = cart,
                                onSelectStore = { viewModel.selectStore(it) },
                                onCreateStore = { n, c, d -> viewModel.createNewStore(n, c, d) },
                                onAddProduct = { n, cat, desc, p, s, sku -> viewModel.addProductToSelectedStore(n, cat, desc, p, s, sku) },
                                onDeleteProduct = { viewModel.deleteProduct(it) },
                                onAddToCart = { viewModel.addToCart(it) },
                                onRemoveFromCart = { viewModel.removeFromCart(it) },
                                onCheckoutCart = { cn, ce, cp, cod -> viewModel.checkoutCart(cn, ce, cp, cod) },
                                onUpdateOrderStatus = { id, st -> viewModel.updateOrderStatus(id, st) },
                                onConfigureGateway = { sid, gw, wh -> viewModel.configureStoreGateway(sid, gw, wh) }
                            )
                            DashboardSection.IMAGES -> ImageStudioScreen(
                                images = images,
                                isLoading = imageLoading,
                                errorMessage = imageError,
                                loadBitmap = { viewModel.loadBitmapFromPath(it) },
                                onRunImageOp = { p, bmp, op, ar -> viewModel.runImageStudio(context, p, bmp, op, ar) },
                                onDeleteImage = { viewModel.deleteImageRecord(it) }
                            )
                            DashboardSection.FILES -> FileAnalyzerScreen(
                                files = files,
                                isAnalyzing = fileAnalyzing,
                                onAnalyzeUri = { uri, q -> viewModel.analyzeUploadedFile(context, uri, q) }
                            )
                            DashboardSection.DOMAINS -> DomainsScreen(
                                domains = domains,
                                websites = websites,
                                platformConfig = platformConfig,
                                onLookupDomain = { d, site -> viewModel.lookupAndSaveDomain(d, site) },
                                onReverifyDns = { viewModel.reverifyDomainDns(it) },
                                onDeleteDomain = { viewModel.deleteDomain(it) }
                            )
                            DashboardSection.SUBSCRIPTION -> SubscriptionPlansScreen(
                                profile = profile,
                                plans = plans,
                                onStartCheckout = { plan, prov, open -> viewModel.startSubscriptionCheckout(plan, prov, open) }
                            )
                            DashboardSection.INVOICES -> InvoicesScreen(
                                invoices = invoices,
                                onVerifyWebhook = { viewModel.verifyInvoicePayment(it) },
                                onCancelInvoice = { viewModel.cancelInvoice(it) }
                            )
                            DashboardSection.USAGE -> UsageLogsScreen(
                                profile = profile,
                                logs = usageLogs,
                                creditTransactions = creditTransactions
                            )
                            DashboardSection.SETTINGS -> SettingsAndProfileScreen(
                                profile = profile,
                                jwtSession = jwtSession,
                                jwtBackendConfigured = platformConfig.jwtAuthBackendUrl.isNotBlank(),
                                onSaveProfile = { d, c, b -> viewModel.updateProfile(d, c, b) },
                                onConnectJwt = { reg, email, pass, name ->
                                    viewModel.connectBackendJwtSession(reg, email, pass, name)
                                },
                                onRefreshJwt = { viewModel.refreshBackendJwtSession() },
                                onDisconnectJwt = { viewModel.disconnectBackendJwtSession() },
                                onSignOut = {
                                    viewModel.disconnectBackendJwtSession()
                                    signOutUser(credentialManager, scope, onSignedOut)
                                }
                            )
                            DashboardSection.SUPPORT -> SupportScreen(
                                tickets = tickets,
                                onSubmitTicket = { s, m -> viewModel.submitSupportTicket(s, m) }
                            )
                            DashboardSection.ADMIN -> AdminPanelScreen(
                                isAdmin = isAdmin,
                                plans = plans,
                                users = adminUsers,
                                tickets = tickets,
                                platformConfig = platformConfig,
                                onSeedPlans = { viewModel.adminSeedPlans() },
                                onUpdatePlan = { viewModel.adminUpdatePlan(it) },
                                onSaveConfig = { viewModel.adminSaveConfig(it) },
                                onAdjustUser = { uid, pid, cr, role, st ->
                                    viewModel.adminAdjustUser(uid, pid, cr, role, st)
                                },
                                onReplyTicket = { tid, st, r -> viewModel.adminReplyTicket(tid, st, r) }
                            )
                        }
                    }
                }
            }
        }
    }
}
