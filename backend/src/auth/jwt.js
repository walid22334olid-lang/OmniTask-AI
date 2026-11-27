import crypto from 'node:crypto';

const EPHEMERAL_ACCESS_KEY = crypto.randomBytes(32);
const EPHEMERAL_REFRESH_KEY = crypto.randomBytes(32);

const ISSUER = 'enjaz-ai-auth';
const AUDIENCE = 'enjaz-ai-api';

function getAccessKey() {
  return process.env.JWT_ACCESS_SECRET
    ? Buffer.from(process.env.JWT_ACCESS_SECRET, 'utf8')
    : EPHEMERAL_ACCESS_KEY;
}

function getRefreshKey() {
  return process.env.JWT_REFRESH_SECRET
    ? Buffer.from(process.env.JWT_REFRESH_SECRET, 'utf8')
    : EPHEMERAL_REFRESH_KEY;
}

function b64UrlEncode(input) {
  const buf = Buffer.isBuffer(input) ? input : Buffer.from(JSON.stringify(input), 'utf8');
  return buf.toString('base64url');
}

function b64UrlDecodeJson(segment) {
  const raw = Buffer.from(segment, 'base64url').toString('utf8');
  return JSON.parse(raw);
}

function signToken(payload, secretKey, ttlSeconds) {
  const now = Math.floor(Date.now() / 1000);
  const header = { alg: 'HS256', typ: 'JWT' };
  const body = {
    ...payload,
    iss: ISSUER,
    aud: AUDIENCE,
    iat: now,
    exp: now + ttlSeconds,
    jti: payload.jti || crypto.randomUUID()
  };

  const encodedHeader = b64UrlEncode(header);
  const encodedPayload = b64UrlEncode(body);
  const signingInput = `${encodedHeader}.${encodedPayload}`;
  const sig = crypto.createHmac('sha256', secretKey).update(signingInput).digest('base64url');
  return {
    token: `${signingInput}.${sig}`,
    payload: body
  };
}

function verifyToken(token, secretKey, expectedTokenType) {
  if (typeof token !== 'string') {
    throw new Error('Token missing or invalid');
  }
  const parts = token.split('.');
  if (parts.length !== 3) {
    throw new Error('Malformed JWT structure');
  }
  const [encodedHeader, encodedPayload, encodedSig] = parts;

  let header;
  let payload;
  try {
    header = b64UrlDecodeJson(encodedHeader);
    payload = b64UrlDecodeJson(encodedPayload);
  } catch {
    throw new Error('Invalid JWT encoding');
  }

  if (header.alg !== 'HS256' || header.typ !== 'JWT') {
    throw new Error('Unsupported JWT algorithm');
  }

  const signingInput = `${encodedHeader}.${encodedPayload}`;
  const expectedSig = crypto.createHmac('sha256', secretKey).update(signingInput).digest();
  const actualSig = Buffer.from(encodedSig, 'base64url');

  if (actualSig.length !== expectedSig.length || !crypto.timingSafeEqual(actualSig, expectedSig)) {
    throw new Error('Invalid JWT signature');
  }

  const now = Math.floor(Date.now() / 1000);
  if (typeof payload.exp !== 'number' || payload.exp <= now) {
    throw new Error('JWT expired');
  }
  if (payload.iss !== ISSUER || payload.aud !== AUDIENCE) {
    throw new Error('Invalid JWT issuer or audience');
  }
  if (expectedTokenType && payload.tokenType !== expectedTokenType) {
    throw new Error('Invalid JWT token type');
  }

  return payload;
}

export function issueTokenPair(user) {
  const access = signToken(
    {
      tokenType: 'access',
      sub: user.id,
      email: user.email,
      role: user.role,
      planId: user.planId,
      subscriptionStatus: user.subscriptionStatus
    },
    getAccessKey(),
    15 * 60 // 15 minutes
  );

  const refresh = signToken(
    {
      tokenType: 'refresh',
      sub: user.id
    },
    getRefreshKey(),
    7 * 24 * 60 * 60 // 7 days
  );

  return {
    accessToken: access.token,
    refreshToken: refresh.token,
    accessPayload: access.payload,
    refreshPayload: refresh.payload,
    expiresIn: 15 * 60
  };
}

export function verifyAccessToken(token) {
  return verifyToken(token, getAccessKey(), 'access');
}

export function verifyRefreshToken(token) {
  return verifyToken(token, getRefreshKey(), 'refresh');
}

export function hashTokenForStorage(token) {
  return crypto.createHash('sha256').update(String(token)).digest('hex');
}
