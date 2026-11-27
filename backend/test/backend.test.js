import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import http from 'node:http';
import { hashPasswordArgon2id, verifyPasswordArgon2id } from '../src/crypto/argon2.js';
import { issueTokenPair, verifyAccessToken } from '../src/auth/jwt.js';
import { SaaSDatabase, SUBSCRIPTION_STATUSES, USER_ROLES } from '../src/services/database.js';
import { PostgresSaaSDatabase } from '../src/db/postgresDatabase.js';
import { executeAiAgentTask } from '../src/services/aiAgent.js';
import { generateOrEditImageWithGemini } from '../src/services/imageStudio.js';
import { createStripeCheckoutSession } from '../src/services/stripeCheckout.js';
import { createAppServer } from '../src/server.js';

function signStripeHeader(rawBody, secret, timestamp = Math.floor(Date.now() / 1000)) {
  const payload = `${timestamp}.${rawBody}`;
  const sig = crypto.createHmac('sha256', secret).update(payload).digest('hex');
  return `t=${timestamp},v1=${sig}`;
}

async function startTestServer(extraOpts = {}) {
  const db = new SaaSDatabase();
  const webhookSecret = 'whsec_test_enjaz_secret_value';
  const { server } = createAppServer({ db, stripeWebhookSecret: webhookSecret, ...extraOpts });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  const baseUrl = `http://127.0.0.1:${addr.port}`;
  return { server, db, baseUrl, port: addr.port, webhookSecret };
}

function httpGetWithHost(port, path, host) {
  return new Promise((resolve, reject) => {
    const req = http.request(
      { hostname: '127.0.0.1', port, path, method: 'GET', headers: { Host: host } },
      (res) => {
        let body = '';
        res.on('data', (chunk) => { body += chunk; });
        res.on('end', () => resolve({ status: res.statusCode, body }));
      }
    );
    req.on('error', reject);
    req.end();
  });
}

test('Argon2id hashes passwords with unique salts and verifies in constant time', () => {
  const hash1 = hashPasswordArgon2id('StrongPass!2026', { memoryKiB: 1024, timeCost: 2, parallelism: 1 });
  const hash2 = hashPasswordArgon2id('StrongPass!2026', { memoryKiB: 1024, timeCost: 2, parallelism: 1 });

  assert.ok(hash1.startsWith('$argon2id$v=19$'));
  assert.notEqual(hash1, hash2);
  assert.equal(verifyPasswordArgon2id('StrongPass!2026', hash1), true);
  assert.equal(verifyPasswordArgon2id('WrongPassword', hash1), false);
  assert.equal(verifyPasswordArgon2id('StrongPass!2026', 'tampered'), false);
});

test('JWT Auth lifecycle: register, login, Bearer verification, refresh rotation, logout revocation, and RBAC', async () => {
  const { server, db, baseUrl } = await startTestServer();
  try {
    // 1. Register user (always defaults to USER role & 100 free credits)
    const regRes = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        email: 'user@enjaz.cloud',
        password: 'MySecurePassword123!',
        displayName: 'خالد'
      })
    });
    assert.equal(regRes.status, 201);
    const regData = await regRes.json();
    assert.equal(regData.user.role, USER_ROLES.USER);
    assert.equal(regData.user.creditsBalance, 100);
    assert.equal(regData.user.passwordHash, undefined);
    assert.ok(regData.accessToken);
    assert.ok(regData.refreshToken);

    const decoded = verifyAccessToken(regData.accessToken);
    assert.equal(decoded.sub, regData.user.id);
    assert.equal(decoded.role, 'USER');

    // 2. Tampered JWT is rejected
    const parts = regData.accessToken.split('.');
    const tampered = `${parts[0]}.${parts[1]}.invalidSignature`;
    const badMe = await fetch(`${baseUrl}/api/auth/me`, {
      headers: { Authorization: `Bearer ${tampered}` }
    });
    assert.equal(badMe.status, 401);

    // 3. Regular USER cannot access ADMIN endpoints (403)
    const forbiddenAdmin = await fetch(`${baseUrl}/api/admin/users/${regData.user.id}/credits`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${regData.accessToken}`
      },
      body: JSON.stringify({ delta: 500 })
    });
    assert.equal(forbiddenAdmin.status, 403);

    // 4. Refresh token rotation invalidates old refresh token
    const refreshRes = await fetch(`${baseUrl}/api/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: regData.refreshToken })
    });
    assert.equal(refreshRes.status, 200);
    const refreshed = await refreshRes.json();
    assert.notEqual(refreshed.refreshToken, regData.refreshToken);

    const replayRefresh = await fetch(`${baseUrl}/api/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: regData.refreshToken })
    });
    assert.equal(replayRefresh.status, 401);

    // 5. Login with Argon2id password check
    const badLogin = await fetch(`${baseUrl}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'user@enjaz.cloud', password: 'wrong-password' })
    });
    assert.equal(badLogin.status, 401);

    const goodLogin = await fetch(`${baseUrl}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'user@enjaz.cloud', password: 'MySecurePassword123!' })
    });
    assert.equal(goodLogin.status, 200);
    const loginData = await goodLogin.json();

    // 6. Logout revokes access token immediately
    const logoutRes = await fetch(`${baseUrl}/api/auth/logout`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${loginData.accessToken}`
      },
      body: JSON.stringify({ refreshToken: loginData.refreshToken })
    });
    assert.equal(logoutRes.status, 200);

    const afterLogout = await fetch(`${baseUrl}/api/auth/me`, {
      headers: { Authorization: `Bearer ${loginData.accessToken}` }
    });
    assert.equal(afterLogout.status, 401);

    // 7. Promote an admin in DB and verify ADMIN credit adjustment + audit ledger
    const adminUser = db.createUser({
      email: 'admin@enjaz.cloud',
      displayName: 'Admin',
      passwordHash: hashPasswordArgon2id('AdminPass!2026'),
      role: USER_ROLES.ADMIN
    });
    const adminTokens = issueTokenPair(adminUser);
    const grantRes = await fetch(`${baseUrl}/api/admin/users/${regData.user.id}/credits`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${adminTokens.accessToken}`
      },
      body: JSON.stringify({ delta: 250, reason: 'ترقية يدوية' })
    });
    assert.equal(grantRes.status, 200);
    const grantJson = await grantRes.json();
    assert.equal(grantJson.user.creditsBalance, 350);
  } finally {
    server.close();
  }
});

test('Stripe Webhook HMAC verification & Pre-AI Subscription Gate block unpaid/past_due and unlock active plans', async () => {
  const { server, db, baseUrl, webhookSecret } = await startTestServer();
  try {
    const regRes = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        email: 'pro@enjaz.cloud',
        password: 'ProUserPass123!',
        displayName: 'سارة'
      })
    });
    const { user, accessToken } = await regRes.json();

    // 1. Reject tampered Stripe webhook signature
    const badEventRaw = JSON.stringify({
      id: 'evt_bad_1',
      type: 'checkout.session.completed',
      data: { object: { customer: user.stripeCustomerId, payment_status: 'paid', metadata: { userId: user.id, planId: 'pro' } } }
    });
    const badWebhook = await fetch(`${baseUrl}/api/webhooks/stripe`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'stripe-signature': 't=1700000000,v1=0000000000000000000000000000000000000000000000000000000000000000'
      },
      body: badEventRaw
    });
    assert.equal(badWebhook.status, 400);

    // 2. Valid Stripe checkout.session.completed activates Pro plan + adds 5000 monthly credits
    const checkoutEventRaw = JSON.stringify({
      id: 'evt_checkout_1',
      type: 'checkout.session.completed',
      data: {
        object: {
          customer: user.stripeCustomerId,
          subscription: 'sub_enjaz_001',
          payment_status: 'paid',
          metadata: { userId: user.id, planId: 'pro' }
        }
      }
    });
    const okWebhook = await fetch(`${baseUrl}/api/webhooks/stripe`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'stripe-signature': signStripeHeader(checkoutEventRaw, webhookSecret)
      },
      body: checkoutEventRaw
    });
    assert.equal(okWebhook.status, 200);
    const webhookData = await okWebhook.json();
    assert.equal(webhookData.user.planId, 'pro');
    assert.equal(webhookData.user.subscriptionStatus, SUBSCRIPTION_STATUSES.ACTIVE);
    assert.equal(webhookData.user.creditsBalance, 5100);

    // 3. Idempotent replay of same event_id does NOT double-credit user
    const duplicateWebhook = await fetch(`${baseUrl}/api/webhooks/stripe`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'stripe-signature': signStripeHeader(checkoutEventRaw, webhookSecret)
      },
      body: checkoutEventRaw
    });
    assert.equal(duplicateWebhook.status, 200);
    const dupJson = await duplicateWebhook.json();
    assert.equal(dupJson.duplicate, true);
    assert.equal(db.findUserById(user.id).creditsBalance, 5100);

    // 4. AI authorization gate succeeds when subscription is ACTIVE and credits suffice
    const aiAuthOk = await fetch(`${baseUrl}/api/ai/authorize`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${accessToken}`
      },
      body: JSON.stringify({ requiredCredits: 15, taskType: 'WEBSITE' })
    });
    assert.equal(aiAuthOk.status, 200);
    const aiOkJson = await aiAuthOk.json();
    assert.equal(aiOkJson.authorized, true);
    assert.equal(aiOkJson.user.creditsBalance, 5085);

    // 5. Stripe invoice.payment_failed sets PAST_DUE and BLOCKS subsequent AI tasks (HTTP 402)
    const failEventRaw = JSON.stringify({
      id: 'evt_fail_1',
      type: 'invoice.payment_failed',
      data: {
        object: {
          customer: user.stripeCustomerId,
          subscription: 'sub_enjaz_001'
        }
      }
    });
    const failWebhook = await fetch(`${baseUrl}/api/webhooks/stripe`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'stripe-signature': signStripeHeader(failEventRaw, webhookSecret)
      },
      body: failEventRaw
    });
    assert.equal(failWebhook.status, 200);

    const aiAuthBlocked = await fetch(`${baseUrl}/api/ai/authorize`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${accessToken}`
      },
      body: JSON.stringify({ requiredCredits: 15, taskType: 'WEBSITE' })
    });
    assert.equal(aiAuthBlocked.status, 402);
    const blockedJson = await aiAuthBlocked.json();
    assert.ok(blockedJson.error.includes('SUBSCRIPTION_PAYMENT_REQUIRED:PAST_DUE'));
    assert.equal(db.findUserById(user.id).creditsBalance, 5085);
  } finally {
    server.close();
  }
});

test('Stripe Checkout Session creation sets PENDING_WEBHOOK until webhook confirms & Public Site Hosting serves HTML/SEO', async () => {
  const { server, db, baseUrl, port } = await startTestServer({
    platformDomain: 'enjaz.cloud',
    checkoutSessionCreator: async ({ user, planId }) => {
      assert.equal(planId, 'pro');
      assert.ok(user.id);
      return {
        sessionId: 'cs_live_test_999',
        checkoutUrl: 'https://checkout.stripe.com/c/pay/cs_live_test_999',
        planId
      };
    }
  });

  try {
    assert.equal(typeof PostgresSaaSDatabase, 'function');

    // Mock Stripe REST API call directly on createStripeCheckoutSession
    const mockRes = await createStripeCheckoutSession({
      user: { id: 'usr_1', email: 'buyer@enjaz.cloud' },
      planId: 'starter',
      stripeSecretKey: 'sk_test_mock_key',
      publicBaseUrl: 'https://enjaz.cloud',
      fetchImpl: async (url, init) => {
        assert.equal(url, 'https://api.stripe.com/v1/checkout/sessions');
        assert.equal(init.method, 'POST');
        assert.ok(init.body.includes('client_reference_id=usr_1'));
        return new Response(
          JSON.stringify({ id: 'cs_mock_1', url: 'https://checkout.stripe.com/c/pay/cs_mock_1' }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
    });
    assert.equal(mockRes.checkoutUrl, 'https://checkout.stripe.com/c/pay/cs_mock_1');

    // Register user A and user B
    const regA = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'owner@enjaz.cloud', password: 'OwnerPass123!', displayName: 'مالك' })
    });
    const { accessToken: tokenA } = await regA.json();

    const regB = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'other@enjaz.cloud', password: 'OtherPass123!', displayName: 'مستخدم' })
    });
    const { accessToken: tokenB } = await regB.json();

    // 1. Checkout session sets PENDING_WEBHOOK -> AI execution MUST be blocked (402) until Stripe webhook fires
    const csRes = await fetch(`${baseUrl}/api/payments/create-checkout-session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ planId: 'pro' })
    });
    assert.equal(csRes.status, 200);
    const csJson = await csRes.json();
    assert.equal(csJson.subscriptionStatus, SUBSCRIPTION_STATUSES.PENDING_WEBHOOK);
    assert.equal(csJson.checkoutUrl, 'https://checkout.stripe.com/c/pay/cs_live_test_999');

    const blockedAi = await fetch(`${baseUrl}/api/ai/authorize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ requiredCredits: 10, taskType: 'WEBSITE' })
    });
    assert.equal(blockedAi.status, 402);

    // 2. Publish website & verify public path + subdomain hosting + SEO files
    const pubRes = await fetch(`${baseUrl}/api/sites/publish`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({
        websiteId: 'w_100',
        slug: 'horizon-tech',
        name: 'آفاق التقنية',
        htmlContent: '<html><body><h1>Horizon Tech</h1></body></html>',
        sitemapXml: '<urlset><url><loc>https://horizon-tech.enjaz.cloud</loc></url></urlset>',
        robotsTxt: 'User-agent: *\nAllow: /'
      })
    });
    assert.equal(pubRes.status, 200);

    // Subdomain routing via Host header (sent over node:http since Fetch API strips Host)
    const subHtml = await httpGetWithHost(port, '/', 'horizon-tech.enjaz.cloud');
    assert.equal(subHtml.status, 200);
    assert.ok(subHtml.body.includes('Horizon Tech'));

    const subSitemap = await httpGetWithHost(port, '/sitemap.xml', 'horizon-tech.enjaz.cloud');
    assert.equal(subSitemap.status, 200);
    assert.ok(subSitemap.body.includes('horizon-tech.enjaz.cloud'));

    // Path routing
    const pathRobots = await fetch(`${baseUrl}/sites/horizon-tech/robots.txt`);
    assert.equal(pathRobots.status, 200);
    assert.ok((await pathRobots.text()).includes('Allow: /'));

    // Another user cannot overwrite or delete owner's published site
    const hijackRes = await fetch(`${baseUrl}/api/sites/publish`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenB}` },
      body: JSON.stringify({ slug: 'horizon-tech', name: 'Hijacked', htmlContent: '<html></html>' })
    });
    assert.equal(hijackRes.status, 403);

    const hijackDel = await fetch(`${baseUrl}/api/sites/horizon-tech`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${tokenB}` }
    });
    assert.equal(hijackDel.status, 403);

    // Owner unpublishes site cleanly
    const ownerDel = await fetch(`${baseUrl}/api/sites/horizon-tech`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${tokenA}` }
    });
    assert.equal(ownerDel.status, 200);
    assert.equal(db.getPublishedSiteBySlug('horizon-tech'), null);
  } finally {
    server.close();
  }
});

test('Web SaaS UI serving, Gemini AI Agent execution, automatic credit refund on failure, and site listing', async () => {
  let shouldFailAgent = false;
  const { server, baseUrl } = await startTestServer({
    geminiApiKey: 'mock_gemini_server_key',
    agentRunner: async ({ prompt, geminiApiKey, platformDomain }) => {
      if (shouldFailAgent) {
        throw Object.assign(new Error('UPSTREAM_TIMEOUT'), { statusCode: 502 });
      }
      return executeAiAgentTask({
        prompt,
        geminiApiKey,
        platformDomain,
        fetchImpl: async (url, init) => {
          assert.ok(url.includes('generativelanguage.googleapis.com'));
          assert.equal(init.headers['x-goog-api-key'], 'mock_gemini_server_key');
          return new Response(
            JSON.stringify({
              candidates: [
                {
                  content: {
                    parts: [
                      {
                        text: JSON.stringify({
                          detectedCategory: 'WEBSITE',
                          selectedTools: ['منشئ المواقع', 'محرك SEO'],
                          summary: 'تم بناء موقع شركة متكامل.',
                          stageNotes: [{ stage: 'فهم الطلب', detail: 'تم تحليل متطلبات الموقع.' }],
                          deliverableText: 'تم تجهيز الكود وملفات SEO.',
                          website: {
                            name: 'شركة النخبة',
                            slug: 'elite-co',
                            seoTitle: 'شركة النخبة',
                            seoDescription: 'خدمات استشارية',
                            htmlContent: '<html dir="rtl"><body><h1>شركة النخبة</h1></body></html>'
                          }
                        })
                      }
                    ]
                  }
                }
              ]
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } }
          );
        }
      });
    }
  });

  try {
    // 1. Root serves Arabic RTL Web App & assets (including Web Speech API voice input)
    const htmlRes = await fetch(`${baseUrl}/`);
    assert.equal(htmlRes.status, 200);
    const htmlBody = await htmlRes.text();
    assert.ok(htmlBody.includes('dir="rtl"') && htmlBody.includes('إنجاز AI'));
    assert.ok(htmlBody.includes('id="voice-input-btn"') && htmlBody.includes('id="voice-lang-select"'));

    const jsRes = await fetch(`${baseUrl}/app.js`);
    assert.equal(jsRes.status, 200);
    const jsBody = await jsRes.text();
    assert.ok(jsBody.includes('webkitSpeechRecognition') && jsBody.includes('setupVoiceInput'));

    const plansRes = await fetch(`${baseUrl}/api/plans`);
    assert.equal(plansRes.status, 200);
    const plansJson = await plansRes.json();
    assert.equal(plansJson.aiConfigured, true);
    assert.ok(plansJson.plans.pro);

    // 2. Register user (starts with 100 credits)
    const reg = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'webuser@enjaz.cloud', password: 'WebUser123!', displayName: 'مستخدم ويب' })
    });
    const { accessToken } = await reg.json();

    // 3. Run AI Agent to generate website (costs 15 credits -> 85 remaining)
    const runRes = await fetch(`${baseUrl}/api/agent/run`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify({ prompt: 'أنشئ لي موقع شركة استشارية حديث' })
    });
    assert.equal(runRes.status, 200);
    const runJson = await runRes.json();
    assert.equal(runJson.result.detectedCategory, 'WEBSITE');
    assert.equal(runJson.result.stages.length, 9);
    assert.equal(runJson.result.website.slug, 'elite-co');
    assert.equal(runJson.user.creditsBalance, 85);

    // 4. Publish generated site & list user sites
    const pubRes = await fetch(`${baseUrl}/api/sites/publish`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify(runJson.result.website)
    });
    assert.equal(pubRes.status, 200);

    const listRes = await fetch(`${baseUrl}/api/sites`, {
      headers: { Authorization: `Bearer ${accessToken}` }
    });
    assert.equal(listRes.status, 200);
    const listJson = await listRes.json();
    assert.equal(listJson.sites.length, 1);
    assert.equal(listJson.sites[0].slug, 'elite-co');

    // 5. Upstream failure automatically refunds credits (balance stays 85)
    shouldFailAgent = true;
    const failRes = await fetch(`${baseUrl}/api/agent/run`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify({ prompt: 'أنشئ لي موقع شركة آخر' })
    });
    assert.equal(failRes.status, 502);

    const meRes = await fetch(`${baseUrl}/api/auth/me`, {
      headers: { Authorization: `Bearer ${accessToken}` }
    });
    const meJson = await meRes.json();
    assert.equal(meJson.user.creditsBalance, 85);
  } finally {
    server.close();
  }
});

test('Image Studio creates & edits images via gemini-nano-banana-2.1 and refunds credits on failure', async () => {
  let failImageApi = false;
  const { server, baseUrl } = await startTestServer({
    geminiApiKey: 'mock_gemini_img_key',
    imageRunner: async (opts) => {
      if (failImageApi) {
        throw Object.assign(new Error('IMAGE_MODEL_OVERLOAD'), { statusCode: 502 });
      }
      return generateOrEditImageWithGemini({
        ...opts,
        fetchImpl: async (url, init) => {
          assert.ok(url.includes('/models/gemini-nano-banana-2.1:generateContent'));
          assert.equal(init.headers['x-goog-api-key'], 'mock_gemini_img_key');
          const parsedBody = JSON.parse(init.body);
          const parts = parsedBody.contents[0].parts;
          if (opts.operationType === 'EDIT') {
            assert.equal(parts.length, 2);
            assert.ok(parts[0].inlineData.data);
          } else {
            assert.equal(parts.length, 1);
          }
          return new Response(
            JSON.stringify({
              candidates: [
                {
                  content: {
                    parts: [
                      {
                        inlineData: {
                          mimeType: 'image/png',
                          data: 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII='
                        }
                      }
                    ]
                  }
                }
              ]
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } }
          );
        }
      });
    }
  });

  try {
    const htmlRes = await fetch(`${baseUrl}/`);
    const html = await htmlRes.text();
    assert.ok(html.includes('id="tab-images"') && html.includes('gemini-nano-banana-2.1'));

    const reg = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'designer@enjaz.cloud', password: 'DesignerPass123!', displayName: 'مصمم' })
    });
    const { accessToken } = await reg.json();

    // 1. Create image from text prompt (100 -> 90 credits)
    const genRes = await fetch(`${baseUrl}/api/images/generate`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify({
        prompt: 'شعار عصري لشركة ذكاء اصطناعي',
        operationType: 'GENERATE',
        aspectRatio: '1:1'
      })
    });
    assert.equal(genRes.status, 200);
    const genJson = await genRes.json();
    assert.equal(genJson.image.model, 'gemini-nano-banana-2.1');
    assert.ok(genJson.image.imageBase64.length > 10);
    assert.equal(genJson.user.creditsBalance, 90);

    // 2. Edit generated image with text prompt (90 -> 80 credits)
    const editRes = await fetch(`${baseUrl}/api/images/generate`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify({
        prompt: 'أضف إضاءة ذهبية خلف الشعار',
        operationType: 'EDIT',
        aspectRatio: '16:9',
        inputImageBase64: genJson.image.imageBase64,
        inputMimeType: 'image/png'
      })
    });
    assert.equal(editRes.status, 200);
    const editJson = await editRes.json();
    assert.equal(editJson.image.operationType, 'EDIT');
    assert.equal(editJson.user.creditsBalance, 80);

    // 3. EDIT without input image returns 400 and does NOT charge credits
    const badEdit = await fetch(`${baseUrl}/api/images/generate`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify({ prompt: 'تعديل بدون صورة', operationType: 'EDIT' })
    });
    assert.equal(badEdit.status, 400);

    // 4. Upstream image failure refunds credits automatically (remains 80)
    failImageApi = true;
    const failRes = await fetch(`${baseUrl}/api/images/generate`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
      body: JSON.stringify({ prompt: 'صورة متعثرة', operationType: 'GENERATE' })
    });
    assert.equal(failRes.status, 502);

    const meRes = await fetch(`${baseUrl}/api/auth/me`, {
      headers: { Authorization: `Bearer ${accessToken}` }
    });
    const meJson = await meRes.json();
    assert.equal(meJson.user.creditsBalance, 80);
  } finally {
    server.close();
  }
});

test('Publishable web assets, file analysis, e-commerce stores, domains/SSL, and admin plan editing', async () => {
  let failFileAnalysis = false;
  const { server, db, baseUrl } = await startTestServer({
    geminiApiKey: 'mock_file_key',
    fileAnalyzer: async (opts) => {
      if (failFileAnalysis) {
        throw Object.assign(new Error('FILE_MODEL_UNAVAILABLE'), { statusCode: 502 });
      }
      assert.equal(opts.fileName, 'report.csv');
      assert.ok(opts.textContent.includes('revenue') && opts.textContent.includes('12000'));
      return {
        fileName: opts.fileName,
        mimeType: opts.mimeType,
        analysisText: 'ملخص تنفيذي: الإيرادات 12000 ريال.',
        model: 'gemini-2.5-flash'
      };
    }
  });

  try {
    // 1. Static publishable images are served with image/jpeg
    for (const assetName of ['hero-banner.jpg', 'brand-logo.jpg', 'web-showcase.jpg']) {
      const assetRes = await fetch(`${baseUrl}/assets/${assetName}`);
      assert.equal(assetRes.status, 200);
      assert.equal(assetRes.headers.get('content-type'), 'image/jpeg');
      const buf = await assetRes.arrayBuffer();
      assert.ok(buf.byteLength > 1000);
    }

    // Register two users + create an admin
    const regA = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'merchant@enjaz.cloud', password: 'MerchantPass123!', displayName: 'تاجر' })
    });
    const { accessToken: tokenA } = await regA.json();

    const regB = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'stranger@enjaz.cloud', password: 'StrangerPass123!', displayName: 'غريب' })
    });
    const { accessToken: tokenB } = await regB.json();

    const adminUser = db.createUser({
      email: 'superadmin@enjaz.cloud',
      displayName: 'مدير',
      passwordHash: hashPasswordArgon2id('AdminPass!2026'),
      role: USER_ROLES.ADMIN
    });
    const adminToken = issueTokenPair(adminUser).accessToken;

    // 2. File analysis deducts 8 credits (100 -> 92) and refunds on failure
    const analyzeOk = await fetch(`${baseUrl}/api/files/analyze`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({
        fileName: 'report.csv',
        mimeType: 'text/csv',
        textContent: 'month,revenue\nJan,12000',
        question: 'استخرج الإيرادات'
      })
    });
    assert.equal(analyzeOk.status, 200);
    const analyzeJson = await analyzeOk.json();
    assert.ok(analyzeJson.analysis.analysisText.includes('12000'));
    assert.equal(analyzeJson.user.creditsBalance, 92);

    failFileAnalysis = true;
    const analyzeFail = await fetch(`${baseUrl}/api/files/analyze`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ fileName: 'report.csv', mimeType: 'text/csv', textContent: 'a,b' })
    });
    assert.equal(analyzeFail.status, 502);
    const afterFailMe = await (await fetch(`${baseUrl}/api/auth/me`, { headers: { Authorization: `Bearer ${tokenA}` } })).json();
    assert.equal(afterFailMe.user.creditsBalance, 92);

    // 3. E-Commerce Stores, Products & Orders + cross-user 403 isolation
    const createStoreRes = await fetch(`${baseUrl}/api/stores`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ name: 'Roast Coffee', currency: 'SAR' })
    });
    assert.equal(createStoreRes.status, 201);
    const { store } = await createStoreRes.json();

    const addProdRes = await fetch(`${baseUrl}/api/stores/${store.id}/products`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ name: 'قهوة إثيوبية', category: 'محمصة', price: 65 })
    });
    assert.equal(addProdRes.status, 201);

    const hijackProdRes = await fetch(`${baseUrl}/api/stores/${store.id}/products`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenB}` },
      body: JSON.stringify({ name: 'منتج متسلل', price: 1 })
    });
    assert.equal(hijackProdRes.status, 403);

    const orderRes = await fetch(`${baseUrl}/api/stores/${store.id}/orders`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({
        customerName: 'فهد',
        customerEmail: 'fahad@example.com',
        totalAmount: 130,
        itemsSummary: 'قهوة إثيوبية×2',
        paymentMethod: 'STRIPE'
      })
    });
    assert.equal(orderRes.status, 201);
    const { order } = await orderRes.json();
    assert.equal(order.paymentStatus, 'PENDING_WEBHOOK');

    // 4. Custom Domains check + connect + cross-user 403 hijack protection
    const checkAvail = await fetch(`${baseUrl}/api/domains/check`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ domainName: 'roastcoffee.sa' })
    });
    assert.equal(checkAvail.status, 200);
    assert.equal((await checkAvail.json()).available, true);

    const connectRes = await fetch(`${baseUrl}/api/domains/connect`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ domainName: 'roastcoffee.sa', linkedSiteSlug: 'roast-coffee' })
    });
    assert.equal(connectRes.status, 200);
    const { domain } = await connectRes.json();
    assert.equal(domain.sslStatus, 'PENDING_DNS');
    assert.ok(domain.verificationTxt.startsWith('enjaz-verify='));

    const hijackDomainRes = await fetch(`${baseUrl}/api/domains/connect`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenB}` },
      body: JSON.stringify({ domainName: 'roastcoffee.sa' })
    });
    assert.equal(hijackDomainRes.status, 403);

    // 5. Admin plan update (403 for USER, 200 for ADMIN) reflected in /api/plans
    const userPlanEdit = await fetch(`${baseUrl}/api/admin/plans/pro`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}` },
      body: JSON.stringify({ priceUsd: 99, monthlyCredits: 10000 })
    });
    assert.equal(userPlanEdit.status, 403);

    const adminPlanEdit = await fetch(`${baseUrl}/api/admin/plans/pro`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${adminToken}` },
      body: JSON.stringify({ priceUsd: 39, monthlyCredits: 7500 })
    });
    assert.equal(adminPlanEdit.status, 200);

    const plansAfter = await (await fetch(`${baseUrl}/api/plans`)).json();
    assert.equal(plansAfter.plans.pro.priceUsd, 39);
    assert.equal(plansAfter.plans.pro.monthlyCredits, 7500);
  } finally {
    server.close();
  }
});

