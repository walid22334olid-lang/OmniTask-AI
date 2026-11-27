package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.model.AgentToolType
import com.example.data.model.slugifyDomain
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

private const val TAG = "AiAgentService"

data class AgentPlanResult(
    val detectedTool: AgentToolType,
    val projectName: String,
    val planSummary: String,
    val subtasks: List<String>,
    val estimatedCredits: Int
)

data class GeneratedWebsiteBundle(
    val name: String,
    val slug: String,
    val tagline: String,
    val htmlContent: String,
    val seoTitle: String,
    val seoDescription: String,
    val seoKeywords: String,
    val ogTitle: String,
    val ogDescription: String,
    val sitemapXml: String,
    val robotsTxt: String,
    val schemaJsonLd: String,
    val faqContent: String
)

data class GeneratedProductDraft(
    val name: String,
    val category: String,
    val description: String,
    val price: Double,
    val stock: Long,
    val sku: String
)

data class GeneratedStoreBundle(
    val name: String,
    val slug: String,
    val currency: String,
    val description: String,
    val products: List<GeneratedProductDraft>
)

data class AgentReviewReport(
    val passed: Boolean,
    val qualityScore: Int,
    val reviewNotes: String,
    val refinedContent: String
)

class AiAgentService {

    private val plannerModel by lazy {
        val schema = Schema.obj(
            properties = mapOf(
                "detectedTool" to Schema.enumeration(
                    values = AgentToolType.entries.map { it.name },
                    description = "Best tool category for this user prompt"
                ),
                "projectName" to Schema.string(description = "Short Arabic or bilingual project title"),
                "planSummary" to Schema.string(description = "Concise Arabic execution plan"),
                "subtasks" to Schema.array(items = Schema.string(), description = "3 to 5 execution steps in Arabic"),
                "estimatedCredits" to Schema.integer(description = "Estimated credits between 5 and 25")
            )
        )
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
            }
        )
    }

    private val textModel by lazy {
        Firebase.ai.generativeModel(modelName = "gemini-3.8-flash")
    }

    private val codingModel by lazy {
        Firebase.ai.generativeModel(modelName = "gemini-3.8-flash")
    }

    private val seoBundleModel by lazy {
        val schema = Schema.obj(
            properties = mapOf(
                "name" to Schema.string(description = "Website brand name"),
                "tagline" to Schema.string(description = "Short tagline"),
                "slug" to Schema.string(description = "Lowercase ASCII URL slug using only a-z, 0-9, and hyphens"),
                "seoTitle" to Schema.string(description = "SEO page title"),
                "seoDescription" to Schema.string(description = "SEO meta description"),
                "seoKeywords" to Schema.string(description = "Comma-separated keywords"),
                "ogTitle" to Schema.string(description = "OpenGraph title"),
                "ogDescription" to Schema.string(description = "OpenGraph description"),
                "sitemapXml" to Schema.string(description = "Valid XML sitemap"),
                "robotsTxt" to Schema.string(description = "Valid robots.txt"),
                "schemaJsonLd" to Schema.string(description = "Valid Schema.org JSON-LD"),
                "faqContent" to Schema.string(description = "Formatted Arabic FAQ Q&A")
            )
        )
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
            }
        )
    }

    private val storeBundleModel by lazy {
        val productSchema = Schema.obj(
            properties = mapOf(
                "name" to Schema.string(),
                "category" to Schema.string(),
                "description" to Schema.string(),
                "price" to Schema.double(),
                "stock" to Schema.integer(),
                "sku" to Schema.string()
            )
        )
        val schema = Schema.obj(
            properties = mapOf(
                "name" to Schema.string(),
                "slug" to Schema.string(description = "Lowercase ASCII URL slug"),
                "currency" to Schema.string(description = "3-letter currency code like SAR or USD"),
                "description" to Schema.string(),
                "products" to Schema.array(items = productSchema)
            )
        )
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
            }
        )
    }

    private val reviewerModel by lazy {
        val schema = Schema.obj(
            properties = mapOf(
                "passed" to Schema.boolean(),
                "qualityScore" to Schema.integer(description = "Score from 1 to 100"),
                "reviewNotes" to Schema.string(description = "Arabic review & test summary"),
                "refinedContent" to Schema.string(description = "Improved final content if any fixes were needed, otherwise empty string")
            )
        )
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
            }
        )
    }

    private fun buildImageModel(aspectRatio: AspectRatio) = Firebase.ai.generativeModel(
        modelName = "gemini-nano-banana-2.1",
        generationConfig = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
            imageConfig = ImageConfig.builder()
                .setAspectRatio(aspectRatio)
                .setImageSize(ImageSize.SIZE_1K)
                .build()
        }
    )

    suspend fun understandAndPlan(userPrompt: String): Result<AgentPlanResult> {
        return try {
            val response = withTimeout(45_000L) {
                plannerModel.generateContent(
                    """
                    أنت وكيل ذكاء اصطناعي متكامل (AI Agent) لمنصة إنجاز SaaS.
                    حلل طلب المستخدم التالي وحدد تلقائياً أنسب أداة، واسم المشروع، وخطة التنفيذ:
                    - WEBSITE: إنشاء موقع إلكتروني، صفحة هبوط، موقع شركة، بورتفوليو
                    - STORE: إنشاء متجر إلكتروني، منتجات، سلة تسوق، طلبات
                    - IMAGE: تصميم شعار، صورة، بانر، تعديل صورة، إزالة خلفية
                    - WRITING: كتابة مقال، منشور، إعلان، وصف منتج، ترجمة، تلخيص، إعادة صياغة
                    - CODING: برمجة أداة، تطبيق، صفحة، مكون برمجي، إصلاح خطأ، اختبار، تحسين أداء
                    - SEO: تحسين محركات البحث، كلمات مفتاحية، خطة SEO
                    - FILE_ANALYSIS: تحليل مستند أو ملف
                    - RESEARCH: بحث وتلخيص معلومات
                    - GENERAL: مهام أخرى
                    
                    طلب المستخدم: "$userPrompt"
                    """.trimIndent()
                )
            }
            val raw = response.text ?: throw IllegalStateException("لم يرجع النموذج خطة عمل.")
            val json = JSONObject(raw)
            val tool = AgentToolType.safeFrom(json.optString("detectedTool"))
            val projectName = json.optString("projectName").ifBlank { "مشروع ذكي" }
            val planSummary = json.optString("planSummary").ifBlank { "تحليل وتنفيذ الطلب تلقائياً" }
            val arr = json.optJSONArray("subtasks")
            val subtasks = if (arr != null) {
                (0 until arr.length()).map { arr.getString(it) }
            } else {
                listOf("تحليل المتطلبات", "تنفيذ المهمة", "المراجعة والاختبار")
            }
            val credits = json.optInt("estimatedCredits", tool.credits).coerceIn(5, 30)
            Result.success(AgentPlanResult(tool, projectName, planSummary, subtasks, credits))
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة تحليل الطلب (45 ثانية). حاول مجدداً."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "understandAndPlan failed", e)
            Result.failure(e)
        }
    }

    /**
     * Parallel Website Generation: generates full responsive RTL HTML5/CSS3/JS site
     * AND complete SEO/Sitemap/Robots/Schema/OpenGraph/FAQ bundle concurrently.
     */
    suspend fun generateWebsiteBundle(userPrompt: String, platformDomain: String): Result<GeneratedWebsiteBundle> {
        return try {
            val bundle = withTimeout(60_000L) {
                coroutineScope {
                    val seoDeferred = async {
                        seoBundleModel.generateContent(
                            """
                            أنشئ حزمة SEO وبيانات وصفية كاملة للموقع المطلوب: "$userPrompt".
                            استخدم نطاق المنصة: $platformDomain في sitemap.xml (مثلاً https://slug.$platformDomain/).
                            أدرج Open Graph و Schema.org JSON-LD و robots.txt و 4 أسئلة شائعة FAQ باللغة العربية.
                            """.trimIndent()
                        )
                    }
                    val htmlDeferred = async {
                        textModel.generateContent(
                            """
                            أنت مهندس واجهات ويب محترف. أنشئ كود HTML5 كامل في ملف واحد (مع CSS حديث متجاوب مع الجوال والكمبيوتر و JavaScript تفاعلي) لموقع:
                            "$userPrompt"
                            
                            المتطلبات الإلزامية:
                            - اتجاه عربي كامل dir="rtl" lang="ar" وخطوط عربية واضحة وتصميم عصري فاخر (Hero section, Features, Services/Pricing, Interactive FAQ accordion, Contact form, Responsive Mobile Navbar, Footer).
                            - أدرج وسوم SEO و Open Graph (<meta property="og:...">) داخل <head>.
                            - اجعل الأزرار تفاعلية (مثل التمرير السلس، فتح قائمة الجوال، رسالة تأكيد نموذج التواصل).
                            - أرجع كود HTML الصافي فقط بدءاً من <!DOCTYPE html> وحتى </html> بدون أي شرح أو علامات ```html.
                            """.trimIndent()
                        )
                    }

                    val seoRaw = seoDeferred.await().text ?: throw IllegalStateException("فشل توليد بيانات SEO")
                    val htmlRaw = cleanHtmlOutput(htmlDeferred.await().text ?: throw IllegalStateException("فشل توليد كود HTML للموقع"))
                    val seoJson = JSONObject(seoRaw)
                    val name = seoJson.optString("name").ifBlank { "موقع ذكي" }
                    val slug = slugifyDomain(seoJson.optString("slug"), "site")
                    GeneratedWebsiteBundle(
                        name = name,
                        slug = slug,
                        tagline = seoJson.optString("tagline"),
                        htmlContent = htmlRaw,
                        seoTitle = seoJson.optString("seoTitle").ifBlank { name },
                        seoDescription = seoJson.optString("seoDescription"),
                        seoKeywords = seoJson.optString("seoKeywords"),
                        ogTitle = seoJson.optString("ogTitle").ifBlank { name },
                        ogDescription = seoJson.optString("ogDescription"),
                        sitemapXml = seoJson.optString("sitemapXml"),
                        robotsTxt = seoJson.optString("robotsTxt"),
                        schemaJsonLd = seoJson.optString("schemaJsonLd"),
                        faqContent = seoJson.optString("faqContent")
                    )
                }
            }
            Result.success(bundle)
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة إنشاء الموقع (60 ثانية)."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "generateWebsiteBundle failed", e)
            Result.failure(e)
        }
    }

    suspend fun generateStoreBundle(userPrompt: String): Result<GeneratedStoreBundle> {
        return try {
            val response = withTimeout(60_000L) {
                storeBundleModel.generateContent(
                    """
                    أنشئ متجراً إلكترونياً متكاملاً باللغة العربية بناءً على طلب المستخدم: "$userPrompt".
                    أرجع اسم المتجر، الوصف، العملة المناسبة (مثل SAR أو USD)، slug إنجليزي قصير، وقائمة من 5 منتجات واقعية متنوعة بتصنيفات وأسعار ومخزون و SKU.
                    """.trimIndent()
                )
            }
            val raw = response.text ?: throw IllegalStateException("لم يرجع النموذج بيانات المتجر.")
            val json = JSONObject(raw)
            val productsArr = json.optJSONArray("products")
            val products = mutableListOf<GeneratedProductDraft>()
            if (productsArr != null) {
                for (i in 0 until productsArr.length()) {
                    val p = productsArr.getJSONObject(i)
                    products.add(
                        GeneratedProductDraft(
                            name = p.optString("name", "منتج ${i + 1}"),
                            category = p.optString("category", "عام"),
                            description = p.optString("description", ""),
                            price = p.optDouble("price", 99.0).coerceAtLeast(1.0),
                            stock = p.optLong("stock", 25L).coerceAtLeast(1L),
                            sku = p.optString("sku", "SKU-${100 + i}")
                        )
                    )
                }
            }
            Result.success(
                GeneratedStoreBundle(
                    name = json.optString("name").ifBlank { "متجر ذكي" },
                    slug = slugifyDomain(json.optString("slug"), "store"),
                    currency = json.optString("currency").ifBlank { "SAR" },
                    description = json.optString("description"),
                    products = products
                )
            )
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة إنشاء المتجر."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "generateStoreBundle failed", e)
            Result.failure(e)
        }
    }

    fun streamWritingOrCode(prompt: String, toolType: AgentToolType): Flow<String> = flow {
        val systemInstruction = when (toolType) {
            AgentToolType.CODING ->
                "أنت مهندس برمجيات خبير. اكتب كوداً نظيفاً قابلاً للتشغيل مباشرة مع شرح مختصر، واختبارات، وتحسينات للأداء."
            AgentToolType.SEO ->
                "أنت خبير SEO وتسويق رقمي. قدم خطة SEO متكاملة تشمل العناوين، الكلمات المفتاحية، الوصف، الهيكل، والأسئلة الشائعة."
            else ->
                "أنت كاتب محتوى ومحرر محترف باللغة العربية. أنشئ محتوى عالي الجودة، منسقاً بالعناوين والفقرات والنقاط العملية."
        }
        val sb = StringBuilder()
        withTimeout(60_000L) {
            val activeModel = if (toolType == AgentToolType.CODING) codingModel else textModel
            activeModel.generateContentStream("$systemInstruction\n\nالطلب:\n$prompt").collect { chunk ->
                val text = chunk.text.orEmpty()
                if (text.isNotEmpty()) {
                    sb.append(text)
                    emit(sb.toString())
                }
            }
        }
        if (sb.isBlank()) {
            throw IllegalStateException("لم يرجع النموذج أي محتوى.")
        }
    }

    suspend fun reviewAndTestContent(
        originalPrompt: String,
        toolType: AgentToolType,
        generatedContent: String
    ): Result<AgentReviewReport> {
        return try {
            val snippet = generatedContent.take(12_000)
            val response = withTimeout(45_000L) {
                reviewerModel.generateContent(
                    """
                    أنت مدقق جودة آلي (AI QA Reviewer). راجع المخرج التالي لطلب "$originalPrompt" (الأداة: ${toolType.name}).
                    تحقق من خلوه من الأخطاء المنطقية أو البرمجية أو نقص الأقسام الأساسية.
                    إذا كان المخرج كاملاً وصحيحاً، اجعل passed=true و refinedContent="".
                    المخرج للمراجعة:
                    $snippet
                    """.trimIndent()
                )
            }
            val raw = response.text ?: throw IllegalStateException("فشل تقرير المراجعة")
            val json = JSONObject(raw)
            Result.success(
                AgentReviewReport(
                    passed = json.optBoolean("passed", true),
                    qualityScore = json.optInt("qualityScore", 92).coerceIn(1, 100),
                    reviewNotes = json.optString("reviewNotes").ifBlank { "تم فحص المخرج والتحقق من جودته وتوافقه مع الطلب." },
                    refinedContent = json.optString("refinedContent")
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "reviewAndTestContent skipped/failed: ${e.message}")
            Result.failure(e)
        }
    }

    private fun scaleBitmapIfNeeded(bitmap: Bitmap, maxDimension: Int = 2048): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDimension && height <= maxDimension) return bitmap
        val ratio = minOf(maxDimension.toFloat() / width, maxDimension.toFloat() / height)
        val targetW = (width * ratio).toInt().coerceAtLeast(1)
        val targetH = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    /**
     * Real Image Generation or Editing via Gemini Nano Banana 2.1.
     * Never produces fake drawings or placeholders on failure.
     */
    suspend fun generateOrEditImage(
        context: Context,
        prompt: String,
        inputBitmap: Bitmap?,
        operationType: String,
        aspectRatio: AspectRatio = AspectRatio.SQUARE_1x1
    ): Result<Pair<Bitmap, String>> {
        return try {
            val model = buildImageModel(aspectRatio)
            val instruction = when (operationType) {
                "REMOVE_BG" -> "Remove the background completely and place the main subject on a clean pure studio white or transparent-look isolated background, keeping crisp edges. Extra guidance: $prompt"
                "ENHANCE" -> "Enhance image lighting, sharpness, color balance, and commercial studio quality without altering the core subject. $prompt"
                "EDIT" -> prompt
                else -> prompt
            }

            val preparedBitmap = inputBitmap?.let { scaleBitmapIfNeeded(it) }
            val resultPair = withTimeout(60_000L) {
                val response = if (preparedBitmap != null) {
                    model.generateContent(
                        content {
                            image(preparedBitmap)
                            text(instruction)
                        }
                    )
                } else {
                    model.generateContent(instruction)
                }
                val parts = response.candidates.firstOrNull()?.content?.parts.orEmpty()
                val bitmap = parts.filterIsInstance<ImagePart>().firstOrNull()?.image
                val note = response.text?.takeIf { it.isNotBlank() }
                bitmap to note
            }

            val bitmap = resultPair.first
            if (bitmap == null) {
                val extraNote = resultPair.second?.let { " ($it)" }.orEmpty()
                return Result.failure(
                    IllegalStateException("لم يرجع نموذج gemini-nano-banana-2.1 صورة صالحة$extraNote. تحقق من تفعيل الفوترة (Blaze) أو الحصة اليومية.")
                )
            }

            val savedPath = withContext(Dispatchers.IO) {
                val dir = File(context.filesDir, "generated_images").apply { mkdirs() }
                val file = File(dir, "enjaz_img_${System.currentTimeMillis()}.png")
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                file.absolutePath
            }
            Result.success(bitmap to savedPath)
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة توليد الصورة (60 ثانية). يرجى المحاولة مجدداً."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "generateOrEditImage failed", e)
            Result.failure(e)
        }
    }

    /**
     * Real Multimodal File Analysis (PDF, Word text, TXT, CSV, Code, Images).
     */
    suspend fun analyzeFile(
        fileName: String,
        mimeType: String,
        textContent: String?,
        pdfBytes: ByteArray?,
        bitmap: Bitmap?,
        userQuestion: String
    ): Result<String> {
        return try {
            val promptText = """
                قم بتحليل الملف "$fileName" ($mimeType) تحليلاً دقيقاً وشاملاً باللغة العربية:
                1. ملخص تنفيذي واضح.
                2. النقاط الرئيسية والبيانات المستخلصة.
                3. التوصيات أو الملاحظات البرمجية/المالية/التشغيلية.
                ${if (userQuestion.isNotBlank()) "سؤال المستخدم المحدد: $userQuestion" else ""}
            """.trimIndent()

            val response = withTimeout(60_000L) {
                when {
                    bitmap != null -> textModel.generateContent(
                        content {
                            image(bitmap)
                            text(promptText)
                        }
                    )
                    pdfBytes != null -> textModel.generateContent(
                        content {
                            inlineData(pdfBytes, "application/pdf")
                            text(promptText)
                        }
                    )
                    else -> textModel.generateContent(
                        "$promptText\n\nمحتوى الملف:\n${textContent.orEmpty().take(50_000)}"
                    )
                }
            }
            val resultText = response.text
            if (resultText.isNullOrBlank()) {
                Result.failure(IllegalStateException("لم يرجع نموذج التحليل نتيجة."))
            } else {
                Result.success(resultText)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة تحليل الملف (60 ثانية)."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "analyzeFile failed", e)
            Result.failure(e)
        }
    }

    fun loadBitmapFromPath(path: String): Bitmap? {
        return try {
            if (path.isBlank()) null else BitmapFactory.decodeFile(path)
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanHtmlOutput(raw: String): String {
        return raw.trim()
            .removePrefix("```html")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }
}
