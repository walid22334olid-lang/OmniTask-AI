import crypto from 'node:crypto';
import { PLAN_CATALOG, SUBSCRIPTION_STATUSES } from './database.js';

const DEFAULT_TOLERANCE_SECONDS = 300;

/**
 * Verifies Stripe's `Stripe-Signature` header (`t=<ts>,v1=<hmac>,...`) using HMAC-SHA256
 * with constant-time comparison and replay-window enforcement.
 */
export function verifyStripeSignature(rawBody, signatureHeader, webhookSecret, toleranceSec = DEFAULT_TOLERANCE_SECONDS) {
  if (!webhookSecret) {
    throw new Error('STRIPE_WEBHOOK_SECRET_NOT_CONFIGURED');
  }
  if (typeof signatureHeader !== 'string' || !signatureHeader.trim()) {
    throw new Error('MISSING_STRIPE_SIGNATURE');
  }

  const pairs = signatureHeader.split(',').map((part) => part.trim().split('='));
  let timestamp = null;
  const v1Signatures = [];

  for (const [k, v] of pairs) {
    if (k === 't') timestamp = Number(v);
    if (k === 'v1' && v) v1Signatures.push(v);
  }

  if (!Number.isFinite(timestamp) || v1Signatures.length === 0) {
    throw new Error('MALFORMED_STRIPE_SIGNATURE');
  }

  const nowSec = Math.floor(Date.now() / 1000);
  if (Math.abs(nowSec - timestamp) > toleranceSec) {
    throw new Error('STRIPE_SIGNATURE_TIMESTAMP_EXPIRED');
  }

  const signedPayload = `${timestamp}.${Buffer.isBuffer(rawBody) ? rawBody.toString('utf8') : String(rawBody)}`;
  const expectedMac = crypto.createHmac('sha256', webhookSecret).update(signedPayload).digest('hex');
  const expectedBuf = Buffer.from(expectedMac, 'hex');

  const matched = v1Signatures.some((candidateHex) => {
    if (!/^[0-9a-fA-F]{64}$/.test(candidateHex)) return false;
    const candidateBuf = Buffer.from(candidateHex, 'hex');
    return candidateBuf.length === expectedBuf.length && crypto.timingSafeEqual(candidateBuf, expectedBuf);
  });

  if (!matched) {
    throw new Error('INVALID_STRIPE_SIGNATURE');
  }

  return JSON.parse(Buffer.isBuffer(rawBody) ? rawBody.toString('utf8') : String(rawBody));
}

function mapStripeStatus(raw) {
  switch (String(raw || '').toLowerCase()) {
    case 'active':
      return SUBSCRIPTION_STATUSES.ACTIVE;
    case 'trialing':
      return SUBSCRIPTION_STATUSES.TRIALING;
    case 'past_due':
      return SUBSCRIPTION_STATUSES.PAST_DUE;
    case 'canceled':
    case 'cancelled':
      return SUBSCRIPTION_STATUSES.CANCELED;
    case 'unpaid':
    case 'incomplete_expired':
      return SUBSCRIPTION_STATUSES.UNPAID;
    default:
      return SUBSCRIPTION_STATUSES.PENDING_WEBHOOK;
  }
}

export async function processStripeWebhookEvent(db, event) {
  if (!event || !event.id || !event.type || !event.data?.object) {
    throw new Error('INVALID_STRIPE_EVENT_PAYLOAD');
  }

  // Idempotency guard against duplicate webhook deliveries
  if (await db.hasProcessedWebhookEvent(event.id)) {
    return { duplicate: true, eventId: event.id };
  }

  const obj = event.data.object;
  const metadataUserId = obj.metadata?.userId || obj.client_reference_id || null;
  const customerId = obj.customer || null;
  let user = metadataUserId ? await db.findUserById(metadataUserId) : null;
  if (!user && customerId) {
    user = await db.findUserByStripeCustomerId(customerId);
  }

  if (!user) {
    await db.recordWebhookEvent({
      eventId: event.id,
      eventType: event.type,
      userId: null,
      stripeCustomerId: customerId,
      stripeSubscriptionId: obj.subscription || obj.id || null,
      resultingStatus: null,
      signatureVerified: true,
      processedAt: new Date().toISOString()
    });
    return { duplicate: false, ignored: true, reason: 'USER_NOT_FOUND_FOR_EVENT' };
  }

  let updatedUser = user;
  let resultingStatus = user.subscriptionStatus;

  switch (event.type) {
    case 'checkout.session.completed': {
      const planCode = obj.metadata?.planId || user.planId || 'pro';
      const paid = obj.payment_status === 'paid' || obj.payment_status === 'no_payment_required';
      resultingStatus = paid ? SUBSCRIPTION_STATUSES.ACTIVE : SUBSCRIPTION_STATUSES.PENDING_WEBHOOK;
      const periodEndIso = new Date(Date.now() + 30 * 24 * 60 * 60 * 1000).toISOString();

      updatedUser = await db.applySubscriptionUpdate({
        userId: user.id,
        planId: PLAN_CATALOG[planCode] ? planCode : user.planId,
        subscriptionStatus: resultingStatus,
        stripeCustomerId: customerId || user.stripeCustomerId,
        stripeSubscriptionId: obj.subscription || user.stripeSubscriptionId,
        currentPeriodEndIso: periodEndIso,
        eventId: event.id,
        grantPlanCredits: paid
      });
      break;
    }

    case 'invoice.paid': {
      const planCode = obj.metadata?.planId || user.planId;
      resultingStatus = SUBSCRIPTION_STATUSES.ACTIVE;
      const periodEndEpoch = obj.lines?.data?.[0]?.period?.end;
      const periodEndIso = periodEndEpoch
        ? new Date(periodEndEpoch * 1000).toISOString()
        : new Date(Date.now() + 30 * 24 * 60 * 60 * 1000).toISOString();

      updatedUser = await db.applySubscriptionUpdate({
        userId: user.id,
        planId: PLAN_CATALOG[planCode] ? planCode : user.planId,
        subscriptionStatus: resultingStatus,
        stripeCustomerId: customerId || user.stripeCustomerId,
        stripeSubscriptionId: obj.subscription || user.stripeSubscriptionId,
        currentPeriodEndIso: periodEndIso,
        eventId: event.id,
        grantPlanCredits: true
      });
      break;
    }

    case 'invoice.payment_failed': {
      resultingStatus = SUBSCRIPTION_STATUSES.PAST_DUE;
      updatedUser = await db.applySubscriptionUpdate({
        userId: user.id,
        subscriptionStatus: resultingStatus,
        stripeCustomerId: customerId || user.stripeCustomerId,
        stripeSubscriptionId: obj.subscription || user.stripeSubscriptionId,
        eventId: event.id,
        grantPlanCredits: false
      });
      break;
    }

    case 'customer.subscription.created':
    case 'customer.subscription.updated': {
      const planCode = obj.metadata?.planId || user.planId;
      resultingStatus = mapStripeStatus(obj.status);
      const periodEndIso = obj.current_period_end
        ? new Date(obj.current_period_end * 1000).toISOString()
        : user.currentPeriodEnd;

      updatedUser = await db.applySubscriptionUpdate({
        userId: user.id,
        planId: PLAN_CATALOG[planCode] ? planCode : user.planId,
        subscriptionStatus: resultingStatus,
        stripeCustomerId: customerId || user.stripeCustomerId,
        stripeSubscriptionId: obj.id || user.stripeSubscriptionId,
        currentPeriodEndIso: periodEndIso,
        eventId: event.id,
        grantPlanCredits: false
      });
      break;
    }

    case 'customer.subscription.deleted': {
      resultingStatus = SUBSCRIPTION_STATUSES.CANCELED;
      updatedUser = await db.applySubscriptionUpdate({
        userId: user.id,
        subscriptionStatus: resultingStatus,
        stripeCustomerId: customerId || user.stripeCustomerId,
        stripeSubscriptionId: obj.id || user.stripeSubscriptionId,
        eventId: event.id,
        grantPlanCredits: false
      });
      break;
    }

    default:
      break;
  }

  await db.recordWebhookEvent({
    eventId: event.id,
    eventType: event.type,
    userId: user.id,
    stripeCustomerId: customerId,
    stripeSubscriptionId: updatedUser.stripeSubscriptionId,
    resultingStatus,
    signatureVerified: true,
    processedAt: new Date().toISOString()
  });

  return {
    duplicate: false,
    ignored: false,
    eventId: event.id,
    eventType: event.type,
    user: updatedUser
  };
}
