const DEFAULT_IMAGE_MODEL = 'gemini-nano-banana-2.1';
const ALLOWED_MIME_TYPES = new Set(['image/png', 'image/jpeg', 'image/webp']);
const ALLOWED_ASPECT_RATIOS = new Set(['1:1', '16:9', '3:4', '4:3']);

export const IMAGE_TASK_CREDITS = 10;

export async function generateOrEditImageWithGemini({
  prompt,
  operationType = 'GENERATE',
  aspectRatio = '1:1',
  inputImageBase64 = null,
  inputMimeType = 'image/png',
  geminiApiKey = process.env.GEMINI_API_KEY,
  model = process.env.GEMINI_IMAGE_MODEL || DEFAULT_IMAGE_MODEL,
  fetchImpl = globalThis.fetch
}) {
  const cleanOp = ['GENERATE', 'EDIT', 'REMOVE_BG', 'ENHANCE'].includes(String(operationType).toUpperCase())
    ? String(operationType).toUpperCase()
    : 'GENERATE';
  const cleanAspectRatio = ALLOWED_ASPECT_RATIOS.has(aspectRatio) ? aspectRatio : '1:1';
  const cleanPrompt = String(prompt || '').trim();

  if ((cleanOp === 'GENERATE' || cleanOp === 'EDIT') && cleanPrompt.length < 2) {
    const err = new Error('IMAGE_PROMPT_REQUIRED');
    err.statusCode = 400;
    throw err;
  }

  const hasInputImage = typeof inputImageBase64 === 'string' && inputImageBase64.trim().length > 0;
  if (cleanOp !== 'GENERATE' && !hasInputImage) {
    const err = new Error('INPUT_IMAGE_REQUIRED_FOR_EDIT');
    err.statusCode = 400;
    throw err;
  }

  if (hasInputImage && inputImageBase64.length > 14_000_000) {
    const err = new Error('INPUT_IMAGE_TOO_LARGE');
    err.statusCode = 413;
    throw err;
  }

  if (!geminiApiKey) {
    const err = new Error('GEMINI_API_KEY_NOT_CONFIGURED');
    err.statusCode = 503;
    throw err;
  }

  const safeMime = ALLOWED_MIME_TYPES.has(String(inputMimeType).toLowerCase())
    ? String(inputMimeType).toLowerCase()
    : 'image/png';

  const instruction =
    cleanOp === 'REMOVE_BG'
      ? `Remove the background completely and place the main subject on a clean pure white studio background with crisp edges. ${cleanPrompt}`.trim()
      : cleanOp === 'ENHANCE'
        ? `Enhance lighting, sharpness, color balance, and commercial studio quality without altering the main subject. ${cleanPrompt}`.trim()
        : cleanPrompt;

  const parts = [];
  if (hasInputImage) {
    parts.push({
      inlineData: {
        mimeType: safeMime,
        data: inputImageBase64.trim()
      }
    });
  }
  parts.push({ text: instruction });

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
  const response = await fetchImpl(endpoint, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-goog-api-key': geminiApiKey
    },
    body: JSON.stringify({
      contents: [{ role: 'user', parts }],
      generationConfig: {
        responseModalities: ['IMAGE', 'TEXT'],
        imageConfig: {
          aspectRatio: cleanAspectRatio
        }
      }
    })
  });

  if (!response.ok) {
    const errText = await response.text();
    const err = new Error(`GEMINI_IMAGE_API_ERROR_${response.status}: ${errText.slice(0, 200)}`);
    err.statusCode = 502;
    throw err;
  }

  const json = await response.json();
  const candidateParts = json?.candidates?.[0]?.content?.parts || [];
  const imagePart = candidateParts.find((p) => p?.inlineData?.data);
  const textPart = candidateParts.find((p) => typeof p?.text === 'string' && p.text.trim());

  if (!imagePart?.inlineData?.data) {
    const err = new Error('GEMINI_NO_IMAGE_RETURNED');
    err.statusCode = 502;
    throw err;
  }

  const outMime = ALLOWED_MIME_TYPES.has(String(imagePart.inlineData.mimeType).toLowerCase())
    ? String(imagePart.inlineData.mimeType).toLowerCase()
    : 'image/png';

  return {
    imageBase64: imagePart.inlineData.data,
    mimeType: outMime,
    captionText: textPart ? textPart.text.trim() : '',
    model,
    operationType: cleanOp,
    aspectRatio: cleanAspectRatio
  };
}
