const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const ADMIN_UID = "admin_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users are denied across all collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).get());
  await assertFails(unauth.collection("plans").get());
  await assertFails(unauth.collection("published_sites").doc("demo-site").get());
  await assertFails(unauth.collection("support_tickets").get());
});

test("User profile: valid creation, credit deduction, profile update, and privilege escalation denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 1000);

  // Reject self-assigned admin role or inflated credits on creation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      planId: "business",
      creditsBalance: 99999,
      creditsUsed: 0,
      role: "admin",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid creation matching Kotlin UserRepository
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "سارة أحمد",
      email: "alice@example.com",
      planId: "free",
      creditsBalance: 100,
      creditsUsed: 0,
      role: "user",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Profile update allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      companyName: "شركة النور",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Deduct credits allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      creditsBalance: 85,
      creditsUsed: 15,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // User cannot inflate own credits or change plan without admin/webhook
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      creditsBalance: 5000,
      creditsUsed: 15,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Cross-user read/write blocked
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());
});

test("AI Tasks: lifecycle, terminal state locking, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").set({
      userId: ALICE_UID,
      prompt: "أنشئ لي موقع شركة",
      detectedTool: "WEBSITE",
      status: "PLANNING",
      currentStage: 1,
      stageLogs: ["فهم الطلب"],
      planSummary: "تخطيط الموقع",
      resultSummary: "",
      resultContent: "",
      creditsCost: 15,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Update to COMPLETED
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      status: "COMPLETED",
      currentStage: 7,
      resultSummary: "تم إنشاء الموقع بنجاح",
      resultContent: "<html></html>",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal state lock: owner cannot mutate completed task
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      status: "PLANNING",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot list or read Alice's tasks
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("tasks").get());
});

test("Websites and Published Sites: publish requires owned website, public read allowed for live sites", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("websites").doc("web_1").set({
      userId: ALICE_UID,
      name: "شركة التقنية",
      slug: "tech-co-sa",
      tagline: "حلول رقمية متكاملة",
      htmlContent: "<html><body><h1>Tech Co</h1></body></html>",
      seoTitle: "شركة التقنية",
      seoDescription: "وصف SEO",
      seoKeywords: "تقنية, برمجة",
      ogTitle: "شركة التقنية",
      ogDescription: "وصف OG",
      sitemapXml: "<urlset></urlset>",
      robotsTxt: "User-agent: *\nAllow: /",
      schemaJsonLd: "{\"@type\":\"Organization\"}",
      faqContent: "س: ما هي خدماتكم؟",
      status: "DRAFT",
      publicUrl: "",
      version: 1,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Publish fails if websiteId does not exist
  await assertFails(
    aliceDb.collection("published_sites").doc("tech-co-sa").set({
      ownerId: ALICE_UID,
      websiteId: "non_existent",
      name: "شركة التقنية",
      slug: "tech-co-sa",
      htmlContent: "<html></html>",
      seoTitle: "Title",
      seoDescription: "Desc",
      publicUrl: "https://tech-co-sa.enjaz.cloud",
      live: true,
      version: 1,
      publishedAt: now,
      updatedAt: now,
    })
  );

  // Valid publish succeeds
  await assertSucceeds(
    aliceDb.collection("published_sites").doc("tech-co-sa").set({
      ownerId: ALICE_UID,
      websiteId: "web_1",
      name: "شركة التقنية",
      slug: "tech-co-sa",
      htmlContent: "<html><body><h1>Tech Co</h1></body></html>",
      seoTitle: "شركة التقنية",
      seoDescription: "وصف SEO",
      publicUrl: "https://tech-co-sa.enjaz.cloud",
      live: true,
      version: 1,
      publishedAt: now,
      updatedAt: now,
    })
  );

  // Bob can get live published site by slug, cannot list Alice's private websites, cannot overwrite published site
  await assertSucceeds(bobDb.collection("published_sites").doc("tech-co-sa").get());
  await assertFails(bobDb.collection("published_sites").doc("tech-co-sa").update({ name: "Hacked", updatedAt: now }));
  await assertFails(bobDb.collection("published_sites").get());
});

test("Stores, Products, Orders & Invoices: strict ownership and webhook verification integrity", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("stores").doc("store_1").set({
      userId: ALICE_UID,
      name: "متجر الأناقة",
      slug: "elegance-store",
      currency: "SAR",
      description: "متجر أزياء",
      paymentGateway: "STRIPE",
      paymentWebhookConfigured: false,
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("stores").doc("store_1").collection("products").doc("prod_1").set({
      userId: ALICE_UID,
      storeId: "store_1",
      name: "ساعة ذكية",
      category: "إلكترونيات",
      description: "ساعة متطورة",
      price: 299.5,
      stock: 20,
      sku: "WATCH-01",
      active: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Invoice cannot be created as already VERIFIED by regular user
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("invoices").doc("inv_bad").set({
      userId: ALICE_UID,
      planId: "pro",
      planName: "Pro",
      amountUsd: 49,
      paymentProvider: "STRIPE",
      checkoutSessionId: "cs_test_1",
      paymentStatus: "VERIFIED",
      webhookVerified: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid invoice created as PENDING_VERIFICATION
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("invoices").doc("inv_1").set({
      userId: ALICE_UID,
      planId: "pro",
      planName: "Pro",
      amountUsd: 49,
      paymentProvider: "STRIPE",
      checkoutSessionId: "cs_test_1",
      paymentStatus: "PENDING_VERIFICATION",
      webhookVerified: false,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Admin RBAC: email spoofing blocked, verified admin can manage plans and users", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("admins").doc(ADMIN_UID).set({
      email: "admin@enjaz.cloud",
      createdAt: new Date(Date.now() - 5000),
    });
  });

  const spoofedAdmin = testEnv.authenticatedContext("attacker_1", {
    email: "waalidaahmd@gmail.com",
    email_verified: false,
  }).firestore();
  const realAdmin = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const regularUser = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const planPayload = {
    code: "pro",
    name: "Pro",
    nameAr: "احترافي",
    priceMonthlyUsd: 49,
    monthlyCredits: 5000,
    features: ["مواقع غير محدودة", "توليد صور"],
    popular: true,
    active: true,
    sortOrder: 3,
    updatedAt: now,
  };

  // Spoofed email (unverified) and regular user must fail
  await assertFails(spoofedAdmin.collection("plans").doc("pro").set(planPayload));
  await assertFails(regularUser.collection("plans").doc("pro").set(planPayload));

  // Real admin succeeds
  await assertSucceeds(realAdmin.collection("plans").doc("pro").set(planPayload));
  await assertSucceeds(regularUser.collection("plans").get());
});

test("Subscription spoofing blocked and credit_transactions ledger enforces immutable debit/admin integrity", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("admins").doc(ADMIN_UID).set({
      email: "admin@enjaz.cloud",
      createdAt: new Date(Date.now() - 5000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const realAdmin = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Regular user cannot create profile with ACTIVE subscriptionStatus
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "سارة",
      planId: "free",
      creditsBalance: 100,
      creditsUsed: 0,
      role: "user",
      subscriptionStatus: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid creation with FREE subscriptionStatus succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "سارة",
      planId: "free",
      creditsBalance: 100,
      creditsUsed: 0,
      role: "user",
      subscriptionStatus: "FREE",
      stripeCustomerId: "",
      stripeSubscriptionId: "",
      lastWebhookEventId: "",
      subscriptionPeriodEndEpochSec: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Regular user cannot self-upgrade subscriptionStatus or stripeSubscriptionId
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      subscriptionStatus: "ACTIVE",
      stripeSubscriptionId: "sub_forged",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Regular user can record a debit transaction (delta <= 0) but CANNOT mint positive credits
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("credit_transactions").doc("tx_cheat").set({
      userId: ALICE_UID,
      delta: 5000,
      balanceAfter: 5100,
      operationType: "ADMIN_ADJUSTMENT",
      reason: "Fake topup",
      actorRole: "USER",
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("credit_transactions").doc("tx_debit").set({
      userId: ALICE_UID,
      delta: -15,
      balanceAfter: 85,
      operationType: "WEBSITE",
      reason: "بناء موقع",
      referenceId: "task_1",
      actorRole: "USER",
      createdAt: now,
    })
  );

  // Ledger entries are immutable
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("credit_transactions").doc("tx_debit").delete()
  );

  // Admin can update subscriptionStatus and record positive credit top-up
  await assertSucceeds(
    realAdmin.collection("users").doc(ALICE_UID).update({
      planId: "pro",
      subscriptionStatus: "ACTIVE",
      creditsBalance: 5000,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    realAdmin.collection("users").doc(ALICE_UID).collection("credit_transactions").doc("tx_admin").set({
      userId: ALICE_UID,
      delta: 4915,
      balanceAfter: 5000,
      operationType: "ADMIN_ADJUSTMENT",
      reason: "ترقية خطة Pro",
      actorRole: "ADMIN",
      createdAt: now,
    })
  );
});
