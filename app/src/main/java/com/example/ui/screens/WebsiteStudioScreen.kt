package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Publish
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.PublishedSite
import com.example.data.model.WebsiteProject
import com.example.data.model.WebsiteStatus
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.QuickCopyShareActions
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusChip
import com.example.ui.components.copyTextToClipboard
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError

@Composable
fun WebsiteStudioScreen(
    websites: List<WebsiteProject>,
    livePublicSite: PublishedSite?,
    onPublish: (WebsiteProject, Boolean) -> Unit,
    onUnpublish: (WebsiteProject) -> Unit,
    onEditSave: (String, String, String, String, String) -> Unit,
    onOpenPublishedSite: (String) -> Unit,
    onClosePublishedSite: () -> Unit,
    onCreateWithAiClick: () -> Unit
) {
    val context = LocalContext.current
    var selectedWebsite by remember(websites) { mutableStateOf(websites.firstOrNull()) }
    var activeTab by remember { mutableIntStateOf(0) }
    var isMobilePreview by remember { mutableStateOf(true) }
    var editingSite by remember { mutableStateOf<WebsiteProject?>(null) }

    if (livePublicSite != null) {
        BackHandler { onClosePublishedSite() }
        LivePublishedSiteModal(site = livePublicSite, onClose = onClosePublishedSite)
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            SectionHeader(
                title = "استوديو المواقع والنشر",
                subtitle = "معاينة حية متجاوبة للجوال والكمبيوتر، حزمة SEO كاملة، ونشر فعلي على رابط عام."
            )
        }

        if (websites.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Language,
                    title = "لا توجد مواقع بعد",
                    subtitle = "اطلب من وكيل الذكاء الاصطناعي إنشاء موقع شركة أو صفحة هبوط وسينشئها هنا بالكامل."
                )
            }
            item {
                Button(onClick = onCreateWithAiClick, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("أنشئ موقعك الأول بالذكاء الاصطناعي")
                }
            }
        } else {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    websites.forEach { site ->
                        val isSelected = selectedWebsite?.id == site.id
                        val isPub = site.status == WebsiteStatus.PUBLISHED.name
                        OutlinedButton(
                            onClick = { selectedWebsite = site },
                            border = BorderStroke(1.dp, if (isSelected) CyanPrimary else MaterialTheme.colorScheme.outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isSelected) CyanPrimary.copy(alpha = 0.16f) else Color.Transparent
                            )
                        ) {
                            Text(site.name, maxLines = 1)
                            if (isPub) {
                                Spacer(modifier = Modifier.width(6.dp))
                                StatusChip("منشور", EmeraldSuccess)
                            }
                        }
                    }
                }
            }

            val site = selectedWebsite ?: websites.first()
            val statusEnum = WebsiteStatus.safeFrom(site.status)
            val isPublished = statusEnum == WebsiteStatus.PUBLISHED && site.publicUrl.isNotBlank()

            item {
                GlassCard(
                    borderColor = if (isPublished) EmeraldSuccess.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(site.name, style = MaterialTheme.typography.titleLarge)
                                Text(site.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            StatusChip(
                                text = "${statusEnum.labelAr} • v${site.version}",
                                color = when (statusEnum) {
                                    WebsiteStatus.PUBLISHED -> EmeraldSuccess
                                    WebsiteStatus.UNPUBLISHED -> RoseError
                                    WebsiteStatus.DRAFT -> AmberSecondary
                                }
                            )
                        }

                        // Real Public URL displayed ONLY when actually published to /published_sites/{slug}
                        if (isPublished) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = EmeraldSuccess.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth().testTag("published_url_box")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "الرابط العام المنشور فعلياً:",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = EmeraldSuccess
                                    )
                                    Text(
                                        text = site.publicUrl,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { onOpenPublishedSite(site.slug) },
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.White),
                                            modifier = Modifier.weight(1f).height(44.dp).testTag("open_site_button")
                                        ) {
                                            Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("فتح الموقع")
                                        }
                                        OutlinedButton(
                                            onClick = { copyTextToClipboard(context, "رابط الموقع", site.publicUrl) },
                                            modifier = Modifier.weight(1f).height(44.dp).testTag("copy_site_url_button")
                                        ) {
                                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("نسخ الرابط")
                                        }
                                    }
                                }
                            }
                        }

                        // Action Bar: Edit, Publish / Republish, Unpublish
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { editingSite = site },
                                modifier = Modifier.weight(1f).height(46.dp).testTag("edit_website_button")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تعديل", maxLines = 1)
                            }

                            if (!isPublished) {
                                Button(
                                    onClick = { onPublish(site, false) },
                                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = Color(0xFF041E26)),
                                    modifier = Modifier.weight(1f).height(46.dp).testTag("publish_website_button")
                                ) {
                                    Icon(Icons.Filled.Publish, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("نشر", maxLines = 1)
                                }
                            } else {
                                Button(
                                    onClick = { onPublish(site, true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = Color(0xFF041E26)),
                                    modifier = Modifier.weight(1f).height(46.dp).testTag("republish_website_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("إعادة النشر", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onUnpublish(site) },
                                    border = BorderStroke(1.dp, RoseError),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError),
                                    modifier = Modifier.weight(1f).height(46.dp).testTag("unpublish_website_button")
                                ) {
                                    Icon(Icons.Filled.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("إلغاء النشر", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Tabs: Preview | Code | SEO & OG | Sitemap & Robots | Schema & FAQ
            item {
                val tabs = listOf("معاينة حية", "الكود HTML", "SEO & OG", "Sitemap & Robots", "Schema & FAQ")
                TabRow(selectedTabIndex = activeTab) {
                    tabs.forEachIndexed { idx, title ->
                        Tab(
                            selected = activeTab == idx,
                            onClick = { activeTab = idx },
                            text = { Text(title, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }

            item {
                when (activeTab) {
                    0 -> {
                        GlassCard {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("معاينة المتصفح الحقيقية", style = MaterialTheme.typography.titleSmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        IconButton(onClick = { isMobilePreview = true }) {
                                            Icon(
                                                Icons.Filled.PhoneAndroid,
                                                contentDescription = "عرض الجوال",
                                                tint = if (isMobilePreview) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { isMobilePreview = false }) {
                                            Icon(
                                                Icons.Filled.Computer,
                                                contentDescription = "عرض الكمبيوتر",
                                                tint = if (!isMobilePreview) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .then(if (isMobilePreview) Modifier.width(340.dp) else Modifier.fillMaxWidth())
                                            .height(480.dp)
                                            .background(Color.White, RoundedCornerShape(12.dp))
                                    ) {
                                        HtmlWebViewPreview(html = site.htmlContent, modifier = Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }
                    1 -> CodeBlockCard("كود HTML5 المتكامل", site.htmlContent, context)
                    2 -> CodeBlockCard(
                        "وسوم SEO و Open Graph",
                        "Title: ${site.seoTitle}\nDescription: ${site.seoDescription}\nKeywords: ${site.seoKeywords}\n\nOG Title: ${site.ogTitle}\nOG Description: ${site.ogDescription}",
                        context
                    )
                    3 -> CodeBlockCard(
                        "Sitemap.xml & Robots.txt",
                        "--- sitemap.xml ---\n${site.sitemapXml}\n\n--- robots.txt ---\n${site.robotsTxt}",
                        context
                    )
                    4 -> CodeBlockCard(
                        "Schema.org JSON-LD & FAQ",
                        "--- Schema JSON-LD ---\n${site.schemaJsonLd}\n\n--- الأسئلة الشائعة FAQ ---\n${site.faqContent}",
                        context
                    )
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    editingSite?.let { siteToEdit ->
        var name by remember { mutableStateOf(siteToEdit.name) }
        var seoTitle by remember { mutableStateOf(siteToEdit.seoTitle) }
        var seoDesc by remember { mutableStateOf(siteToEdit.seoDescription) }
        var html by remember { mutableStateOf(siteToEdit.htmlContent) }

        AlertDialog(
            onDismissRequest = { editingSite = null },
            title = { Text("تعديل الموقع") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("اسم الموقع") })
                    OutlinedTextField(value = seoTitle, onValueChange = { seoTitle = it }, label = { Text("عنوان SEO") })
                    OutlinedTextField(value = seoDesc, onValueChange = { seoDesc = it }, label = { Text("وصف SEO") })
                    OutlinedTextField(
                        value = html,
                        onValueChange = { html = it },
                        label = { Text("كود HTML") },
                        minLines = 5,
                        maxLines = 10
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onEditSave(siteToEdit.id, name, html, seoTitle, seoDesc)
                    editingSite = null
                }) {
                    Text("حفظ التعديلات")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSite = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun CodeBlockCard(title: String, content: String, context: android.content.Context) {
    GlassCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                QuickCopyShareActions(context, title, content)
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlWebViewPreview(html: String, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = WebViewClient()
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }
    )
}

@Composable
fun LivePublishedSiteModal(site: PublishedSite, onClose: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(site.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        site.publicUrl,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = EmeraldSuccess
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "إغلاق المعاينة العامة")
                }
            }
        }
        HtmlWebViewPreview(html = site.htmlContent, modifier = Modifier.fillMaxSize())
    }
}
