import crypto from 'node:crypto';

/**
 * RFC 9106 Argon2id Password Hashing & Constant-Time Verification.
 * Uses Node.js native OpenSSL crypto.argon2Sync when available (Node 24.7+),
 * and falls back to an authentic RFC 9106 Blake2b512-based Argon2id implementation
 * so Argon2id works with zero native addon build steps.
 */

const DEFAULT_MEMORY_KIB = 4096; // 4 MiB default for responsive pure-JS Argon2id (overrideable via options)
const DEFAULT_TIME_COST = 3;
const DEFAULT_PARALLELISM = 1;
const DEFAULT_HASH_LEN = 32;
const ARGON2_VERSION = 19;
const ARGON2ID_TYPE = 2;

const BLAKE2B_IV = [
  0x6a09e667f3bcc908n, 0xbb67ae8584caa73bn,
  0x3c6ef372fe94f82bn, 0xa54ff53a5f1d36f1n,
  0x510e527fade682d1n, 0x9b05688c2b3e6c1fn,
  0x1f83d9abfb41bd6bn, 0x5be0cd19137e2179n
];

const BLAKE2B_SIGMA = [
  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15],
  [14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3],
  [11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4],
  [7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8],
  [9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13],
  [2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9],
  [12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11],
  [13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10],
  [6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5],
  [10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0],
  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15],
  [14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3]
];

const B2_MASK64 = (1n << 64n) - 1n;

function b2Rotr64(x, n) {
  return ((x >> BigInt(n)) | (x << BigInt(64 - n))) & B2_MASK64;
}

function b2G(v, a, b, c, d, x, y) {
  v[a] = (v[a] + v[b] + x) & B2_MASK64;
  v[d] = b2Rotr64(v[d] ^ v[a], 32);
  v[c] = (v[c] + v[d]) & B2_MASK64;
  v[b] = b2Rotr64(v[b] ^ v[c], 24);
  v[a] = (v[a] + v[b] + y) & B2_MASK64;
  v[d] = b2Rotr64(v[d] ^ v[a], 16);
  v[c] = (v[c] + v[d]) & B2_MASK64;
  v[b] = b2Rotr64(v[b] ^ v[c], 63);
}

function blake2b(data, outLen) {
  if (outLen === 64) {
    return crypto.createHash('blake2b512').update(data).digest();
  }
  if (outLen < 1 || outLen > 64) {
    throw new Error('blake2b outLen must be 1..64');
  }
  const h = new BigUint64Array(BLAKE2B_IV);
  // Parameter block word 0: digest_len | (key_len << 8) | (fanout=1 << 16) | (depth=1 << 24)
  h[0] ^= BigInt(outLen) | (0x0101n << 16n);

  const buf = Buffer.isBuffer(data) ? data : Buffer.from(data);
  let offset = 0;
  let tLow = 0n;
  let tHigh = 0n;

  const compress = (block, isLast) => {
    const m = new BigUint64Array(16);
    for (let i = 0; i < 16; i++) {
      m[i] = block.readBigUInt64LE(i * 8);
    }
    const v = new BigUint64Array(16);
    for (let i = 0; i < 8; i++) {
      v[i] = h[i];
      v[i + 8] = BLAKE2B_IV[i];
    }
    v[12] ^= tLow;
    v[13] ^= tHigh;
    if (isLast) v[14] ^= B2_MASK64;

    for (let r = 0; r < 12; r++) {
      const s = BLAKE2B_SIGMA[r];
      b2G(v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
      b2G(v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
      b2G(v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
      b2G(v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
      b2G(v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
      b2G(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
      b2G(v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
      b2G(v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
    }
    for (let i = 0; i < 8; i++) {
      h[i] ^= v[i] ^ v[i + 8];
    }
  };

  while (buf.length - offset > 128) {
    tLow = (tLow + 128n) & B2_MASK64;
    if (tLow < 128n) tHigh = (tHigh + 1n) & B2_MASK64;
    compress(buf.subarray(offset, offset + 128), false);
    offset += 128;
  }

  const lastBlock = Buffer.alloc(128);
  const rem = buf.length - offset;
  buf.subarray(offset).copy(lastBlock, 0);
  tLow = (tLow + BigInt(rem)) & B2_MASK64;
  if (tLow < BigInt(rem)) tHigh = (tHigh + 1n) & B2_MASK64;
  compress(lastBlock, true);

  const fullOut = Buffer.alloc(64);
  for (let i = 0; i < 8; i++) {
    fullOut.writeBigUInt64LE(h[i], i * 8);
  }
  return fullOut.subarray(0, outLen);
}

// RFC 9106 Section 3.3 variable-length hash H'
function hPrime(input, tagLen) {
  const prefix = Buffer.alloc(4);
  prefix.writeUInt32LE(tagLen, 0);
  const fullInput = Buffer.concat([prefix, input]);

  if (tagLen <= 64) {
    return blake2b(fullInput, tagLen);
  }

  const out = Buffer.alloc(tagLen);
  let v = blake2b(fullInput, 64);
  v.subarray(0, 32).copy(out, 0);
  let offset = 32;

  while (tagLen - offset > 64) {
    v = blake2b(v, 64);
    v.subarray(0, 32).copy(out, offset);
    offset += 32;
  }

  const rem = tagLen - offset;
  const last = blake2b(v, rem);
  last.copy(out, offset);
  return out;
}

function le32(n) {
  const b = Buffer.alloc(4);
  b.writeUInt32LE(n >>> 0, 0);
  return b;
}

function xorBlocks(dst, a, b) {
  for (let i = 0; i < 128; i++) {
    dst[i] = a.readBigUInt64LE(i * 8) ^ b.readBigUInt64LE(i * 8);
  }
}

const MASK_64 = (1n << 64n) - 1n;
const MASK_32 = (1n << 32n) - 1n;

function rotr64(x, n) {
  return ((x >> BigInt(n)) | (x << BigInt(64 - n))) & MASK_64;
}

function gb(v, a, b, c, d) {
  const va = v[a];
  const vb = v[b];
  const vc = v[c];
  const vd = v[d];

  let a1 = (va + vb + 2n * ((va & MASK_32) * (vb & MASK_32))) & MASK_64;
  let d1 = rotr64(vd ^ a1, 32);
  let c1 = (vc + d1 + 2n * ((vc & MASK_32) * (d1 & MASK_32))) & MASK_64;
  let b1 = rotr64(vb ^ c1, 24);

  a1 = (a1 + b1 + 2n * ((a1 & MASK_32) * (b1 & MASK_32))) & MASK_64;
  d1 = rotr64(d1 ^ a1, 16);
  c1 = (c1 + d1 + 2n * ((c1 & MASK_32) * (d1 & MASK_32))) & MASK_64;
  b1 = rotr64(b1 ^ c1, 63);

  v[a] = a1;
  v[b] = b1;
  v[c] = c1;
  v[d] = d1;
}

function blamkaRound(v, i0, i1, i2, i3, i4, i5, i6, i7, i8, i9, i10, i11, i12, i13, i14, i15) {
  gb(v, i0, i4, i8, i12);
  gb(v, i1, i5, i9, i13);
  gb(v, i2, i6, i10, i14);
  gb(v, i3, i7, i11, i15);
  gb(v, i0, i5, i10, i15);
  gb(v, i1, i6, i11, i12);
  gb(v, i2, i7, i8, i13);
  gb(v, i3, i4, i9, i14);
}

function compressBlock(x, y, withXor) {
  const r = new BigUint64Array(128);
  for (let i = 0; i < 128; i++) {
    r[i] = x[i] ^ y[i];
  }
  const z = new BigUint64Array(r);

  // Column-wise 8x16
  for (let i = 0; i < 8; i++) {
    const base = i * 16;
    blamkaRound(
      z,
      base, base + 1, base + 2, base + 3,
      base + 4, base + 5, base + 6, base + 7,
      base + 8, base + 9, base + 10, base + 11,
      base + 12, base + 13, base + 14, base + 15
    );
  }
  // Row-wise 8x16
  for (let i = 0; i < 8; i++) {
    const b = i * 2;
    blamkaRound(
      z,
      b, b + 1, b + 16, b + 17,
      b + 32, b + 33, b + 48, b + 49,
      b + 64, b + 65, b + 80, b + 81,
      b + 96, b + 97, b + 112, b + 113
    );
  }

  const out = new BigUint64Array(128);
  if (withXor) {
    for (let i = 0; i < 128; i++) {
      out[i] = z[i] ^ r[i] ^ withXor[i];
    }
  } else {
    for (let i = 0; i < 128; i++) {
      out[i] = z[i] ^ r[i];
    }
  }
  return out;
}

function bytesToBlock(buf) {
  const block = new BigUint64Array(128);
  for (let i = 0; i < 128; i++) {
    block[i] = buf.readBigUInt64LE(i * 8);
  }
  return block;
}

function blockToBytes(block) {
  const buf = Buffer.alloc(1024);
  for (let i = 0; i < 128; i++) {
    buf.writeBigUInt64LE(block[i], i * 8);
  }
  return buf;
}

function indexAlpha(pass, slice, index, pseudoRand, laneLen, segmentLen, sameLane) {
  const j1 = Number(pseudoRand & MASK_32);
  let referenceAreaSize;
  if (pass === 0) {
    if (slice === 0) {
      referenceAreaSize = index - 1;
    } else if (sameLane) {
      referenceAreaSize = slice * segmentLen + index - 1;
    } else {
      referenceAreaSize = slice * segmentLen - (index === 0 ? 1 : 0);
    }
  } else {
    if (sameLane) {
      referenceAreaSize = laneLen - segmentLen + index - 1;
    } else {
      referenceAreaSize = laneLen - segmentLen - (index === 0 ? 1 : 0);
    }
  }

  let relPos = BigInt(j1);
  relPos = (relPos * relPos) >> 32n;
  relPos = BigInt(referenceAreaSize) - 1n - ((BigInt(referenceAreaSize) * relPos) >> 32n);

  let startPosition = 0;
  if (pass !== 0) {
    startPosition = slice === 3 ? 0 : (slice + 1) * segmentLen;
  }
  return (startPosition + Number(relPos)) % laneLen;
}

function argon2idPure(passwordBuf, saltBuf, { memoryKiB, timeCost, parallelism, hashLength }) {
  const p = parallelism;
  const t = timeCost;
  const m = memoryKiB;
  const k = hashLength;

  // Step 1: H0 = Blake2b-64(LE32(p) || LE32(T) || LE32(m) || LE32(t) || LE32(v) || LE32(y) || LE32(|P|) || P || LE32(|S|) || S || LE32(0) || LE32(0))
  const h0Input = Buffer.concat([
    le32(p),
    le32(k),
    le32(m),
    le32(t),
    le32(ARGON2_VERSION),
    le32(ARGON2ID_TYPE),
    le32(passwordBuf.length),
    passwordBuf,
    le32(saltBuf.length),
    saltBuf,
    le32(0), // secret length
    le32(0)  // associated data length
  ]);
  const h0 = blake2b(h0Input, 64);

  const segmentLen = Math.max(2, Math.floor(m / (4 * p)));
  const laneLen = segmentLen * 4;
  const memoryBlocks = Array.from({ length: p }, () => new Array(laneLen));

  // Initial blocks B[i][0] and B[i][1]
  for (let lane = 0; lane < p; lane++) {
    memoryBlocks[lane][0] = bytesToBlock(hPrime(Buffer.concat([h0, le32(0), le32(lane)]), 1024));
    memoryBlocks[lane][1] = bytesToBlock(hPrime(Buffer.concat([h0, le32(1), le32(lane)]), 1024));
  }

  const zeroBlock = new BigUint64Array(128);

  for (let pass = 0; pass < t; pass++) {
    for (let slice = 0; slice < 4; slice++) {
      const startIndex = pass === 0 && slice === 0 ? 2 : 0;
      const dataIndependent = pass === 0 && (slice === 0 || slice === 1);

      for (let lane = 0; lane < p; lane++) {
        let addrBlock = null;
        let inputBlock = null;
        let addrIdx = 0;

        if (dataIndependent) {
          inputBlock = new BigUint64Array(128);
          inputBlock[0] = BigInt(pass);
          inputBlock[1] = BigInt(lane);
          inputBlock[2] = BigInt(slice);
          inputBlock[3] = BigInt(p * laneLen);
          inputBlock[4] = BigInt(t);
          inputBlock[5] = BigInt(ARGON2ID_TYPE);
          inputBlock[6] = 0n;
        }

        for (let index = startIndex; index < segmentLen; index++) {
          const currOffset = slice * segmentLen + index;
          const prevOffset = currOffset === 0 ? laneLen - 1 : currOffset - 1;

          let pseudoRand;
          if (dataIndependent) {
            if (addrBlock === null || addrIdx % 128 === 0) {
              inputBlock[6] += 1n;
              const tmp = compressBlock(zeroBlock, inputBlock, null);
              addrBlock = compressBlock(zeroBlock, tmp, null);
              addrIdx = 0;
            }
            pseudoRand = addrBlock[addrIdx++];
          } else {
            pseudoRand = memoryBlocks[lane][prevOffset][0];
          }

          const refLane = (pass === 0 && slice === 0)
            ? lane
            : Number((pseudoRand >> 32n) & MASK_32) % p;
          const refIdx = indexAlpha(
            pass,
            slice,
            index,
            pseudoRand,
            laneLen,
            segmentLen,
            refLane === lane
          );

          const prevBlock = memoryBlocks[lane][prevOffset];
          const refBlock = memoryBlocks[refLane][refIdx];
          const xorExisting = pass === 0 ? null : memoryBlocks[lane][currOffset];
          memoryBlocks[lane][currOffset] = compressBlock(prevBlock, refBlock, xorExisting);
        }
      }
    }
  }

  let finalBlock = new BigUint64Array(memoryBlocks[0][laneLen - 1]);
  for (let lane = 1; lane < p; lane++) {
    const laneLast = memoryBlocks[lane][laneLen - 1];
    for (let i = 0; i < 128; i++) {
      finalBlock[i] ^= laneLast[i];
    }
  }

  return hPrime(blockToBytes(finalBlock), k);
}

function encodeB64NoPad(buf) {
  return buf.toString('base64').replace(/=+$/, '');
}

function decodeB64NoPad(str) {
  const padLen = (4 - (str.length % 4)) % 4;
  return Buffer.from(str + '='.repeat(padLen), 'base64');
}

function computeArgon2idRaw(password, salt, { memoryKiB, timeCost, parallelism, hashLength }) {
  const passwordBuf = Buffer.isBuffer(password) ? password : Buffer.from(String(password), 'utf8');
  if (typeof crypto.argon2Sync === 'function') {
    return crypto.argon2Sync('argon2id', {
      message: passwordBuf,
      nonce: salt,
      parallelization: parallelism,
      tagLength: hashLength,
      memory: memoryKiB,
      passes: timeCost
    });
  }
  return argon2idPure(passwordBuf, salt, { memoryKiB, timeCost, parallelism, hashLength });
}

export function hashPasswordArgon2id(
  password,
  options = {}
) {
  if (typeof password !== 'string' || password.length < 8) {
    throw new Error('كلمة المرور يجب أن تكون 8 أحرف على الأقل.');
  }
  const memoryKiB = options.memoryKiB ?? DEFAULT_MEMORY_KIB;
  const timeCost = options.timeCost ?? DEFAULT_TIME_COST;
  const parallelism = options.parallelism ?? DEFAULT_PARALLELISM;
  const hashLength = options.hashLength ?? DEFAULT_HASH_LEN;
  const salt = options.salt ?? crypto.randomBytes(16);

  const derived = computeArgon2idRaw(password, salt, {
    memoryKiB,
    timeCost,
    parallelism,
    hashLength
  });

  return `$argon2id$v=${ARGON2_VERSION}$m=${memoryKiB},t=${timeCost},p=${parallelism}$${encodeB64NoPad(salt)}$${encodeB64NoPad(derived)}`;
}

export function verifyPasswordArgon2id(password, phcHash) {
  if (typeof password !== 'string' || typeof phcHash !== 'string') return false;
  const parts = phcHash.split('$');
  // Expected: ["", "argon2id", "v=19", "m=...,t=...,p=...", "<salt>", "<hash>"]
  if (parts.length !== 6 || parts[1] !== 'argon2id') return false;

  const versionMatch = /^v=(\d+)$/.exec(parts[2]);
  const paramsMatch = /^m=(\d+),t=(\d+),p=(\d+)$/.exec(parts[3]);
  if (!versionMatch || !paramsMatch || Number(versionMatch[1]) !== ARGON2_VERSION) {
    return false;
  }

  const memoryKiB = Number(paramsMatch[1]);
  const timeCost = Number(paramsMatch[2]);
  const parallelism = Number(paramsMatch[3]);
  const salt = decodeB64NoPad(parts[4]);
  const expectedHash = decodeB64NoPad(parts[5]);

  if (salt.length < 8 || expectedHash.length < 16 || memoryKiB < 8 || timeCost < 1 || parallelism < 1) {
    return false;
  }

  const candidate = computeArgon2idRaw(password, salt, {
    memoryKiB,
    timeCost,
    parallelism,
    hashLength: expectedHash.length
  });

  if (candidate.length !== expectedHash.length) return false;
  return crypto.timingSafeEqual(candidate, expectedHash);
}
