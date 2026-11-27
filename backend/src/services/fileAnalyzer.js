const DEFAULT_FILE_MODEL = 'gemini-2.5-flash';
const ALLOWED_INLINE_MIMES = new Set([
  'application/pdf',
  'image/png',
  'image/jpeg',
  'image/webp'
]);

export const FILE_ANALYSIS_CREDITS = 8;

export async function analyzeFileWithGemini({
  fileName,
  mimeType = 'text/plain',
  textContent = '',
  fileBase64 = null,
  question = '',
  geminiApiKey = process.env.GEMINI_API_KEY,
  model = process.env.GEMINI_MODEL || DEFAULT_FILE_MODEL,
  fetchImpl = globalThis.fetch
}) {
  const cleanName = String(fileName || 'document.txt').slice(0, 160);
  const cleanMime = String(mimeType || 'text/plain').toLowerCase();
  const cleanQuestion = String(question || '').trim();

  if (!textContent && !fileBase64) {
    const err = new Error('FILE_CONTENT_REQUIRED');
    err.statusCode = 400;
    throw err;
  }
  if (typeof fileBase64 === 'string' && fileBase64.length > 14_000_000) {
    const err = new Error('FILE_TOO_LARGE');
    err.statusCode = 413;
    throw err;
  }
  if (!geminiApiKey) {
    const err = new Error('GEMINI_API_KEY_NOT_CONFIGURED');
    err.statusCode = 503;
    throw err;
  }

  const promptText = `قم بتحليل الملف "${cleanName}" (${cleanMime}) تحليلاً شاملاً باللغة العربية يتضمن:
1. ملخص تنفيذي واضح.
2. أهم البيانات والنقاط المستخلصة.
3. التوصيات أو الملاحظات البرمجية/المالية/التشغيلية.
${cleanQuestion ? `تركيز المستخدم المطلوب: ${cleanQuestion}` : ''}`.trim();

  const parts = [];
  if (fileBase64 && ALLOWED_INLINE_MIMES.has(cleanMime)) {
    parts.push({
      inlineData: {
        mimeType: cleanMime,
        data: String(fileBase64).trim()
      }
    });
    parts.push({ text: promptText });
  } else {
    const decodedText = String(textContent || '').slice(0, 60_000);
    parts.push({ text: `${promptText}\n\nمحتوى الملف:\n${decodedText}` });
  }

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
  const response = await fetchImpl(endpoint, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-goog-api-key': geminiApiKey
    },
    body: JSON.stringify({
      contents: [{ role: 'user', parts }]
    })
  });

  if (!response.ok) {
    const errText = await response.text();
    const err = new Error(`GEMINI_FILE_API_ERROR_${response.status}: ${errText.slice(0, 200)}`);
    err.statusCode = 502;
    throw err;
  }

  const json = await response.json();
  const analysisText = json?.candidates?.[0]?.content?.parts?.[0]?.text;
  if (!analysisText || !analysisText.trim()) {
    const err = new Error('GEMINI_EMPTY_FILE_ANALYSIS');
    err.statusCode = 502;
    throw err;
  }

  return {
    fileName: cleanName,
    mimeType: cleanMime,
    analysisText: analysisText.trim(),
    model
  };
}
