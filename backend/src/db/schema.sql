-- Enjaz AI SaaS Database Schema (PostgreSQL)
-- Users, Roles (USER/ADMIN), Argon2id Credentials, JWT Refresh & Revocation, Credit Management Ledger, Stripe Subscriptions, and Published Sites

DO $$ BEGIN
    CREATE TYPE user_role AS ENUM ('USER', 'ADMIN');
EXCEPTION
    WHEN duplicate_object THEN NULL;
END $$;

DO $$ BEGIN
    CREATE TYPE subscription_status AS ENUM (
        'FREE',
        'PENDING_WEBHOOK',
        'ACTIVE',
        'TRIALING',
        'PAST_DUE',
        'CANCELED',
        'UNPAID'
    );
EXCEPTION
    WHEN duplicate_object THEN NULL;
END $$;

CREATE TABLE IF NOT EXISTS users (
    id                      UUID PRIMARY KEY,
    email                   VARCHAR(255) NOT NULL UNIQUE,
    display_name            VARCHAR(120) NOT NULL,
    password_hash           TEXT NOT NULL, -- Argon2id PHC string ($argon2id$v=19$...)
    role                    user_role NOT NULL DEFAULT 'USER',
    plan_id                 VARCHAR(32) NOT NULL DEFAULT 'free',
    credits_balance         BIGINT NOT NULL DEFAULT 100 CHECK (credits_balance >= 0),
    credits_used            BIGINT NOT NULL DEFAULT 0 CHECK (credits_used >= 0),
    subscription_status     subscription_status NOT NULL DEFAULT 'FREE',
    stripe_customer_id      VARCHAR(128) UNIQUE,
    stripe_subscription_id  VARCHAR(128) UNIQUE,
    current_period_end      TIMESTAMPTZ,
    last_webhook_event_id   VARCHAR(128),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_users_stripe_customer ON users (stripe_customer_id);
CREATE INDEX IF NOT EXISTS idx_users_role ON users (role);

CREATE TABLE IF NOT EXISTS refresh_tokens (
    jti                     VARCHAR(128) PRIMARY KEY,
    user_id                 UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash              VARCHAR(128) NOT NULL,
    expires_at              TIMESTAMPTZ NOT NULL,
    revoked_at              TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user ON refresh_tokens (user_id);

CREATE TABLE IF NOT EXISTS revoked_access_tokens (
    jti                     VARCHAR(128) PRIMARY KEY,
    expires_at              TIMESTAMPTZ NOT NULL,
    revoked_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS credit_ledger (
    id                      UUID PRIMARY KEY,
    user_id                 UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    delta                   BIGINT NOT NULL,
    balance_after           BIGINT NOT NULL CHECK (balance_after >= 0),
    operation_type          VARCHAR(64) NOT NULL,
    reason                  TEXT NOT NULL,
    reference_id            VARCHAR(128),
    actor_user_id           UUID REFERENCES users(id),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_credit_ledger_user_created ON credit_ledger (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS stripe_webhook_events (
    event_id                VARCHAR(128) PRIMARY KEY,
    event_type              VARCHAR(128) NOT NULL,
    user_id                 UUID REFERENCES users(id),
    stripe_customer_id      VARCHAR(128),
    stripe_subscription_id  VARCHAR(128),
    resulting_status        subscription_status,
    signature_verified      BOOLEAN NOT NULL DEFAULT TRUE,
    processed_at            TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS ai_execution_authorizations (
    id                      UUID PRIMARY KEY,
    user_id                 UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    task_type               VARCHAR(64) NOT NULL,
    credits_charged         BIGINT NOT NULL CHECK (credits_charged >= 0),
    subscription_snapshot   subscription_status NOT NULL,
    authorized              BOOLEAN NOT NULL,
    denial_reason           TEXT,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS published_sites (
    slug                    VARCHAR(80) PRIMARY KEY,
    owner_id                UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    website_id              VARCHAR(128) NOT NULL,
    name                    VARCHAR(120) NOT NULL,
    html_content            TEXT NOT NULL,
    seo_title               VARCHAR(160) NOT NULL DEFAULT '',
    seo_description         VARCHAR(400) NOT NULL DEFAULT '',
    sitemap_xml             TEXT NOT NULL DEFAULT '',
    robots_txt              TEXT NOT NULL DEFAULT '',
    public_url              VARCHAR(300) NOT NULL,
    live                    BOOLEAN NOT NULL DEFAULT TRUE,
    version                 BIGINT NOT NULL DEFAULT 1,
    published_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS subscription_plans (
    code                    VARCHAR(32) PRIMARY KEY,
    name                    VARCHAR(64) NOT NULL,
    monthly_credits         BIGINT NOT NULL CHECK (monthly_credits >= 0),
    price_usd               NUMERIC(10, 2) NOT NULL CHECK (price_usd >= 0),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS stores (
    id                      UUID PRIMARY KEY,
    owner_id                UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name                    VARCHAR(120) NOT NULL,
    slug                    VARCHAR(80) NOT NULL UNIQUE,
    currency                VARCHAR(8) NOT NULL DEFAULT 'SAR',
    description             TEXT NOT NULL DEFAULT '',
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS store_products (
    id                      UUID PRIMARY KEY,
    store_id                UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name                    VARCHAR(120) NOT NULL,
    category                VARCHAR(80) NOT NULL DEFAULT 'عام',
    price                   NUMERIC(12, 2) NOT NULL CHECK (price >= 0),
    stock                   BIGINT NOT NULL DEFAULT 10,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS store_orders (
    id                      UUID PRIMARY KEY,
    store_id                UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    customer_name           VARCHAR(120) NOT NULL,
    customer_email          VARCHAR(255) NOT NULL,
    total_amount            NUMERIC(12, 2) NOT NULL CHECK (total_amount >= 0),
    items_summary           TEXT NOT NULL,
    payment_status          VARCHAR(32) NOT NULL DEFAULT 'PENDING_WEBHOOK',
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS custom_domains (
    domain_name             VARCHAR(253) PRIMARY KEY,
    owner_id                UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    linked_site_slug        VARCHAR(80),
    dns_target              VARCHAR(253) NOT NULL,
    verification_txt        VARCHAR(160) NOT NULL,
    ssl_status              VARCHAR(32) NOT NULL DEFAULT 'PENDING_DNS',
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
