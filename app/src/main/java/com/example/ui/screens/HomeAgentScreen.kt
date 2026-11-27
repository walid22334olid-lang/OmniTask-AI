package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AgentTask
import com.example.data.model.AgentToolType
import com.example.data.model.ProjectItem
import com.example.data.model.TaskStatus
import com.example.data.model.UserProfile
import com.example.data.model.WebsiteProject
import com.example.ui.components.AgentPipelineStepper
import com.example.ui.components.GlassCard
import com.example.ui.components.QuickCopyShareActions
import com.example.ui.components.StatusChip
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RoseError
import com.example.ui.viewmodel.AgentLiveProgress
import com.example.ui.viewmodel.DashboardSection

@Composable
fun HomeAgentScreen(
    isTaskOnlyMode: Boolean,
    profile: UserProfile?,
    tasks: List<AgentTask>,
    projects: List<ProjectItem>,
    websites: List<WebsiteProject>,
    agentProgress: AgentLiveProgress,
    onExecutePrompt: (String) -> Unit,
    onResetAgent: () -> Unit,
    onNavigate: (DashboardSection) -> Unit
) {
    val context = LocalContext.current
    var promptText by rememberSaveable { mutableStateOf("") }

    val quickExamples = listOf(
        "أنشئ لي موقع شركة تقنية حديثة",
        "أنشئ لي متجر إلكتروني لبيع الساعات والعطور",
        "صمم شعاراً احترافياً لشركة ذكاء اصطناعي",
        "اكتب مقالاً متوافقاً مع SEO عن التجارة الإلكترونية",
        "برمج لي أداة حاسبة زكاة وضرائب بلغة Kotlin"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        if (!isTaskOnlyMode) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(20.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_banner_1795715743185),
                        contentDescription = "بانر منصة إنجاز",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(ObsidianBg.copy(alpha = 0.92f), ObsidianBg.copy(alpha = 0.4f))
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "مرحباً، ${profile?.displayName ?: "مستخدم إنجاز"}",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                        Text(
                            text = "الوكيل الذكي جاهز لتنفيذ مهامك تلقائياً بالكامل",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KpiMiniCard("المهام", tasks.size.toString(), Icons.Filled.TaskAlt, CyanPrimary, Modifier.weight(1f)) {
                        onNavigate(DashboardSection.EXECUTE_TASK)
                    }
                    KpiMiniCard("المشاريع", projects.size.toString(), Icons.Filled.Folder, AmberSecondary, Modifier.weight(1f)) {
                        onNavigate(DashboardSection.PROJECTS)
                    }
                    KpiMiniCard("المواقع", websites.size.toString(), Icons.Filled.Language, EmeraldSuccess, Modifier.weight(1f)) {
                        onNavigate(DashboardSection.WEBSITES)
                    }
                }
            }
        }

        // Main AI Agent Prompt Box
        item {
            GlassCard(
                borderColor = CyanPrimary.copy(alpha = 0.55f),
                modifier = Modifier.widthIn(max = 820.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "ذكاء اصطناعي",
                            tint = AmberSecondary
                        )
                        Text(
                            text = "✨ أنجز أي مهمة بالذكاء الاصطناعي",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Text(
                        text = "اكتب طلبك بحرية — يحدد الوكيل الأداة المناسبة تلقائياً (موقع، متجر، صورة، برمجة، كتابة، SEO) وينفذه خطوة بخطوة.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        placeholder = {
                            Text("مثال: أنشئ لي موقع شركة استشارات هندسية في الرياض مع صفحة تواصل وأسئلة شائعة...")
                        },
                        minLines = 3,
                        maxLines = 6,
                        enabled = !agentProgress.active,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent_prompt_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickExamples.forEach { sample ->
                            AssistChip(
                                onClick = { if (!agentProgress.active) promptText = sample },
                                label = { Text(sample, style = MaterialTheme.typography.labelMedium) },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onExecutePrompt(promptText) },
                            enabled = !agentProgress.active && promptText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanPrimary,
                                contentColor = Color(0xFF041E26)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("execute_agent_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "تنفيذ المهمة")
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (agentProgress.active) "جاري العمل..." else "ابدأ التنفيذ التلقائي",
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (!agentProgress.active && (agentProgress.currentStage > 0 || agentProgress.errorMessage != null)) {
                            OutlinedButton(
                                onClick = {
                                    onResetAgent()
                                    promptText = ""
                                },
                                modifier = Modifier.height(50.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "مهمة جديدة")
                            }
                        }
                    }
                }
            }
        }

        // Live Agent Pipeline Progress & Output
        if (agentProgress.active || agentProgress.currentStage > 0 || agentProgress.errorMessage != null) {
            item {
                AgentPipelineStepper(
                    currentStage = agentProgress.currentStage,
                    isActive = agentProgress.active,
                    errorMessage = agentProgress.errorMessage
                )
            }

            if (agentProgress.detectedTool != null || agentProgress.planSummary.isNotBlank()) {
                item {
                    GlassCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("خطة التنفيذ والأداة المختارة", style = MaterialTheme.typography.titleMedium)
                                agentProgress.detectedTool?.let {
                                    StatusChip(text = it.labelAr, color = AmberSecondary)
                                }
                            }
                            if (agentProgress.statusText.isNotBlank()) {
                                Text(
                                    text = agentProgress.statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = CyanPrimary
                                )
                            }
                            if (agentProgress.planSummary.isNotBlank()) {
                                Text(
                                    text = agentProgress.planSummary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Actionable jump cards for completed artifacts
            if (agentProgress.completedWebsiteId != null) {
                item {
                    Button(
                        onClick = { onNavigate(DashboardSection.WEBSITES) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(Icons.Filled.Language, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("فتح الموقع في المعاينة الحقيقية والنشر")
                    }
                }
            }

            if (agentProgress.completedStoreId != null) {
                item {
                    Button(
                        onClick = { onNavigate(DashboardSection.STORES) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(Icons.Filled.ShoppingBag, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("فتح المتجر والمنتجات والسلة")
                    }
                }
            }

            if (agentProgress.completedImagePath != null) {
                item {
                    Button(
                        onClick = { onNavigate(DashboardSection.IMAGES) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("عرض الصورة المولّدة في الاستوديو")
                    }
                }
            }

            if (agentProgress.streamingText.isNotBlank()) {
                item {
                    GlassCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("النتيجة والمخرج النهائي", style = MaterialTheme.typography.titleMedium)
                                QuickCopyShareActions(context, "نتيجة مهمة إنجاز AI", agentProgress.streamingText)
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = agentProgress.streamingText.take(6000),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = if (agentProgress.detectedTool == AgentToolType.CODING || agentProgress.detectedTool == AgentToolType.WEBSITE)
                                            JetBrainsMonoFontFamily else MaterialTheme.typography.bodyMedium.fontFamily
                                    ),
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Recent Tasks History
        if (tasks.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("آخر المهام المنفذة", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "عرض الكل",
                        color = CyanPrimary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .clickable { onNavigate(DashboardSection.EXECUTE_TASK) }
                            .padding(8.dp)
                    )
                }
            }

            items(tasks.take(5), key = { it.id }) { task ->
                val statusEnum = TaskStatus.safeFrom(task.status)
                val statusColor = when (statusEnum) {
                    TaskStatus.COMPLETED -> EmeraldSuccess
                    TaskStatus.FAILED -> RoseError
                    else -> CyanPrimary
                }
                GlassCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusChip(text = AgentToolType.safeFrom(task.detectedTool).labelAr, color = AmberSecondary)
                            StatusChip(text = statusEnum.labelAr, color = statusColor)
                        }
                        Text(
                            text = task.prompt,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (task.resultSummary.isNotBlank()) {
                            Text(
                                text = task.resultSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun KpiMiniCard(
    title: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    GlassCard(modifier = modifier.clickable(onClick = onClick)) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(20.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
