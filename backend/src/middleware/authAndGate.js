import { verifyAccessToken } from '../auth/jwt.js';
import { SUBSCRIPTION_STATUSES, USER_ROLES } from '../services/database.js';

export async function authenticateBearerJwt(req, db) {
  const authHeader = req.headers.authorization || '';
  if (!authHeader.startsWith('Bearer ')) {
    const err = new Error('MISSING_BEARER_TOKEN');
    err.statusCode = 401;
    throw err;
  }
  const token = authHeader.slice('Bearer '.length).trim();
  let claims;
  try {
    claims = verifyAccessToken(token);
  } catch (e) {
    const err = new Error(e.message || 'INVALID_TOKEN');
    err.statusCode = 401;
    throw err;
  }

  if (await db.isAccessTokenRevoked(claims.jti)) {
    const err = new Error('TOKEN_REVOKED');
    err.statusCode = 401;
    throw err;
  }

  const user = await db.findUserById(claims.sub);
  if (!user) {
    const err = new Error('USER_NOT_FOUND');
    err.statusCode = 401;
    throw err;
  }

  return { claims, user };
}

export function assertAdminRole(user) {
  if (!user || user.role !== USER_ROLES.ADMIN) {
    const err = new Error('ADMIN_ROLE_REQUIRED');
    err.statusCode = 403;
    throw err;
  }
}

/**
 * Subscription Entitlement & Credit Verification Gate BEFORE any AI Task executes.
 * Verifies Stripe webhook-backed subscription status, period expiration, and credit balance.
 */
export async function authorizeAiTaskExecution(db, { userId, requiredCredits, taskType }) {
  const user = await db.findUserById(userId);
  if (!user) {
    const err = new Error('USER_NOT_FOUND');
    err.statusCode = 401;
    throw err;
  }

  const cost = Number(requiredCredits);
  if (!Number.isInteger(cost) || cost <= 0 || cost > 1000) {
    const err = new Error('INVALID_CREDITS_COST');
    err.statusCode = 400;
    throw err;
  }

  const status = user.subscriptionStatus;
  const nowMs = Date.now();
  const periodEndMs = user.currentPeriodEnd ? Date.parse(user.currentPeriodEnd) : null;

  // Paid subscription check: must be ACTIVE or TRIALING with non-expired billing period
  if (user.planId !== 'free') {
    const isPaidEntitled =
      (status === SUBSCRIPTION_STATUSES.ACTIVE || status === SUBSCRIPTION_STATUSES.TRIALING) &&
      (periodEndMs === null || periodEndMs > nowMs);

    if (!isPaidEntitled) {
      await db.recordAiAuthorization({
        userId,
        taskType,
        creditsCharged: 0,
        subscriptionSnapshot: status,
        authorized: false,
        denialReason: `SUBSCRIPTION_${status}`
      });
      const err = new Error(`SUBSCRIPTION_PAYMENT_REQUIRED:${status}`);
      err.statusCode = 402;
      throw err;
    }
  } else if (
    status === SUBSCRIPTION_STATUSES.PAST_DUE ||
    status === SUBSCRIPTION_STATUSES.UNPAID ||
    status === SUBSCRIPTION_STATUSES.CANCELED
  ) {
    await db.recordAiAuthorization({
      userId,
      taskType,
      creditsCharged: 0,
      subscriptionSnapshot: status,
      authorized: false,
      denialReason: `SUBSCRIPTION_${status}`
    });
    const err = new Error(`SUBSCRIPTION_PAYMENT_REQUIRED:${status}`);
    err.statusCode = 402;
    throw err;
  }

  if (user.creditsBalance < cost) {
    await db.recordAiAuthorization({
      userId,
      taskType,
      creditsCharged: 0,
      subscriptionSnapshot: status,
      authorized: false,
      denialReason: 'INSUFFICIENT_CREDITS'
    });
    const err = new Error('INSUFFICIENT_CREDITS');
    err.statusCode = 402;
    throw err;
  }

  const { user: updatedUser, ledgerEntry } = await db.adjustCredits({
    userId,
    delta: -cost,
    operationType: `AI_${String(taskType || 'GENERAL').toUpperCase()}`,
    reason: `خصم مسبق لتنفيذ مهمة ذكاء اصطناعي (${taskType})`,
    actorUserId: userId
  });

  const authRecord = await db.recordAiAuthorization({
    userId,
    taskType,
    creditsCharged: cost,
    subscriptionSnapshot: status,
    authorized: true,
    denialReason: null
  });

  return {
    authorized: true,
    user: updatedUser,
    ledgerEntry,
    authorization: authRecord
  };
}
