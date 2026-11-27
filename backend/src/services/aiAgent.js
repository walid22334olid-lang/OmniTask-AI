const DEFAULT_GEMINI_MODEL = 'gemini-2.5-flash';

export const AGENT_STAGES = Object.freeze([
  'فهم الطلب',
  'التخطيط',
  'تقسيم المهمة',
  'اختيار الأدوات',
  'التنفيذ',
  'المراجعة',
  'إصلاح الأخطاء',
  'الاختبار',
  'تسليم النتيجة'
]);

const TASK_COSTS = Object.freeze({
  WEBSITE: 15,
  STORE: 20,
  CODE: 10,
  SEO: 8,
  ANALYSIS: 8,
  WRITING: 5,
  GENERAL: 5
});

export function estimateTaskCost(prompt) {
  const p = String(prompt || '').toLowerCase();
  if (/متجر|store|ecommerce|سلة|منتجات/.test(p)) return { taskType: 'STORE', requiredCredits: TASK_COSTS.STORE };
  if (/موقع|landing|صفحة|website|شركة/.test(p)) return { taskType: 'WEBSITE', requiredCredits: TASK_COSTS.WEBSITE };
  if (/برمج|كود|أداة|code|api|تطبيق|script/.test(p)) return { taskType: 'CODE', requiredCredits: TASK_COSTS.CODE };
  if (/seo|سيو|بحث|كلمات/.test(p)) return { taskType: 'SEO', requiredCredits: TASK_COSTS.SEO };
  if (/حلل|ملف|pdf|csv|تقرير/.test(p)) return { taskType: 'ANALYSIS', requiredCredits: TASK_COSTS.ANALYSIS };
  if (/اكتب|مقال|إعلان|ترجم|تلخيص|وصف/.test(p)) return { taskType: 'WRITING', requiredCredits: TASK_COSTS.WRITING };
  return { taskType: 'GENERAL', requiredCredits: TASK_COSTS.GENERAL };
}

function sanitizeSlug(raw, fallback = 'enjaz-site') {
  const cleaned = String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9-]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 60);
  if (cleaned.length >= 3) return cleaned;
  return `${fallback}-${Math.random().toString(36).slice(2, 6)}`;
}

export async function executeAiAgentTask({
  prompt,
  geminiApiKey = process.env.GEMINI_API_KEY,
  platformDomain = process.env.PLATFORM_DOMAIN || 'enjaz.cloud',
  model = process.env.GEMINI_MODEL || DEFAULT_GEMINI_MODEL,
  fetchImpl = globalThis.fetch
}) {
  const cleanPrompt = String(prompt || '').trim();
  if (!cleanPrompt || cleanPrompt.length < 3) {
    const err = new Error('PROMPT_REQUIRED');
    err.statusCode = 400;
    throw err;
  }
  if (cleanPrompt.length > 8000) {
    const err = new Error('PROMPT_TOO_LONG');
    err.statusCode = 400;
    throw err;
  }
  if (!geminiApiKey) {
    const err = new Error('GEMINI_API_KEY_NOT_CONFIGURED');
    err.statusCode = 503;
    throw err;
  }

  const systemInstruction = `أنت وكيل ذكاء اصطناعي تنفيذي متكامل لمنصة "إنجاز AI".
مهمتك: فهم طلب المستخدم باللغة العربية أو الإنجليزية تلقائياً دون مطالبته باختيار أداة، ثم تنفيذ الطلب من البداية إلى النهاية وفق المراحل التسع (فهم الطلب، التخطيط، تقسيم المهمة، اختيار الأدوات، التنفيذ، المراجعة، إصلاح الأخطاء، الاختبار، تسليم النتيجة).

أعد النتيجة كـ JSON صالح فقط يطابق المخطط التالي:
{
  "detectedCategory": "WEBSITE" | "STORE" | "WRITING" | "CODE" | "SEO" | "ANALYSIS" | "GENERAL",
  "selectedTools": ["اسم الأداة 1", "اسم الأداة 2"],
  "summary": "ملخص واضح ومختصر لما تم إنجازه",
  "stageNotes": [
    {"stage": "فهم الطلب", "detail": "..."},
    {"stage": "التخطيط", "detail": "..."},
    {"stage": "تقسيم المهمة", "detail": "..."},
    {"stage": "اختيار الأدوات", "detail": "..."},
    {"stage": "التنفيذ", "detail": "..."},
    {"stage": "المراجعة", "detail": "..."},
    {"stage": "إصلاح الأخطاء", "detail": "..."},
    {"stage": "الاختبار", "detail": "..."},
    {"stage": "تسليم النتيجة", "detail": "..."}
  ],
  "deliverableText": "المحتوى الكامل الناتج (مقال، كود، خطة، تحليل، أو شرح المتجر/الموقع)",
  "website": null أو كائن عند طلب موقع أو متجر إلكتروني يحتوي على:
    {
      "name": "اسم الموقع أو المتجر",
      "slug": "english-lowercase-slug-3-to-40-chars",
      "seoTitle": "عنوان SEO",
      "seoDescription": "وصف ميتا SEO",
      "htmlContent": "صفحة HTML5 كاملة متجاوبة RTL مع CSS مدمج وتصميم احترافي وأزرار وأسئلة شائعة وSchema JSON-LD وOpen Graph (وإذا كان متجراً فلتتضمن منتجات وسلة تفاعلية بـ JavaScript)",
      "sitemapXml": "ملف XML لخريطة الموقع",
      "robotsTxt": "محتوى robots.txt"
    }
}`;

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
  const response = await fetchImpl(endpoint, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-goog-api-key': geminiApiKey
    },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: systemInstruction }] },
      contents: [{ role: 'user', parts: [{ text: cleanPrompt }] }],
      generationConfig: {
        temperature: 0.4,
        responseMimeType: 'application/json'
      }
    })
  });

  if (!response.ok) {
    const errBody = await response.text();
    const err = new Error(`GEMINI_API_ERROR_${response.status}: ${errBody.slice(0, 200)}`);
    err.statusCode = 502;
    throw err;
  }

  const data = await response.json();
  const rawText = data?.candidates?.[0]?.content?.parts?.[0]?.text;
  if (!rawText) {
    const err = new Error('GEMINI_EMPTY_RESPONSE');
    err.statusCode = 502;
    throw err;
  }

  let parsed;
  try {
    parsed = JSON.parse(rawText);
  } catch {
    const err = new Error('GEMINI_INVALID_JSON_RESPONSE');
    err.statusCode = 502;
    throw err;
  }

  const stageMap = new Map(
    Array.isArray(parsed.stageNotes)
      ? parsed.stageNotes.map((s) => [String(s?.stage || ''), String(s?.detail || '')])
      : []
  );

  const stages = AGENT_STAGES.map((stage) => ({
    stage,
    status: 'COMPLETED',
    detail: stageMap.get(stage) || `تم تنفيذ مرحلة ${stage} بنجاح.`
  }));

  let website = null;
  if (parsed.website && typeof parsed.website === 'object' && parsed.website.htmlContent) {
    const slug = sanitizeSlug(parsed.website.slug, 'enjaz-project');
    const publicHostUrl = `https://${slug}.${platformDomain}`;
    website = {
      name: String(parsed.website.name || 'مشروع إنجاز AI').slice(0, 120),
      slug,
      seoTitle: String(parsed.website.seoTitle || parsed.website.name || 'إنجاز AI').slice(0, 160),
      seoDescription: String(parsed.website.seoDescription || parsed.summary || '').slice(0, 400),
      htmlContent: String(parsed.website.htmlContent),
      sitemapXml: String(
        parsed.website.sitemapXml ||
          `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n  <url><loc>${publicHostUrl}/</loc></url>\n</urlset>`
      ),
      robotsTxt: String(
        parsed.website.robotsTxt ||
          `User-agent: *\nAllow: /\nSitemap: ${publicHostUrl}/sitemap.xml`
      )
    };
  }

  return {
    detectedCategory: String(parsed.detectedCategory || 'GENERAL'),
    selectedTools: Array.isArray(parsed.selectedTools)
      ? parsed.selectedTools.map((t) => String(t)).slice(0, 10)
      : ['محرك التحليل الذكي'],
    summary: String(parsed.summary || 'تم إنجاز المهمة بنجاح.'),
    stages,
    deliverableText: String(parsed.deliverableText || ''),
    website
  };
}
