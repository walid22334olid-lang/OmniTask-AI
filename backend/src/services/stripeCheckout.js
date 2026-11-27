import { PLAN_CATALOG } from './database.js';

function getStripePriceId(planCode) {
  switch (planCode) {
    case 'starter':
      return process.env.STRIPE_PRICE_STARTER || '';
    case 'pro':
      return process.env.STRIPE_PRICE_PRO || '';
    case 'business':
      return process.env.STRIPE_PRICE_BUSINESS || '';
    default:
      return '';
  }
}

/**
 * Calls Stripe's official REST API (`POST /v1/checkout/sessions`) using the server-side
 * STRIPE_SECRET_KEY. Never activates a subscription immediately; awaits Stripe Webhook.
 */
export async function createStripeCheckoutSession({
  user,
  planId,
  stripeSecretKey = process.env.STRIPE_SECRET_KEY,
  publicBaseUrl = process.env.PUBLIC_BASE_URL || 'https://enjaz.cloud',
  fetchImpl = globalThis.fetch
}) {
  if (!stripeSecretKey) {
    const err = new Error('STRIPE_SECRET_KEY_NOT_CONFIGURED');
    err.statusCode = 503;
    throw err;
  }

  const plan = PLAN_CATALOG[String(planId || '').toLowerCase()];
  if (!plan || plan.priceUsd <= 0) {
    const err = new Error('INVALID_PAID_PLAN');
    err.statusCode = 400;
    throw err;
  }

  const cleanBase = String(publicBaseUrl).trim().replace(/\/+$/, '');
  const params = new URLSearchParams();
  params.set('mode', 'subscription');
  params.set('client_reference_id', user.id);
  params.set('customer_email', user.email);
  params.set('success_url', `${cleanBase}/billing/success?session_id={CHECKOUT_SESSION_ID}`);
  params.set('cancel_url', `${cleanBase}/billing/cancel`);
  params.set('metadata[userId]', user.id);
  params.set('metadata[planId]', plan.code);
  params.set('subscription_data[metadata][userId]', user.id);
  params.set('subscription_data[metadata][planId]', plan.code);

  const configuredPriceId = getStripePriceId(plan.code);
  if (configuredPriceId) {
    params.set('line_items[0][price]', configuredPriceId);
    params.set('line_items[0][quantity]', '1');
  } else {
    params.set('line_items[0][price_data][currency]', 'usd');
    params.set('line_items[0][price_data][unit_amount]', String(Math.round(plan.priceUsd * 100)));
    params.set('line_items[0][price_data][recurring][interval]', 'month');
    params.set('line_items[0][price_data][product_data][name]', `Enjaz AI ${plan.name} (${plan.monthlyCredits} Credits/mo)`);
    params.set('line_items[0][quantity]', '1');
  }

  const response = await fetchImpl('https://api.stripe.com/v1/checkout/sessions', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${stripeSecretKey}`,
      'Content-Type': 'application/x-www-form-urlencoded'
    },
    body: params.toString()
  });

  const payload = await response.json().catch(() => ({}));
  if (!response.ok) {
    const err = new Error(payload?.error?.message || `STRIPE_API_ERROR_${response.status}`);
    err.statusCode = 502;
    throw err;
  }

  return {
    sessionId: payload.id,
    checkoutUrl: payload.url,
    planId: plan.code
  };
}
