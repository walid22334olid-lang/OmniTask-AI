package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.model.AgentTask
import com.example.data.model.AgentToolType
import com.example.data.model.CreditTransaction
import com.example.data.model.PlatformConfig
import com.example.data.model.ProjectItem
import com.example.data.model.SubscriptionPlan
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportTicket
import com.example.data.model.TaskStatus
import com.example.data.model.UsageLog
import com.example.data.model.UserProfile
import com.example.data.model.UserRole
import com.example.data.network.JwtSessionState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.QuickCopyShareActions
import com.example.ui.components.SectionHeader
import com.example.ui.components.SocialSupportButtonsRow
import com.example.ui.components.StatusChip
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError

@Composable
fun ProjectsScreen(
    projects: List<ProjectItem>,
    onDeleteProject: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader("مشاريعي", "جميع المشاريع المحفوظة في قاعدة البيانات السحابية.")
        }
        if (projects.isEmpty()) {
            item {
                EmptyStatePanel(Icons.Filled.Folder, "لا توجد مشاريع بعد", "أنشئ موقعاً أو متجراً أو مهمة ذكاء اصطناعي وسيظهر مشروعك هنا.")
            }
        } else {
            items(projects, key = { it.id }) { proj ->
                GlassCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(proj.name, style = MaterialTheme.typography.titleMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(proj.type, CyanPrimary)
                                IconButton(onClick = { onDeleteProject(proj.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "حذف المشروع", tint = RoseError)
                                }
                            }
                        }
                        Text(proj.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun TasksHistoryScreen(
    tasks: List<AgentTask>,
    onDeleteTask: (String) -> Unit
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader("سجل المهام الذكية", "تاريخ جميع المهام ونتائجها محفوظة في Firestore.")
        }
        if (tasks.isEmpty()) {
            item {
                EmptyStatePanel(Icons.Filled.TaskAlt, "لا توجد مهام بعد", "ابدأ بإعطاء الوكيل الذكي أي طلب من الشاشة الرئيسية.")
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                val statusEnum = TaskStatus.safeFrom(task.status)
                GlassCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusChip(AgentToolType.safeFrom(task.detectedTool).labelAr, AmberSecondary)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(
                                    statusEnum.labelAr,
                                    when (statusEnum) {
                                        TaskStatus.COMPLETED -> EmeraldSuccess
                                        TaskStatus.FAILED -> RoseError
                                        else -> CyanPrimary
                                    }
                                )
                                IconButton(onClick = { onDeleteTask(task.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "حذف المهمة", tint = RoseError)
                                }
                            }
                        }
                        Text(task.prompt, style = MaterialTheme.typography.titleSmall)
                        if (task.resultSummary.isNotBlank()) {
                            Text(task.resultSummary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (task.errorMessage.isNotBlank()) {
                            Text(task.errorMessage, style = MaterialTheme.typography.bodySmall, color = RoseError)
                        }
                        if (task.resultContent.isNotBlank()) {
                            QuickCopyShareActions(context, task.prompt.take(30), task.resultContent)
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun UsageLogsScreen(
    profile: UserProfile?,
    logs: List<UsageLog>,
    creditTransactions: List<CreditTransaction> = emptyList()
) {
    val subStatus = SubscriptionStatus.safeFrom(profile?.subscriptionStatus)
    val userRole = UserRole.safeFrom(profile?.role)
    val subColor = when {
        subStatus.isPaidActive -> EmeraldSuccess
        subStatus == SubscriptionStatus.PENDING_WEBHOOK -> AmberSecondary
        else -> RoseError
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader("الاستخدام وإدارة الرصيد (Credits)", "تفاصيل رصيد النقاط، حالة الاشتراك المرتبطة بـ Stripe Webhook، ودفتر الحركات.")
        }
        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("الرصيد الحالي", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${profile?.creditsBalance ?: 0} نقطة", style = MaterialTheme.typography.headlineSmall, color = CyanPrimary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("إجمالي المستهلك", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${profile?.creditsUsed ?: 0} نقطة", style = MaterialTheme.typography.headlineSmall, color = AmberSecondary)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusChip("الدور: ${userRole.labelAr}", CyanPrimary)
                        StatusChip(subStatus.labelAr, subColor)
                    }
                }
            }
        }

        if (creditTransactions.isNotEmpty()) {
            item {
                Text("دفتر حركات الرصيد (Credit Ledger)", style = MaterialTheme.typography.titleMedium)
            }
            items(creditTransactions, key = { "tx_${it.id}" }) { tx ->
                val isPositive = tx.delta >= 0L
                GlassCard {
                    Row(
                        modifier = Modifier.padding(14.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tx.reason.ifBlank { tx.operationType }, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "العملية: ${tx.operationType} • المنفذ: ${tx.actorRole} • الرصيد بعد: ${tx.balanceAfter}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusChip(
                            text = if (isPositive) "+${tx.delta}" else "${tx.delta}",
                            color = if (isPositive) EmeraldSuccess else AmberSecondary
                        )
                    }
                }
            }
        }

        item {
            Text("سجل استهلاك مهام الذكاء الاصطناعي", style = MaterialTheme.typography.titleMedium)
        }
        if (logs.isEmpty()) {
            item {
                EmptyStatePanel(Icons.Filled.Analytics, "لا توجد عمليات مسجلة", "سيتم تسجيل كل عملية ذكاء اصطناعي وتكلفتها هنا.")
            }
        } else {
            items(logs, key = { it.id }) { log ->
                GlassCard {
                    Row(
                        modifier = Modifier.padding(14.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(log.description.ifBlank { log.actionType }, style = MaterialTheme.typography.titleSmall)
                            Text("النموذج: ${log.modelUsed}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusChip("${log.creditsDelta} نقطة", AmberSecondary)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun SettingsAndProfileScreen(
    profile: UserProfile?,
    jwtSession: JwtSessionState = JwtSessionState(),
    jwtBackendConfigured: Boolean = false,
    onSaveProfile: (String, String, String) -> Unit,
    onConnectJwt: (isRegister: Boolean, email: String, password: String, displayName: String) -> Unit = { _, _, _, _ -> },
    onRefreshJwt: () -> Unit = {},
    onDisconnectJwt: () -> Unit = {},
    onSignOut: () -> Unit
) {
    var displayName by remember(profile?.displayName) { mutableStateOf(profile?.displayName.orEmpty()) }
    var companyName by remember(profile?.companyName) { mutableStateOf(profile?.companyName.orEmpty()) }
    var bio by remember(profile?.bio) { mutableStateOf(profile?.bio.orEmpty()) }

    var jwtEmail by remember(profile?.email) { mutableStateOf(profile?.email.orEmpty()) }
    var jwtPassword by remember { mutableStateOf("") }
    var jwtRegisterMode by remember { mutableStateOf(false) }

    val userRole = UserRole.safeFrom(profile?.role)
    val subStatus = SubscriptionStatus.safeFrom(profile?.subscriptionStatus)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader("الإعدادات والملف الشخصي", "تحديث بيانات الحساب والصلاحيات وإدارة جلسة JWT.")
        }

        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = CyanPrimary)
                        Column {
                            Text(profile?.email.orEmpty(), style = MaterialTheme.typography.titleSmall)
                            Text(
                                "الدور: ${userRole.labelAr} (${userRole.name}) • الاشتراك: ${subStatus.labelAr}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusChip("الخطة: ${(profile?.planId ?: "free").uppercase()}", CyanPrimary)
                        StatusChip(
                            subStatus.labelAr,
                            if (subStatus.isPaidActive) EmeraldSuccess else AmberSecondary
                        )
                    }

                    OutlinedTextField(value = displayName, onValueChange = { displayName = it }, label = { Text("الاسم الكامل") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = companyName, onValueChange = { companyName = it }, label = { Text("اسم الشركة / النشاط") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = bio, onValueChange = { bio = it }, label = { Text("نبذة تعريفية") }, minLines = 2, modifier = Modifier.fillMaxWidth())

                    Button(
                        onClick = { onSaveProfile(displayName, companyName, bio) },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("حفظ الإعدادات")
                    }

                    OutlinedButton(
                        onClick = onSignOut,
                        border = BorderStroke(1.dp, RoseError),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sign_out_button")
                    ) {
                        Icon(Icons.Filled.Logout, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("تسجيل الخروج")
                    }
                }
            }
        }

        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("بوابة مصادقة الخادم (JWT + Argon2id)", style = MaterialTheme.typography.titleMedium)
                    if (jwtSession.connected && jwtSession.claims != null) {
                        val claims = jwtSession.claims
                        StatusChip("جلسة JWT مفعلة ومشفرة", EmeraldSuccess)
                        Text(
                            "المعرف: ${claims.sub}\nالدور: ${claims.role.labelAr} • الخطة: ${claims.planId}\nالاشتراك: ${claims.subscriptionStatus.labelAr}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRefreshJwt, modifier = Modifier.weight(1f).height(44.dp)) {
                                Text("تجديد JWT")
                            }
                            OutlinedButton(
                                onClick = onDisconnectJwt,
                                border = BorderStroke(1.dp, RoseError),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError),
                                modifier = Modifier.height(44.dp)
                            ) {
                                Text("فصل")
                            }
                        }
                    } else if (jwtBackendConfigured) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { jwtRegisterMode = false },
                                border = BorderStroke(1.dp, if (!jwtRegisterMode) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) { Text("تسجيل دخول JWT") }
                            OutlinedButton(
                                onClick = { jwtRegisterMode = true },
                                border = BorderStroke(1.dp, if (jwtRegisterMode) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) { Text("حساب جديد (Argon2)") }
                        }
                        OutlinedTextField(value = jwtEmail, onValueChange = { jwtEmail = it }, label = { Text("البريد الإلكتروني") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            value = jwtPassword,
                            onValueChange = { jwtPassword = it },
                            label = { Text("كلمة المرور (10 أحرف على الأقل)") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { onConnectJwt(jwtRegisterMode, jwtEmail, jwtPassword, displayName) },
                            enabled = jwtEmail.isNotBlank() && jwtPassword.length >= 10,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("jwt_connect_button")
                        ) {
                            Text(if (jwtRegisterMode) "إنشاء حساب مشفر بـ Argon2id" else "ربط جلسة JWT")
                        }
                    } else {
                        Text(
                            "يتطلب الربط مع خادم JWT & Argon2id الخارجي ضبط رابط الخادم (jwtAuthBackendUrl) من لوحة تحكم الإدارة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun SupportScreen(
    tickets: List<SupportTicket>,
    onSubmitTicket: (String, String) -> Unit
) {
    val context = LocalContext.current
    var subject by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader("الدعم الفني والتواصل", "تواصل معنا مباشرة أو أرسل تذكرة دعم لمتابعتها.")
        }

        // Social support buttons ONLY — no phone number or raw URL text!
        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("قنوات التواصل السريع", style = MaterialTheme.typography.titleMedium)
                    SocialSupportButtonsRow(context = context)
                }
            }
        }

        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("إرسال تذكرة دعم فني", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = subject, onValueChange = { subject = it }, label = { Text("الموضوع") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("تفاصيل المشكلة أو الاستفسار") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            if (subject.isNotBlank() && message.isNotBlank()) {
                                onSubmitTicket(subject, message)
                                subject = ""
                                message = ""
                            }
                        },
                        enabled = subject.isNotBlank() && message.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(Icons.Filled.SupportAgent, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("إرسال التذكرة")
                    }
                }
            }
        }

        items(tickets, key = { it.id }) { ticket ->
            GlassCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(ticket.subject, style = MaterialTheme.typography.titleSmall)
                        StatusChip(ticket.status, if (ticket.status == "RESOLVED") EmeraldSuccess else AmberSecondary)
                    }
                    Text(ticket.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (ticket.adminReply.isNotBlank()) {
                        Text("رد الإدارة: ${ticket.adminReply}", style = MaterialTheme.typography.bodyMedium, color = CyanPrimary)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun AdminPanelScreen(
    isAdmin: Boolean,
    plans: List<SubscriptionPlan>,
    users: List<UserProfile>,
    tickets: List<SupportTicket>,
    platformConfig: PlatformConfig,
    onSeedPlans: () -> Unit,
    onUpdatePlan: (SubscriptionPlan) -> Unit,
    onSaveConfig: (PlatformConfig) -> Unit,
    onAdjustUser: (String, String, Long, String, String) -> Unit,
    onReplyTicket: (String, String, String) -> Unit
) {
    if (!isAdmin) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            EmptyStatePanel(
                Icons.Filled.AdminPanelSettings,
                "صلاحيات مقيدة",
                "لوحة الإدارة مخصصة لمشرفي المنصة المعتمدين فقط."
            )
        }
        return
    }

    var activeTab by remember { mutableIntStateOf(0) }
    var editingPlan by remember { mutableStateOf<SubscriptionPlan?>(null) }
    var editingUser by remember { mutableStateOf<UserProfile?>(null) }
    var replyingTicket by remember { mutableStateOf<SupportTicket?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader("لوحة تحكم الإدارة (Admin)", "إدارة الخطط والأسعار والـ Credits والمستخدمين والدعم وإعدادات الربط.")
        }

        item {
            TabRow(selectedTabIndex = activeTab) {
                listOf("الخطط والأسعار", "المستخدمون (${users.size})", "تذاكر الدعم", "إعدادات المنصة").forEachIndexed { idx, lbl ->
                    Tab(
                        selected = activeTab == idx,
                        onClick = { activeTab = idx },
                        text = { Text(lbl, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }
        }

        when (activeTab) {
            0 -> {
                item {
                    OutlinedButton(onClick = onSeedPlans, modifier = Modifier.fillMaxWidth()) {
                        Text("مزامنة الخطط الافتراضية في Firestore")
                    }
                }
                items(plans, key = { it.code }) { plan ->
                    GlassCard {
                        Row(
                            modifier = Modifier.padding(14.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${plan.nameAr} (${plan.code})", style = MaterialTheme.typography.titleMedium)
                                Text("$${plan.priceMonthlyUsd} • ${plan.monthlyCredits} نقطة", style = MaterialTheme.typography.bodyMedium, color = CyanPrimary)
                            }
                            Button(onClick = { editingPlan = plan }) { Text("تعديل") }
                        }
                    }
                }
            }
            1 -> {
                items(users, key = { it.userId }) { usr ->
                    val roleLabel = UserRole.safeFrom(usr.role).labelAr
                    val subLabel = SubscriptionStatus.safeFrom(usr.subscriptionStatus).labelAr
                    GlassCard {
                        Row(
                            modifier = Modifier.padding(14.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(usr.displayName, style = MaterialTheme.typography.titleSmall)
                                Text("${usr.email} • ${usr.planId} • ${usr.creditsBalance} نقطة", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("الدور: $roleLabel • الاشتراك: $subLabel", style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                            }
                            Button(onClick = { editingUser = usr }) { Text("إدارة") }
                        }
                    }
                }
            }
            2 -> {
                items(tickets, key = { it.id }) { ticket ->
                    GlassCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(ticket.subject, style = MaterialTheme.typography.titleSmall)
                                StatusChip(ticket.status, AmberSecondary)
                            }
                            Text(ticket.message, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { replyingTicket = ticket }) { Text("رد وتحديث الحالة") }
                        }
                    }
                }
            }
            3 -> {
                item {
                    var domain by remember(platformConfig) { mutableStateOf(platformConfig.platformDomain) }
                    var freeCredits by remember(platformConfig) { mutableStateOf(platformConfig.defaultFreeCredits.toString()) }
                    var stripeUrl by remember(platformConfig) { mutableStateOf(platformConfig.stripeCheckoutBaseUrl) }
                    var webhookUrl by remember(platformConfig) { mutableStateOf(platformConfig.paymentWebhookVerifyUrl) }
                    var registrarUrl by remember(platformConfig) { mutableStateOf(platformConfig.domainRegistrarApiUrl) }
                    var jwtBackendUrl by remember(platformConfig) { mutableStateOf(platformConfig.jwtAuthBackendUrl) }
                    var maint by remember(platformConfig) { mutableStateOf(platformConfig.maintenanceMode) }

                    GlassCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(value = domain, onValueChange = { domain = it }, label = { Text("دومين المنصة (مثل enjaz.cloud)") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = freeCredits, onValueChange = { freeCredits = it }, label = { Text("نقاط التسجيل المجانية") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = stripeUrl, onValueChange = { stripeUrl = it }, label = { Text("رابط Stripe Checkout Base URL") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = webhookUrl, onValueChange = { webhookUrl = it }, label = { Text("رابط Backend Payment Webhook Verify URL") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = jwtBackendUrl, onValueChange = { jwtBackendUrl = it }, label = { Text("رابط خادم JWT & Argon2 Auth Backend URL") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = registrarUrl, onValueChange = { registrarUrl = it }, label = { Text("رابط Domain Registrar API URL") }, modifier = Modifier.fillMaxWidth())
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = maint, onCheckedChange = { maint = it })
                                Text("وضع الصيانة")
                            }
                            Button(
                                onClick = {
                                    onSaveConfig(
                                        PlatformConfig(
                                            platformDomain = domain,
                                            defaultFreeCredits = freeCredits.toLongOrNull() ?: 100L,
                                            maintenanceMode = maint,
                                            stripeCheckoutBaseUrl = stripeUrl,
                                            paymentWebhookVerifyUrl = webhookUrl,
                                            domainRegistrarApiUrl = registrarUrl,
                                            jwtAuthBackendUrl = jwtBackendUrl
                                        )
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("حفظ إعدادات المنصة")
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    editingPlan?.let { p ->
        var price by remember { mutableStateOf(p.priceMonthlyUsd.toString()) }
        var credits by remember { mutableStateOf(p.monthlyCredits.toString()) }
        var featuresText by remember { mutableStateOf(p.features.joinToString("\n")) }
        AlertDialog(
            onDismissRequest = { editingPlan = null },
            title = { Text("تعديل خطة ${p.nameAr}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text("السعر الشهري ($)") })
                    OutlinedTextField(value = credits, onValueChange = { credits = it }, label = { Text("عدد الـ Credits") })
                    OutlinedTextField(value = featuresText, onValueChange = { featuresText = it }, label = { Text("المميزات (سطر لكل ميزة)") }, minLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdatePlan(
                        p.copy(
                            priceMonthlyUsd = price.toDoubleOrNull() ?: p.priceMonthlyUsd,
                            monthlyCredits = credits.toLongOrNull() ?: p.monthlyCredits,
                            features = featuresText.lines().map { it.trim() }.filter { it.isNotBlank() }
                        )
                    )
                    editingPlan = null
                }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { editingPlan = null }) { Text("إلغاء") } }
        )
    }

    editingUser?.let { u ->
        var planId by remember { mutableStateOf(u.planId) }
        var role by remember { mutableStateOf(UserRole.safeFrom(u.role).code) }
        var subStatus by remember { mutableStateOf(SubscriptionStatus.safeFrom(u.subscriptionStatus).name) }
        var credits by remember { mutableStateOf(u.creditsBalance.toString()) }
        AlertDialog(
            onDismissRequest = { editingUser = null },
            title = { Text("إدارة حساب ${u.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("الدور (Role):", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("user", "admin").forEach { r ->
                            OutlinedButton(
                                onClick = { role = r },
                                border = BorderStroke(1.dp, if (role == r) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) { Text(r) }
                        }
                    }
                    Text("الخطة (Plan):", style = MaterialTheme.typography.labelMedium)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("free", "starter", "pro", "business").forEach { code ->
                            OutlinedButton(
                                onClick = { planId = code },
                                border = BorderStroke(1.dp, if (planId == code) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) { Text(code) }
                        }
                    }
                    Text("حالة Stripe Subscription:", style = MaterialTheme.typography.labelMedium)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("FREE", "PENDING_WEBHOOK", "ACTIVE", "TRIALING", "PAST_DUE", "CANCELED").forEach { st ->
                            OutlinedButton(
                                onClick = { subStatus = st },
                                border = BorderStroke(1.dp, if (subStatus == st) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) { Text(st) }
                        }
                    }
                    OutlinedTextField(value = credits, onValueChange = { credits = it }, label = { Text("رصيد الـ Credits") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    onAdjustUser(u.userId, planId, credits.toLongOrNull() ?: u.creditsBalance, role, subStatus)
                    editingUser = null
                }) { Text("تحديث") }
            },
            dismissButton = { TextButton(onClick = { editingUser = null }) { Text("إلغاء") } }
        )
    }

    replyingTicket?.let { t ->
        var status by remember { mutableStateOf("RESOLVED") }
        var reply by remember { mutableStateOf(t.adminReply) }
        AlertDialog(
            onDismissRequest = { replyingTicket = null },
            title = { Text("الرد على التذكرة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("OPEN", "IN_PROGRESS", "RESOLVED").forEach { st ->
                            OutlinedButton(
                                onClick = { status = st },
                                border = BorderStroke(1.dp, if (status == st) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) { Text(st) }
                        }
                    }
                    OutlinedTextField(value = reply, onValueChange = { reply = it }, label = { Text("الرد") }, minLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onReplyTicket(t.id, status, reply)
                    replyingTicket = null
                }) { Text("إرسال") }
            },
            dismissButton = { TextButton(onClick = { replyingTicket = null }) { Text("إلغاء") } }
        )
    }
}
