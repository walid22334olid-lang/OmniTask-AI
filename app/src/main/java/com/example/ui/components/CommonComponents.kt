package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Token
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError

private const val WHATSAPP_URL = "https://wa.me/966506070878"
private const val FACEBOOK_URL = "https://www.facebook.com/share/1CFb9wHRsC/"

fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "تم النسخ بنجاح", Toast.LENGTH_SHORT).show()
}

fun shareTextContent(context: Context, title: String, content: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, content)
    }
    context.startActivity(Intent.createChooser(intent, title))
}

fun openExternalUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "تعذر فتح الرابط الخارجي", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        content()
    }
}

@Composable
fun StatusChip(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun CreditsBadge(
    credits: Long,
    planId: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.testTag("credits_badge"),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Token,
                contentDescription = "رصيد النقاط",
                tint = AmberSecondary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "$credits نقطة",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = "• ${planId.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                color = CyanPrimary
            )
        }
    }
}

@Composable
fun AgentPipelineStepper(
    currentStage: Int,
    isActive: Boolean,
    errorMessage: String?,
    modifier: Modifier = Modifier
) {
    val steps = listOf(
        1 to "فهم الطلب",
        2 to "إنشاء الخطة",
        3 to "اختيار الأدوات",
        4 to "التنفيذ",
        5 to "المراجعة",
        6 to "الاختبار",
        7 to "التسليم"
    )

    GlassCard(
        modifier = modifier.testTag("agent_pipeline_stepper"),
        borderColor = if (errorMessage != null) RoseError.copy(alpha = 0.6f) else CyanPrimary.copy(alpha = 0.4f)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "سير عمل وكيل الذكاء الاصطناعي",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isActive) {
                    StatusChip(text = "يعمل بالخلفية", color = CyanPrimary)
                } else if (errorMessage != null) {
                    StatusChip(text = "تعذر الإكمال", color = RoseError)
                } else if (currentStage >= 7) {
                    StatusChip(text = "مكتمل", color = EmeraldSuccess)
                }
            }

            steps.forEach { (stepNum, label) ->
                val isDone = currentStage > stepNum || (!isActive && errorMessage == null && currentStage >= 7)
                val isCurrent = isActive && currentStage == stepNum
                val isFailedHere = errorMessage != null && currentStage == stepNum

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    when {
                        isDone -> Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "مكتمل",
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(20.dp)
                        )
                        isFailedHere -> Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = "فشل",
                            tint = RoseError,
                            modifier = Modifier.size(20.dp)
                        )
                        isCurrent -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = CyanPrimary
                        )
                        else -> Icon(
                            imageVector = Icons.Filled.RadioButtonUnchecked,
                            contentDescription = "قيد الانتظار",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isCurrent || isDone) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            isDone -> EmeraldSuccess
                            isFailedHere -> RoseError
                            isCurrent -> CyanPrimary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = RoseError.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        color = RoseError,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}

/**
 * WhatsApp & Facebook social support buttons ONLY — never displays raw phone number or long URL as text.
 */
@Composable
fun SocialSupportButtonsRow(
    context: Context,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = { openExternalUrl(context, WHATSAPP_URL) },
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF16A34A),
                contentColor = Color.White
            ),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("whatsapp_support_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Chat,
                contentDescription = "دعم واتساب",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("واتساب الدعم", maxLines = 1)
        }

        OutlinedButton(
            onClick = { openExternalUrl(context, FACEBOOK_URL) },
            border = BorderStroke(1.dp, Color(0xFF3B82F6)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF60A5FA)),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("facebook_support_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Public,
                contentDescription = "صفحة فيسبوك",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("فيسبوك", maxLines = 1)
        }
    }
}

@Composable
fun EmptyStatePanel(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(CyanPrimary.copy(alpha = 0.25f), AmberSecondary.copy(alpha = 0.2f))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = CyanPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun QuickCopyShareActions(
    context: Context,
    title: String,
    content: String
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { copyTextToClipboard(context, title, content) },
            modifier = Modifier.height(42.dp)
        ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "نسخ", modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("نسخ")
        }
        OutlinedButton(
            onClick = { shareTextContent(context, title, content) },
            modifier = Modifier.height(42.dp)
        ) {
            Icon(Icons.Filled.Share, contentDescription = "تصدير ومشاركة", modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("تصدير")
        }
    }
}
