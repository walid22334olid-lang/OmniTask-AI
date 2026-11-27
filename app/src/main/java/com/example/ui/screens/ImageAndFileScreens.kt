package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.AnalyzedFileRecord
import com.example.data.model.GeneratedImageRecord
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.QuickCopyShareActions
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusChip
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError
import com.google.firebase.ai.type.AspectRatio

@Composable
fun ImageStudioScreen(
    images: List<GeneratedImageRecord>,
    isLoading: Boolean,
    errorMessage: String?,
    loadBitmap: (String) -> Bitmap?,
    onRunImageOp: (String, Bitmap?, String, AspectRatio) -> Unit,
    onDeleteImage: (String) -> Unit
) {
    val context = LocalContext.current
    var prompt by remember { mutableStateOf("") }
    var operation by remember { mutableStateOf("GENERATE") }
    var aspectRatio by remember { mutableStateOf(AspectRatio.SQUARE_1x1) }
    var pickedBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                pickedBitmap = BitmapFactory.decodeStream(stream)
                if (operation == "GENERATE") operation = "EDIT"
            }
        }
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
                title = "استوديو الصور بالذكاء الاصطناعي",
                subtitle = "توليد وتعديل الصور وإزالة الخلفية وتحسين الجودة عبر Gemini Nano Banana."
            )
        }

        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "GENERATE" to "توليد صورة",
                            "EDIT" to "تعديل صورة",
                            "REMOVE_BG" to "إزالة الخلفية",
                            "ENHANCE" to "تحسين الجودة"
                        ).forEach { (op, lbl) ->
                            OutlinedButton(
                                onClick = { operation = op },
                                border = BorderStroke(1.dp, if (operation == op) CyanPrimary else MaterialTheme.colorScheme.outline)
                            ) {
                                Text(lbl)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            AspectRatio.SQUARE_1x1 to "1:1 مربع",
                            AspectRatio.LANDSCAPE_16x9 to "16:9 عريض",
                            AspectRatio.PORTRAIT_3x4 to "3:4 طولي",
                            AspectRatio.LANDSCAPE_4x3 to "4:3 كلاسيكي"
                        ).forEach { (ar, lbl) ->
                            OutlinedButton(
                                onClick = { aspectRatio = ar },
                                border = BorderStroke(1.dp, if (aspectRatio == ar) AmberSecondary else MaterialTheme.colorScheme.outline)
                            ) {
                                Text(lbl, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    if (operation != "GENERATE") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.height(48.dp).testTag("pick_image_button")
                            ) {
                                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (pickedBitmap == null) "اختر صورة للتعديل" else "تغيير الصورة")
                            }
                            if (pickedBitmap != null) {
                                StatusChip("تم اختيار الصورة", EmeraldSuccess)
                                IconButton(
                                    onClick = { pickedBitmap = null },
                                    modifier = Modifier.testTag("clear_picked_image_button")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "إزالة الصورة المختارة", tint = RoseError)
                                }
                            }
                        }
                    }

                    pickedBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "الصورة المختارة",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Fit
                        )
                    }

                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("وصف الصورة أو التعديل المطلوب") },
                        placeholder = { Text("مثال: شعار عصري لعلامة قهوة مختصة بألوان ذهبية داكنة") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("image_prompt_input")
                    )

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = RoseError.copy(alpha = 0.14f),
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

                    val canSubmit = !isLoading &&
                        (operation == "GENERATE" && prompt.isNotBlank() ||
                            (operation != "GENERATE" && pickedBitmap != null && (operation != "EDIT" || prompt.isNotBlank())))

                    Button(
                        onClick = {
                            onRunImageOp(
                                prompt.ifBlank { "تحسين الصورة بجودة احترافية" },
                                if (operation == "GENERATE") null else pickedBitmap,
                                operation,
                                aspectRatio
                            )
                        },
                        enabled = canSubmit,
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("generate_image_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جاري المعالجة عبر Nano Banana 2.1...")
                        } else {
                            Icon(Icons.Filled.AutoFixHigh, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (operation == "GENERATE") "إنشاء الصورة (10 نقاط)" else "تعديل الصورة (10 نقاط)")
                        }
                    }
                }
            }
        }

        if (images.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Image,
                    title = "المعرض فارغ",
                    subtitle = "ستظهر هنا كل الصور التي تم توليدها أو تعديلها فعلياً."
                )
            }
        } else {
            items(images, key = { it.id }) { img ->
                GlassCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusChip(img.operationType, CyanPrimary)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(
                                    if (img.status == "SUCCESS") "تم التوليد" else "فشل",
                                    if (img.status == "SUCCESS") EmeraldSuccess else RoseError
                                )
                                IconButton(onClick = { onDeleteImage(img.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "حذف الصورة", tint = RoseError)
                                }
                            }
                        }
                        Text(img.prompt, style = MaterialTheme.typography.bodyMedium)
                        val bmp = remember(img.localFilePath) { loadBitmap(img.localFilePath) }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = img.prompt,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop
                            )
                            OutlinedButton(
                                onClick = {
                                    pickedBitmap = bmp
                                    operation = "EDIT"
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("edit_gallery_image_${img.id}")
                            ) {
                                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تعديل هذه الصورة بالذكاء الاصطناعي")
                            }
                        } else if (img.errorMessage.isNotBlank()) {
                            Text(img.errorMessage, color = RoseError, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
fun FileAnalyzerScreen(
    files: List<AnalyzedFileRecord>,
    isAnalyzing: Boolean,
    onAnalyzeUri: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    var question by remember { mutableStateOf("") }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onAnalyzeUri(uri, question)
        }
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
                title = "تحليل الملفات والمستندات",
                subtitle = "ارفع PDF أو Word (.docx) أو TXT أو CSV أو صور أو ملفات برمجية لتحليلها واستخراج ملخص وتوصيات."
            )
        }

        item {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        label = { Text("سؤال أو تركيز التحليل (اختياري)") },
                        placeholder = { Text("مثال: لخص البنود المالية، أو راجع الكود لاكتشاف الأخطاء") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            filePicker.launch(
                                arrayOf(
                                    "application/pdf",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                    "text/plain",
                                    "text/csv",
                                    "image/*",
                                    "*/*"
                                )
                            )
                        },
                        enabled = !isAnalyzing,
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("upload_file_button")
                    ) {
                        if (isAnalyzing) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جاري قراءة وتحليل الملف...")
                        } else {
                            Icon(Icons.Filled.UploadFile, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("اختيار ملف وبدء التحليل (8 نقاط)")
                        }
                    }
                }
            }
        }

        if (files.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Description,
                    title = "لا توجد تقارير ملفات بعد",
                    subtitle = "اختر أي ملف PDF أو Word أو نصي أو برمجي للتحليل الذكي."
                )
            }
        } else {
            items(files, key = { it.id }) { file ->
                GlassCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.fileName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${file.fileType} • ${file.fileSizeBytes / 1024} KB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusChip("تم التحليل", EmeraldSuccess)
                        }
                        Text(file.extractedInsights, style = MaterialTheme.typography.bodyMedium)
                        QuickCopyShareActions(context, "تحليل ${file.fileName}", file.extractedInsights)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}
