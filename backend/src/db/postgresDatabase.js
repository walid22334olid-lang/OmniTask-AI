import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import pg from 'pg';
import { PLAN_CATALOG, SUBSCRIPTION_STATUSES, USER_ROLES } from '../services/database.js';

const { Pool } = pg;

function mapUserRow(row, { includeHash = false } = {}) {
  if (!row) return null;
  const base = {
    id: row.id,
    email: row.email,
    displayName: row.display_name,
    role: row.role,
    planId: row.plan_id,
    creditsBalance: Number(row.credits_balance),
    creditsUsed: Number(row.credits_used),
    subscriptionStatus: row.subscription_status,
    stripeCustomerId: row.stripe_customer_id,
    stripeSubscriptionId: row.stripe_subscription_id,
    currentPeriodEnd: row.current_period_end ? new Date(row.current_period_end).toISOString() : null,
    lastWebhookEventId: row.last_webhook_event_id,
    createdAt: new Date(row.created_at).toISOString(),
    updatedAt: new Date(row.updated_at).toISOString()
  };
  if (includeHash) {
    base.passwordHash = row.password_hash;
  }
  return base;
}

function mapLedgerRow(row) {
  return {
    id: row.id,
    userId: row.user_id,
    delta: Number(row.delta),
    balanceAfter: Number(row.balance_after),
    operationType: row.operation_type,
    reason: row.reason,
    referenceId: row.reference_id,
    actorUserId: row.actor_user_id,
    createdAt: new Date(row.created_at).toISOString()
  };
}

function mapSiteRow(row) {
  if (!row) return null;
  return {
    slug: row.slug,
    ownerId: row.owner_id,
    websiteId: row.website_id,
    name: row.name,
    htmlContent: row.html_content,
    seoTitle: row.seo_title,
    seoDescription: row.seo_description,
    sitemapXml: row.sitemap_xml,
    robotsTxt: row.robots_txt,
    publicUrl: row.public_url,
    live: Boolean(row.live),
    version: Number(row.version),
    publishedAt: new Date(row.published_at).toISOString(),
    updatedAt: new Date(row.updated_at).toISOString()
  };
}

export class PostgresSaaSDatabase {
  constructor(connectionString, { ssl = process.env.PGSSL_MODE === 'require' ? { rejectUnauthorized: true } : false } = {}) {
    this.pool = new Pool({
      connectionString,
      ssl,
      max: 15,
      idleTimeoutMillis: 30_000,
      connectionTimeoutMillis: 10_000
    });
  }

  async initSchema() {
    const dir = path.dirname(fileURLToPath(import.meta.url));
    const schemaSql = await fs.readFile(path.join(dir, 'schema.sql'), 'utf8');
    await this.pool.query(schemaSql);
  }

  async close() {
    await this.pool.end();
  }

  async createUser({ email, displayName, passwordHash, role = USER_ROLES.USER }) {
    const normalizedEmail = String(email).trim().toLowerCase();
    if (!normalizedEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
      throw new Error('INVALID_EMAIL');
    }
    const validRole = role === USER_ROLES.ADMIN ? USER_ROLES.ADMIN : USER_ROLES.USER;
    const userId = crypto.randomUUID();
    const stripeCustomerId = `cus_${userId.replace(/-/g, '').slice(0, 14)}`;

    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      const res = await client.query(
        `INSERT INTO users (
          id, email, display_name, password_hash, role, plan_id,
          credits_balance, credits_used, subscription_status, stripe_customer_id
        ) VALUES ($1, $2, $3, $4, $5::user_role, 'free', 100, 0, 'FREE'::subscription_status, $6)
        RETURNING *`,
        [
          userId,
          normalizedEmail,
          String(displayName || 'مستخدم إنجاز').trim().slice(0, 120),
          passwordHash,
          validRole,
          stripeCustomerId
        ]
      );
      await client.query(
        `INSERT INTO credit_ledger (
          id, user_id, delta, balance_after, operation_type, reason, reference_id, actor_user_id
        ) VALUES ($1, $2, 100, 100, 'SIGNUP_BONUS', 'رصيد ترحيبي عند إنشاء الحساب', NULL, $2)`,
        [crypto.randomUUID(), userId]
      );
      await client.query('COMMIT');
      return mapUserRow(res.rows[0]);
    } catch (err) {
      await client.query('ROLLBACK');
      if (err.code === '23505') {
        throw new Error('EMAIL_ALREADY_EXISTS');
      }
      throw err;
    } finally {
      client.release();
    }
  }

  async findUserByEmailWithHash(email) {
    const normalizedEmail = String(email || '').trim().toLowerCase();
    const res = await this.pool.query('SELECT * FROM users WHERE email = $1', [normalizedEmail]);
    return mapUserRow(res.rows[0], { includeHash: true });
  }

  async findUserById(userId) {
    const res = await this.pool.query('SELECT * FROM users WHERE id = $1', [userId]);
    return mapUserRow(res.rows[0]);
  }

  async findUserByStripeCustomerId(customerId) {
    if (!customerId) return null;
    const res = await this.pool.query('SELECT * FROM users WHERE stripe_customer_id = $1', [customerId]);
    return mapUserRow(res.rows[0]);
  }

  async updateUserRole({ targetUserId, newRole }) {
    if (newRole !== USER_ROLES.USER && newRole !== USER_ROLES.ADMIN) {
      throw new Error('INVALID_ROLE');
    }
    const res = await this.pool.query(
      'UPDATE users SET role = $2::user_role, updated_at = NOW() WHERE id = $1 RETURNING *',
      [targetUserId, newRole]
    );
    if (res.rowCount === 0) throw new Error('USER_NOT_FOUND');
    return mapUserRow(res.rows[0]);
  }

  async adjustCredits({ userId, delta, operationType, reason, referenceId = null, actorUserId = null }) {
    const numericDelta = Number(delta);
    if (!Number.isInteger(numericDelta)) {
      throw new Error('INVALID_CREDIT_DELTA');
    }

    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      const userRes = await client.query('SELECT * FROM users WHERE id = $1 FOR UPDATE', [userId]);
      if (userRes.rowCount === 0) throw new Error('USER_NOT_FOUND');

      const current = userRes.rows[0];
      const nextBalance = Number(current.credits_balance) + numericDelta;
      if (nextBalance < 0) {
        const err = new Error('INSUFFICIENT_CREDITS');
        err.statusCode = 402;
        throw err;
      }

      const nextUsed = numericDelta < 0
        ? Number(current.credits_used) + Math.abs(numericDelta)
        : Number(current.credits_used);

      const updatedRes = await client.query(
        'UPDATE users SET credits_balance = $2, credits_used = $3, updated_at = NOW() WHERE id = $1 RETURNING *',
        [userId, nextBalance, nextUsed]
      );

      const ledgerId = crypto.randomUUID();
      const ledgerRes = await client.query(
        `INSERT INTO credit_ledger (
          id, user_id, delta, balance_after, operation_type, reason, reference_id, actor_user_id
        ) VALUES ($1, $2, $3, $4, $5, $6, $7, $8) RETURNING *`,
        [ledgerId, userId, numericDelta, nextBalance, operationType, reason, referenceId, actorUserId]
      );

      await client.query('COMMIT');
      return {
        user: mapUserRow(updatedRes.rows[0]),
        ledgerEntry: mapLedgerRow(ledgerRes.rows[0])
      };
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }
  }

  async getCreditLedger(userId) {
    const res = await this.pool.query(
      'SELECT * FROM credit_ledger WHERE user_id = $1 ORDER BY created_at DESC LIMIT 200',
      [userId]
    );
    return res.rows.map(mapLedgerRow);
  }

  async saveRefreshToken({ jti, userId, tokenHash, expiresAtEpochSec }) {
    await this.pool.query(
      `INSERT INTO refresh_tokens (jti, user_id, token_hash, expires_at)
       VALUES ($1, $2, $3, to_timestamp($4))`,
      [jti, userId, tokenHash, expiresAtEpochSec]
    );
  }

  async getRefreshToken(jti) {
    const res = await this.pool.query('SELECT * FROM refresh_tokens WHERE jti = $1', [jti]);
    if (res.rowCount === 0) return null;
    const row = res.rows[0];
    return {
      jti: row.jti,
      userId: row.user_id,
      tokenHash: row.token_hash,
      expiresAtEpochSec: Math.floor(new Date(row.expires_at).getTime() / 1000),
      revokedAt: row.revoked_at ? new Date(row.revoked_at).toISOString() : null
    };
  }

  async revokeRefreshToken(jti) {
    await this.pool.query('UPDATE refresh_tokens SET revoked_at = NOW() WHERE jti = $1', [jti]);
  }

  async revokeAccessToken(jti, expiresAtEpochSec = Math.floor(Date.now() / 1000) + 900) {
    await this.pool.query(
      `INSERT INTO revoked_access_tokens (jti, expires_at)
       VALUES ($1, to_timestamp($2)) ON CONFLICT (jti) DO NOTHING`,
      [jti, expiresAtEpochSec]
    );
  }

  async isAccessTokenRevoked(jti) {
    const res = await this.pool.query('SELECT 1 FROM revoked_access_tokens WHERE jti = $1', [jti]);
    return res.rowCount > 0;
  }

  async setPendingSubscription({ userId, planId }) {
    const res = await this.pool.query(
      `UPDATE users SET plan_id = $2, subscription_status = 'PENDING_WEBHOOK'::subscription_status, updated_at = NOW()
       WHERE id = $1 RETURNING *`,
      [userId, planId]
    );
    if (res.rowCount === 0) throw new Error('USER_NOT_FOUND');
    return mapUserRow(res.rows[0]);
  }

  async hasProcessedWebhookEvent(eventId) {
    const res = await this.pool.query('SELECT 1 FROM stripe_webhook_events WHERE event_id = $1', [eventId]);
    return res.rowCount > 0;
  }

  async recordWebhookEvent(record) {
    await this.pool.query(
      `INSERT INTO stripe_webhook_events (
        event_id, event_type, user_id, stripe_customer_id, stripe_subscription_id, resulting_status, signature_verified
      ) VALUES ($1, $2, $3, $4, $5, $6::subscription_status, $7)
      ON CONFLICT (event_id) DO NOTHING`,
      [
        record.eventId,
        record.eventType,
        record.userId || null,
        record.stripeCustomerId || null,
        record.stripeSubscriptionId || null,
        record.resultingStatus || null,
        record.signatureVerified !== false
      ]
    );
  }

  async applySubscriptionUpdate({
    userId,
    planId,
    subscriptionStatus,
    stripeCustomerId,
    stripeSubscriptionId,
    currentPeriodEndIso,
    eventId,
    grantPlanCredits = false
  }) {
    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      const existingRes = await client.query('SELECT * FROM users WHERE id = $1 FOR UPDATE', [userId]);
      if (existingRes.rowCount === 0) throw new Error('USER_NOT_FOUND');
      const existing = existingRes.rows[0];

      const nextPlan = planId || existing.plan_id;
      const nextCust = stripeCustomerId || existing.stripe_customer_id;
      const nextSub = stripeSubscriptionId || existing.stripe_subscription_id;
      const nextPeriod = currentPeriodEndIso || existing.current_period_end;

      const updatedRes = await client.query(
        `UPDATE users SET
          plan_id = $2,
          subscription_status = $3::subscription_status,
          stripe_customer_id = $4,
          stripe_subscription_id = $5,
          current_period_end = $6,
          last_webhook_event_id = $7,
          updated_at = NOW()
         WHERE id = $1 RETURNING *`,
        [userId, nextPlan, subscriptionStatus, nextCust, nextSub, nextPeriod, eventId]
      );
      let userRow = updatedRes.rows[0];

      if (grantPlanCredits && PLAN_CATALOG[nextPlan]) {
        const monthlyCredits = PLAN_CATALOG[nextPlan].monthlyCredits;
        if (monthlyCredits > 0) {
          const nextBalance = Number(userRow.credits_balance) + monthlyCredits;
          const credRes = await client.query(
            'UPDATE users SET credits_balance = $2, updated_at = NOW() WHERE id = $1 RETURNING *',
            [userId, nextBalance]
          );
          userRow = credRes.rows[0];
          await client.query(
            `INSERT INTO credit_ledger (
              id, user_id, delta, balance_after, operation_type, reason, reference_id, actor_user_id
            ) VALUES ($1, $2, $3, $4, 'STRIPE_SUBSCRIPTION_CREDIT', $5, $6, NULL)`,
            [crypto.randomUUID(), userId, monthlyCredits, nextBalance, `تفعيل/تجديد اشتراك ${nextPlan} عبر Stripe`, eventId]
          );
        }
      }
      await client.query('COMMIT');
      return mapUserRow(userRow);
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }
  }

  async recordAiAuthorization(entry) {
    const id = crypto.randomUUID();
    const res = await this.pool.query(
      `INSERT INTO ai_execution_authorizations (
        id, user_id, task_type, credits_charged, subscription_snapshot, authorized, denial_reason
      ) VALUES ($1, $2, $3, $4, $5::subscription_status, $6, $7) RETURNING *`,
      [id, entry.userId, entry.taskType, entry.creditsCharged, entry.subscriptionSnapshot, entry.authorized, entry.denialReason || null]
    );
    const row = res.rows[0];
    return {
      id: row.id,
      userId: row.user_id,
      taskType: row.task_type,
      creditsCharged: Number(row.credits_charged),
      subscriptionSnapshot: row.subscription_snapshot,
      authorized: row.authorized,
      denialReason: row.denial_reason,
      createdAt: new Date(row.created_at).toISOString()
    };
  }

  async upsertPublishedSite(site) {
    const cleanSlug = String(site.slug || '').trim().toLowerCase();
    if (!/^[a-z0-9-]{3,80}$/.test(cleanSlug)) {
      const err = new Error('INVALID_SITE_SLUG');
      err.statusCode = 400;
      throw err;
    }

    const existing = await this.getPublishedSiteBySlug(cleanSlug);
    if (existing && existing.ownerId !== site.ownerId) {
      const err = new Error('SITE_SLUG_OWNED_BY_ANOTHER_USER');
      err.statusCode = 403;
      throw err;
    }

    const res = await this.pool.query(
      `INSERT INTO published_sites (
        slug, owner_id, website_id, name, html_content, seo_title, seo_description,
        sitemap_xml, robots_txt, public_url, live, version, published_at, updated_at
      ) VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, TRUE, $11, NOW(), NOW())
      ON CONFLICT (slug) DO UPDATE SET
        name = EXCLUDED.name,
        html_content = EXCLUDED.html_content,
        seo_title = EXCLUDED.seo_title,
        seo_description = EXCLUDED.seo_description,
        sitemap_xml = EXCLUDED.sitemap_xml,
        robots_txt = EXCLUDED.robots_txt,
        public_url = EXCLUDED.public_url,
        live = TRUE,
        version = EXCLUDED.version,
        published_at = NOW(),
        updated_at = NOW()
      RETURNING *`,
      [
        cleanSlug,
        site.ownerId,
        String(site.websiteId || cleanSlug).slice(0, 128),
        String(site.name || cleanSlug).slice(0, 120),
        String(site.htmlContent || ''),
        String(site.seoTitle || '').slice(0, 160),
        String(site.seoDescription || '').slice(0, 400),
        String(site.sitemapXml || ''),
        String(site.robotsTxt || ''),
        String(site.publicUrl || ''),
        Number(site.version || 1)
      ]
    );
    return mapSiteRow(res.rows[0]);
  }

  async getPublishedSiteBySlug(slug) {
    const cleanSlug = String(slug || '').trim().toLowerCase();
    const res = await this.pool.query('SELECT * FROM published_sites WHERE slug = $1', [cleanSlug]);
    return mapSiteRow(res.rows[0]);
  }

  async unpublishSiteBySlug(slug, requesterId, requesterRole) {
    const existing = await this.getPublishedSiteBySlug(slug);
    if (!existing) return { removed: false };
    if (existing.ownerId !== requesterId && requesterRole !== USER_ROLES.ADMIN) {
      const err = new Error('FORBIDDEN_SITE_OWNER');
      err.statusCode = 403;
      throw err;
    }
    await this.pool.query('DELETE FROM published_sites WHERE slug = $1', [existing.slug]);
    return { removed: true, slug: existing.slug };
  }

  async listPublishedSitesByOwner(ownerId) {
    const res = await this.pool.query(
      'SELECT * FROM published_sites WHERE owner_id = $1 ORDER BY updated_at DESC LIMIT 100',
      [ownerId]
    );
    return res.rows.map(mapSiteRow);
  }

  async listAllUsers() {
    const res = await this.pool.query('SELECT * FROM users ORDER BY created_at DESC LIMIT 200');
    return res.rows.map((row) => mapUserRow(row));
  }

  async getPlans() {
    const plans = structuredClone(PLAN_CATALOG);
    const res = await this.pool.query('SELECT * FROM subscription_plans');
    for (const row of res.rows) {
      plans[row.code] = {
        code: row.code,
        name: row.name,
        monthlyCredits: Number(row.monthly_credits),
        priceUsd: Number(row.price_usd)
      };
    }
    return plans;
  }

  async updatePlan({ code, priceUsd, monthlyCredits }) {
    const cleanCode = String(code || '').trim().toLowerCase();
    const base = PLAN_CATALOG[cleanCode];
    if (!base) throw Object.assign(new Error('PLAN_NOT_FOUND'), { statusCode: 404 });
    const nextPrice = Number(priceUsd);
    const nextCredits = Number(monthlyCredits);
    if (!Number.isFinite(nextPrice) || nextPrice < 0 || !Number.isInteger(nextCredits) || nextCredits < 0) {
      throw Object.assign(new Error('INVALID_PLAN_VALUES'), { statusCode: 400 });
    }
    const res = await this.pool.query(
      `INSERT INTO subscription_plans (code, name, monthly_credits, price_usd, updated_at)
       VALUES ($1, $2, $3, $4, NOW())
       ON CONFLICT (code) DO UPDATE SET
         monthly_credits = EXCLUDED.monthly_credits,
         price_usd = EXCLUDED.price_usd,
         updated_at = NOW()
       RETURNING *`,
      [cleanCode, base.name, nextCredits, nextPrice]
    );
    const row = res.rows[0];
    return {
      code: row.code,
      name: row.name,
      monthlyCredits: Number(row.monthly_credits),
      priceUsd: Number(row.price_usd)
    };
  }

  async createStore({ ownerId, name, currency = 'SAR', description = '' }) {
    const cleanName = String(name || '').trim().slice(0, 120);
    if (!cleanName) throw Object.assign(new Error('STORE_NAME_REQUIRED'), { statusCode: 400 });
    const id = crypto.randomUUID();
    const baseSlug = cleanName.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 40);
    const slug = `${baseSlug.length >= 3 ? baseSlug : 'store'}-${id.slice(0, 4)}`;
    const res = await this.pool.query(
      `INSERT INTO stores (id, owner_id, name, slug, currency, description)
       VALUES ($1, $2, $3, $4, $5, $6) RETURNING *`,
      [id, ownerId, cleanName, slug, String(currency || 'SAR').toUpperCase().slice(0, 8), String(description || '').slice(0, 400)]
    );
    const r = res.rows[0];
    return { id: r.id, ownerId: r.owner_id, name: r.name, slug: r.slug, currency: r.currency, description: r.description, createdAt: new Date(r.created_at).toISOString() };
  }

  async listStoresByOwner(ownerId) {
    const res = await this.pool.query('SELECT * FROM stores WHERE owner_id = $1 ORDER BY created_at DESC LIMIT 100', [ownerId]);
    return res.rows.map((r) => ({ id: r.id, ownerId: r.owner_id, name: r.name, slug: r.slug, currency: r.currency, description: r.description, createdAt: new Date(r.created_at).toISOString() }));
  }

  async _assertStoreOwner(storeId, ownerId) {
    const res = await this.pool.query('SELECT owner_id FROM stores WHERE id = $1', [storeId]);
    if (res.rowCount === 0) throw Object.assign(new Error('STORE_NOT_FOUND'), { statusCode: 404 });
    if (res.rows[0].owner_id !== ownerId) throw Object.assign(new Error('FORBIDDEN_STORE_OWNER'), { statusCode: 403 });
  }

  async addStoreProduct({ storeId, ownerId, name, category = 'عام', price = 0, stock = 10 }) {
    await this._assertStoreOwner(storeId, ownerId);
    const cleanName = String(name || '').trim().slice(0, 120);
    if (!cleanName) throw Object.assign(new Error('PRODUCT_NAME_REQUIRED'), { statusCode: 400 });
    const res = await this.pool.query(
      `INSERT INTO store_products (id, store_id, name, category, price, stock)
       VALUES ($1, $2, $3, $4, $5, $6) RETURNING *`,
      [crypto.randomUUID(), storeId, cleanName, String(category || 'عام').slice(0, 80), Math.max(0, Number(price) || 0), Math.max(0, Number.parseInt(stock, 10) || 0)]
    );
    const r = res.rows[0];
    return { id: r.id, storeId: r.store_id, name: r.name, category: r.category, price: Number(r.price), stock: Number(r.stock), createdAt: new Date(r.created_at).toISOString() };
  }

  async listStoreProducts(storeId, ownerId) {
    await this._assertStoreOwner(storeId, ownerId);
    const res = await this.pool.query('SELECT * FROM store_products WHERE store_id = $1 ORDER BY created_at DESC', [storeId]);
    return res.rows.map((r) => ({ id: r.id, storeId: r.store_id, name: r.name, category: r.category, price: Number(r.price), stock: Number(r.stock), createdAt: new Date(r.created_at).toISOString() }));
  }

  async createStoreOrder({ storeId, ownerId, customerName, customerEmail, totalAmount, itemsSummary, paymentMethod = 'STRIPE' }) {
    await this._assertStoreOwner(storeId, ownerId);
    const payStatus = paymentMethod === 'COD' ? 'COD_PENDING' : 'PENDING_WEBHOOK';
    const res = await this.pool.query(
      `INSERT INTO store_orders (id, store_id, customer_name, customer_email, total_amount, items_summary, payment_status)
       VALUES ($1, $2, $3, $4, $5, $6, $7) RETURNING *`,
      [crypto.randomUUID(), storeId, String(customerName || 'عميل').slice(0, 120), String(customerEmail || '').slice(0, 255), Math.max(0, Number(totalAmount) || 0), String(itemsSummary || '').slice(0, 500), payStatus]
    );
    const r = res.rows[0];
    return { id: r.id, storeId: r.store_id, customerName: r.customer_name, customerEmail: r.customer_email, totalAmount: Number(r.total_amount), itemsSummary: r.items_summary, paymentStatus: r.payment_status, createdAt: new Date(r.created_at).toISOString() };
  }

  async listStoreOrders(storeId, ownerId) {
    await this._assertStoreOwner(storeId, ownerId);
    const res = await this.pool.query('SELECT * FROM store_orders WHERE store_id = $1 ORDER BY created_at DESC', [storeId]);
    return res.rows.map((r) => ({ id: r.id, storeId: r.store_id, customerName: r.customer_name, customerEmail: r.customer_email, totalAmount: Number(r.total_amount), itemsSummary: r.items_summary, paymentStatus: r.payment_status, createdAt: new Date(r.created_at).toISOString() }));
  }

  async checkDomainAvailability(domainName) {
    const clean = String(domainName || '').trim().toLowerCase();
    if (!/^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(clean) || clean.length > 253) {
      throw Object.assign(new Error('INVALID_DOMAIN_NAME'), { statusCode: 400 });
    }
    const res = await this.pool.query('SELECT owner_id FROM custom_domains WHERE domain_name = $1', [clean]);
    return { domainName: clean, available: res.rowCount === 0 };
  }

  async connectCustomDomain({ domainName, ownerId, linkedSiteSlug = null, platformDomain = 'enjaz.cloud' }) {
    const { domainName: clean } = await this.checkDomainAvailability(domainName);
    const existingRes = await this.pool.query('SELECT * FROM custom_domains WHERE domain_name = $1', [clean]);
    if (existingRes.rowCount > 0 && existingRes.rows[0].owner_id !== ownerId) {
      throw Object.assign(new Error('DOMAIN_OWNED_BY_ANOTHER_USER'), { statusCode: 403 });
    }
    const dnsTarget = `cname.${platformDomain}`;
    const txt = `enjaz-verify=${crypto.createHash('sha256').update(`${clean}:${ownerId}`).digest('hex').slice(0, 20)}`;
    const res = await this.pool.query(
      `INSERT INTO custom_domains (domain_name, owner_id, linked_site_slug, dns_target, verification_txt, ssl_status)
       VALUES ($1, $2, $3, $4, $5, 'PENDING_DNS')
       ON CONFLICT (domain_name) DO UPDATE SET linked_site_slug = EXCLUDED.linked_site_slug
       RETURNING *`,
      [clean, ownerId, linkedSiteSlug ? String(linkedSiteSlug).toLowerCase() : null, dnsTarget, txt]
    );
    const r = res.rows[0];
    return { domainName: r.domain_name, ownerId: r.owner_id, linkedSiteSlug: r.linked_site_slug, dnsTarget: r.dns_target, verificationTxt: r.verification_txt, sslStatus: r.ssl_status, createdAt: new Date(r.created_at).toISOString() };
  }

  async listDomainsByOwner(ownerId) {
    const res = await this.pool.query('SELECT * FROM custom_domains WHERE owner_id = $1 ORDER BY created_at DESC', [ownerId]);
    return res.rows.map((r) => ({ domainName: r.domain_name, ownerId: r.owner_id, linkedSiteSlug: r.linked_site_slug, dnsTarget: r.dns_target, verificationTxt: r.verification_txt, sslStatus: r.ssl_status, createdAt: new Date(r.created_at).toISOString() }));
  }
}
