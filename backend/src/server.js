import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import http from 'node:http';
import pathModule from 'node:path';
import { fileURLToPath } from 'node:url';
import { hashPasswordArgon2id, verifyPasswordArgon2id } from './crypto/argon2.js';
import {
  hashTokenForStorage,
  issueTokenPair,
  verifyRefreshToken
} from './auth/jwt.js';
import { PLAN_CATALOG, SaaSDatabase, SUBSCRIPTION_STATUSES, USER_ROLES, sanitizeUser } from './services/database.js';
import { estimateTaskCost, executeAiAgentTask } from './services/aiAgent.js';
import { FILE_ANALYSIS_CREDITS, analyzeFileWithGemini } from './services/fileAnalyzer.js';
import { IMAGE_TASK_CREDITS, generateOrEditImageWithGemini } from './services/imageStudio.js';
import { createStripeCheckoutSession } from './services/stripeCheckout.js';
import { processStripeWebhookEvent, verifyStripeSignature } from './services/stripeWebhook.js';
import {
  assertAdminRole,
  authenticateBearerJwt,
  authorizeAiTaskExecution
} from './middleware/authAndGate.js';

const PUBLIC_DIR = pathModule.join(pathModule.dirname(fileURLToPath(import.meta.url)), '../public');

function readRawBody(req, maxBytes = 1024 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        reject(Object.assign(new Error('PAYLOAD_TOO_LARGE'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

function sendJson(req, res, statusCode, payload) {
  const allowedOrigin = process.env.ALLOWED_ORIGIN;
  const headers = {
    'Content-Type': 'application/json; charset=utf-8',
    'X-Content-Type-Options': 'nosniff',
    'Cache-Control': 'no-store'
  };
  if (allowedOrigin && req.headers.origin === allowedOrigin) {
    headers['Access-Control-Allow-Origin'] = allowedOrigin;
    headers['Vary'] = 'Origin';
  }
  res.writeHead(statusCode, headers);
  res.end(JSON.stringify(payload));
}

function sendTextResponse(res, statusCode, contentType, body) {
  res.writeHead(statusCode, {
    'Content-Type': `${contentType}; charset=utf-8`,
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'strict-origin-when-cross-origin'
  });
  res.end(body);
}

function constantTimeHexEquals(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) {
    return false;
  }
  return crypto.timingSafeEqual(Buffer.from(a, 'utf8'), Buffer.from(b, 'utf8'));
}

function extractSubdomainSlug(hostHeader, platformDomain) {
  if (!hostHeader || !platformDomain) return null;
  const hostname = String(hostHeader).split(':')[0].trim().toLowerCase();
  const suffix = `.${String(platformDomain).trim().toLowerCase()}`;
  if (!hostname.endsWith(suffix)) return null;
  const candidate = hostname.slice(0, -suffix.length);
  if (!candidate || candidate === 'www' || candidate === 'api' || candidate.includes('.')) {
    return null;
  }
  return /^[a-z0-9-]{3,80}$/.test(candidate) ? candidate : null;
}

export function createAppServer({
  db = new SaaSDatabase(),
  stripeWebhookSecret = process.env.STRIPE_WEBHOOK_SECRET,
  stripeSecretKey = process.env.STRIPE_SECRET_KEY,
  geminiApiKey = process.env.GEMINI_API_KEY,
  platformDomain = process.env.PLATFORM_DOMAIN || 'enjaz.cloud',
  checkoutSessionCreator = createStripeCheckoutSession,
  agentRunner = executeAiAgentTask,
  imageRunner = generateOrEditImageWithGemini,
  fileAnalyzer = analyzeFileWithGemini
} = {}) {
  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://localhost');
    const path = url.pathname;
    const method = (req.method || 'GET').toUpperCase();

    try {
      // Subdomain-based public site hosting: https://<slug>.<PLATFORM_DOMAIN>/
      const hostSlug = extractSubdomainSlug(req.headers.host, platformDomain);
      if (method === 'GET' && hostSlug && (path === '/' || path === '/sitemap.xml' || path === '/robots.txt')) {
        const site = await db.getPublishedSiteBySlug(hostSlug);
        if (!site || !site.live) {
          return sendTextResponse(res, 404, 'text/plain', 'Published site not found');
        }
        if (path === '/sitemap.xml') {
          return sendTextResponse(res, 200, 'application/xml', site.sitemapXml || '<urlset></urlset>');
        }
        if (path === '/robots.txt') {
          return sendTextResponse(res, 200, 'text/plain', site.robotsTxt || 'User-agent: *\nAllow: /');
        }
        return sendTextResponse(res, 200, 'text/html', site.htmlContent);
      }

      // Path-based public site hosting: GET /sites/:slug[/sitemap.xml|/robots.txt]
      const sitePathMatch = /^\/sites\/([a-z0-9-]{3,80})(?:\/(sitemap\.xml|robots\.txt))?$/.exec(path);
      if (method === 'GET' && sitePathMatch) {
        const site = await db.getPublishedSiteBySlug(sitePathMatch[1]);
        if (!site || !site.live) {
          return sendTextResponse(res, 404, 'text/plain', 'Published site not found');
        }
        if (sitePathMatch[2] === 'sitemap.xml') {
          return sendTextResponse(res, 200, 'application/xml', site.sitemapXml || '<urlset></urlset>');
        }
        if (sitePathMatch[2] === 'robots.txt') {
          return sendTextResponse(res, 200, 'text/plain', site.robotsTxt || 'User-agent: *\nAllow: /');
        }
        return sendTextResponse(res, 200, 'text/html', site.htmlContent);
      }

      // Web SaaS Frontend & Static Platform Assets
      if (method === 'GET' && (path === '/' || path === '/styles.css' || path === '/app.js')) {
        const fileMap = {
          '/': { file: 'index.html', type: 'text/html' },
          '/styles.css': { file: 'styles.css', type: 'text/css' },
          '/app.js': { file: 'app.js', type: 'application/javascript' }
        };
        const target = fileMap[path];
        const asset = await fs.readFile(pathModule.join(PUBLIC_DIR, target.file), 'utf8');
        return sendTextResponse(res, 200, target.type, asset);
      }

      const ALLOWED_STATIC_ASSETS = new Set(['hero-banner.jpg', 'brand-logo.jpg', 'web-showcase.jpg']);
      const assetMatch = /^\/assets\/([a-z0-9-]+\.jpg)$/.exec(path);
      if (method === 'GET' && assetMatch && ALLOWED_STATIC_ASSETS.has(assetMatch[1])) {
        const bytes = await fs.readFile(pathModule.join(PUBLIC_DIR, 'assets', assetMatch[1]));
        res.writeHead(200, {
          'Content-Type': 'image/jpeg',
          'X-Content-Type-Options': 'nosniff',
          'Cache-Control': 'public, max-age=86400'
        });
        return res.end(bytes);
      }

      // Health check & public plan catalog
      if (method === 'GET' && path === '/health') {
        return sendJson(req, res, 200, {
          ok: true,
          service: 'enjaz-ai-backend',
          storage: process.env.DATABASE_URL ? 'postgresql' : 'memory'
        });
      }

      if (method === 'GET' && path === '/api/plans') {
        const plans = db.getPlans ? await db.getPlans() : PLAN_CATALOG;
        return sendJson(req, res, 200, {
          plans,
          platformDomain,
          aiConfigured: Boolean(geminiApiKey)
        });
      }

      // Stripe Webhook (MUST verify raw body HMAC signature before trusting payload)
      if (method === 'POST' && path === '/api/webhooks/stripe') {
        const rawBody = await readRawBody(req);
        const sigHeader = req.headers['stripe-signature'];
        let event;
        try {
          event = verifyStripeSignature(rawBody, sigHeader, stripeWebhookSecret);
        } catch (err) {
          return sendJson(req, res, 400, { error: err.message });
        }
        const outcome = await processStripeWebhookEvent(db, event);
        return sendJson(req, res, 200, { received: true, ...outcome });
      }

      // Parse JSON body for standard routes (allow larger payload for base64 image editing & file uploads)
      let body = {};
      if (method === 'POST' || method === 'PATCH' || method === 'PUT') {
        const bodyLimit = (path === '/api/images/generate' || path === '/api/files/analyze') ? 15 * 1024 * 1024 : 1024 * 1024;
        const raw = await readRawBody(req, bodyLimit);
        if (raw.length > 0) {
          try {
            body = JSON.parse(raw.toString('utf8'));
          } catch {
            return sendJson(req, res, 400, { error: 'INVALID_JSON_BODY' });
          }
        }
      }

      // --- AUTH ROUTES (Argon2id + JWT) ---

      if (method === 'POST' && path === '/api/auth/register') {
        const { email, password, displayName } = body;
        if (typeof password !== 'string' || password.length < 8 || password.length > 128) {
          return sendJson(req, res, 400, { error: 'PASSWORD_MIN_8_CHARS' });
        }
        const passwordHash = hashPasswordArgon2id(password);
        let user;
        try {
          // Always register as USER — role elevation cannot be self-assigned
          user = await db.createUser({
            email,
            displayName,
            passwordHash,
            role: USER_ROLES.USER
          });
        } catch (err) {
          const code = err.message === 'EMAIL_ALREADY_EXISTS' ? 409 : 400;
          return sendJson(req, res, code, { error: err.message });
        }

        const pair = issueTokenPair(user);
        await db.saveRefreshToken({
          jti: pair.refreshPayload.jti,
          userId: user.id,
          tokenHash: hashTokenForStorage(pair.refreshToken),
          expiresAtEpochSec: pair.refreshPayload.exp
        });

        return sendJson(req, res, 201, {
          user,
          accessToken: pair.accessToken,
          refreshToken: pair.refreshToken,
          expiresIn: pair.expiresIn
        });
      }

      if (method === 'POST' && path === '/api/auth/login') {
        const { email, password } = body;
        const userWithHash = await db.findUserByEmailWithHash(email);
        if (!userWithHash || !verifyPasswordArgon2id(String(password || ''), userWithHash.passwordHash)) {
          return sendJson(req, res, 401, { error: 'INVALID_CREDENTIALS' });
        }

        const safeUser = sanitizeUser(userWithHash);
        const pair = issueTokenPair(safeUser);
        await db.saveRefreshToken({
          jti: pair.refreshPayload.jti,
          userId: safeUser.id,
          tokenHash: hashTokenForStorage(pair.refreshToken),
          expiresAtEpochSec: pair.refreshPayload.exp
        });

        return sendJson(req, res, 200, {
          user: safeUser,
          accessToken: pair.accessToken,
          refreshToken: pair.refreshToken,
          expiresIn: pair.expiresIn
        });
      }

      if (method === 'POST' && path === '/api/auth/refresh') {
        const { refreshToken } = body;
        let payload;
        try {
          payload = verifyRefreshToken(refreshToken);
        } catch (err) {
          return sendJson(req, res, 401, { error: err.message });
        }

        const stored = await db.getRefreshToken(payload.jti);
        if (
          !stored ||
          stored.revokedAt ||
          !constantTimeHexEquals(stored.tokenHash, hashTokenForStorage(refreshToken))
        ) {
          return sendJson(req, res, 401, { error: 'REFRESH_TOKEN_REVOKED_OR_INVALID' });
        }

        const user = await db.findUserById(payload.sub);
        if (!user) {
          return sendJson(req, res, 401, { error: 'USER_NOT_FOUND' });
        }

        // Rotate refresh token
        await db.revokeRefreshToken(payload.jti);
        const pair = issueTokenPair(user);
        await db.saveRefreshToken({
          jti: pair.refreshPayload.jti,
          userId: user.id,
          tokenHash: hashTokenForStorage(pair.refreshToken),
          expiresAtEpochSec: pair.refreshPayload.exp
        });

        return sendJson(req, res, 200, {
          user,
          accessToken: pair.accessToken,
          refreshToken: pair.refreshToken,
          expiresIn: pair.expiresIn
        });
      }

      if (method === 'POST' && path === '/api/auth/logout') {
        const { claims } = await authenticateBearerJwt(req, db);
        await db.revokeAccessToken(claims.jti, claims.exp);
        if (typeof body.refreshToken === 'string') {
          try {
            const rPayload = verifyRefreshToken(body.refreshToken);
            if (rPayload.sub === claims.sub) {
              await db.revokeRefreshToken(rPayload.jti);
            }
          } catch {
            // Ignore already-expired refresh tokens on logout
          }
        }
        return sendJson(req, res, 200, { loggedOut: true });
      }

      if (method === 'GET' && path === '/api/auth/me') {
        const { user } = await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, { user });
      }

      // --- CREDIT MANAGEMENT ROUTES ---

      if (method === 'GET' && path === '/api/credits/ledger') {
        const { user } = await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, {
          creditsBalance: user.creditsBalance,
          creditsUsed: user.creditsUsed,
          subscriptionStatus: user.subscriptionStatus,
          planId: user.planId,
          ledger: await db.getCreditLedger(user.id)
        });
      }

      // --- PRE-AI SUBSCRIPTION & CREDIT AUTHORIZATION GATE ---

      if (method === 'POST' && path === '/api/ai/authorize') {
        const { user } = await authenticateBearerJwt(req, db);
        const requiredCredits = Number(body.requiredCredits ?? 5);
        const taskType = String(body.taskType || 'GENERAL');
        const result = await authorizeAiTaskExecution(db, {
          userId: user.id,
          requiredCredits,
          taskType
        });
        return sendJson(req, res, 200, result);
      }

      if (method === 'POST' && path === '/api/agent/run') {
        const { user } = await authenticateBearerJwt(req, db);
        const prompt = String(body.prompt || '').trim();
        if (!prompt || prompt.length < 3) {
          return sendJson(req, res, 400, { error: 'PROMPT_REQUIRED', message: 'يرجى كتابة وصف المهمة المطلوبة.' });
        }
        if (agentRunner === executeAiAgentTask && !geminiApiKey) {
          return sendJson(req, res, 503, {
            error: 'GEMINI_API_KEY_NOT_CONFIGURED',
            message: 'يرجى ضبط مفتاح GEMINI_API_KEY في متغيرات بيئة الخادم لتشغيل وكيل الذكاء الاصطناعي.'
          });
        }
        const { taskType, requiredCredits } = estimateTaskCost(prompt);
        const authResult = await authorizeAiTaskExecution(db, {
          userId: user.id,
          requiredCredits,
          taskType
        });

        try {
          const result = await agentRunner({ prompt, geminiApiKey, platformDomain });
          return sendJson(req, res, 200, {
            result,
            user: authResult.user,
            authorization: authResult.authorization
          });
        } catch (err) {
          await db.adjustCredits({
            userId: user.id,
            delta: requiredCredits,
            operationType: 'AI_EXECUTION_REFUND',
            reason: `استرداد تلقائي لرصيد مهمة متعثرة (${taskType})`,
            actorUserId: user.id
          });
          throw err;
        }
      }

      if (method === 'POST' && path === '/api/images/generate') {
        const { user } = await authenticateBearerJwt(req, db);
        if (imageRunner === generateOrEditImageWithGemini && !geminiApiKey) {
          return sendJson(req, res, 503, {
            error: 'GEMINI_API_KEY_NOT_CONFIGURED',
            message: 'يرجى ضبط مفتاح GEMINI_API_KEY في متغيرات بيئة الخادم لتوليد وتعديل الصور.'
          });
        }
        const operationType = String(body.operationType || 'GENERATE').toUpperCase();
        const prompt = String(body.prompt || '').trim();
        const hasInput = typeof body.inputImageBase64 === 'string' && body.inputImageBase64.trim().length > 0;
        if ((operationType === 'GENERATE' || operationType === 'EDIT') && prompt.length < 2) {
          return sendJson(req, res, 400, { error: 'IMAGE_PROMPT_REQUIRED', message: 'يرجى كتابة وصف الصورة أو التعديل المطلوب.' });
        }
        if (operationType !== 'GENERATE' && !hasInput) {
          return sendJson(req, res, 400, { error: 'INPUT_IMAGE_REQUIRED_FOR_EDIT', message: 'يرجى اختيار صورة أولاً للتعديل.' });
        }

        const authResult = await authorizeAiTaskExecution(db, {
          userId: user.id,
          requiredCredits: IMAGE_TASK_CREDITS,
          taskType: `IMAGE_${operationType}`
        });

        try {
          const imageResult = await imageRunner({
            prompt,
            operationType,
            aspectRatio: body.aspectRatio || '1:1',
            inputImageBase64: body.inputImageBase64 || null,
            inputMimeType: body.inputMimeType || 'image/png',
            geminiApiKey
          });
          return sendJson(req, res, 200, {
            image: imageResult,
            user: authResult.user,
            authorization: authResult.authorization
          });
        } catch (err) {
          await db.adjustCredits({
            userId: user.id,
            delta: IMAGE_TASK_CREDITS,
            operationType: 'AI_IMAGE_REFUND',
            reason: `استرداد تلقائي لرصيد صورة متعثرة (${operationType})`,
            actorUserId: user.id
          });
          throw err;
        }
      }

      // --- REAL STRIPE CHECKOUT SESSION CREATION & WEBHOOK VERIFICATION STATUS ---

      if (method === 'POST' && path === '/api/payments/create-checkout-session') {
        const { user } = await authenticateBearerJwt(req, db);
        const forwardedProto = String(req.headers['x-forwarded-proto'] || 'https').split(',')[0].trim();
        const inferredOrigin = req.headers.host ? `${forwardedProto}://${req.headers.host}` : `https://${platformDomain}`;
        const session = await checkoutSessionCreator({
          user,
          planId: body.planId,
          stripeSecretKey,
          publicBaseUrl: process.env.PUBLIC_BASE_URL || inferredOrigin
        });
        await db.setPendingSubscription({ userId: user.id, planId: session.planId });
        return sendJson(req, res, 200, {
          ...session,
          subscriptionStatus: SUBSCRIPTION_STATUSES.PENDING_WEBHOOK
        });
      }

      if (method === 'POST' && path === '/api/payments/verify-status') {
        const { user } = await authenticateBearerJwt(req, db);
        const verified =
          user.subscriptionStatus === SUBSCRIPTION_STATUSES.ACTIVE ||
          user.subscriptionStatus === SUBSCRIPTION_STATUSES.TRIALING;
        return sendJson(req, res, 200, {
          verified,
          subscriptionStatus: user.subscriptionStatus,
          planId: user.planId,
          message: verified
            ? 'تم التحقق من تفعيل الاشتراك عبر Stripe Webhook.'
            : `حالة الاشتراك الحالية (${user.subscriptionStatus}) لم تُفعّل بعد من Stripe Webhook.`
        });
      }

      // --- PUBLIC WEBSITE PUBLISHING ROUTES ---

      if (method === 'POST' && path === '/api/sites/publish') {
        const { user } = await authenticateBearerJwt(req, db);
        const cleanSlug = String(body.slug || '').toLowerCase();
        const forwardedProto = String(req.headers['x-forwarded-proto'] || 'https').split(',')[0].trim();
        const defaultPublicUrl = process.env.PLATFORM_DOMAIN
          ? `https://${cleanSlug}.${platformDomain}`
          : (req.headers.host
              ? `${forwardedProto}://${req.headers.host}/sites/${cleanSlug}`
              : `https://${cleanSlug}.${platformDomain}`);
        const site = await db.upsertPublishedSite({
          ownerId: user.id,
          websiteId: body.websiteId,
          slug: body.slug,
          name: body.name,
          htmlContent: body.htmlContent,
          seoTitle: body.seoTitle,
          seoDescription: body.seoDescription,
          sitemapXml: body.sitemapXml,
          robotsTxt: body.robotsTxt,
          publicUrl: body.publicUrl || defaultPublicUrl,
          version: body.version
        });
        return sendJson(req, res, 200, { published: true, site });
      }

      if (method === 'GET' && path === '/api/sites') {
        const { user } = await authenticateBearerJwt(req, db);
        const sites = await db.listPublishedSitesByOwner(user.id);
        return sendJson(req, res, 200, { sites });
      }

      const siteDeleteMatch = /^\/api\/sites\/([a-z0-9-]{3,80})$/.exec(path);
      if (method === 'DELETE' && siteDeleteMatch) {
        const { user } = await authenticateBearerJwt(req, db);
        const out = await db.unpublishSiteBySlug(siteDeleteMatch[1], user.id, user.role);
        return sendJson(req, res, 200, out);
      }

      // --- FILE ANALYZER ROUTE ---

      if (method === 'POST' && path === '/api/files/analyze') {
        const { user } = await authenticateBearerJwt(req, db);
        if (fileAnalyzer === analyzeFileWithGemini && !geminiApiKey) {
          return sendJson(req, res, 503, {
            error: 'GEMINI_API_KEY_NOT_CONFIGURED',
            message: 'يرجى ضبط مفتاح GEMINI_API_KEY في متغيرات بيئة الخادم لتحليل الملفات.'
          });
        }
        const authResult = await authorizeAiTaskExecution(db, {
          userId: user.id,
          requiredCredits: FILE_ANALYSIS_CREDITS,
          taskType: 'FILE_ANALYSIS'
        });
        try {
          const analysis = await fileAnalyzer({
            fileName: body.fileName,
            mimeType: body.mimeType,
            textContent: body.textContent || '',
            fileBase64: body.fileBase64 || null,
            question: body.question || '',
            geminiApiKey
          });
          return sendJson(req, res, 200, { analysis, user: authResult.user });
        } catch (err) {
          await db.adjustCredits({
            userId: user.id,
            delta: FILE_ANALYSIS_CREDITS,
            operationType: 'AI_FILE_REFUND',
            reason: 'استرداد تلقائي لرصيد تحليل ملف متعثر',
            actorUserId: user.id
          });
          throw err;
        }
      }

      // --- E-COMMERCE STORES & ORDERS ROUTES ---

      if (method === 'GET' && path === '/api/stores') {
        const { user } = await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, { stores: await db.listStoresByOwner(user.id) });
      }

      if (method === 'POST' && path === '/api/stores') {
        const { user } = await authenticateBearerJwt(req, db);
        const store = await db.createStore({
          ownerId: user.id,
          name: body.name,
          currency: body.currency,
          description: body.description
        });
        return sendJson(req, res, 201, { store });
      }

      const storeProductsMatch = /^\/api\/stores\/([a-zA-Z0-9-]+)\/products$/.exec(path);
      if (storeProductsMatch && method === 'GET') {
        const { user } = await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, { products: await db.listStoreProducts(storeProductsMatch[1], user.id) });
      }
      if (storeProductsMatch && method === 'POST') {
        const { user } = await authenticateBearerJwt(req, db);
        const product = await db.addStoreProduct({
          storeId: storeProductsMatch[1],
          ownerId: user.id,
          name: body.name,
          category: body.category,
          price: body.price,
          stock: body.stock
        });
        return sendJson(req, res, 201, { product });
      }

      const storeOrdersMatch = /^\/api\/stores\/([a-zA-Z0-9-]+)\/orders$/.exec(path);
      if (storeOrdersMatch && method === 'GET') {
        const { user } = await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, { orders: await db.listStoreOrders(storeOrdersMatch[1], user.id) });
      }
      if (storeOrdersMatch && method === 'POST') {
        const { user } = await authenticateBearerJwt(req, db);
        const order = await db.createStoreOrder({
          storeId: storeOrdersMatch[1],
          ownerId: user.id,
          customerName: body.customerName,
          customerEmail: body.customerEmail,
          totalAmount: body.totalAmount,
          itemsSummary: body.itemsSummary,
          paymentMethod: body.paymentMethod
        });
        return sendJson(req, res, 201, { order });
      }

      // --- DOMAINS & SSL ROUTES ---

      if (method === 'GET' && path === '/api/domains') {
        const { user } = await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, { domains: await db.listDomainsByOwner(user.id) });
      }

      if (method === 'POST' && path === '/api/domains/check') {
        await authenticateBearerJwt(req, db);
        return sendJson(req, res, 200, await db.checkDomainAvailability(body.domainName));
      }

      if (method === 'POST' && path === '/api/domains/connect') {
        const { user } = await authenticateBearerJwt(req, db);
        const domain = await db.connectCustomDomain({
          domainName: body.domainName,
          ownerId: user.id,
          linkedSiteSlug: body.linkedSiteSlug || null,
          platformDomain
        });
        return sendJson(req, res, 200, { domain });
      }

      // --- ADMIN RBAC ROUTES ---

      if (method === 'GET' && path === '/api/admin/users') {
        const { user: admin } = await authenticateBearerJwt(req, db);
        assertAdminRole(admin);
        return sendJson(req, res, 200, { users: await db.listAllUsers() });
      }

      const planMatch = /^\/api\/admin\/plans\/([a-z0-9_-]+)$/.exec(path);
      if (method === 'PATCH' && planMatch) {
        const { user: admin } = await authenticateBearerJwt(req, db);
        assertAdminRole(admin);
        const plan = await db.updatePlan({
          code: planMatch[1],
          priceUsd: body.priceUsd,
          monthlyCredits: body.monthlyCredits
        });
        return sendJson(req, res, 200, { plan });
      }

      const roleMatch = /^\/api\/admin\/users\/([a-zA-Z0-9_-]+)\/role$/.exec(path);
      if (method === 'PATCH' && roleMatch) {
        const { user: admin } = await authenticateBearerJwt(req, db);
        assertAdminRole(admin);
        const updated = await db.updateUserRole({
          targetUserId: roleMatch[1],
          newRole: body.role
        });
        return sendJson(req, res, 200, { user: updated });
      }

      const creditMatch = /^\/api\/admin\/users\/([a-zA-Z0-9_-]+)\/credits$/.exec(path);
      if (method === 'POST' && creditMatch) {
        const { user: admin } = await authenticateBearerJwt(req, db);
        assertAdminRole(admin);
        const resCredit = await db.adjustCredits({
          userId: creditMatch[1],
          delta: body.delta,
          operationType: 'ADMIN_ADJUSTMENT',
          reason: String(body.reason || 'تعديل إداري للرصيد'),
          actorUserId: admin.id
        });
        return sendJson(req, res, 200, resCredit);
      }

      return sendJson(req, res, 404, { error: 'NOT_FOUND' });
    } catch (err) {
      const status = err.statusCode || 500;
      return sendJson(req, res, status, { error: err.message || 'INTERNAL_SERVER_ERROR' });
    }
  });

  return { server, db };
}

async function startFromEnv() {
  const port = Number(process.env.PORT || 8080);
  let db;
  if (process.env.DATABASE_URL) {
    const { PostgresSaaSDatabase } = await import('./db/postgresDatabase.js');
    db = new PostgresSaaSDatabase(process.env.DATABASE_URL);
    await db.initSchema();
    console.log('Enjaz AI Backend connected to PostgreSQL and verified schema.');
  } else {
    db = new SaaSDatabase();
    console.warn('DATABASE_URL not set — running with volatile in-memory storage (development only).');
  }

  const { server } = createAppServer({ db });
  server.listen(port, '0.0.0.0', () => {
    console.log(`Enjaz AI Web Platform listening on http://0.0.0.0:${port}`);
  });
}

if (import.meta.url === `file://${process.argv[1]}`) {
  startFromEnv().catch((err) => {
    console.error('Failed to start Enjaz AI Backend:', err);
    process.exit(1);
  });
}
