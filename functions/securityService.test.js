"use strict";

const { test } = require("node:test");
const assert = require("node:assert/strict");

const {
  DEFAULT_PACKAGE_NAME,
  sha256Hex,
  timingSafeStringEqual,
  validateSafeScreenshotUrl,
  normalizeCertDigest,
  evaluatePlayIntegrityPayload,
  verifyAppIntegrity,
  evaluateDualRateLimit,
  recordSecurityEvent,
  logAdminAuditEvent,
} = require("./securityService");

const VALID_CERT_HEX = "A1B2C3D4E5F60718293A4B5C6D7E8F90112233445566778899AABBCCDDEEFF00";
const VALID_CERT_B64URL = Buffer.from(VALID_CERT_HEX, "hex")
  .toString("base64")
  .replace(/\+/g, "-")
  .replace(/\//g, "_")
  .replace(/=+$/, "");

function createInMemoryFirestore() {
  const store = new Map();
  let autoId = 1;

  function getDocRef(col, id) {
    const key = `${col}/${id}`;
    return {
      id,
      _key: key,
      async get() {
        const exists = store.has(key);
        return {
          exists,
          id,
          data: () => (exists ? { ...store.get(key) } : undefined),
        };
      },
      async set(data, opts = {}) {
        if (opts && opts.merge && store.has(key)) {
          store.set(key, { ...store.get(key), ...data });
        } else {
          store.set(key, { ...data });
        }
      },
      async update(data) {
        if (!store.has(key)) throw new Error("NOT_FOUND");
        store.set(key, { ...store.get(key), ...data });
      },
    };
  }

  return {
    _store: store,
    collection(col) {
      return {
        doc(id) {
          return getDocRef(col, id || `auto_${autoId++}`);
        },
      };
    },
    async runTransaction(fn) {
      const tx = {
        get: (ref) => ref.get(),
        set: (ref, data, opts) => ref.set(data, opts),
        update: (ref, data) => ref.update(data),
      };
      return fn(tx);
    },
  };
}

test("Scenario 8a: Modified/unofficial APK rejected on missing tokens, tampered package, wrong cert, UNRECOGNIZED_APP, replay/expired timestamp, and debugger/Frida signals", async () => {
  const now = 1_750_000_000_000;
  const events = [];
  const recordEvent = async (ev) => events.push(ev);

  // 1. Missing both Play Integrity & App Check tokens -> HTTP 403
  const missingRes = await verifyAppIntegrity({
    req: { headers: {}, ip: "203.0.113.10" },
    uid: "attacker_1",
    action: "join_tournament",
    enforcementMode: "strict",
    allowedCertDigests: [VALID_CERT_HEX],
    recordEvent,
    nowMillis: now,
  });
  assert.equal(missingRes.ok, false);
  assert.equal(missingRes.status, 403);
  assert.equal(missingRes.code, "INTEGRITY_CHECK_FAILED");
  assert.equal(missingRes.reason, "MISSING_INTEGRITY_ATTESTATION");

  // 2. Repackaged APK with different package name -> rejected immediately
  const fakePkgRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": "com.mod.moinbattle.hack",
        "x-play-integrity-token": "tok_fake",
      },
      ip: "203.0.113.11",
    },
    uid: "attacker_2",
    action: "submit_withdrawal",
    enforcementMode: "strict",
    allowedCertDigests: [VALID_CERT_HEX],
    recordEvent,
    nowMillis: now,
  });
  assert.equal(fakePkgRes.ok, false);
  assert.equal(fakePkgRes.status, 403);
  assert.equal(fakePkgRes.reason, "CLIENT_PACKAGE_MISMATCH");

  // 3. Frida / hook / debugger signal -> rejected
  const hookRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-client-integrity-signals": "hook_detected,debugger",
        "x-play-integrity-token": "tok_hook",
      },
      ip: "203.0.113.12",
    },
    uid: "attacker_3",
    action: "submit_deposit",
    enforcementMode: "strict",
    recordEvent,
    nowMillis: now,
  });
  assert.equal(hookRes.ok, false);
  assert.equal(hookRes.status, 403);
  assert.equal(hookRes.reason, "CLIENT_TAMPER_SIGNAL_DETECTED");

  // 4. Play Integrity verdict UNRECOGNIZED_APP (re-signed modded APK) -> rejected
  const unrecRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-play-integrity-token": "tok_modded",
        "x-integrity-nonce": "nonce_abc123",
      },
      ip: "203.0.113.13",
    },
    uid: "attacker_4",
    action: "join_tournament",
    enforcementMode: "strict",
    allowedCertDigests: [VALID_CERT_HEX],
    decodePlayIntegrityToken: async () => ({
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "nonce_abc123",
        timestampMillis: String(now - 5000),
      },
      appIntegrity: {
        appRecognitionVerdict: "UNRECOGNIZED_VERSION",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: [VALID_CERT_B64URL],
      },
      deviceIntegrity: {
        deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"],
      },
    }),
    recordEvent,
    nowMillis: now,
  });
  assert.equal(unrecRes.ok, false);
  assert.equal(unrecRes.status, 403);
  assert.match(unrecRes.reason, /UNRECOGNIZED_APP/);

  // 5. Wrong signing certificate digest -> rejected
  const badCertVerdict = evaluatePlayIntegrityPayload(
    {
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "nonce_ok",
        timestampMillis: String(now - 1000),
      },
      appIntegrity: {
        appRecognitionVerdict: "PLAY_RECOGNIZED",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: ["0000000000000000000000000000000000000000000000000000000000000000"],
      },
      deviceIntegrity: {
        deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"],
      },
    },
    {
      expectedPackageName: DEFAULT_PACKAGE_NAME,
      expectedNonce: "nonce_ok",
      allowedCertDigests: [VALID_CERT_HEX],
      nowMillis: now,
    }
  );
  assert.equal(badCertVerdict.ok, false);
  assert.equal(badCertVerdict.reason, "CERTIFICATE_DIGEST_MISMATCH");

  // 6. Expired token (>5 minutes replay) -> rejected
  const expiredVerdict = evaluatePlayIntegrityPayload(
    {
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "nonce_ok",
        timestampMillis: String(now - 10 * 60 * 1000),
      },
      appIntegrity: {
        appRecognitionVerdict: "PLAY_RECOGNIZED",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: [VALID_CERT_B64URL],
      },
      deviceIntegrity: {
        deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"],
      },
    },
    {
      expectedPackageName: DEFAULT_PACKAGE_NAME,
      expectedNonce: "nonce_ok",
      allowedCertDigests: [VALID_CERT_HEX],
      nowMillis: now,
    }
  );
  assert.equal(expiredVerdict.ok, false);
  assert.equal(expiredVerdict.reason, "INTEGRITY_TOKEN_EXPIRED");

  // 7. Mismatched nonce (cross-action replay) -> rejected
  const badNonceVerdict = evaluatePlayIntegrityPayload(
    {
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "different_nonce",
        timestampMillis: String(now - 1000),
      },
      appIntegrity: {
        appRecognitionVerdict: "PLAY_RECOGNIZED",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: [VALID_CERT_B64URL],
      },
      deviceIntegrity: {
        deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"],
      },
    },
    {
      expectedPackageName: DEFAULT_PACKAGE_NAME,
      expectedNonce: "expected_nonce",
      allowedCertDigests: [VALID_CERT_HEX],
      nowMillis: now,
    }
  );
  assert.equal(badNonceVerdict.ok, false);
  assert.equal(badNonceVerdict.reason, "NONCE_MISMATCH");

  // All 4 verifyAppIntegrity failures recorded security events
  assert.equal(events.length, 4);
  assert.equal(events[0].type, "INTEGRITY_VERIFICATION_FAILED");
});

test("Scenario 8b: Genuine Play-signed APK with matching cert, fresh nonce, and MEETS_DEVICE_INTEGRITY succeeds", async () => {
  const now = 1_750_000_000_000;
  assert.equal(normalizeCertDigest(VALID_CERT_B64URL), VALID_CERT_HEX);

  const res = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-app-signature-sha256": VALID_CERT_HEX,
        "x-play-integrity-token": "tok_genuine_official",
        "x-integrity-nonce": "nonce_fresh_789",
      },
      ip: "198.51.100.25",
    },
    uid: "legit_player_1",
    action: "join_tournament",
    enforcementMode: "strict",
    allowedCertDigests: [VALID_CERT_HEX],
    decodePlayIntegrityToken: async () => ({
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "nonce_fresh_789",
        timestampMillis: String(now - 3000),
      },
      appIntegrity: {
        appRecognitionVerdict: "PLAY_RECOGNIZED",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: [VALID_CERT_B64URL],
        versionCode: "15",
      },
      deviceIntegrity: {
        deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"],
      },
    }),
    nowMillis: now,
  });
  assert.equal(res.ok, true);
  assert.equal(res.playIntegrityVerified, true);
});

test("Scenario 8c: Adaptive integrity mode allows direct-APK join without Play Store token while still rejecting tamper signals & forged tokens", async () => {
  const now = 1_750_000_000_000;
  const events = [];
  const recordEvent = async (ev) => events.push(ev);

  // 1. Direct APK without Play Integrity/App Check token and zero tamper signals -> allowed with audit log
  const directApkRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
      },
      ip: "198.51.100.40",
    },
    uid: "legit_direct_apk_user",
    action: "join_tournament",
    enforcementMode: "adaptive",
    recordEvent,
    nowMillis: now,
  });
  assert.equal(directApkRes.ok, true);
  assert.equal(directApkRes.adaptiveFallback, true);
  assert.equal(events[0].type, "INTEGRITY_ATTESTATION_UNAVAILABLE");

  // 2. Tampered package or Frida hook STILL rejected in adaptive mode
  const tamperedRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": "com.fake.mod.apk",
      },
      ip: "198.51.100.41",
    },
    uid: "attacker_adaptive",
    action: "join_tournament",
    enforcementMode: "adaptive",
    recordEvent,
    nowMillis: now,
  });
  assert.equal(tamperedRes.ok, false);
  assert.equal(tamperedRes.status, 403);
  assert.equal(tamperedRes.reason, "CLIENT_PACKAGE_MISMATCH");

  // 3. Forged/invalid Play Integrity token STILL rejected in adaptive mode
  const forgedTokenRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-play-integrity-token": "forged_bad_token",
      },
      ip: "198.51.100.42",
    },
    uid: "attacker_forged_tok",
    action: "join_tournament",
    enforcementMode: "adaptive",
    decodePlayIntegrityToken: async () => {
      throw new Error("INVALID_TOKEN");
    },
    recordEvent,
    nowMillis: now,
  });
  assert.equal(forgedTokenRes.ok, false);
  assert.equal(forgedTokenRes.status, 403);
});

test("Scenario 8d: Adaptive integrity mode allows sideloaded/emulator verdicts, unconfigured Play Integrity API, and unregistered App Check while still rejecting nonce/cert tampering", async () => {
  const now = 1_750_000_000_000;
  const events = [];
  const recordEvent = async (ev) => events.push(ev);

  // 1. Sideloaded direct APK with matching package, nonce, cert & fresh timestamp (only UNRECOGNIZED_VERSION) -> allowed in adaptive mode
  const sideloadedRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-play-integrity-token": "tok_sideloaded_direct_apk",
        "x-integrity-nonce": "nonce_direct_1",
      },
      ip: "198.51.100.51",
    },
    uid: "legit_sideload_user",
    action: "join_tournament",
    enforcementMode: "adaptive",
    allowedCertDigests: [VALID_CERT_HEX],
    decodePlayIntegrityToken: async () => ({
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "nonce_direct_1",
        timestampMillis: String(now - 2000),
      },
      appIntegrity: {
        appRecognitionVerdict: "UNRECOGNIZED_VERSION",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: [VALID_CERT_B64URL],
      },
      deviceIntegrity: {
        deviceRecognitionVerdict: [],
      },
    }),
    recordEvent,
    nowMillis: now,
  });
  assert.equal(sideloadedRes.ok, true);
  assert.equal(sideloadedRes.adaptiveFallback, true);

  // 2. Unconfigured GCP Play Integrity API (API not enabled yet) -> allowed in adaptive mode with audit event
  const unconfiguredApiRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-play-integrity-token": "tok_api_disabled",
      },
      ip: "198.51.100.52",
    },
    uid: "legit_user_api_disabled",
    action: "join_tournament",
    enforcementMode: "adaptive",
    decodePlayIntegrityToken: async () => {
      throw new Error("Play Integrity API has not been used in project 764186884989 before or it is disabled.");
    },
    recordEvent,
    nowMillis: now,
  });
  assert.equal(unconfiguredApiRes.ok, true);
  assert.equal(unconfiguredApiRes.adaptiveFallback, true);

  // 3. Unregistered App Check debug token -> allowed in adaptive mode (rejected in strict mode)
  const debugAppCheckRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-firebase-appcheck": "unregistered_debug_token",
      },
      ip: "198.51.100.53",
    },
    uid: "legit_debug_user",
    action: "join_tournament",
    enforcementMode: "adaptive",
    verifyAppCheckToken: async () => {
      throw new Error("App Check token is invalid.");
    },
    recordEvent,
    nowMillis: now,
  });
  assert.equal(debugAppCheckRes.ok, true);
  assert.equal(debugAppCheckRes.adaptiveFallback, true);

  // 4. Nonce replay mismatch MUST STILL be strictly rejected even in adaptive mode
  const replayRes = await verifyAppIntegrity({
    req: {
      headers: {
        "x-app-package-name": DEFAULT_PACKAGE_NAME,
        "x-play-integrity-token": "tok_replayed",
        "x-integrity-nonce": "expected_fresh_nonce",
      },
      ip: "198.51.100.54",
    },
    uid: "attacker_replay",
    action: "join_tournament",
    enforcementMode: "adaptive",
    decodePlayIntegrityToken: async () => ({
      requestDetails: {
        requestPackageName: DEFAULT_PACKAGE_NAME,
        nonce: "stolen_old_nonce",
        timestampMillis: String(now - 2000),
      },
      appIntegrity: {
        appRecognitionVerdict: "UNRECOGNIZED_VERSION",
        packageName: DEFAULT_PACKAGE_NAME,
        certificateSha256Digest: [VALID_CERT_B64URL],
      },
      deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"] },
    }),
    recordEvent,
    nowMillis: now,
  });
  assert.equal(replayRes.ok, false);
  assert.equal(replayRes.status, 403);
  assert.equal(replayRes.reason, "NONCE_MISMATCH");
});

test("Dual UID+IP rate limiter enforces burst limits, progressive temporary lockout, and fail-closed financial mode", async () => {
  const db = createInMemoryFirestore();
  const req = { headers: { "x-forwarded-for": "198.51.100.77" } };
  const now = 1_750_000_000_000;

  // Max 2 requests in 60s window
  const r1 = await evaluateDualRateLimit({ db, req, scope: "deposit", maxRequests: 2, windowMs: 60000, uid: "u_spam", nowMillis: now });
  const r2 = await evaluateDualRateLimit({ db, req, scope: "deposit", maxRequests: 2, windowMs: 60000, uid: "u_spam", nowMillis: now + 100 });
  const r3 = await evaluateDualRateLimit({ db, req, scope: "deposit", maxRequests: 2, windowMs: 60000, uid: "u_spam", nowMillis: now + 200 });
  const r4 = await evaluateDualRateLimit({ db, req, scope: "deposit", maxRequests: 2, windowMs: 60000, uid: "u_spam", nowMillis: now + 300 });
  assert.equal(r1.allowed, true);
  assert.equal(r2.allowed, true);
  assert.equal(r3.allowed, false);
  assert.equal(r4.allowed, false);
  assert.equal(r4.locked, true); // 4 >= 2 * 2 -> progressive lockout engaged!

  // Locked user stays blocked even after original 60s window expires (within 15-min lockout)
  const duringLock = await evaluateDualRateLimit({
    db,
    req,
    scope: "deposit",
    maxRequests: 2,
    windowMs: 60000,
    uid: "u_spam",
    nowMillis: now + 120_000,
  });
  assert.equal(duringLock.allowed, false);
  assert.equal(duringLock.locked, true);

  // Fail-closed mode rejects when Firestore throws
  const brokenDb = {
    collection: () => ({ doc: () => ({}) }),
    runTransaction: async () => {
      throw new Error("FIRESTORE_TRANSIENT_ERROR");
    },
  };
  const failClosedRes = await evaluateDualRateLimit({
    db: brokenDb,
    req,
    scope: "withdraw",
    maxRequests: 5,
    windowMs: 60000,
    uid: "u1",
    failClosed: true,
  });
  assert.equal(failClosedRes.allowed, false);
});

test("validateSafeScreenshotUrl blocks SSRF, HTTP, javascript:, and external hosts while allowing Firebase Storage HTTPS", () => {
  assert.equal(validateSafeScreenshotUrl("").valid, false);
  assert.equal(validateSafeScreenshotUrl("javascript:alert(1)").valid, false);
  assert.equal(validateSafeScreenshotUrl("http://firebasestorage.googleapis.com/v0/b/moinbattle/o/x.png").valid, false);
  assert.equal(validateSafeScreenshotUrl("https://evil-attacker.com/fake.png").valid, false);
  assert.equal(validateSafeScreenshotUrl("https://169.254.169.254/latest/meta-data/").valid, false);
  assert.equal(
    validateSafeScreenshotUrl("https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/deposit_screenshots%2Fu1%2Fproof.png?alt=media").valid,
    true
  );
  assert.equal(validateSafeScreenshotUrl("data:image/png;base64,iVBORw0KGgo=").valid, true);
});

test("Security event and Admin audit loggers redact secret/token/password metadata fields and hash IPs", async () => {
  const db = createInMemoryFirestore();
  const secId = await recordSecurityEvent({
    db,
    type: "INTEGRITY_VERIFICATION_FAILED",
    severity: "HIGH",
    uid: "u_bad",
    ip: "203.0.113.99",
    action: "join_tournament",
    reason: "NONCE_MISMATCH",
    metadata: {
      safeInfo: "replayed",
      secretKey: "SHOULD_BE_STRIPPED",
      authToken: "SHOULD_BE_STRIPPED",
      password: "SHOULD_BE_STRIPPED",
    },
  });
  const secDoc = db._store.get(`security_events/${secId}`);
  assert.equal(secDoc.ipHash, sha256Hex("203.0.113.99").slice(0, 32));
  assert.equal(secDoc.metadata.safeInfo, "replayed");
  assert.equal(secDoc.metadata.secretKey, undefined);
  assert.equal(secDoc.metadata.authToken, undefined);
  assert.equal(secDoc.metadata.password, undefined);

  const auditId = await logAdminAuditEvent({
    db,
    adminUid: "admin_1",
    adminEmail: "allgaming95110@gmail.com",
    action: "APPROVE_DEPOSIT",
    targetCollection: "deposits",
    targetId: "dep_123",
    summary: "Approved deposit dep_123",
    metadata: { amount: 250, apiKey: "REDACTED" },
  });
  const auditDoc = db._store.get(`adminLogs/${auditId}`);
  assert.equal(auditDoc.action, "APPROVE_DEPOSIT");
  assert.equal(auditDoc.metadata.amount, 250);
  assert.equal(auditDoc.metadata.apiKey, undefined);

  assert.equal(timingSafeStringEqual("abc", "abc"), true);
  assert.equal(timingSafeStringEqual("abc", "abd"), false);
  assert.equal(timingSafeStringEqual("", ""), false);
});
