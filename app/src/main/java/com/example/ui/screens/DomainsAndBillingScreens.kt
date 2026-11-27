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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.BillingInvoice
import com.example.data.model.DomainRecord
import com.example.data.model.PlatformConfig
import com.example.data.model.SubscriptionPlan
import com.example.data.model.SubscriptionStatus
import com.example.data.model.UserProfile
import com.example.data.model.WebsiteProject
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusChip
import com.example.ui.components.openExternalUrl
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError

@Composable
fun DomainsScreen(
    domains: List<DomainRecord>,
    websites: List<WebsiteProject>,
    platformConfig: PlatformConfig,
    onLookupDomain: (String, WebsiteProject?) -> Unit,
    onReverifyDns: (DomainRecord) -> Unit,
    onDeleteDomain: (String) -> Unit
) {
    var domainInput by remember { mutableStateOf("") }
    var selectedWebsite by remember(websites) { mutableStateOf<WebsiteProject?>(websites.firstOrNull()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader(
                title = "إدارة الدومينات و DNS و SSL",
                subtitle = "فحص حقيقي لتوفر الدومين عبر DNS-over-HTTPS، ربطه بموقعك، والتحقق من SSL وسجلات CNAME/TXT."
            )
        }

        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = domainInput,
                        onValueChange = { domainInput = it },
                        label = { Text("اسم الدومين (مثال: mycompany.com)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("domain_search_input")
                    )

                    if (websites.isNotEmpty()) {
                        Text("ربط بموقع منشور (اختياري):", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { selectedWebsite = null },
                                border = BorderStroke(1.dp, if (selectedWebsite == null) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) {
                                Text("بدون ربط")
                            }
                            websites.forEach { site ->
                                OutlinedButton(
                                    onClick = { selectedWebsite = site },
                                    border = BorderStroke(1.dp, if (selectedWebsite?.id == site.id) CyanPrimary else MaterialTheme.colorScheme.outline)
                                ) {
                                    Text(site.name)
                                }
                            }
                        }
                    }

                    Button(
                        onClick = { if (domainInput.isNotBlank()) onLookupDomain(domainInput, selectedWebsite) },
                        enabled = domainInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("domain_check_button")
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("فحص الدومين وحفظ إعدادات الربط")
                    }

                    val registrarConnected = platformConfig.domainRegistrarApiUrl.isNotBlank()
                    StatusChip(
                        text = if (registrarConnected) "بوابة Registrar API مهيأة" else "ملاحظة: شراء الدومين يتطلب ربط Domain Registrar API من لوحة الإدارة",
                        color = if (registrarConnected) EmeraldSuccess else AmberSecondary
                    )
                }
            }
        }

        if (domains.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Dns,
                    title = "لا توجد دومينات مضافة",
                    subtitle = "ابحث عن أي دومين لفحص سجلات DNS الحقيقية وتوليد سجلات CNAME و TXT و SSL."
                )
            }
        } else {
            items(domains, key = { it.id }) { dom ->
                GlassCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                dom.domainName,
                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(
                                    dom.availabilityStatus,
                                    when (dom.availabilityStatus) {
                                        "DNS_ACTIVE" -> EmeraldSuccess
                                        "AVAILABLE" -> CyanPrimary
                                        else -> AmberSecondary
                                    }
                                )
                                IconButton(onClick = { onDeleteDomain(dom.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "حذف الدومين", tint = RoseError)
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusChip(
                                text = if (dom.dnsVerified) "DNS متحقق" else "بانتظار DNS",
                                color = if (dom.dnsVerified) EmeraldSuccess else AmberSecondary
                            )
                            StatusChip(
                                text = "SSL: ${dom.sslStatus}",
                                color = if (dom.sslStatus == "ACTIVE_HTTPS") EmeraldSuccess else CyanPrimary
                            )
                        }

                        if (dom.linkedSlug.isNotBlank()) {
                            Text("مربوط بالموقع: ${dom.linkedSlug}", style = MaterialTheme.typography.bodyMedium, color = CyanPrimary)
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("سجلات DNS المطلوبة:", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "CNAME -> ${dom.cnameTarget}\nTXT -> ${dom.txtVerification}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { onReverifyDns(dom) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("إعادة فحص DNS و SSL الآن")
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun SubscriptionPlansScreen(
    profile: UserProfile?,
    plans: List<SubscriptionPlan>,
    onStartCheckout: (SubscriptionPlan, String, (String) -> Unit) -> Unit
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader(
                title = "الخطط والاشتراك والـ Credits",
                subtitle = "اختر الخطة المناسبة — يتم التحقق من كل عملية دفع عبر الخادم (Webhook) قبل التفعيل."
            )
        }

        item {
            val subStatus = SubscriptionStatus.safeFrom(profile?.subscriptionStatus)
            GlassCard(borderColor = CyanPrimary.copy(alpha = 0.6f)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("خطتك الحالية: ${(profile?.planId ?: "free").uppercase()}", style = MaterialTheme.typography.titleMedium)
                            Text("الرصيد المتاح: ${profile?.creditsBalance ?: 0} نقطة • المستخدم: ${profile?.creditsUsed ?: 0}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = AmberSecondary, modifier = Modifier.size(32.dp))
                    }
                    StatusChip(
                        text = subStatus.labelAr,
                        color = if (subStatus.isPaidActive) EmeraldSuccess else RoseError
                    )
                }
            }
        }

        items(plans.filter { it.active }, key = { it.code }) { plan ->
            val isCurrent = profile?.planId.equals(plan.code, ignoreCase = true)
            GlassCard(borderColor = if (plan.popular) AmberSecondary else MaterialTheme.colorScheme.outline) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("${plan.nameAr} (${plan.name})", style = MaterialTheme.typography.titleLarge)
                            Text("${plan.monthlyCredits} نقطة / شهرياً", style = MaterialTheme.typography.labelLarge, color = CyanPrimary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = if (plan.priceMonthlyUsd <= 0.0) "مجاني" else "$${plan.priceMonthlyUsd.toInt()}/شهر",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = AmberSecondary
                            )
                            if (plan.popular) {
                                StatusChip("الأكثر طلباً", AmberSecondary)
                            }
                        }
                    }

                    plan.features.forEach { feat ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(16.dp))
                            Text(feat, style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    Button(
                        onClick = {
                            onStartCheckout(plan, "STRIPE") { checkoutUrl ->
                                openExternalUrl(context, checkoutUrl)
                            }
                        },
                        enabled = !isCurrent && plan.priceMonthlyUsd > 0.0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (plan.popular) AmberSecondary else CyanPrimary,
                            contentColor = Color(0xFF041E26)
                        ),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(
                            when {
                                isCurrent -> "خطتك الحالية"
                                plan.priceMonthlyUsd <= 0.0 -> "متاحة افتراضياً"
                                else -> "الترقية عبر بوابة الدفع"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun InvoicesScreen(
    invoices: List<BillingInvoice>,
    onVerifyWebhook: (BillingInvoice) -> Unit,
    onCancelInvoice: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader(
                title = "الفواتير والمدفوعات",
                subtitle = "تظل الفاتورة معلّقة حتى تأكيد الدفع من خادم Webhook."
            )
        }

        if (invoices.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.ReceiptLong,
                    title = "لا توجد فواتير بعد",
                    subtitle = "ستظهر هنا فواتير الاشتراكات وحالة التحقق من بوابة الدفع."
                )
            }
        } else {
            items(invoices, key = { it.id }) { inv ->
                val statusColor = when (inv.paymentStatus) {
                    "VERIFIED" -> EmeraldSuccess
                    "CANCELLED", "FAILED" -> RoseError
                    else -> AmberSecondary
                }
                GlassCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("خطة ${inv.planName} ($${inv.amountUsd})", style = MaterialTheme.typography.titleMedium)
                            StatusChip(inv.paymentStatus, statusColor)
                        }
                        Text(
                            "Session: ${inv.checkoutSessionId} • ${inv.paymentProvider}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (inv.paymentStatus == "PENDING_VERIFICATION") {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onVerifyWebhook(inv) },
                                    modifier = Modifier.weight(1f).height(42.dp)
                                ) {
                                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("تحقق عبر Webhook")
                                }
                                OutlinedButton(
                                    onClick = { onCancelInvoice(inv.id) },
                                    modifier = Modifier.height(42.dp)
                                ) {
                                    Text("إلغاء")
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}
