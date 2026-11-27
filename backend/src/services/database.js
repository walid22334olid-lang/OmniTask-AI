import crypto from 'node:crypto';

export const USER_ROLES = Object.freeze({
  USER: 'USER',
  ADMIN: 'ADMIN'
});

export const SUBSCRIPTION_STATUSES = Object.freeze({
  FREE: 'FREE',
  PENDING_WEBHOOK: 'PENDING_WEBHOOK',
  ACTIVE: 'ACTIVE',
  TRIALING: 'TRIALING',
  PAST_DUE: 'PAST_DUE',
  CANCELED: 'CANCELED',
  UNPAID: 'UNPAID'
});

export const PLAN_CATALOG = Object.freeze({
  free: { code: 'free', name: 'Free', monthlyCredits: 100, priceUsd: 0 },
  starter: { code: 'starter', name: 'Starter', monthlyCredits: 1000, priceUsd: 19 },
  pro: { code: 'pro', name: 'Pro', monthlyCredits: 5000, priceUsd: 49 },
  business: { code: 'business', name: 'Business', monthlyCredits: 20000, priceUsd: 129 }
});

export function sanitizeUser(user) {
  if (!user) return null;
  const { passwordHash: _removed, ...safe } = user;
  return safe;
}

/**
 * Transactional Database Store implementing the relational model in src/db/schema.sql.
 * Enforces unique email constraints, role validation, atomic credit ledger entries,
 * refresh token rotation/revocation, and Stripe webhook idempotency.
 */
export class SaaSDatabase {
  constructor() {
    this.usersById = new Map();
    this.userIdByEmail = new Map();
    this.userIdByStripeCustomer = new Map();
    this.refreshTokensByJti = new Map();
    this.revokedAccessJtis = new Set();
    this.creditLedger = [];
    this.webhookEventsById = new Map();
    this.aiAuthorizations = [];
    this.publishedSitesBySlug = new Map();
    this.plans = structuredClone(PLAN_CATALOG);
    this.storesById = new Map();
    this.productsByStoreId = new Map();
    this.ordersByStoreId = new Map();
    this.domainsByName = new Map();
  }

  createUser({ email, displayName, passwordHash, role = USER_ROLES.USER }) {
    const normalizedEmail = String(email).trim().toLowerCase();
    if (!normalizedEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
      throw new Error('INVALID_EMAIL');
    }
    if (this.userIdByEmail.has(normalizedEmail)) {
      throw new Error('EMAIL_ALREADY_EXISTS');
    }
    const validRole = role === USER_ROLES.ADMIN ? USER_ROLES.ADMIN : USER_ROLES.USER;
    const nowIso = new Date().toISOString();
    const userId = crypto.randomUUID();
    const stripeCustomerId = `cus_${userId.replace(/-/g, '').slice(0, 14)}`;

    const user = {
      id: userId,
      email: normalizedEmail,
      displayName: String(displayName || 'مستخدم إنجاز').trim().slice(0, 120),
      passwordHash,
      role: validRole,
      planId: 'free',
      creditsBalance: 100,
      creditsUsed: 0,
      subscriptionStatus: SUBSCRIPTION_STATUSES.FREE,
      stripeCustomerId,
      stripeSubscriptionId: null,
      currentPeriodEnd: null,
      lastWebhookEventId: null,
      createdAt: nowIso,
      updatedAt: nowIso
    };

    this.usersById.set(userId, user);
    this.userIdByEmail.set(normalizedEmail, userId);
    this.userIdByStripeCustomer.set(stripeCustomerId, userId);

    this.creditLedger.push({
      id: crypto.randomUUID(),
      userId,
      delta: 100,
      balanceAfter: 100,
      operationType: 'WELCOME_GRANT',
      reason: 'رصيد ترحيبي للخطة المجانية',
      referenceId: null,
      actorUserId: userId,
      createdAt: nowIso
    });

    return sanitizeUser(user);
  }

  findUserByEmailWithHash(email) {
    const normalizedEmail = String(email || '').trim().toLowerCase();
    const id = this.userIdByEmail.get(normalizedEmail);
    return id ? this.usersById.get(id) || null : null;
  }

  findUserById(userId) {
    return sanitizeUser(this.usersById.get(userId) || null);
  }

  findUserByStripeCustomerId(customerId) {
    const id = this.userIdByStripeCustomer.get(customerId);
    return id ? this.usersById.get(id) || null : null;
  }

  linkStripeCustomer(userId, customerId) {
    const user = this.usersById.get(userId);
    if (!user || !customerId) return null;
    if (user.stripeCustomerId) {
      this.userIdByStripeCustomer.delete(user.stripeCustomerId);
    }
    user.stripeCustomerId = customerId;
    user.updatedAt = new Date().toISOString();
    this.userIdByStripeCustomer.set(customerId, userId);
    return sanitizeUser(user);
  }

  saveRefreshToken({ jti, userId, tokenHash, expiresAtEpochSec }) {
    this.refreshTokensByJti.set(jti, {
      jti,
      userId,
      tokenHash,
      expiresAt: new Date(expiresAtEpochSec * 1000).toISOString(),
      revokedAt: null,
      createdAt: new Date().toISOString()
    });
  }

  getRefreshToken(jti) {
    return this.refreshTokensByJti.get(jti) || null;
  }

  revokeRefreshToken(jti) {
    const rec = this.refreshTokensByJti.get(jti);
    if (rec && !rec.revokedAt) {
      rec.revokedAt = new Date().toISOString();
    }
  }

  revokeAccessToken(jti) {
    if (jti) this.revokedAccessJtis.add(jti);
  }

  isAccessTokenRevoked(jti) {
    return this.revokedAccessJtis.has(jti);
  }

  updateUserRole({ targetUserId, newRole }) {
    if (newRole !== USER_ROLES.USER && newRole !== USER_ROLES.ADMIN) {
      throw new Error('INVALID_ROLE');
    }
    const user = this.usersById.get(targetUserId);
    if (!user) throw new Error('USER_NOT_FOUND');
    user.role = newRole;
    user.updatedAt = new Date().toISOString();
    return sanitizeUser(user);
  }

  adjustCredits({ userId, delta, operationType, reason, referenceId = null, actorUserId = userId }) {
    const user = this.usersById.get(userId);
    if (!user) throw new Error('USER_NOT_FOUND');
    const numericDelta = Number(delta);
    if (!Number.isInteger(numericDelta)) throw new Error('INVALID_CREDIT_DELTA');

    const nextBalance = user.creditsBalance + numericDelta;
    if (nextBalance < 0) {
      throw new Error('INSUFFICIENT_CREDITS');
    }

    user.creditsBalance = nextBalance;
    if (numericDelta < 0) {
      user.creditsUsed += Math.abs(numericDelta);
    }
    user.updatedAt = new Date().toISOString();

    const entry = {
      id: crypto.randomUUID(),
      userId,
      delta: numericDelta,
      balanceAfter: nextBalance,
      operationType,
      reason,
      referenceId,
      actorUserId,
      createdAt: user.updatedAt
    };
    this.creditLedger.push(entry);
    return { user: sanitizeUser(user), ledgerEntry: entry };
  }

  getCreditLedger(userId) {
    return this.creditLedger
      .filter((e) => e.userId === userId)
      .sort((a, b) => (a.createdAt < b.createdAt ? 1 : -1));
  }

  hasProcessedWebhookEvent(eventId) {
    return this.webhookEventsById.has(eventId);
  }

  recordWebhookEvent(record) {
    this.webhookEventsById.set(record.eventId, record);
  }

  applySubscriptionUpdate({
    userId,
    planId,
    subscriptionStatus,
    stripeCustomerId,
    stripeSubscriptionId,
    currentPeriodEndIso,
    eventId,
    grantPlanCredits = false
  }) {
    const user = this.usersById.get(userId);
    if (!user) throw new Error('USER_NOT_FOUND');

    if (stripeCustomerId && user.stripeCustomerId !== stripeCustomerId) {
      this.linkStripeCustomer(userId, stripeCustomerId);
    }

    if (planId && PLAN_CATALOG[planId]) {
      user.planId = planId;
    }
    if (subscriptionStatus) {
      user.subscriptionStatus = subscriptionStatus;
    }
    if (stripeSubscriptionId !== undefined) {
      user.stripeSubscriptionId = stripeSubscriptionId;
    }
    if (currentPeriodEndIso !== undefined) {
      user.currentPeriodEnd = currentPeriodEndIso;
    }
    user.lastWebhookEventId = eventId;
    user.updatedAt = new Date().toISOString();

    if (grantPlanCredits && PLAN_CATALOG[user.planId]) {
      const bonus = PLAN_CATALOG[user.planId].monthlyCredits;
      if (bonus > 0) {
        this.adjustCredits({
          userId,
          delta: bonus,
          operationType: 'SUBSCRIPTION_CYCLE_CREDIT',
          reason: `إضافة رصيد خطة ${PLAN_CATALOG[user.planId].name} بعد تأكيد Stripe Webhook`,
          referenceId: eventId,
          actorUserId: userId
        });
      }
    }

    return sanitizeUser(user);
  }

  recordAiAuthorization(entry) {
    const full = {
      id: crypto.randomUUID(),
      createdAt: new Date().toISOString(),
      ...entry
    };
    this.aiAuthorizations.push(full);
    return full;
  }

  setPendingSubscription({ userId, planId }) {
    const user = this.usersById.get(userId);
    if (!user) throw new Error('USER_NOT_FOUND');
    if (PLAN_CATALOG[planId]) {
      user.planId = planId;
    }
    user.subscriptionStatus = SUBSCRIPTION_STATUSES.PENDING_WEBHOOK;
    user.updatedAt = new Date().toISOString();
    return sanitizeUser(user);
  }

  upsertPublishedSite(site) {
    const cleanSlug = String(site.slug || '').trim().toLowerCase();
    if (!/^[a-z0-9-]{3,80}$/.test(cleanSlug)) {
      const err = new Error('INVALID_SITE_SLUG');
      err.statusCode = 400;
      throw err;
    }
    const existing = this.publishedSitesBySlug.get(cleanSlug);
    if (existing && existing.ownerId !== site.ownerId) {
      const err = new Error('SITE_SLUG_OWNED_BY_ANOTHER_USER');
      err.statusCode = 403;
      throw err;
    }
    const nowIso = new Date().toISOString();
    const record = {
      slug: cleanSlug,
      ownerId: site.ownerId,
      websiteId: String(site.websiteId || cleanSlug).slice(0, 128),
      name: String(site.name || cleanSlug).slice(0, 120),
      htmlContent: String(site.htmlContent || ''),
      seoTitle: String(site.seoTitle || '').slice(0, 160),
      seoDescription: String(site.seoDescription || '').slice(0, 400),
      sitemapXml: String(site.sitemapXml || ''),
      robotsTxt: String(site.robotsTxt || ''),
      publicUrl: String(site.publicUrl || ''),
      live: true,
      version: Number(site.version || 1),
      publishedAt: nowIso,
      updatedAt: nowIso
    };
    this.publishedSitesBySlug.set(cleanSlug, record);
    return record;
  }

  getPublishedSiteBySlug(slug) {
    const cleanSlug = String(slug || '').trim().toLowerCase();
    return this.publishedSitesBySlug.get(cleanSlug) || null;
  }

  unpublishSiteBySlug(slug, requesterId, requesterRole) {
    const cleanSlug = String(slug || '').trim().toLowerCase();
    const existing = this.publishedSitesBySlug.get(cleanSlug);
    if (!existing) return { removed: false };
    if (existing.ownerId !== requesterId && requesterRole !== USER_ROLES.ADMIN) {
      const err = new Error('FORBIDDEN_SITE_OWNER');
      err.statusCode = 403;
      throw err;
    }
    this.publishedSitesBySlug.delete(cleanSlug);
    return { removed: true, slug: cleanSlug };
  }

  listPublishedSitesByOwner(ownerId) {
    return Array.from(this.publishedSitesBySlug.values())
      .filter((s) => s.ownerId === ownerId)
      .sort((a, b) => (a.updatedAt < b.updatedAt ? 1 : -1));
  }

  listAllUsers() {
    return Array.from(this.usersById.values())
      .map(sanitizeUser)
      .sort((a, b) => (a.createdAt < b.createdAt ? 1 : -1));
  }

  getPlans() {
    return this.plans;
  }

  updatePlan({ code, priceUsd, monthlyCredits }) {
    const cleanCode = String(code || '').trim().toLowerCase();
    const existing = this.plans[cleanCode];
    if (!existing) {
      const err = new Error('PLAN_NOT_FOUND');
      err.statusCode = 404;
      throw err;
    }
    const nextPrice = Number(priceUsd);
    const nextCredits = Number(monthlyCredits);
    if (!Number.isFinite(nextPrice) || nextPrice < 0 || !Number.isInteger(nextCredits) || nextCredits < 0) {
      const err = new Error('INVALID_PLAN_VALUES');
      err.statusCode = 400;
      throw err;
    }
    this.plans[cleanCode] = { ...existing, priceUsd: nextPrice, monthlyCredits: nextCredits };
    return this.plans[cleanCode];
  }

  createStore({ ownerId, name, currency = 'SAR', description = '' }) {
    const cleanName = String(name || '').trim().slice(0, 120);
    if (!cleanName) throw Object.assign(new Error('STORE_NAME_REQUIRED'), { statusCode: 400 });
    const baseSlug = cleanName.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 40);
    const slug = (baseSlug.length >= 3 ? baseSlug : 'store') + '-' + crypto.randomUUID().slice(0, 4);
    const store = {
      id: crypto.randomUUID(),
      ownerId,
      name: cleanName,
      slug,
      currency: String(currency || 'SAR').toUpperCase().slice(0, 8),
      description: String(description || '').slice(0, 400),
      createdAt: new Date().toISOString()
    };
    this.storesById.set(store.id, store);
    this.productsByStoreId.set(store.id, []);
    this.ordersByStoreId.set(store.id, []);
    return store;
  }

  listStoresByOwner(ownerId) {
    return Array.from(this.storesById.values())
      .filter((s) => s.ownerId === ownerId)
      .sort((a, b) => (a.createdAt < b.createdAt ? 1 : -1));
  }

  addStoreProduct({ storeId, ownerId, name, category = 'عام', price = 0, stock = 10 }) {
    const store = this.storesById.get(storeId);
    if (!store) throw Object.assign(new Error('STORE_NOT_FOUND'), { statusCode: 404 });
    if (store.ownerId !== ownerId) throw Object.assign(new Error('FORBIDDEN_STORE_OWNER'), { statusCode: 403 });
    const product = {
      id: crypto.randomUUID(),
      storeId,
      name: String(name || '').trim().slice(0, 120),
      category: String(category || 'عام').trim().slice(0, 80),
      price: Math.max(0, Number(price) || 0),
      stock: Math.max(0, Number.parseInt(stock, 10) || 0),
      createdAt: new Date().toISOString()
    };
    if (!product.name) throw Object.assign(new Error('PRODUCT_NAME_REQUIRED'), { statusCode: 400 });
    const arr = this.productsByStoreId.get(storeId) || [];
    arr.unshift(product);
    this.productsByStoreId.set(storeId, arr);
    return product;
  }

  listStoreProducts(storeId, ownerId) {
    const store = this.storesById.get(storeId);
    if (!store) throw Object.assign(new Error('STORE_NOT_FOUND'), { statusCode: 404 });
    if (store.ownerId !== ownerId) throw Object.assign(new Error('FORBIDDEN_STORE_OWNER'), { statusCode: 403 });
    return this.productsByStoreId.get(storeId) || [];
  }

  createStoreOrder({ storeId, ownerId, customerName, customerEmail, totalAmount, itemsSummary, paymentMethod = 'STRIPE' }) {
    const store = this.storesById.get(storeId);
    if (!store) throw Object.assign(new Error('STORE_NOT_FOUND'), { statusCode: 404 });
    if (store.ownerId !== ownerId) throw Object.assign(new Error('FORBIDDEN_STORE_OWNER'), { statusCode: 403 });
    const order = {
      id: crypto.randomUUID(),
      storeId,
      customerName: String(customerName || 'عميل').slice(0, 120),
      customerEmail: String(customerEmail || '').slice(0, 255),
      totalAmount: Math.max(0, Number(totalAmount) || 0),
      itemsSummary: String(itemsSummary || '').slice(0, 500),
      paymentStatus: paymentMethod === 'COD' ? 'COD_PENDING' : 'PENDING_WEBHOOK',
      createdAt: new Date().toISOString()
    };
    const arr = this.ordersByStoreId.get(storeId) || [];
    arr.unshift(order);
    this.ordersByStoreId.set(storeId, arr);
    return order;
  }

  listStoreOrders(storeId, ownerId) {
    const store = this.storesById.get(storeId);
    if (!store) throw Object.assign(new Error('STORE_NOT_FOUND'), { statusCode: 404 });
    if (store.ownerId !== ownerId) throw Object.assign(new Error('FORBIDDEN_STORE_OWNER'), { statusCode: 403 });
    return this.ordersByStoreId.get(storeId) || [];
  }

  checkDomainAvailability(domainName) {
    const clean = String(domainName || '').trim().toLowerCase();
    if (!/^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(clean) || clean.length > 253) {
      throw Object.assign(new Error('INVALID_DOMAIN_NAME'), { statusCode: 400 });
    }
    const taken = this.domainsByName.has(clean);
    return { domainName: clean, available: !taken };
  }

  connectCustomDomain({ domainName, ownerId, linkedSiteSlug = null, platformDomain = 'enjaz.cloud' }) {
    const { domainName: clean, available } = this.checkDomainAvailability(domainName);
    const existing = this.domainsByName.get(clean);
    if (!available && existing.ownerId !== ownerId) {
      throw Object.assign(new Error('DOMAIN_OWNED_BY_ANOTHER_USER'), { statusCode: 403 });
    }
    const record = {
      domainName: clean,
      ownerId,
      linkedSiteSlug: linkedSiteSlug ? String(linkedSiteSlug).toLowerCase() : null,
      dnsTarget: `cname.${platformDomain}`,
      verificationTxt: `enjaz-verify=${crypto.createHash('sha256').update(`${clean}:${ownerId}`).digest('hex').slice(0, 20)}`,
      sslStatus: 'PENDING_DNS',
      createdAt: existing?.createdAt || new Date().toISOString()
    };
    this.domainsByName.set(clean, record);
    return record;
  }

  listDomainsByOwner(ownerId) {
    return Array.from(this.domainsByName.values())
      .filter((d) => d.ownerId === ownerId)
      .sort((a, b) => (a.createdAt < b.createdAt ? 1 : -1));
  }
}
