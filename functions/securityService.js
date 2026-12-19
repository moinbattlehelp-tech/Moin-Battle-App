"use strict";

const crypto = require("crypto");

const DEFAULT_PACKAGE_NAME = "moin.battle.app";
const MAX_INTEGRITY_TOKEN_AGE_MS = 5 * 60 * 1000; // 5 minutes anti-replay freshness window

function sha256Hex(value) {
  return crypto.createHash("sha256").update(String(value || ""), "utf8").digest("hex");
}

function timingSafeStringEqual(a, b) {
  const bufA = Buffer.from(String(a || ""), "utf8");
  const bufB = Buffer.from(String(b || ""), "utf8");
  if (bufA.length === 0 || bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function extractClientIp(req) {
  const headers = (req && req.headers) || {};
  const forwarded = String(headers["x-forwarded-for"] || headers["X-Forwarded-For"] || "")
    .split(",")[0]
    .trim();
  return forwarded || String((req && (req.ip || req.socket?.remoteAddress)) || "unknown");
}

function getHeader(req, name) {
  if (!req || !req.headers) return "";
  const lower = name.toLowerCase();
  for (const [k, v] of Object.entries(req.headers)) {
    if (k.toLowerCase() === lower) {
      return Array.isArray(v) ? String(v[0] || "").trim() : String(v || "").trim();
    }
  }
  return "";
}

/**
 * Validates that a deposit screenshot URL is a safe HTTPS URL pointing to Firebase Storage
 * (or legacy inline image data URL under size cap) and rejects SSRF / javascript: / HTTP URLs.
 */
function validateSafeScreenshotUrl(rawUrl) {
  const url = String(rawUrl || "").trim();
  if (!url) return { valid: false, message: "Payment screenshot is required." };
  if (url.length > 250000) {
    return { valid: false, message: "Payment screenshot payload exceeds maximum allowed size." };
  }
  if (/^data:image\/(png|jpeg|jpg|webp);base64,[A-Za-z0-9+/=]+$/i.test(url)) {
    return { valid: true, url };
  }
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== "https:") {
      return { valid: false, message: "Only HTTPS screenshot URLs are accepted." };
    }
    const host = parsed.hostname.toLowerCase();
    const allowedHosts = [
      "firebasestorage.googleapis.com",
      "storage.googleapis.com",
      "moinbattle.firebasestorage.app",
    ];
    if (!allowedHosts.includes(host)) {
      return { valid: false, message: "Screenshot URL must be hosted on Moin Battle Firebase Storage." };
    }
    return { valid: true, url };
  } catch (_) {
    return { valid: false, message: "Invalid screenshot URL format." };
  }
}

/**
 * Validates a decoded Google Play Integrity API payload against package name,
 * cryptographic nonce, freshness window, app recognition verdict, signing cert
 * allowlist, and device recognition verdict.
 */
function evaluatePlayIntegrityPayload(payload, options = {}) {
  const expectedPackage = String(options.expectedPackageName || DEFAULT_PACKAGE_NAME).trim();
  const expectedNonce = String(options.expectedNonce || "").trim();
  const allowedCertDigests = Array.isArray(options.allowedCertDigests)
    ? options.allowedCertDigests.map((d) => String(d || "").trim().toUpperCase()).filter(Boolean)
    : [];
  const nowMillis = typeof options.nowMillis === "number" ? options.nowMillis : Date.now();
  const allowBasicDeviceIntegrity = options.allowBasicDeviceIntegrity === true;

  if (!payload || typeof payload !== "object") {
    return { ok: false, reason: "EMPTY_INTEGRITY_PAYLOAD" };
  }

  const reqDetails = payload.requestDetails || {};
  const appIntegrity = payload.appIntegrity || {};
  const deviceIntegrity = payload.deviceIntegrity || {};

  if (String(reqDetails.requestPackageName || "").trim() !== expectedPackage) {
    return { ok: false, reason: "PACKAGE_NAME_MISMATCH" };
  }

  if (expectedNonce && !timingSafeStringEqual(reqDetails.nonce || "", expectedNonce)) {
    return { ok: false, reason: "NONCE_MISMATCH" };
  }

  const tsMillis = Number(reqDetails.timestampMillis || 0);
  if (!Number.isFinite(tsMillis) || tsMillis <= 0 || Math.abs(nowMillis - tsMillis) > MAX_INTEGRITY_TOKEN_AGE_MS) {
    return { ok: false, reason: "INTEGRITY_TOKEN_EXPIRED" };
  }

  const appVerdict = String(appIntegrity.appRecognitionVerdict || "").trim().toUpperCase();
  if (appVerdict !== "PLAY_RECOGNIZED") {
    return { ok: false, reason: `UNRECOGNIZED_APP_${appVerdict || "UNKNOWN"}` };
  }

  if (String(appIntegrity.packageName || "").trim() !== expectedPackage) {
    return { ok: false, reason: "APP_INTEGRITY_PACKAGE_MISMATCH" };
  }

  if (allowedCertDigests.length > 0) {
    const tokenDigests = Array.isArray(appIntegrity.certificateSha256Digest)
      ? appIntegrity.certificateSha256Digest.map((d) => normalizeCertDigest(d))
      : [];
    const matched = tokenDigests.some((d) => allowedCertDigests.includes(d));
    if (!matched) {
      return { ok: false, reason: "CERTIFICATE_DIGEST_MISMATCH" };
    }
  }

  const deviceVerdicts = Array.isArray(deviceIntegrity.deviceRecognitionVerdict)
    ? deviceIntegrity.deviceRecognitionVerdict.map((v) => String(v || "").trim().toUpperCase())
    : [];
  const acceptedVerdicts = allowBasicDeviceIntegrity
    ? ["MEETS_STRONG_INTEGRITY", "MEETS_DEVICE_INTEGRITY", "MEETS_BASIC_INTEGRITY"]
    : ["MEETS_STRONG_INTEGRITY", "MEETS_DEVICE_INTEGRITY"];
  const meetsDevice = deviceVerdicts.some((v) => acceptedVerdicts.includes(v));
  if (!meetsDevice) {
    return { ok: false, reason: "DEVICE_INTEGRITY_FAILED" };
  }

  return {
    ok: true,
    appVerdict,
    deviceVerdicts,
    versionCode: appIntegrity.versionCode || null,
  };
}

/**
 * Play Integrity returns certificateSha256Digest in base64url; convert base64url or hex
 * to canonical uppercase SHA-256 hex for comparison against ALLOWED_APP_CERT_SHA256.
 */
function normalizeCertDigest(raw) {
  const clean = String(raw || "").trim();
  if (!clean) return "";
  const hexCandidate = clean.replace(/:/g, "").toUpperCase();
  if (/^[0-9A-F]{64}$/.test(hexCandidate)) {
    return hexCandidate;
  }
  try {
    const stdBase64 = clean.replace(/-/g, "+").replace(/_/g, "/");
    const buf = Buffer.from(stdBase64, "base64");
    if (buf.length === 32) {
      return buf.toString("hex").toUpperCase();
    }
  } catch (_) {}
  return hexCandidate;
}

/**
 * Decodes a Google Play Integrity token server-side via Google Play Integrity API
 * using the Cloud Function's Google Application Default Credentials (no static API key).
 */
async function decodePlayIntegrityTokenViaGoogleApi({
  integrityToken,
  packageName = DEFAULT_PACKAGE_NAME,
  getAccessToken,
  fetchImpl = global.fetch,
}) {
  if (!integrityToken || typeof integrityToken !== "string") {
    throw new Error("Missing Play Integrity token.");
  }
  if (typeof fetchImpl !== "function") {
    throw new Error("Global fetch unavailable for Play Integrity verification.");
  }
  const accessToken = await getAccessToken();
  if (!accessToken) {
    throw new Error("Unable to acquire Google Cloud access token for Play Integrity API.");
  }
  const endpoint = `https://playintegrity.googleapis.com/v1/${encodeURIComponent(packageName)}:decodeIntegrityToken`;
  const resp = await fetchImpl(endpoint, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ integrity_token: integrityToken }),
  });
  const text = await resp.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch (_) {}
  if (!resp.ok || !json || !json.tokenPayloadExternal) {
    const err = new Error(json?.error?.message || `Play Integrity API rejected token (HTTP ${resp.status}).`);
    err.code = "PLAY_INTEGRITY_DECODE_FAILED";
    throw err;
  }
  return json.tokenPayloadExternal;
}

/**
 * Authoritative server-side App Integrity verifier.
 * Never trusts client-side tamper signals alone; validates cryptographic Play Integrity
 * and/or Firebase App Check tokens and rejects modified/repackaged APKs.
 */
async function verifyAppIntegrity({
  req,
  uid = "",
  action = "privileged_action",
  enforcementMode = process.env.INTEGRITY_ENFORCEMENT_MODE || "strict",
  expectedPackageName = process.env.PLAY_INTEGRITY_PACKAGE_NAME || DEFAULT_PACKAGE_NAME,
  allowedCertDigests = parseCertAllowlist(process.env.ALLOWED_APP_CERT_SHA256 || ""),
  verifyAppCheckToken,
  decodePlayIntegrityToken,
  recordEvent,
  nowMillis = Date.now(),
}) {
  const mode = String(enforcementMode || "strict").trim().toLowerCase();
  const playIntegrityToken = getHeader(req, "X-Play-Integrity-Token");
  const appCheckToken = getHeader(req, "X-Firebase-AppCheck");
  const expectedNonce = getHeader(req, "X-Integrity-Nonce");
  const clientPackage = getHeader(req, "X-App-Package-Name");
  const clientCert = normalizeCertDigest(getHeader(req, "X-App-Signature-Sha256"));
  const clientSignals = getHeader(req, "X-Client-Integrity-Signals");
  const ip = extractClientIp(req);

  const fail = async (reason, detail = "") => {
    if (typeof recordEvent === "function") {
      try {
        await recordEvent({
          type: "INTEGRITY_VERIFICATION_FAILED",
          severity: "HIGH",
          uid,
          ip,
          action,
          reason,
          metadata: {
            detail,
            clientPackage,
            clientSignals,
            hasPlayToken: Boolean(playIntegrityToken),
            hasAppCheckToken: Boolean(appCheckToken),
          },
        });
      } catch (_) {}
    }
    if (mode === "log_only" || mode === "monitor") {
      return { ok: true, monitored: true, reason };
    }
    return {
      ok: false,
      status: 403,
      code: "INTEGRITY_CHECK_FAILED",
      reason,
      message: "App integrity verification failed. Please install the official Moin Battle app from Google Play.",
    };
  };

  // Reject explicit client package spoofing or active tamper flags immediately
  if (clientPackage && clientPackage !== expectedPackageName) {
    return fail("CLIENT_PACKAGE_MISMATCH", clientPackage);
  }
  if (clientSignals && /(pkg_mismatch|hook_detected|debugger)/i.test(clientSignals)) {
    return fail("CLIENT_TAMPER_SIGNAL_DETECTED", clientSignals);
  }
  if (allowedCertDigests.length > 0 && clientCert && !allowedCertDigests.includes(clientCert)) {
    return fail("CLIENT_CERT_NOT_ALLOWED", clientCert.slice(0, 12));
  }

  let playIntegrityVerified = false;
  let appCheckVerified = false;
  let adaptiveFallbackReason = "";

  const recordAdaptiveUnavailable = async (reason, detail = "") => {
    if (typeof recordEvent === "function") {
      try {
        await recordEvent({
          type: "INTEGRITY_ATTESTATION_UNAVAILABLE",
          severity: "LOW",
          uid,
          ip,
          action,
          reason,
          metadata: {
            detail,
            clientPackage,
            hasPlayToken: Boolean(playIntegrityToken),
            hasAppCheckToken: Boolean(appCheckToken),
          },
        });
      } catch (_) {}
    }
  };

  if (playIntegrityToken && typeof decodePlayIntegrityToken === "function") {
    try {
      const payload = await decodePlayIntegrityToken(playIntegrityToken);
      const verdict = evaluatePlayIntegrityPayload(payload, {
        expectedPackageName,
        expectedNonce,
        allowedCertDigests,
        nowMillis,
      });
      if (!verdict.ok) {
        const isHardTamperVerdict = [
          "EMPTY_INTEGRITY_PAYLOAD",
          "PACKAGE_NAME_MISMATCH",
          "APP_INTEGRITY_PACKAGE_MISMATCH",
          "NONCE_MISMATCH",
          "INTEGRITY_TOKEN_EXPIRED",
          "CERTIFICATE_DIGEST_MISMATCH",
        ].includes(verdict.reason);
        if (mode === "adaptive" && !isHardTamperVerdict) {
          adaptiveFallbackReason = verdict.reason;
        } else {
          return fail(verdict.reason, "play_integrity_verdict_rejected");
        }
      } else {
        playIntegrityVerified = true;
      }
    } catch (err) {
      const errMsg = err && err.message ? String(err.message) : "decode_error";
      const isApiConfigUnavailable =
        /(has not been used|not enabled|not linked|permission_denied|access token|api disabled|unavailable)/i.test(errMsg);
      if (mode === "adaptive" && isApiConfigUnavailable) {
        adaptiveFallbackReason = "PLAY_INTEGRITY_API_UNCONFIGURED";
      } else {
        return fail("PLAY_INTEGRITY_DECODE_ERROR", errMsg);
      }
    }
  }

  if (appCheckToken && typeof verifyAppCheckToken === "function") {
    try {
      await verifyAppCheckToken(appCheckToken);
      appCheckVerified = true;
    } catch (err) {
      const errMsg = err && err.message ? String(err.message) : "invalid_app_check";
      if (mode === "adaptive" && !playIntegrityVerified) {
        adaptiveFallbackReason = adaptiveFallbackReason || "APP_CHECK_UNCONFIGURED_ADAPTIVE";
      } else if (!playIntegrityVerified) {
        return fail("APP_CHECK_TOKEN_INVALID", errMsg);
      }
    }
  }

  if (!playIntegrityVerified && !appCheckVerified) {
    if (mode === "adaptive") {
      const reason = adaptiveFallbackReason || "MISSING_INTEGRITY_ATTESTATION_ADAPTIVE";
      await recordAdaptiveUnavailable(reason, "adaptive_integrity_fallback");
      return {
        ok: true,
        playIntegrityVerified: false,
        appCheckVerified: false,
        adaptiveFallback: true,
        reason,
      };
    }
    return fail("MISSING_INTEGRITY_ATTESTATION", "Neither valid Play Integrity nor Firebase App Check token provided");
  }

  return {
    ok: true,
    playIntegrityVerified,
    appCheckVerified,
  };
}

function parseCertAllowlist(raw) {
  return String(raw || "")
    .split(",")
    .map((item) => normalizeCertDigest(item))
    .filter(Boolean);
}

/**
 * Dual-key (UID + IP) rate limiter with progressive lockout support and configurable fail-closed behavior.
 */
async function evaluateDualRateLimit({
  db,
  req,
  scope,
  maxRequests,
  windowMs,
  uid = "",
  failClosed = false,
  lockoutThresholdMultiplier = 2,
  lockoutDurationMs = 15 * 60 * 1000,
  nowMillis = Date.now(),
  serverTimestampValue = null,
}) {
  const ip = extractClientIp(req);
  const keys = [];
  if (uid) keys.push(`uid_${uid}`);
  keys.push(`ip_${sha256Hex(ip).slice(0, 24)}`);

  try {
    for (const subject of keys) {
      const docId = `${scope}_${subject}`.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 120);
      const ref = db.collection("rate_limits").doc(docId);

      const outcome = await db.runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        const data = snap.exists ? snap.data() || {} : {};
        const lockedUntilMs = Number(data.lockedUntilMs || 0);
        if (lockedUntilMs > nowMillis) {
          const retryAfterSec = Math.max(1, Math.ceil((lockedUntilMs - nowMillis) / 1000));
          return {
            allowed: false,
            locked: true,
            retryAfterSec,
            message: `Suspicious request rate detected. Temporarily locked for ${retryAfterSec}s.`,
          };
        }

        const windowStart = Number(data.windowStartMs || 0);
        const currentCount = Number(data.count || 0);
        if (!snap.exists || nowMillis - windowStart >= windowMs) {
          tx.set(ref, {
            scope,
            count: 1,
            windowStartMs: nowMillis,
            lockedUntilMs: 0,
            updatedAt: serverTimestampValue || nowMillis,
          });
          return { allowed: true };
        }

        const nextCount = currentCount + 1;
        if (currentCount >= maxRequests) {
          const shouldLock = nextCount >= maxRequests * lockoutThresholdMultiplier;
          const nextLockUntil = shouldLock ? nowMillis + lockoutDurationMs : 0;
          tx.set(
            ref,
            {
              scope,
              count: nextCount,
              windowStartMs: windowStart,
              lockedUntilMs: nextLockUntil,
              updatedAt: serverTimestampValue || nowMillis,
            },
            { merge: true }
          );
          const retryAfterSec = Math.max(
            1,
            Math.ceil(((shouldLock ? nextLockUntil : windowStart + windowMs) - nowMillis) / 1000)
          );
          return {
            allowed: false,
            locked: shouldLock,
            retryAfterSec,
            message: `Too many requests. Please wait ${retryAfterSec}s and try again.`,
          };
        }

        tx.update(ref, {
          count: nextCount,
          updatedAt: serverTimestampValue || nowMillis,
        });
        return { allowed: true };
      });

      if (!outcome.allowed) {
        return outcome;
      }
    }
    return { allowed: true };
  } catch (err) {
    if (failClosed) {
      return {
        allowed: false,
        retryAfterSec: 15,
        message: "Security rate limiter temporarily unavailable. Please retry in a few seconds.",
      };
    }
    return { allowed: true };
  }
}

async function recordSecurityEvent({
  db,
  type,
  severity = "MEDIUM",
  uid = "",
  ip = "",
  action = "",
  reason = "",
  metadata = {},
  serverTimestampValue = null,
}) {
  if (!db) return null;
  const docRef = db.collection("security_events").doc();
  const payload = {
    eventId: docRef.id,
    type: String(type || "SECURITY_ALERT").slice(0, 80),
    severity: String(severity || "MEDIUM").toUpperCase(),
    uid: String(uid || "").slice(0, 128),
    ipHash: ip ? sha256Hex(ip).slice(0, 32) : "",
    action: String(action || "").slice(0, 80),
    reason: String(reason || "").slice(0, 160),
    metadata: sanitizeMetadata(metadata),
    createdAt: serverTimestampValue || Date.now(),
  };
  await docRef.set(payload);
  return docRef.id;
}

async function logAdminAuditEvent({
  db,
  adminUid,
  adminEmail = "",
  action,
  targetCollection = "",
  targetId = "",
  summary = "",
  metadata = {},
  serverTimestampValue = null,
}) {
  if (!db) return null;
  const docRef = db.collection("adminLogs").doc();
  const payload = {
    logId: docRef.id,
    adminUid: String(adminUid || ""),
    adminEmail: String(adminEmail || ""),
    action: String(action || "ADMIN_ACTION").slice(0, 100),
    targetCollection: String(targetCollection || "").slice(0, 64),
    targetId: String(targetId || "").slice(0, 128),
    summary: String(summary || "").slice(0, 240),
    metadata: sanitizeMetadata(metadata),
    createdAt: serverTimestampValue || Date.now(),
  };
  await docRef.set(payload);
  return docRef.id;
}

function sanitizeMetadata(meta) {
  if (!meta || typeof meta !== "object" || Array.isArray(meta)) return {};
  const blocked = /secret|token|password|key|authorization|cookie/i;
  const out = {};
  for (const [k, v] of Object.entries(meta)) {
    if (blocked.test(k)) continue;
    if (typeof v === "string") out[k] = v.slice(0, 200);
    else if (typeof v === "number" || typeof v === "boolean") out[k] = v;
  }
  return out;
}

module.exports = {
  DEFAULT_PACKAGE_NAME,
  MAX_INTEGRITY_TOKEN_AGE_MS,
  sha256Hex,
  timingSafeStringEqual,
  extractClientIp,
  getHeader,
  validateSafeScreenshotUrl,
  normalizeCertDigest,
  parseCertAllowlist,
  evaluatePlayIntegrityPayload,
  decodePlayIntegrityTokenViaGoogleApi,
  verifyAppIntegrity,
  evaluateDualRateLimit,
  recordSecurityEvent,
  logAdminAuditEvent,
};
