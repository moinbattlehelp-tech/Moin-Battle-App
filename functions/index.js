"use strict";

const admin = require("firebase-admin");
const { onRequest } = require("firebase-functions/v2/https");
const { onSchedule } = require("firebase-functions/v2/scheduler");
const {
  executeSecureMatchJoin,
} = require("./matchJoinService");
const {
  normalizeReferralCode,
  normalizeSupportStatus,
  isAdminUserData,
  isAdminTokenClaims,
  isBlockedUserData,
  extractBlockDetails,
  assertActiveUnblockedAccount,
  buildBlockUserPatch,
  buildUnblockUserPatch,
  computeMatchEarnings,
  computeIdempotentWalletDelta,
  aggregateCumulativeLeaderboard,
  evaluateReferralValidation,
  assertRealAccountForFinancialAction,
  evaluateSupportTicketMessage,
  evaluateSupportTicketStatusTransition,
  evaluateWithdrawalApprovalDecision,
} = require("./productionService");
const {
  sha256Hex,
  extractClientIp,
  validateSafeScreenshotUrl,
  decodePlayIntegrityTokenViaGoogleApi,
  verifyAppIntegrity,
  evaluateDualRateLimit,
  recordSecurityEvent,
  logAdminAuditEvent,
} = require("./securityService");
const {
  executeSearchPlayerByFfUid,
  executeSendMatchSlotInvite,
  executeAcceptMatchSlotInvite,
  executeRejectMatchSlotInvite,
  executeExpireStaleSlotInvites,
} = require("./slotInviteService");

if (!admin.apps.length) {
  admin.initializeApp();
}

const REGION = "asia-south1";

async function getGoogleCloudAccessToken() {
  const credential = admin.app().options.credential;
  if (credential && typeof credential.getAccessToken === "function") {
    const tokenObj = await credential.getAccessToken();
    return tokenObj && tokenObj.access_token ? tokenObj.access_token : "";
  }
  return "";
}

async function enforceAppIntegrity(req, uid, action) {
  const db = admin.firestore();
  const configuredMode = String(process.env.INTEGRITY_ENFORCEMENT_MODE || "").trim().toLowerCase();
  const effectiveMode = configuredMode || (action === "join_tournament" ? "adaptive" : "strict");
  return verifyAppIntegrity({
    req,
    uid,
    action,
    enforcementMode: effectiveMode,
    verifyAppCheckToken: async (token) => admin.appCheck().verifyToken(token),
    decodePlayIntegrityToken: async (integrityToken) =>
      decodePlayIntegrityTokenViaGoogleApi({
        integrityToken,
        packageName: process.env.PLAY_INTEGRITY_PACKAGE_NAME || "moin.battle.app",
        getAccessToken: getGoogleCloudAccessToken,
      }),
    recordEvent: async (evt) =>
      recordSecurityEvent({
        db,
        ...evt,
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
      }),
  });
}

async function writeAdminLog(adminCaller, action, targetCollection, targetId, summary, metadata = {}) {
  try {
    await logAdminAuditEvent({
      db: admin.firestore(),
      adminUid: adminCaller.uid,
      adminEmail: adminCaller.email || "",
      action,
      targetCollection,
      targetId,
      summary,
      metadata,
      serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
    });
  } catch (err) {
    console.warn("[MOIN_ADMIN_AUDIT] non-fatal log error:", err && err.message ? err.message : err);
  }
}

// ---------------------------------------------------------------------------
// DPDP Privacy & Data Control — Server-Side Admin Workflow
// ---------------------------------------------------------------------------
const PERMITTED_CORRECTION_FIELDS = new Set([
  "ffName",
  "ffUid",
  "fullName",
  "mobileNumber",
]);

async function verifyAuthenticatedCaller(req) {
  const authHeader = typeof req.headers.authorization === "string" ? req.headers.authorization : "";
  const idToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
  if (!idToken) {
    return { ok: false, status: 401, code: "UNAUTHENTICATED", message: "Missing authorization token." };
  }
  try {
    const decoded = await admin.auth().verifyIdToken(idToken, true);
    return {
      ok: true,
      uid: decoded.uid,
      email: (decoded.email || "").trim().toLowerCase(),
      decoded,
    };
  } catch (err) {
    const isRevoked = err && (err.code === "auth/id-token-revoked" || err.code === "auth/user-disabled");
    return {
      ok: false,
      status: 401,
      code: isRevoked ? "SESSION_REVOKED" : "INVALID_TOKEN",
      message: isRevoked ? "Your session has expired or been revoked. Please sign in again." : "Invalid authentication token.",
    };
  }
}

async function verifyActiveUnblockedCaller(req) {
  const authRes = await verifyAuthenticatedCaller(req);
  if (!authRes.ok) return authRes;
  const db = admin.firestore();
  const userSnap = await db.collection("users").doc(authRes.uid).get();
  const userData = userSnap.exists ? userSnap.data() : {};
  const statusCheck = assertActiveUnblockedAccount(userData);
  if (!statusCheck.allowed) {
    return {
      ok: false,
      status: statusCheck.status,
      code: statusCheck.code,
      message: statusCheck.message,
      blockReason: statusCheck.blockReason || "",
      supportEmail: statusCheck.supportEmail || "moinbattlehelp@gmail.com",
    };
  }
  return {
    ...authRes,
    userData,
  };
}

function isActiveAdminRecord(snap) {
  if (!snap || !snap.exists) return false;
  const d = snap.data() || {};
  if (d.active === false || d.isActive === false || d.disabled === true) return false;
  return !isBlockedUserData(d);
}

async function verifyAdminCaller(req) {
  const authRes = await verifyAuthenticatedCaller(req);
  if (!authRes.ok) return authRes;
  const { uid, email, decoded } = authRes;
  const db = admin.firestore();

  const lookups = [
    db.collection("admins").doc(uid).get(),
    db.collection("adminUsers").doc(uid).get(),
    db.collection("admin_users").doc(uid).get(),
    db.collection("users").doc(uid).get(),
  ];
  if (email && decoded && decoded.email_verified === true) {
    lookups.push(db.collection("admins").doc(email).get());
    lookups.push(db.collection("adminUsers").doc(email).get());
  }

  const [adminDoc, adminUserDoc, adminUsersSnakeDoc, userDoc, adminEmailDoc, adminUserEmailDoc] = await Promise.all(lookups);
  const userData = userDoc.exists ? userDoc.data() : {};
  if (isBlockedUserData(userData)) {
    return {
      ok: false,
      status: 403,
      code: "ACCOUNT_BLOCKED",
      message: "Your account has been blocked by Admin.",
      supportEmail: "moinbattlehelp@gmail.com",
    };
  }
  if (isAdminTokenClaims(decoded)) {
    return { ok: true, uid, email };
  }
  if (
    isActiveAdminRecord(adminDoc) ||
    isActiveAdminRecord(adminUserDoc) ||
    isActiveAdminRecord(adminUsersSnakeDoc) ||
    isActiveAdminRecord(adminEmailDoc) ||
    isActiveAdminRecord(adminUserEmailDoc)
  ) {
    return { ok: true, uid, email };
  }
  if (userDoc.exists && isAdminUserData(userData)) {
    return { ok: true, uid, email };
  }
  return { ok: false, status: 403, code: "FORBIDDEN", message: "Admin authorization required." };
}

/**
 * Admin-authenticated server workflow to process DPDP dataRequests/{requestId}:
 * - ACCESS: marks verified data access export request completed
 * - CORRECTION: validates requestedField against permitted profile fields only and updates users/{uid}
 * - DELETION: disables Firebase Auth account, revokes refresh tokens, deactivates FCM tokens,
 *             anonymizes personal profile fields on users/{uid}, and preserves financial/audit records.
 */
exports.processPrivacyDataRequest = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    if (!req.body || typeof req.body !== "object" || Array.isArray(req.body)) {
      res.status(400).json({ success: false, message: "Invalid JSON request body." });
      return;
    }

    try {
      const caller = await verifyAdminCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, message: caller.message });
        return;
      }

      const requestId = typeof req.body.requestId === "string" ? req.body.requestId.trim() : "";
      const action = typeof req.body.action === "string" ? req.body.action.trim().toUpperCase() : "";
      const adminNotes = typeof req.body.adminNotes === "string" ? req.body.adminNotes.trim().slice(0, 500) : "";

      if (!requestId || !["PROCESSING", "COMPLETE", "REJECT"].includes(action)) {
        res.status(400).json({
          success: false,
          message: "Provide valid requestId and action (PROCESSING, COMPLETE, or REJECT).",
        });
        return;
      }

      const db = admin.firestore();
      const reqRef = db.collection("dataRequests").doc(requestId);
      const reqSnap = await reqRef.get();
      if (!reqSnap.exists) {
        res.status(404).json({ success: false, message: "Data request not found." });
        return;
      }

      const data = reqSnap.data() || {};
      const targetUid = typeof data.userId === "string" ? data.userId.trim() : "";
      const reqType = typeof data.type === "string" ? data.type.trim().toUpperCase() : "";
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      if (!targetUid) {
        res.status(400).json({ success: false, message: "Invalid target user on data request." });
        return;
      }

      if (action === "PROCESSING") {
        await reqRef.update({
          status: "PROCESSING",
          processedBy: caller.uid,
          adminNotes,
          updatedAt: nowTs,
        });
        await writeAdminLog(caller, "PRIVACY_REQUEST_PROCESSING", "dataRequests", requestId, `Marked data request ${requestId} PROCESSING`, { targetUid, reqType });
        res.status(200).json({ success: true, status: "PROCESSING", requestId });
        return;
      }

      if (action === "REJECT") {
        await reqRef.update({
          status: "REJECTED",
          processedBy: caller.uid,
          completedAt: nowTs,
          adminNotes,
          updatedAt: nowTs,
        });
        await writeAdminLog(caller, "PRIVACY_REQUEST_REJECTED", "dataRequests", requestId, `Rejected data request ${requestId}`, { targetUid, reqType });
        res.status(200).json({ success: true, status: "REJECTED", requestId });
        return;
      }

      // action === "COMPLETE"
      if (reqType === "CORRECTION") {
        const field = typeof data.requestedField === "string" ? data.requestedField.trim() : "";
        const value = typeof data.requestedValue === "string" ? data.requestedValue.trim() : "";
        if (!PERMITTED_CORRECTION_FIELDS.has(field) || !value) {
          res.status(400).json({
            success: false,
            message: "Correction request targets a protected or invalid field.",
          });
          return;
        }
        const userPatch = { [field]: value, updatedAt: nowTs };
        if (field === "ffName") {
          userPatch.freeFireName = value;
        }
        await db.collection("users").doc(targetUid).set(userPatch, { merge: true });
      } else if (reqType === "DELETION") {
        // 1. Anonymize personal profile identifiers while retaining financial/audit records
        await db.collection("users").doc(targetUid).set(
          {
            accountStatus: "deleted",
            isDeleted: true,
            deletedAt: nowTs,
            fullName: "Deleted User",
            ffName: "Deleted Player",
            freeFireName: "Deleted Player",
            mobileNumber: "",
            avatarUrl: "",
            fcmToken: "",
            updatedAt: nowTs,
          },
          { merge: true }
        );

        // 2. Deactivate user FCM device tokens
        const tokensSnap = await db.collection("users").doc(targetUid).collection("fcmTokens").get();
        if (!tokensSnap.empty) {
          const tokenBatch = db.batch();
          tokensSnap.docs.forEach((doc) => {
            tokenBatch.set(doc.ref, { active: false, updatedAt: nowTs }, { merge: true });
          });
          await tokenBatch.commit();
        }

        // 3. Disable Firebase Auth account and revoke active refresh tokens
        try {
          await admin.auth().updateUser(targetUid, { disabled: true });
          await admin.auth().revokeRefreshTokens(targetUid);
        } catch (authErr) {
          if (!authErr || authErr.code !== "auth/user-not-found") {
            throw authErr;
          }
        }
      }

      await reqRef.update({
        status: "COMPLETED",
        processedBy: caller.uid,
        completedAt: nowTs,
        adminNotes,
        updatedAt: nowTs,
      });
      await writeAdminLog(caller, "PRIVACY_REQUEST_COMPLETED", "dataRequests", requestId, `Completed ${reqType} data request ${requestId}`, { targetUid, reqType });

      res.status(200).json({ success: true, status: "COMPLETED", requestId, type: reqType });
    } catch (err) {
      console.error("[MOIN_PRIVACY_BACKEND]", err && err.message ? err.message : err);
      res.status(500).json({
        success: false,
        message: "Unable to process privacy data request right now.",
      });
    }
  }
);

// (Legacy JaduPe webhook removed — Manual UPI only)

// ---------------------------------------------------------------------------
// Trusted Referral Validation (Case-Insensitive, Anti Self-Referral)
// ---------------------------------------------------------------------------
exports.validateReferralCode = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    if (!req.body || typeof req.body !== "object" || Array.isArray(req.body)) {
      res.status(400).json({ success: false, message: "Invalid JSON request body." });
      return;
    }

    try {
      const rawCode = typeof req.body.referralCode === "string" ? req.body.referralCode : "";
      const cleanCode = normalizeReferralCode(rawCode);
      const db = admin.firestore();

      let callerUid = "";
      let callerAlreadyReferredBy = "";
      const authHeader = typeof req.headers.authorization === "string" ? req.headers.authorization : "";
      if (authHeader.startsWith("Bearer ")) {
        try {
          const decoded = await admin.auth().verifyIdToken(authHeader.slice(7).trim(), false);
          callerUid = decoded.uid;
          const callerSnap = await db.collection("users").doc(callerUid).get();
          if (callerSnap.exists) {
            const callerData = callerSnap.data() || {};
            const callerCheck = assertActiveUnblockedAccount(callerData);
            if (!callerCheck.allowed) {
              res.status(callerCheck.status).json({
                success: false,
                code: callerCheck.code,
                message: callerCheck.message,
                blockReason: callerCheck.blockReason || "",
                supportEmail: callerCheck.supportEmail || "moinbattlehelp@gmail.com",
              });
              return;
            }
            callerAlreadyReferredBy = callerData.referredBy || "";
          }
        } catch {
          // Unauthenticated pre-registration validation is allowed
        }
      }

      let referrerDoc = null;
      if (cleanCode.length >= 4) {
        const idxSnap = await db.collection("referral_codes").doc(cleanCode).get();
        if (idxSnap.exists) {
          const d = idxSnap.data() || {};
          const ownerSnap = d.referrerId ? await db.collection("users").doc(d.referrerId).get() : null;
          const ownerData = ownerSnap && ownerSnap.exists ? ownerSnap.data() : {};
          referrerDoc = {
            referrerId: d.referrerId || "",
            ownerName: d.ownerName || ownerData.ffName || ownerData.fullName || "Player",
            isBlocked: isBlockedUserData(ownerData),
            accountStatus: ownerData.accountStatus || "active",
            isTestUser: ownerData.isTestUser === true || ownerData.testUser === true,
            accountType: ownerData.accountType || "REAL",
            role: ownerData.role || "user",
            isDeleted: ownerData.isDeleted === true,
            referralDisabled: d.disabled === true || d.enabled === false || ownerData.referralDisabled === true,
          };
        } else {
          const trimmedRaw = rawCode.trim();
          const lowerRaw = cleanCode.toLowerCase();
          const searchPairs = [
            ["referralCode", cleanCode],
            ["referralCodeUpper", cleanCode],
            ["referralCode", trimmedRaw],
            ["referralCode", lowerRaw],
            ["referral_code", cleanCode],
            ["referCode", cleanCode],
          ];
          const seen = new Set();
          for (const [field, value] of searchPairs) {
            if (!value) continue;
            const key = `${field}:${value}`;
            if (seen.has(key)) continue;
            seen.add(key);
            const q = await db.collection("users").where(field, "==", value).limit(1).get();
            if (!q.empty) {
              const doc = q.docs[0];
              const d = doc.data() || {};
              referrerDoc = {
                referrerId: doc.id,
                ownerName: d.ffName || d.freeFireName || d.fullName || "Player",
                isBlocked: isBlockedUserData(d),
                accountStatus: d.accountStatus || "active",
                isTestUser: d.isTestUser === true || d.testUser === true,
                accountType: d.accountType || "REAL",
                role: d.role || "user",
                isDeleted: d.isDeleted === true,
                referralDisabled: d.referralDisabled === true,
              };
              // Backfill referral_codes index for faster future lookups
              await db.collection("referral_codes").doc(cleanCode).set(
                {
                  referralCode: cleanCode,
                  ownerName: referrerDoc.ownerName,
                  referrerId: doc.id,
                  updatedAt: admin.firestore.FieldValue.serverTimestamp(),
                },
                { merge: true }
              );
              break;
            }
          }
        }
      }

      const evaluation = evaluateReferralValidation({
        rawCode,
        callerUid,
        callerAlreadyReferredBy,
        referrerDoc,
      });
      res.status(evaluation.valid ? 200 : 400).json({
        success: evaluation.valid,
        ...evaluation,
      });
    } catch (err) {
      console.error("[MOIN_REFERRAL_VALIDATE]", err && err.message ? err.message : err);
      res.status(500).json({
        success: false,
        message: "Unable to validate referral code right now.",
      });
    }
  }
);

// ---------------------------------------------------------------------------
// Admin-Only Trusted Account Classification (REAL vs TEST User)
// ---------------------------------------------------------------------------
exports.setUserAccountType = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyAdminCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, message: caller.message });
        return;
      }
      const targetUid = typeof req.body?.userId === "string" ? req.body.userId.trim() : "";
      const rawType = typeof req.body?.accountType === "string" ? req.body.accountType.trim().toUpperCase() : "";
      if (!targetUid || !["REAL", "TEST"].includes(rawType)) {
        res.status(400).json({ success: false, message: "Provide valid userId and accountType (REAL or TEST)." });
        return;
      }
      const isTestUser = rawType === "TEST";
      const db = admin.firestore();
      await db.collection("users").doc(targetUid).set(
        {
          accountType: rawType,
          isTestUser,
          updatedBy: caller.uid,
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
      await writeAdminLog(caller, "SET_USER_ACCOUNT_TYPE", "users", targetUid, `Set accountType=${rawType} for ${targetUid}`, { accountType: rawType, isTestUser });
      res.status(200).json({ success: true, userId: targetUid, accountType: rawType, isTestUser });
    } catch (err) {
      console.error("[MOIN_SET_ACCOUNT_TYPE]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to update account classification." });
    }
  }
);

// ---------------------------------------------------------------------------
// Server-Protected Deposit & Withdrawal Request Submission (Blocks Test Users)
// ---------------------------------------------------------------------------
exports.submitDepositRequest = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({
          success: false,
          code: caller.code || "FORBIDDEN",
          message: caller.message,
          blockReason: caller.blockReason || "",
          supportEmail: caller.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }
      const integrity = await enforceAppIntegrity(req, caller.uid, "submit_deposit");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "submit_deposit", 10, 10 * 60 * 1000, caller.uid, true);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }
      const db = admin.firestore();
      const userData = caller.userData || {};
      const guard = assertRealAccountForFinancialAction(userData, "deposit request");
      if (!guard.allowed) {
        res.status(guard.status).json({
          success: false,
          code: guard.code,
          message: guard.message,
          blockReason: guard.blockReason || "",
          supportEmail: guard.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }

      const amount = Number(req.body?.amount || 0);
      const utr = typeof req.body?.utr === "string" ? req.body.utr.trim() : "";
      const rawScreenshotUrl = typeof req.body?.screenshotUrl === "string" ? req.body.screenshotUrl.trim() : "";
      const screenshotCheck = validateSafeScreenshotUrl(rawScreenshotUrl);
      if (!screenshotCheck.valid) {
        res.status(400).json({ success: false, message: screenshotCheck.message });
        return;
      }
      const screenshotUrl = screenshotCheck.url;
      const clientRequestId = typeof req.body?.clientRequestId === "string"
        ? req.body.clientRequestId.trim().replace(/[^A-Za-z0-9_-]/g, "").slice(0, 48)
        : "";

      const [appSettingsSnap, manualUpiSnap] = await Promise.all([
        db.collection("appSettings").doc("global").get(),
        db.collection("paymentSettings").doc("manualUpi").get(),
      ]);
      const appSettingsData = appSettingsSnap.exists ? appSettingsSnap.data() || {} : {};
      const manualUpiData = manualUpiSnap.exists ? manualUpiSnap.data() || {} : {};
      const minDeposit = Math.max(1, Number(manualUpiData.minimumAmount || manualUpiData.minDeposit || appSettingsData.minDeposit || 50));
      const maxDeposit = Math.max(minDeposit, Number(manualUpiData.maximumAmount || manualUpiData.maxDeposit || appSettingsData.maxDeposit || 50000));

      if (!Number.isFinite(amount) || amount < minDeposit || amount > maxDeposit) {
        res.status(400).json({ success: false, message: `Deposit amount must be between ₹${minDeposit} and ₹${maxDeposit}.` });
        return;
      }
      if (!utr || utr.length > 64) {
        res.status(400).json({ success: false, message: "Valid UTR / Transaction ID is required." });
        return;
      }
      if (!screenshotUrl) {
        res.status(400).json({ success: false, message: "Payment screenshot is required." });
        return;
      }

      const normalizedUtr = utr.toUpperCase().replace(/[^A-Z0-9]/g, "");
      const depositId = clientRequestId ? `${caller.uid}_${clientRequestId}` : db.collection("deposits").doc().id;
      const txId = `deposit_${depositId}`;
      const utrRef = db.collection("used_utrs").doc(normalizedUtr);
      const depRef = db.collection("deposits").doc(depositId);
      const txRef = db.collection("transactions").doc(txId);
      const amountPaise = Math.round(amount * 100);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      await db.runTransaction(async (tx) => {
        const [uSnap, depSnap, utrSnap] = await Promise.all([
          tx.get(db.collection("users").doc(caller.uid)),
          tx.get(depRef),
          tx.get(utrRef),
        ]);
        const liveGuard = assertRealAccountForFinancialAction(uSnap.exists ? uSnap.data() : {}, "deposit request");
        if (!liveGuard.allowed) {
          const e = new Error(liveGuard.message);
          e.httpStatus = liveGuard.status;
          throw e;
        }
        if (depSnap.exists && depSnap.data()?.userId === caller.uid) {
          return; // Idempotent retry
        }
        if (utrSnap.exists && utrSnap.data()?.depositId !== depositId) {
          const e = new Error("This UTR / Transaction ID has already been submitted.");
          e.httpStatus = 409;
          throw e;
        }
        tx.set(utrRef, {
          utr: normalizedUtr,
          rawUtr: utr,
          userId: caller.uid,
          depositId,
          amount,
          amountPaise,
          createdAt: nowTs,
        });
        tx.set(depRef, {
          id: depositId,
          depositId,
          uid: caller.uid,
          userId: caller.uid,
          userEmail: caller.email,
          userName: userData.fullName || userData.ffName || caller.email,
          freeFireName: userData.ffName || "",
          freeFireUid: userData.ffUid || "",
          amount,
          amountPaise,
          utr,
          utrNumber: utr,
          normalizedUtr,
          screenshotUrl,
          paymentMethod: "MANUAL_UPI",
          gateway: "manual_upi",
          status: "PENDING",
          balanceCredited: false,
          accountType: "REAL",
          isTestUser: false,
          transactionId: txId,
          requestId: clientRequestId,
          createdAt: nowTs,
          updatedAt: nowTs,
        });
        tx.set(txRef, {
          id: txId,
          transactionId: txId,
          uid: caller.uid,
          userId: caller.uid,
          type: "DEPOSIT",
          transactionType: "DEPOSIT",
          direction: "CREDIT",
          amount,
          amountPaise,
          balanceType: "MAIN",
          walletType: "MAIN",
          title: "Manual UPI",
          description: `Manual UPI • UTR: ${utr} • Payment verification pending.`,
          status: "PENDING",
          depositId,
          requestId: clientRequestId,
          orderId: utr,
          createdAt: nowTs,
          updatedAt: nowTs,
        });
      });

      res.status(200).json({ success: true, depositId, transactionId: txId, status: "PENDING" });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_SUBMIT_DEPOSIT]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        message: status < 500 ? err.message : "Unable to submit deposit right now.",
      });
    }
  }
);

exports.submitWithdrawalRequest = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({
          success: false,
          code: caller.code || "FORBIDDEN",
          message: caller.message,
          blockReason: caller.blockReason || "",
          supportEmail: caller.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }
      const integrity = await enforceAppIntegrity(req, caller.uid, "submit_withdrawal");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "submit_withdrawal", 6, 10 * 60 * 1000, caller.uid, true);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }
      const db = admin.firestore();
      const amount = Number(req.body?.amount || 0);
      const upiId = typeof req.body?.upiId === "string" ? req.body.upiId.trim() : "";
      const accountHolderName = typeof req.body?.accountHolderName === "string" ? req.body.accountHolderName.trim() : "";
      const bankAccount = typeof req.body?.bankAccount === "string" ? req.body.bankAccount.trim() : "";
      const ifscCode = typeof req.body?.ifscCode === "string" ? req.body.ifscCode.trim() : "";
      const clientRequestId = typeof req.body?.clientRequestId === "string"
        ? req.body.clientRequestId.trim().replace(/[^A-Za-z0-9_-]/g, "").slice(0, 48)
        : "";

      if (!Number.isFinite(amount) || amount < 100 || amount > 50000) {
        res.status(400).json({ success: false, message: "Withdrawal amount must be between ₹100 and ₹50000." });
        return;
      }
      const isBank = Boolean(bankAccount && ifscCode);
      if (!isBank && !upiId) {
        res.status(400).json({ success: false, message: "Valid UPI ID or bank details are required." });
        return;
      }

      const withdrawalId = clientRequestId ? `${caller.uid}_${clientRequestId}` : db.collection("withdrawals").doc().id;
      const txId = `withdrawal_${withdrawalId}`;
      const amountPaise = Math.round(amount * 100);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      await db.runTransaction(async (tx) => {
        const userRef = db.collection("users").doc(caller.uid);
        const walletRef = db.collection("wallets").doc(caller.uid);
        const wRef = db.collection("withdrawals").doc(withdrawalId);
        const txRef = db.collection("transactions").doc(txId);

        const [userSnap, walletSnap, existingW] = await Promise.all([
          tx.get(userRef),
          tx.get(walletRef),
          tx.get(wRef),
        ]);
        const userData = userSnap.exists ? userSnap.data() : {};
        const guard = assertRealAccountForFinancialAction(userData, "withdrawal request");
        if (!guard.allowed) {
          const e = new Error(guard.message);
          e.httpStatus = guard.status;
          throw e;
        }
        if (existingW.exists && existingW.data()?.userId === caller.uid) {
          return; // Idempotent retry
        }
        const wData = walletSnap.exists ? walletSnap.data() : {};
        const currentWinning = Number(wData.winningBalance ?? userData.winningBalance ?? 0);
        if (Math.round(currentWinning * 100) < amountPaise) {
          const e = new Error(`Insufficient Winning Balance! Available: ₹${Math.floor(currentWinning)}`);
          e.httpStatus = 400;
          throw e;
        }
        const newWinning = Math.round((currentWinning * 100 - amountPaise)) / 100;
        const mainBal = Number(wData.mainBalance ?? 0);
        const bonusBal = Number(wData.bonusBalance ?? 0);
        const totalBal = Math.round((mainBal + bonusBal + newWinning) * 100) / 100;

        tx.set(walletRef, { userId: caller.uid, winningBalance: newWinning, totalBalance: totalBal, updatedAt: nowTs }, { merge: true });
        tx.set(userRef, { winningBalance: newWinning, balance: totalBal, walletBalance: totalBal, updatedAt: nowTs }, { merge: true });
        const refId = `WD-${withdrawalId.slice(-8).toUpperCase()}`;
        tx.set(wRef, {
          id: withdrawalId,
          uid: caller.uid,
          userId: caller.uid,
          userName: accountHolderName || userData.fullName || "Player",
          amount,
          amountPaise,
          payoutMethod: isBank ? "BANK" : "UPI",
          upiId,
          accountHolderName: accountHolderName || userData.fullName || "Player",
          bankAccount,
          ifscCode,
          status: "PENDING",
          refundProcessed: false,
          referenceId: refId,
          transactionId: txId,
          accountType: "REAL",
          isTestUser: false,
          createdAt: nowTs,
          updatedAt: nowTs,
        });
        tx.set(txRef, {
          id: txId,
          transactionId: txId,
          referenceId: refId,
          orderId: refId,
          idempotencyKey: clientRequestId || txId,
          uid: caller.uid,
          userId: caller.uid,
          withdrawalId,
          type: "WITHDRAWAL",
          transactionType: "WITHDRAWAL",
          direction: "DEBIT",
          amount,
          amountPaise,
          balanceType: "WINNING",
          walletType: "WINNING",
          updatedBalance: totalBal,
          title: isBank ? "Withdrawal to Bank" : "Withdrawal to UPI",
          description: isBank ? `A/C: ${bankAccount} (IFSC: ${ifscCode})` : `UPI: ${upiId}`,
          status: "PENDING",
          createdAt: nowTs,
          updatedAt: nowTs,
        });
      });

      res.status(200).json({ success: true, withdrawalId, transactionId: txId, status: "PENDING" });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_SUBMIT_WITHDRAWAL]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        message: status < 500 ? err.message : "Unable to submit withdrawal right now.",
      });
    }
  }
);

// ---------------------------------------------------------------------------
// Authoritative Per-Match Result & Cumulative Leaderboard Sync (Admin-Only)
// ---------------------------------------------------------------------------
exports.processMatchResult = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyAdminCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, message: caller.message });
        return;
      }

      const matchId = typeof req.body?.matchId === "string"
        ? req.body.matchId.trim()
        : (typeof req.body?.tournamentId === "string" ? req.body.tournamentId.trim() : "");
      const userId = typeof req.body?.userId === "string" ? req.body.userId.trim() : "";
      const kills = Math.max(0, Math.floor(Number(req.body?.kills ?? 0) || 0));
      const booyahPrize = Math.max(0, Number(req.body?.booyahPrize ?? 0) || 0);
      const status = typeof req.body?.status === "string" && req.body.status.trim()
        ? req.body.status.trim().toLowerCase()
        : "approved";
      const explicitEarnings = req.body?.matchEarnings !== undefined ? Number(req.body.matchEarnings) : null;

      if (!matchId || !userId) {
        res.status(400).json({ success: false, message: "Provide valid matchId and userId." });
        return;
      }

      const db = admin.firestore();
      const resultId = `${matchId}_${userId}`;
      const tournamentRef = db.collection("tournaments").doc(matchId);
      const matchResultRef = db.collection("matchResults").doc(resultId);
      const winRef = db.collection("verifiedWinnings").doc(resultId);
      const regRef = db.collection("registrations").doc(resultId);
      const walletRef = db.collection("wallets").doc(userId);
      const userRef = db.collection("users").doc(userId);
      const txRef = db.collection("transactions").doc(`match_win_${resultId}`);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      let computedSummary = null;
      await db.runTransaction(async (tx) => {
        const [tourSnap, prevResultSnap, walletSnap, userSnap, regSnap] = await Promise.all([
          tx.get(tournamentRef),
          tx.get(matchResultRef),
          tx.get(walletRef),
          tx.get(userRef),
          tx.get(regRef),
        ]);

        const tourData = tourSnap.exists ? tourSnap.data() : {};
        const userData = userSnap.exists ? userSnap.data() : {};
        const prevData = prevResultSnap.exists ? prevResultSnap.data() : null;

        const rewardPerKill = Number(
          req.body?.rewardPerKill ?? tourData.perKillReward ?? tourData.perKill ?? tourData.killReward ?? 0
        ) || 0;
        const matchEarnings = computeMatchEarnings({
          kills,
          rewardPerKill,
          booyahPrize,
          explicitEarnings,
        });
        const previouslyCredited = prevData ? Number(prevData.walletCreditedAmount ?? prevData.matchEarnings ?? 0) : 0;
        const walletDelta = computeIdempotentWalletDelta({
          newMatchEarnings: matchEarnings,
          previouslyCreditedAmount: previouslyCredited,
          status,
        });

        const wData = walletSnap.exists ? walletSnap.data() : {};
        const mainBal = Number(wData.mainBalance ?? 0);
        const bonusBal = Number(wData.bonusBalance ?? 0);
        const currWinning = Number(wData.winningBalance ?? 0);
        const currWon = Number(wData.totalWon ?? 0);
        const newWinning = Math.max(0, Math.round((currWinning + walletDelta.deltaAmount) * 100) / 100);
        const newTotalWon = Math.max(0, Math.round((currWon + walletDelta.deltaAmount) * 100) / 100);
        const syncedTotal = Math.round((mainBal + bonusBal + newWinning) * 100) / 100;

        const ffName = String(userData.ffName || userData.freeFireName || userData.fullName || "Pro Player").trim();
        const ffUid = String(userData.ffUid || userData.freeFireUid || "").trim();
        const tournamentTitle = String(tourData.title || matchId).trim();

        const recordPayload = {
          resultId,
          matchId,
          tournamentId: matchId,
          tournamentTitle,
          userId,
          ffName,
          ffUid,
          kills,
          approvedKills: kills,
          rewardPerKill,
          perKillRate: rewardPerKill,
          booyahPrize,
          matchEarnings: walletDelta.targetCreditedAmount,
          amount: walletDelta.targetCreditedAmount,
          prize: walletDelta.targetCreditedAmount,
          prizeWon: walletDelta.targetCreditedAmount,
          walletCredited: walletDelta.targetCreditedAmount > 0,
          walletCreditedAmount: walletDelta.targetCreditedAmount,
          status,
          processedBy: caller.uid,
          createdAt: prevData && prevData.createdAt ? prevData.createdAt : nowTs,
          updatedAt: nowTs,
        };

        tx.set(matchResultRef, recordPayload);
        tx.set(winRef, recordPayload);

        if (regSnap.exists) {
          tx.update(regRef, {
            kills,
            approvedKills: kills,
            rewardPerKill,
            prize: walletDelta.targetCreditedAmount,
            prizeWon: walletDelta.targetCreditedAmount,
            amount: walletDelta.targetCreditedAmount,
            isPaid: walletDelta.targetCreditedAmount > 0,
            paid: walletDelta.targetCreditedAmount > 0,
            status: status === "approved" && walletDelta.targetCreditedAmount > 0 ? "PAID" : status.toUpperCase(),
            updatedAt: nowTs,
          });
        }

        if (walletDelta.shouldAdjustWallet) {
          tx.set(walletRef, {
            id: userId,
            userId,
            mainBalance: mainBal,
            bonusBalance: bonusBal,
            winningBalance: newWinning,
            totalBalance: syncedTotal,
            totalWon: newTotalWon,
            updatedAt: nowTs,
          }, { merge: true });
          tx.set(userRef, {
            winningBalance: newWinning,
            totalWon: newTotalWon,
            balance: syncedTotal,
            walletBalance: syncedTotal,
            updatedAt: nowTs,
          }, { merge: true });
        }

        if (walletDelta.targetCreditedAmount > 0) {
          tx.set(txRef, {
            id: txRef.id,
            transactionId: txRef.id,
            referenceId: resultId,
            idempotencyKey: txRef.id,
            userId,
            tournamentId: matchId,
            type: "MATCH_WINNING",
            transactionType: "MATCH_WINNING",
            direction: "CREDIT",
            amount: walletDelta.targetCreditedAmount,
            amountPaise: Math.round(walletDelta.targetCreditedAmount * 100),
            balanceType: "WINNING",
            walletType: "WINNING",
            updatedBalance: syncedTotal,
            title: `Match Winnings (₹${Math.round(walletDelta.targetCreditedAmount)})`,
            description: `Match: ${tournamentTitle} (${kills} Kills @ ₹${rewardPerKill}/kill)`,
            status: "SUCCESS",
            createdAt: prevData && prevData.createdAt ? prevData.createdAt : nowTs,
            processedAt: nowTs,
            updatedAt: nowTs,
          });
        }

        computedSummary = {
          resultId,
          matchId,
          userId,
          kills,
          rewardPerKill,
          matchEarnings: walletDelta.targetCreditedAmount,
          walletDelta: walletDelta.deltaAmount,
          status,
        };
      });

      // Recalculate cumulative leaderboard from ALL authoritative matchResults for this user
      const userResultsSnap = await db.collection("matchResults").where("userId", "==", userId).get();
      const userMatchResults = userResultsSnap.docs.map((d) => {
        const data = d.data() || {};
        return {
          ...data,
          resultId: d.id,
          updatedAtMs: data.updatedAt && typeof data.updatedAt.toMillis === "function" ? data.updatedAt.toMillis() : Date.now(),
        };
      });
      const aggregated = aggregateCumulativeLeaderboard(userMatchResults);
      const userTotal = aggregated[0] || {
        userId,
        playerName: "Pro Player",
        freeFireUid: "",
        totalMatches: 0,
        totalKills: 0,
        totalWins: 0,
        totalEarnings: 0,
      };

      const lbPatch = {
        userId,
        playerName: userTotal.playerName,
        ffName: userTotal.playerName,
        freeFireUid: userTotal.freeFireUid,
        ffUid: userTotal.freeFireUid,
        totalMatches: userTotal.totalMatches,
        totalKills: userTotal.totalKills,
        totalWins: userTotal.totalWins,
        totalEarnings: userTotal.totalEarnings,
        updatedAt: nowTs,
      };
      await Promise.all([
        db.collection("leaderboard").doc(`lb_${userId}`).set({ id: `lb_${userId}`, period: "all", ...lbPatch }, { merge: true }),
        db.collection("users").doc(userId).set({
          totalKills: userTotal.totalKills,
          totalWins: userTotal.totalWins,
          matchesPlayed: userTotal.totalMatches,
          updatedAt: nowTs,
        }, { merge: true }),
      ]);

      await writeAdminLog(
        caller,
        "PROCESS_MATCH_RESULT",
        "matchResults",
        `${matchId}_${userId}`,
        `Processed match result for ${userId} in ${matchId}`,
        { matchId, userId, kills: computedSummary.kills, matchEarnings: computedSummary.matchEarnings, walletDelta: computedSummary.walletDelta }
      );

      res.status(200).json({
        success: true,
        result: computedSummary,
        cumulativeLeaderboard: userTotal,
      });
    } catch (err) {
      console.error("[MOIN_PROCESS_MATCH_RESULT]", err && err.message ? err.message : err);
      res.status(500).json({
        success: false,
        message: "Unable to process match result right now.",
      });
    }
  }
);

// ---------------------------------------------------------------------------
// Admin-Only User Block / Unblock Endpoint (Preserves Wallet Balances)
// ---------------------------------------------------------------------------
exports.setUserBlockStatus = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyAdminCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const targetUid = typeof req.body?.userId === "string" ? req.body.userId.trim() : "";
      const rawAction = typeof req.body?.action === "string" ? req.body.action.trim().toLowerCase() : "";
      const shouldBlock = rawAction === "block" || req.body?.isBlocked === true || String(req.body?.accountStatus || "").trim().toLowerCase() === "blocked";
      const shouldUnblock = rawAction === "unblock" || req.body?.isBlocked === false || String(req.body?.accountStatus || "").trim().toLowerCase() === "active";
      const reason = typeof req.body?.blockReason === "string"
        ? req.body.blockReason.trim()
        : (typeof req.body?.reason === "string" ? req.body.reason.trim() : "");

      if (!targetUid || (!shouldBlock && !shouldUnblock)) {
        res.status(400).json({ success: false, message: "Provide valid userId and action ('block' or 'unblock')." });
        return;
      }
      if (targetUid === caller.uid && shouldBlock) {
        res.status(400).json({ success: false, message: "Admins cannot block their own account." });
        return;
      }

      const db = admin.firestore();
      const userRef = db.collection("users").doc(targetUid);
      const userSnap = await userRef.get();
      if (!userSnap.exists) {
        res.status(404).json({ success: false, message: "Target user account not found." });
        return;
      }
      const targetData = userSnap.data() || {};
      if (shouldBlock && isAdminUserData(targetData)) {
        res.status(403).json({ success: false, message: "Cannot block an administrator account." });
        return;
      }

      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      if (shouldBlock) {
        const patch = buildBlockUserPatch({
          reason,
          adminUid: caller.uid,
          adminEmail: caller.email,
          timestampValue: nowTs,
        });
        // Merge ONLY status/block fields; never touch wallet balances
        await userRef.set(patch, { merge: true });

        // Revoke active Firebase Auth refresh tokens so old sessions cannot refresh
        try {
          await admin.auth().revokeRefreshTokens(targetUid);
        } catch (authErr) {
          if (!authErr || authErr.code !== "auth/user-not-found") {
            console.warn("[MOIN_BLOCK_USER] revokeRefreshTokens warning:", authErr && authErr.message);
          }
        }

        // Deactivate device FCM tokens
        try {
          const tokensSnap = await userRef.collection("fcmTokens").get();
          if (!tokensSnap.empty) {
            const batch = db.batch();
            tokensSnap.docs.forEach((doc) => {
              batch.set(doc.ref, { active: false, updatedAt: nowTs }, { merge: true });
            });
            await batch.commit();
          }
        } catch (fcmErr) {
          console.warn("[MOIN_BLOCK_USER] FCM deactivation warning:", fcmErr && fcmErr.message);
        }

        await writeAdminLog(caller, "BLOCK_USER", "users", targetUid, `Blocked user ${targetUid}`, { blockReason: patch.blockReason });

        res.status(200).json({
          success: true,
          userId: targetUid,
          accountStatus: "blocked",
          isBlocked: true,
          blockReason: patch.blockReason,
          blockedBy: patch.blockedBy,
        });
      } else {
        const patch = buildUnblockUserPatch({
          adminUid: caller.uid,
          adminEmail: caller.email,
          timestampValue: nowTs,
        });
        // Merge ONLY status/unblock fields; never modify wallet balances
        await userRef.set(patch, { merge: true });
        await writeAdminLog(caller, "UNBLOCK_USER", "users", targetUid, `Unblocked user ${targetUid}`);
        res.status(200).json({
          success: true,
          userId: targetUid,
          accountStatus: "active",
          isBlocked: false,
          unblockedBy: patch.unblockedBy,
        });
      }
    } catch (err) {
      console.error("[MOIN_SET_USER_BLOCK_STATUS]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to update user block status right now." });
    }
  }
);

// ---------------------------------------------------------------------------
// Server-Protected Match Join, Promo, Referral, Profile & Kill Proof Endpoints
// All independently verify Firebase UID + live Firestore !blocked status
// ---------------------------------------------------------------------------
exports.joinTournament = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 20,
  },
  async (req, res) => {
    res.set("Cache-Control", "no-store");
    if (req.method !== "POST") {
      res.status(405).json({ success: false, code: "METHOD_NOT_ALLOWED", message: "Method not allowed. Use POST." });
      return;
    }
    if (!req.body || typeof req.body !== "object" || Array.isArray(req.body)) {
      res.status(400).json({ success: false, code: "INVALID_BODY", message: "Invalid JSON request body." });
      return;
    }
    const tournamentId = typeof req.body.tournamentId === "string"
      ? req.body.tournamentId.trim()
      : (typeof req.body.matchId === "string" ? req.body.matchId.trim() : "");
    const rawSlot = req.body.slotNumber ?? req.body.selectedSlot ?? 1;
    const slotNumber = Math.floor(Number(rawSlot));
    let uidPrefix = "anon";
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        console.warn("[MOIN_JOIN_TOURNAMENT] auth_or_status_rejected", {
          status: caller.status,
          code: caller.code || "ACCOUNT_BLOCKED",
          tournamentId,
        });
        res.status(caller.status).json({
          success: false,
          code: caller.code || "ACCOUNT_BLOCKED",
          message: caller.message,
          blockReason: caller.blockReason || "",
          supportEmail: caller.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }
      uidPrefix = String(caller.uid || "").slice(0, 8);

      const integrity = await enforceAppIntegrity(req, caller.uid, "join_tournament");
      if (!integrity.ok) {
        console.warn("[MOIN_JOIN_TOURNAMENT] integrity_rejected", {
          uidPrefix,
          tournamentId,
          status: integrity.status,
          code: integrity.code,
          reason: integrity.reason || "UNKNOWN",
        });
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "join_tournament", 15, 5 * 60 * 1000, caller.uid, true);
      if (!rate.allowed) {
        console.warn("[MOIN_JOIN_TOURNAMENT] rate_limited", {
          uidPrefix,
          tournamentId,
          locked: Boolean(rate.locked),
        });
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      // SECURITY: Never trust walletBalance, entryFee, paymentStatus, or status from req.body.
      // Only read tournamentId, slotNumber, ingameName, teamMembers, and idempotencyKey.
      const ingameName = typeof req.body.ingameName === "string"
        ? req.body.ingameName.trim().slice(0, 60)
        : (typeof req.body.ffName === "string" ? req.body.ffName.trim().slice(0, 60) : "");
      const teamMembers = typeof req.body.teamMembers === "string"
        ? req.body.teamMembers.trim().slice(0, 240)
        : "";
      const idempotencyKey = typeof req.body.idempotencyKey === "string"
        ? req.body.idempotencyKey.trim()
        : (typeof req.body.clientRequestId === "string"
          ? req.body.clientRequestId.trim()
          : (typeof req.headers["x-idempotency-key"] === "string" ? req.headers["x-idempotency-key"].trim() : ""));

      const result = await executeSecureMatchJoin({
        db: admin.firestore(),
        uid: caller.uid,
        userEmail: caller.email || "",
        tournamentId,
        slotNumber,
        ingameName,
        teamMembers,
        idempotencyKey,
        nowMillis: Date.now(),
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
      });

      console.info("[MOIN_JOIN_TOURNAMENT] success", {
        uidPrefix,
        tournamentId,
        slotNumber: result.slotNumber,
        entryFee: result.entryFee,
        idempotentReplay: Boolean(result.idempotentReplay),
        adaptiveFallback: Boolean(integrity.adaptiveFallback),
      });
      res.status(200).json(result);
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      const code = err?.code || (status < 500 ? "REQUEST_REJECTED" : "INTERNAL_ERROR");
      console.error("[MOIN_JOIN_TOURNAMENT] failed", {
        uidPrefix,
        tournamentId,
        slotNumber,
        status,
        code,
      });
      res.status(status).json({
        success: false,
        code,
        message: status < 500 ? err.message : "Unable to join match right now.",
        blockReason: err?.blockReason || "",
        supportEmail: err?.supportEmail || "",
        ...(typeof err?.requiredAmount === "number" ? { requiredAmount: err.requiredAmount } : {}),
        ...(typeof err?.availableBalance === "number" ? { availableBalance: err.availableBalance } : {}),
      });
    }
  }
);

exports.redeemPromoCode = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({
          success: false,
          code: caller.code || "ACCOUNT_BLOCKED",
          message: caller.message,
          blockReason: caller.blockReason || "",
          supportEmail: caller.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }
      const integrity = await enforceAppIntegrity(req, caller.uid, "redeem_promo_code");
      if (!integrity.ok) {
        res.status(integrity.status || 403).json({
          success: false,
          code: integrity.code || "INTEGRITY_CHECK_FAILED",
          message: integrity.message,
        });
        return;
      }
      const rate = await enforceRateLimit(req, "redeem_promo", 10, 10 * 60 * 1000, caller.uid, true);
      if (!rate.allowed) {
        res.status(rate.status || 429).json({
          success: false,
          code: rate.code || "RATE_LIMITED",
          message: rate.message,
        });
        return;
      }
      const cleanCode = typeof req.body?.code === "string" ? req.body.code.trim().toUpperCase() : "";
      if (!cleanCode) {
        res.status(400).json({ success: false, message: "Invalid Promo Code" });
        return;
      }
      const db = admin.firestore();
      let promoDocSnap = null;
      for (const col of ["promoCodes", "promo_codes"]) {
        const direct = await db.collection(col).doc(cleanCode).get();
        if (direct.exists) {
          promoDocSnap = direct;
          break;
        }
        for (const field of ["normalizedCode", "code"]) {
          const q = await db.collection(col).where(field, "==", cleanCode).limit(1).get();
          if (!q.empty) {
            promoDocSnap = q.docs[0];
            break;
          }
        }
        if (promoDocSnap) break;
      }
      if (!promoDocSnap) {
        res.status(404).json({ success: false, message: "Invalid Promo Code" });
        return;
      }

      const promoRef = promoDocSnap.ref;
      const userRef = db.collection("users").doc(caller.uid);
      const walletRef = db.collection("wallets").doc(caller.uid);
      const txRef = db.collection("transactions").doc(`promo_${promoRef.id}_${caller.uid}`);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      let creditedAmount = 0;

      await db.runTransaction(async (tx) => {
        const [uSnap, wSnap, pSnap, existingTx] = await Promise.all([
          tx.get(userRef),
          tx.get(walletRef),
          tx.get(promoRef),
          tx.get(txRef),
        ]);
        const liveCheck = assertRealAccountForFinancialAction(uSnap.exists ? uSnap.data() : {}, "promo code redemption");
        if (!liveCheck.allowed) {
          const e = new Error(liveCheck.message);
          e.httpStatus = liveCheck.status;
          e.code = liveCheck.code;
          e.blockReason = liveCheck.blockReason;
          throw e;
        }
        if (!pSnap.exists) {
          const e = new Error("Invalid Promo Code");
          e.httpStatus = 404;
          throw e;
        }
        const pData = pSnap.data() || {};
        const pStatus = String(pData.status || "").trim().toLowerCase();
        const enabled = pData.enabled !== false &&
          pData.isActive !== false &&
          pData.active !== false &&
          pData.disabled !== true &&
          pData.isDisabled !== true &&
          !["inactive", "disabled", "expired", "ended", "paused", "off", "archived", "deleted"].includes(pStatus);
        if (!enabled) {
          const e = new Error("Promo Code Not Active");
          e.httpStatus = 400;
          throw e;
        }
        const usedBy = Array.isArray(pData.usedByUsers) ? pData.usedByUsers : (Array.isArray(pData.redeemedBy) ? pData.redeemedBy : []);
        if (existingTx.exists || usedBy.includes(caller.uid)) {
          const e = new Error("Already Redeemed");
          e.httpStatus = 409;
          throw e;
        }
        const maxUses = Number(pData.maxUses || pData.maxRedemptions || pData.userLimit || pData.usageLimit || 0);
        const usedCount = Number(pData.usedCount || pData.redemptionCount || pData.usageCount || pData.redeemedCount || 0);
        if (maxUses > 0 && usedCount >= maxUses) {
          const e = new Error("Usage Limit Reached");
          e.httpStatus = 400;
          throw e;
        }
        const parsePromoAmt = (v) => {
          if (typeof v === "number") return Number.isFinite(v) && v > 0 ? v : 0;
          if (typeof v === "string") {
            const cleaned = v.toLowerCase().replace(/₹|rs\.?|inr|\/-?|,|\s+/g, "");
            const n = Number(cleaned);
            return Number.isFinite(n) && n > 0 ? n : 0;
          }
          return 0;
        };
        creditedAmount =
          parsePromoAmt(pData.rewardAmount) ||
          parsePromoAmt(pData.bonusAmount) ||
          parsePromoAmt(pData.amount) ||
          parsePromoAmt(pData.reward);
        if (!Number.isFinite(creditedAmount) || creditedAmount <= 0) {
          const e = new Error("Invalid Promo Code");
          e.httpStatus = 400;
          throw e;
        }
        const wData = wSnap.exists ? wSnap.data() : {};
        const hasComp = ["mainBalance", "depositBalance", "winningBalance", "winnings", "bonusBalance", "bonus"]
          .some((k) => wData[k] !== undefined && wData[k] !== null);
        const mainBal = Number(wData.mainBalance ?? wData.depositBalance ?? (hasComp ? 0 : (wData.balance ?? wData.walletBalance ?? wData.totalBalance ?? 0))) || 0;
        const winBal = Number(wData.winningBalance ?? wData.winnings ?? 0) || 0;
        const bonusBal = Number(wData.bonusBalance ?? wData.bonus ?? 0) || 0;
        const isBonus = String(pData.rewardType || pData.balanceType || "BONUS").toUpperCase() === "BONUS";
        const newMain = isBonus ? mainBal : Math.round((mainBal + creditedAmount) * 100) / 100;
        const newBonus = isBonus ? Math.round((bonusBal + creditedAmount) * 100) / 100 : bonusBal;
        const totalBal = Math.round((newMain + newBonus + winBal) * 100) / 100;

        tx.update(promoRef, {
          usedCount: usedCount + 1,
          redemptionCount: usedCount + 1,
          usedByUsers: admin.firestore.FieldValue.arrayUnion(caller.uid),
          redeemedBy: admin.firestore.FieldValue.arrayUnion(caller.uid),
          updatedAt: nowTs,
        });
        tx.set(walletRef, { userId: caller.uid, mainBalance: newMain, bonusBalance: newBonus, winningBalance: winBal, totalBalance: totalBal, lastRedeemedPromoId: promoRef.id, updatedAt: nowTs }, { merge: true });
        tx.set(userRef, { mainBalance: newMain, bonusBalance: newBonus, winningBalance: winBal, balance: totalBal, walletBalance: totalBal, lastRedeemedPromoId: promoRef.id, updatedAt: nowTs }, { merge: true });
        tx.set(txRef, {
          id: txRef.id,
          transactionId: txRef.id,
          referenceId: promoRef.id,
          idempotencyKey: txRef.id,
          userId: caller.uid,
          type: "PROMO_CODE",
          transactionType: "PROMO_CODE",
          direction: "CREDIT",
          amount: creditedAmount,
          amountPaise: Math.round(creditedAmount * 100),
          balanceType: isBonus ? "BONUS" : "MAIN",
          walletType: isBonus ? "BONUS" : "MAIN",
          updatedBalance: totalBal,
          title: `Promo Code: ${cleanCode}`,
          status: "SUCCESS",
          createdAt: nowTs,
          processedAt: nowTs,
        });
      });

      res.status(200).json({ success: true, code: cleanCode, creditedAmount });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_REDEEM_PROMO]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        code: err?.code || (status < 500 ? "PROMO_ERROR" : "INTERNAL_ERROR"),
        message: status < 500 ? err.message : "Server Temporarily Unavailable",
        blockReason: err?.blockReason || "",
      });
    }
  }
);

exports.updateUserProfile = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({
          success: false,
          code: caller.code || "ACCOUNT_BLOCKED",
          message: caller.message,
          blockReason: caller.blockReason || "",
          supportEmail: caller.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }
      const allowedPatch = {};
      if (typeof req.body?.fullName === "string" && req.body.fullName.trim()) {
        allowedPatch.fullName = req.body.fullName.trim().slice(0, 80);
      }
      if (typeof req.body?.ffName === "string" && req.body.ffName.trim()) {
        const cleanIgn = req.body.ffName.trim().slice(0, 40);
        allowedPatch.ffName = cleanIgn;
        allowedPatch.freeFireName = cleanIgn;
      }
      const db = admin.firestore();
      let requestedCleanFfUid = "";
      if (typeof req.body?.ffUid === "string" && req.body.ffUid.trim()) {
        const cleanUid = req.body.ffUid.trim().replace(/\D/g, "").slice(0, 30);
        if (!/^[0-9]{10,13}$/.test(cleanUid)) {
          res.status(400).json({ success: false, code: "INVALID_FF_UID", message: "FF UID must be 10 to 13 numeric digits." });
          return;
        }
        const existingCallerSnap = await db.collection("users").doc(caller.uid).get();
        const existingCallerData = existingCallerSnap.exists ? existingCallerSnap.data() || {} : {};
        const currentUid = String(existingCallerData.ffUid || existingCallerData.freeFireUid || "").trim();
        if (currentUid && currentUid !== cleanUid) {
          res.status(403).json({
            success: false,
            code: "FF_UID_IMMUTABLE",
            message: "Free Fire UID cannot be changed once linked to an account.",
          });
          return;
        }
        const ffUidHash = sha256Hex(`ffuid:${cleanUid}`);
        const [regSnap, byFfUid, byLegacyUid] = await Promise.all([
          db.collection("ffuid_registry").doc(ffUidHash).get(),
          db.collection("users").where("ffUid", "==", cleanUid).limit(2).get(),
          db.collection("users").where("freeFireUid", "==", cleanUid).limit(2).get(),
        ]);
        const regOwner = regSnap.exists ? String(regSnap.data()?.userId || "").trim() : "";
        const duplicateOwner = [...byFfUid.docs, ...byLegacyUid.docs].find((d) => d.id !== caller.uid);
        if ((regSnap.exists && (!regOwner || regOwner !== caller.uid)) || duplicateOwner) {
          res.status(409).json({
            success: false,
            code: "DUPLICATE_FF_UID",
            message: `This Free Fire UID (${cleanUid}) is already registered with another account.`,
          });
          return;
        }
        requestedCleanFfUid = cleanUid;
        allowedPatch.ffUid = cleanUid;
        allowedPatch.freeFireUid = cleanUid;
      }
      if (typeof req.body?.mobileNumber === "string" && req.body.mobileNumber.trim()) {
        const cleanPhone = req.body.mobileNumber.trim().slice(0, 20);
        allowedPatch.mobileNumber = cleanPhone;
        allowedPatch.phone = cleanPhone;
      }
      if (Object.keys(allowedPatch).length === 0) {
        res.status(400).json({ success: false, message: "No valid profile fields provided." });
        return;
      }
      allowedPatch.updatedAt = admin.firestore.FieldValue.serverTimestamp();
      await db.collection("users").doc(caller.uid).set(allowedPatch, { merge: true });
      if (requestedCleanFfUid) {
        const ffUidHash = sha256Hex(`ffuid:${requestedCleanFfUid}`);
        await Promise.all([
          db.collection("ffuid_registry").doc(ffUidHash).set(
            { registered: true, userId: caller.uid, createdAt: allowedPatch.updatedAt },
            { merge: true }
          ),
          db.collection("email_registry").doc(ffUidHash).set(
            { registered: true, createdAt: allowedPatch.updatedAt },
            { merge: true }
          ),
        ]);
      }
      res.status(200).json({ success: true, updatedFields: Object.keys(allowedPatch) });
    } catch (err) {
      console.error("[MOIN_UPDATE_PROFILE]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to update profile right now." });
    }
  }
);

// (Legacy submitKillProof removed — Kill Proof feature disabled)

// ---------------------------------------------------------------------------
// Server-Verified Registration Profile Completion & Transactional Referral Apply
// ---------------------------------------------------------------------------
exports.completeUserRegistrationProfile = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({
          success: false,
          code: caller.code || "UNAUTHENTICATED",
          message: caller.message,
        });
        return;
      }

      const rate = await enforceRateLimit(req, "complete_profile", 10, 10 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const ffName = typeof req.body?.ffName === "string" ? req.body.ffName.trim().slice(0, 30) : "";
      const ffUid = typeof req.body?.ffUid === "string" ? req.body.ffUid.trim() : "";
      const mobileNumber = typeof req.body?.mobileNumber === "string" ? req.body.mobileNumber.replace(/\D/g, "").slice(-10) : "";
      const appliedReferralCode = normalizeReferralCode(typeof req.body?.referralCode === "string" ? req.body.referralCode : "");

      if (ffName.length < 2) {
        res.status(400).json({ success: false, code: "INVALID_FF_NAME", message: "FF Name must be at least 2 characters." });
        return;
      }
      if (!/^[0-9]{10,13}$/.test(ffUid)) {
        res.status(400).json({ success: false, code: "INVALID_FF_UID", message: "FF UID must be 10 to 13 numeric digits." });
        return;
      }
      if (!/^[6-9][0-9]{9}$/.test(mobileNumber)) {
        res.status(400).json({ success: false, code: "INVALID_MOBILE", message: "Please enter a valid 10-digit mobile number." });
        return;
      }

      const db = admin.firestore();
      // Duplicate FF UID check across other users
      const [byFfUid, byLegacyUid] = await Promise.all([
        db.collection("users").where("ffUid", "==", ffUid).limit(2).get(),
        db.collection("users").where("freeFireUid", "==", ffUid).limit(2).get(),
      ]);
      const duplicateUidOwner = [...byFfUid.docs, ...byLegacyUid.docs].find((d) => d.id !== caller.uid);
      if (duplicateUidOwner) {
        res.status(409).json({
          success: false,
          code: "DUPLICATE_FF_UID",
          message: `This Free Fire UID (${ffUid}) is already registered with another account.`,
        });
        return;
      }

      const userRef = db.collection("users").doc(caller.uid);
      const walletRef = db.collection("wallets").doc(caller.uid);
      const welcomeTxRef = db.collection("transactions").doc(`welcome_${caller.uid}`);
      const ffUidHash = sha256Hex(`ffuid:${ffUid}`);
      const ffUidRegistryRef = db.collection("ffuid_registry").doc(ffUidHash);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const generatedReferralCode = `MB${Math.floor(100000 + Math.random() * 900000)}`;
      let finalReferralCode = generatedReferralCode;

      try {
        await db.runTransaction(async (tx) => {
          const [userSnap, walletSnap, ffUidRegSnap] = await Promise.all([
            tx.get(userRef),
            tx.get(walletRef),
            tx.get(ffUidRegistryRef),
          ]);
          const existingUser = userSnap.exists ? userSnap.data() || {} : {};
          const effectiveFfUid = String(existingUser.ffUid || existingUser.freeFireUid || ffUid).trim();
          if (ffUidRegSnap.exists) {
            const regOwner = String(ffUidRegSnap.data()?.userId || "").trim();
            if (!regOwner || regOwner !== caller.uid) {
              const dupErr = new Error(`This Free Fire UID (${ffUid}) is already registered with another account.`);
              dupErr.code = "DUPLICATE_FF_UID";
              throw dupErr;
            }
          } else if (effectiveFfUid === ffUid) {
            tx.set(ffUidRegistryRef, {
              registered: true,
              userId: caller.uid,
              createdAt: nowTs,
            });
          }

          finalReferralCode = normalizeReferralCode(existingUser.referralCode || "") || generatedReferralCode;

          const profilePatch = {
            userId: caller.uid,
            uid: caller.uid,
            email: caller.email,
            fullName: existingUser.fullName || ffName,
            ffName: existingUser.ffName || ffName,
            freeFireName: existingUser.freeFireName || ffName,
            ffUid: effectiveFfUid,
            freeFireUid: effectiveFfUid,
            mobileNumber: existingUser.mobileNumber || mobileNumber,
            phone: existingUser.phone || mobileNumber,
            referralCode: finalReferralCode,
            referralCodeUpper: finalReferralCode,
            referredBy: existingUser.referredBy || "",
            role: existingUser.role || "user",
            isAdmin: existingUser.isAdmin === true,
            isBlocked: existingUser.isBlocked === true,
            accountStatus: existingUser.accountStatus || "active",
            isTestUser: existingUser.isTestUser === true,
            accountType: existingUser.accountType || "REAL",
            kycStatus: existingUser.kycStatus || "not_submitted",
            updatedAt: nowTs,
          };
          if (!userSnap.exists || !existingUser.createdAt) {
            profilePatch.createdAt = nowTs;
            profilePatch.ffNameLastChangedAt = nowTs;
          }
          tx.set(userRef, profilePatch, { merge: true });

          if (!walletSnap.exists) {
            tx.set(walletRef, {
              userId: caller.uid,
              uid: caller.uid,
              mainBalance: 0,
              bonusBalance: 5,
              winningBalance: 0,
              totalBalance: 5,
              totalDeposited: 0,
              totalWithdrawn: 0,
              totalWon: 0,
              createdAt: nowTs,
              updatedAt: nowTs,
            });
            tx.set(welcomeTxRef, {
              id: welcomeTxRef.id,
              transactionId: welcomeTxRef.id,
              userId: caller.uid,
              uid: caller.uid,
              type: "REFERRAL_BONUS",
              amount: 5,
              balanceType: "BONUS",
              title: "Sign-up Bonus",
              description: "₹5 Sign-up Bonus credited to wallet",
              status: "SUCCESS",
              createdAt: nowTs,
              updatedAt: nowTs,
            });
          }
        });
      } catch (txErr) {
        if (txErr && txErr.code === "DUPLICATE_FF_UID") {
          res.status(409).json({
            success: false,
            code: "DUPLICATE_FF_UID",
            message: txErr.message,
          });
          return;
        }
        throw txErr;
      }

      // Keep referral_codes, email_registry, and mobile_registry indexes in sync
      const emailHash = sha256Hex(caller.email);
      const indexWrites = [
        db.collection("referral_codes").doc(finalReferralCode).set(
          {
            referralCode: finalReferralCode,
            ownerName: ffName,
            referrerId: caller.uid,
            updatedAt: nowTs,
          },
          { merge: true }
        ),
        db.collection("email_registry").doc(emailHash).set(
          { registered: true, createdAt: nowTs },
          { merge: true }
        ),
        db.collection("email_registry").doc(ffUidHash).set(
          { registered: true, createdAt: nowTs },
          { merge: true }
        ),
      ];
      if (mobileNumber) {
        const mobileHash = sha256Hex(mobileNumber);
        indexWrites.push(
          db.collection("mobile_registry").doc(mobileHash).set(
            { registered: true, userId: caller.uid, createdAt: nowTs },
            { merge: true }
          )
        );
      }
      await Promise.all(indexWrites);

      res.status(200).json({
        success: true,
        userId: caller.uid,
        referralCode: finalReferralCode,
        appliedReferralCode,
      });
    } catch (err) {
      console.error("[MOIN_COMPLETE_REGISTRATION]", err && err.message ? err.message : err);
      res.status(500).json({
        success: false,
        message: "Unable to save your profile right now. Please try again in a moment.",
      });
    }
  }
);

exports.applyReferralCode = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({
          success: false,
          code: caller.code || "ACCOUNT_BLOCKED",
          message: caller.message,
          blockReason: caller.blockReason || "",
          supportEmail: caller.supportEmail || "moinbattlehelp@gmail.com",
        });
        return;
      }

      const integrity = await enforceAppIntegrity(req, caller.uid, "apply_referral_code");
      if (!integrity.allowed) {
        res.status(integrity.status || 403).json({
          success: false,
          code: integrity.code || "INTEGRITY_CHECK_FAILED",
          message: integrity.message,
        });
        return;
      }

      const rate = await enforceRateLimit(req, "apply_referral", 8, 10 * 60 * 1000, caller.uid, { failClosed: true });
      if (!rate.allowed) {
        res.status(rate.status || 429).json({ success: false, code: rate.code || "RATE_LIMITED", message: rate.message });
        return;
      }

      const guard = assertRealAccountForFinancialAction(caller.userData || {}, "referral reward");
      if (!guard.allowed) {
        res.status(guard.status).json({ success: false, code: guard.code, message: guard.message });
        return;
      }

      const rawCode = typeof req.body?.referralCode === "string" ? req.body.referralCode : "";
      const cleanCode = normalizeReferralCode(rawCode);
      if (cleanCode.length < 4) {
        res.status(400).json({ success: false, code: "INVALID_REFERRAL_CODE", message: "Invalid referral code. Please check and try again." });
        return;
      }

      const db = admin.firestore();
      let referrerUid = "";
      let ownerName = "Player";
      const idxSnap = await db.collection("referral_codes").doc(cleanCode).get();
      if (idxSnap.exists && idxSnap.data()?.referrerId) {
        referrerUid = String(idxSnap.data().referrerId).trim();
        ownerName = String(idxSnap.data().ownerName || "Player").trim() || "Player";
      } else {
        for (const [field, value] of [
          ["referralCode", cleanCode],
          ["referralCodeUpper", cleanCode],
          ["referralCode", rawCode.trim()],
          ["referralCode", cleanCode.toLowerCase()],
          ["referral_code", cleanCode],
          ["referCode", cleanCode],
        ]) {
          if (!value) continue;
          const q = await db.collection("users").where(field, "==", value).limit(1).get();
          if (!q.empty) {
            referrerUid = q.docs[0].id;
            const d = q.docs[0].data() || {};
            ownerName = String(d.ffName || d.freeFireName || d.fullName || "Player").trim() || "Player";
            break;
          }
        }
      }

      if (!referrerUid) {
        res.status(404).json({ success: false, code: "INVALID_REFERRAL_CODE", message: "Invalid referral code. Please check and try again." });
        return;
      }
      if (referrerUid === caller.uid) {
        res.status(400).json({ success: false, code: "SELF_REFERRAL", message: "You cannot apply your own referral code." });
        return;
      }

      const userRef = db.collection("users").doc(caller.uid);
      const referrerRef = db.collection("users").doc(referrerUid);
      const referrerWalletRef = db.collection("wallets").doc(referrerUid);
      const claimRef = db.collection("referrals").doc(caller.uid);
      const txRef = db.collection("transactions").doc(`referral_${caller.uid}`);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const referralReward = 5;

      await db.runTransaction(async (tx) => {
        const [uSnap, rSnap, rWalletSnap, claimSnap] = await Promise.all([
          tx.get(userRef),
          tx.get(referrerRef),
          tx.get(referrerWalletRef),
          tx.get(claimRef),
        ]);
        const uData = uSnap.exists ? uSnap.data() || {} : {};
        const rData = rSnap.exists ? rSnap.data() || {} : {};

        const liveCallerCheck = assertRealAccountForFinancialAction(uData, "referral reward");
        if (!liveCallerCheck.allowed) {
          const e = new Error(liveCallerCheck.message);
          e.httpStatus = liveCallerCheck.status;
          e.code = liveCallerCheck.code;
          throw e;
        }
        const liveRefCheck = assertRealAccountForFinancialAction(rData, "referral reward");
        if (!rSnap.exists || !liveRefCheck.allowed) {
          const e = new Error("Invalid referral code. Please check and try again.");
          e.httpStatus = 400;
          e.code = "REFERRER_INELIGIBLE";
          throw e;
        }
        if (claimSnap.exists || (typeof uData.referredBy === "string" && uData.referredBy.trim().length > 0)) {
          const e = new Error("A referral code has already been applied to your account.");
          e.httpStatus = 409;
          e.code = "ALREADY_REFERRED";
          throw e;
        }

        const rWallet = rWalletSnap.exists ? rWalletSnap.data() || {} : {};
        const newBonus = Math.round((Number(rWallet.bonusBalance || 0) + referralReward) * 100) / 100;
        const mainBal = Number(rWallet.mainBalance || 0);
        const winBal = Number(rWallet.winningBalance || 0);
        const totalBal = Math.round((mainBal + newBonus + winBal) * 100) / 100;
        const newPlayerName = String(uData.ffName || uData.fullName || "a friend").trim() || "a friend";

        tx.set(userRef, { referredBy: cleanCode, updatedAt: nowTs }, { merge: true });
        tx.set(claimRef, {
          referredUserId: caller.uid,
          referrerId: referrerUid,
          referralCode: cleanCode,
          rewardAmount: referralReward,
          createdAt: nowTs,
        });
        tx.set(
          referrerWalletRef,
          { userId: referrerUid, bonusBalance: newBonus, totalBalance: totalBal, updatedAt: nowTs },
          { merge: true }
        );
        tx.set(
          referrerRef,
          { bonusBalance: newBonus, balance: totalBal, walletBalance: totalBal, updatedAt: nowTs },
          { merge: true }
        );
        tx.set(txRef, {
          id: txRef.id,
          transactionId: txRef.id,
          userId: referrerUid,
          uid: referrerUid,
          type: "REFERRAL_BONUS",
          amount: referralReward,
          balanceType: "BONUS",
          title: "Referral Bonus",
          description: `₹5 Per Refer bonus for inviting ${newPlayerName}`,
          status: "SUCCESS",
          referredUserId: caller.uid,
          createdAt: nowTs,
          updatedAt: nowTs,
        });
      });

      res.status(200).json({ success: true, ownerName, referralCode: cleanCode, rewardAmount: referralReward });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_APPLY_REFERRAL]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        code: err && err.code ? err.code : "REFERRAL_ERROR",
        message: status < 500 ? err.message : "Unable to apply referral code right now.",
      });
    }
  }
);

// ---------------------------------------------------------------------------
// Backend Rate-Limiting Guard (Dual UID + IP Bot / Flood Protection on Firestore rate_limits)
// ---------------------------------------------------------------------------
async function enforceRateLimit(req, scope, maxRequests, windowMs, uid = "", failClosed = false) {
  const db = admin.firestore();
  const outcome = await evaluateDualRateLimit({
    db,
    req,
    scope,
    maxRequests,
    windowMs,
    uid,
    failClosed,
    serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
  });
  if (!outcome.allowed) {
    try {
      await recordSecurityEvent({
        db,
        type: outcome.locked ? "RATE_LIMIT_LOCKOUT" : "RATE_LIMIT_EXCEEDED",
        severity: outcome.locked ? "HIGH" : "MEDIUM",
        uid,
        ip: extractClientIp(req),
        action: scope,
        reason: outcome.message || "Rate limit exceeded",
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
      });
    } catch (_) {}
  }
  return outcome;
}

// ---------------------------------------------------------------------------
// Admin Withdrawal Approval / Rejection (Single-Transaction In-Place Update)
// ---------------------------------------------------------------------------
exports.adminApproveWithdrawal = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const adminCaller = await verifyAdminCaller(req);
      if (!adminCaller.ok) {
        res.status(adminCaller.status).json({ success: false, message: adminCaller.message });
        return;
      }
      const withdrawalId = typeof req.body?.withdrawalId === "string" ? req.body.withdrawalId.trim() : "";
      const paymentReference = typeof req.body?.paymentReference === "string"
        ? req.body.paymentReference.trim().slice(0, 120)
        : "";
      if (!withdrawalId) {
        res.status(400).json({ success: false, message: "withdrawalId is required." });
        return;
      }

      const db = admin.firestore();
      const wRef = db.collection("withdrawals").doc(withdrawalId);
      const guardRef = db.collection("wallet_credits").doc(`${withdrawalId}_withdrawal_action`);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      const result = await db.runTransaction(async (tx) => {
        const [wSnap, guardSnap] = await Promise.all([tx.get(wRef), tx.get(guardRef)]);
        if (!wSnap.exists) {
          const e = new Error("Withdrawal record not found.");
          e.httpStatus = 404;
          throw e;
        }
        const wData = { id: wSnap.id, ...(wSnap.data() || {}) };
        const userId = String(wData.userId || wData.uid || "").trim();
        const userRef = db.collection("users").doc(userId);
        const walletRef = db.collection("wallets").doc(userId);
        const canonicalTxId = String(wData.transactionId || "").trim() || `withdrawal_${withdrawalId}`;
        const txRef = db.collection("transactions").doc(canonicalTxId);

        const [uSnap, walletSnap, txSnap] = await Promise.all([
          tx.get(userRef),
          tx.get(walletRef),
          tx.get(txRef),
        ]);
        const decision = evaluateWithdrawalApprovalDecision({
          withdrawalData: wData,
          userData: uSnap.exists ? uSnap.data() || {} : {},
          actionGuardExists: guardSnap.exists,
        });
        if (!decision.allowed) {
          const e = new Error(decision.message);
          e.httpStatus = decision.status;
          e.code = decision.code;
          throw e;
        }

        const wdAmount = Number(wData.amount || 0);
        const wdUpdates = {
          status: "SUCCESS",
          approvalProcessed: true,
          transactionId: txRef.id,
          approvedAt: nowTs,
          processedAt: nowTs,
          approvedBy: adminCaller.email || adminCaller.uid,
          updatedAt: nowTs,
        };
        if (paymentReference) wdUpdates.paymentReference = paymentReference;
        tx.update(wRef, wdUpdates);

        tx.set(guardRef, {
          action: "APPROVED",
          withdrawalId,
          userId,
          amount: wdAmount,
          paymentReference,
          processedBy: adminCaller.email || adminCaller.uid,
          createdAt: nowTs,
        });

        if (walletSnap.exists) {
          const prevWithdrawn = Number(walletSnap.data()?.totalWithdrawn || 0);
          tx.update(walletRef, {
            totalWithdrawn: Math.round((prevWithdrawn + wdAmount) * 100) / 100,
            updatedAt: nowTs,
          });
        }

        // Update ONLY the existing single withdrawal transaction in-place (NEVER create a second SUCCESS doc!)
        if (txSnap.exists) {
          const txUpdates = {
            status: "SUCCESS",
            withdrawalId,
            processedAt: nowTs,
            updatedAt: nowTs,
          };
          if (paymentReference) txUpdates.paymentReference = paymentReference;
          tx.update(txRef, txUpdates);
        }

        return { userId, wdAmount, transactionId: txRef.id };
      });

      const notifId = `${result.userId}_${withdrawalId}_SUCCESS`;
      await db.collection("notifications").doc(notifId).set({
        userId: result.userId,
        title: "Withdrawal Successful!",
        message: `Your withdrawal of ₹${result.wdAmount.toFixed(2)} has been approved and paid!${paymentReference ? ` (Ref: ${paymentReference})` : ""}`,
        type: "WALLET",
        targetScreen: "wallet",
        eventId: notifId,
        read: false,
        createdAt: nowTs,
      });

      await writeAdminLog(
        adminCaller,
        "APPROVE_WITHDRAWAL",
        "withdrawals",
        withdrawalId,
        `Approved withdrawal ${withdrawalId} of ₹${result.wdAmount}`,
        { userId: result.userId, amount: result.wdAmount, paymentReference }
      );

      res.status(200).json({ success: true, withdrawalId, transactionId: result.transactionId, status: "SUCCESS" });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_ADMIN_APPROVE_WITHDRAWAL]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        code: err && err.code ? err.code : "WITHDRAWAL_APPROVE_ERROR",
        message: status < 500 ? err.message : "Unable to approve withdrawal right now.",
      });
    }
  }
);

// ---------------------------------------------------------------------------
// Real-Time Support Tickets & Chat (Admin-Only Close, Permanently Locked)
// ---------------------------------------------------------------------------
exports.createSupportTicket = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code, message: caller.message });
        return;
      }
      const rate = await enforceRateLimit(req, "support_ticket_create", 5, 10 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const category = typeof req.body?.category === "string" ? req.body.category.trim().slice(0, 60) : "General";
      const subject = typeof req.body?.subject === "string" ? req.body.subject.trim().slice(0, 200) : "";
      const message = typeof req.body?.message === "string" ? req.body.message.trim().slice(0, 2000) : "";
      if (!subject || !message) {
        res.status(400).json({ success: false, message: "Subject and message are required." });
        return;
      }

      const db = admin.firestore();
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const ticketRef = db.collection("support_tickets").doc();
      const msgRef = ticketRef.collection("messages").doc();
      const userName = String(
        caller.userData?.ffName || caller.userData?.fullName || caller.email || "Player"
      ).trim();

      const batch = db.batch();
      batch.set(ticketRef, {
        id: ticketRef.id,
        ticketId: ticketRef.id,
        userId: caller.uid,
        uid: caller.uid,
        userName,
        userEmail: caller.email || "",
        email: caller.email || "",
        category,
        subject,
        message,
        lastMessage: message,
        lastSenderRole: "USER",
        status: "OPEN",
        adminReply: "",
        unreadByAdmin: true,
        unreadByUser: false,
        closedAt: null,
        closedBy: "",
        createdAt: nowTs,
        updatedAt: nowTs,
      });
      batch.set(msgRef, {
        id: msgRef.id,
        ticketId: ticketRef.id,
        senderId: caller.uid,
        senderRole: "USER",
        senderName: userName,
        message,
        createdAt: nowTs,
      });
      await batch.commit();

      res.status(200).json({ success: true, ticketId: ticketRef.id, status: "OPEN" });
    } catch (err) {
      console.error("[MOIN_CREATE_SUPPORT_TICKET]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to create support ticket right now." });
    }
  }
);

exports.sendSupportTicketMessage = onRequest(
  {
    region: REGION,
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const authHeader = req.headers.authorization || "";
      const match = authHeader.match(/^Bearer\s+(.+)$/i);
      if (!match) {
        res.status(401).json({ success: false, message: "Missing authorization token." });
        return;
      }
      const decoded = await admin.auth().verifyIdToken(match[1].trim(), true);
      const callerUid = decoded.uid;
      const callerEmail = String(decoded.email || "").trim().toLowerCase();

      const rate = await enforceRateLimit(req, "support_ticket_msg", 30, 60 * 1000, callerUid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const ticketId = typeof req.body?.ticketId === "string" ? req.body.ticketId.trim() : "";
      const message = typeof req.body?.message === "string" ? req.body.message.trim() : "";
      if (!ticketId) {
        res.status(400).json({ success: false, message: "ticketId is required." });
        return;
      }

      const db = admin.firestore();
      const adminCheck = await verifyAdminCaller(req);
      const isAdmin = adminCheck.ok;
      const [userSnap, ticketSnap] = await Promise.all([
        db.collection("users").doc(callerUid).get(),
        db.collection("support_tickets").doc(ticketId).get(),
      ]);
      const callerUserData = userSnap.exists ? userSnap.data() || {} : {};
      const ticketData = ticketSnap.exists ? ticketSnap.data() || {} : null;

      const evalRes = evaluateSupportTicketMessage({
        ticketData,
        callerUid,
        callerUserData,
        isAdmin,
        message,
      });
      if (!evalRes.allowed) {
        res.status(evalRes.status).json({ success: false, code: evalRes.code, message: evalRes.message });
        return;
      }

      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const ticketRef = db.collection("support_tickets").doc(ticketId);
      const msgRef = ticketRef.collection("messages").doc();
      const senderName = isAdmin
        ? "Support Team"
        : String(callerUserData.ffName || callerUserData.fullName || callerEmail || "Player").trim();

      const ticketUpdate = {
        lastMessage: evalRes.cleanMessage,
        lastSenderRole: evalRes.senderRole,
        unreadByAdmin: !isAdmin,
        unreadByUser: isAdmin,
        updatedAt: nowTs,
      };
      if (isAdmin) {
        ticketUpdate.adminReply = evalRes.cleanMessage;
      }

      const batch = db.batch();
      batch.set(msgRef, {
        id: msgRef.id,
        ticketId,
        senderId: callerUid,
        senderRole: evalRes.senderRole,
        senderName,
        message: evalRes.cleanMessage,
        createdAt: nowTs,
      });
      batch.update(ticketRef, ticketUpdate);
      await batch.commit();

      if (isAdmin && evalRes.ownerUid) {
        await db.collection("notifications").add({
          userId: evalRes.ownerUid,
          title: "Support Team Replied",
          message: `Ticket #${ticketId.slice(-6)}: ${evalRes.cleanMessage.slice(0, 120)}`,
          type: "SUPPORT",
          targetScreen: "profile",
          ticketId,
          read: false,
          createdAt: nowTs,
        });
      }

      res.status(200).json({ success: true, ticketId, messageId: msgRef.id, senderRole: evalRes.senderRole });
    } catch (err) {
      console.error("[MOIN_SEND_SUPPORT_MSG]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to send support message right now." });
    }
  }
);

exports.adminUpdateSupportTicketStatus = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const adminCaller = await verifyAdminCaller(req);
      const ticketId = typeof req.body?.ticketId === "string" ? req.body.ticketId.trim() : "";
      const nextStatus = typeof req.body?.status === "string" ? req.body.status : "";
      const adminReply = typeof req.body?.adminReply === "string" ? req.body.adminReply.trim().slice(0, 2000) : "";

      if (!ticketId) {
        res.status(400).json({ success: false, message: "ticketId is required." });
        return;
      }

      const db = admin.firestore();
      const ticketRef = db.collection("support_tickets").doc(ticketId);
      const ticketSnap = await ticketRef.get();
      const ticketData = ticketSnap.exists ? ticketSnap.data() || {} : null;
      const decision = evaluateSupportTicketStatusTransition({
        ticketData,
        nextStatus,
        isAdmin: adminCaller.ok,
      });
      if (!decision.allowed) {
        res.status(decision.status).json({ success: false, code: decision.code, message: decision.message });
        return;
      }

      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const updates = {
        status: decision.normalizedStatus,
        unreadByUser: true,
        unreadByAdmin: false,
        updatedAt: nowTs,
      };
      if (adminReply) {
        updates.adminReply = adminReply;
        updates.lastMessage = adminReply;
        updates.lastSenderRole = "ADMIN";
      }
      if (decision.isClosing) {
        updates.closedAt = nowTs;
        updates.closedBy = adminCaller.email || adminCaller.uid;
      }

      const batch = db.batch();
      batch.update(ticketRef, updates);
      if (adminReply) {
        const msgRef = ticketRef.collection("messages").doc();
        batch.set(msgRef, {
          id: msgRef.id,
          ticketId,
          senderId: adminCaller.uid,
          senderRole: "ADMIN",
          senderName: "Support Team",
          message: adminReply,
          createdAt: nowTs,
        });
      }
      await batch.commit();

      const ownerUid = String(ticketData.userId || ticketData.uid || "").trim();
      if (ownerUid) {
        const statusMsg = decision.isClosing
          ? `Your support ticket #${ticketId.slice(-6)} has been closed by Admin.`
          : `Your support ticket #${ticketId.slice(-6)} status changed to ${decision.normalizedStatus}.`;
        await db.collection("notifications").add({
          userId: ownerUid,
          title: decision.isClosing ? "Support Ticket Closed" : "Support Ticket Updated",
          message: adminReply ? `${statusMsg} Reply: ${adminReply.slice(0, 100)}` : statusMsg,
          type: "SUPPORT",
          targetScreen: "profile",
          ticketId,
          read: false,
          createdAt: nowTs,
        });
      }

      await writeAdminLog(
        adminCaller,
        "UPDATE_SUPPORT_TICKET_STATUS",
        "support_tickets",
        ticketId,
        `Updated ticket ${ticketId} to ${decision.normalizedStatus}`,
        { status: decision.normalizedStatus }
      );

      res.status(200).json({ success: true, ticketId, status: decision.normalizedStatus });
    } catch (err) {
      console.error("[MOIN_ADMIN_TICKET_STATUS]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to update ticket status right now." });
    }
  }
);

// ---------------------------------------------------------------------------
// Admin Manual UPI Deposit Approval & Rejection (Atomic Idempotent Ledger)
// ---------------------------------------------------------------------------
exports.adminApproveDeposit = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const adminCaller = await verifyAdminCaller(req);
      if (!adminCaller.ok) {
        res.status(adminCaller.status).json({ success: false, message: adminCaller.message });
        return;
      }
      const depositId = typeof req.body?.depositId === "string" ? req.body.depositId.trim() : "";
      if (!depositId) {
        res.status(400).json({ success: false, message: "depositId is required." });
        return;
      }

      const db = admin.firestore();
      const depRef = db.collection("deposits").doc(depositId);
      const guardRef = db.collection("wallet_credits").doc(`${depositId}_deposit_credit`);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      const outcome = await db.runTransaction(async (tx) => {
        const [depSnap, guardSnap] = await Promise.all([tx.get(depRef), tx.get(guardRef)]);
        if (!depSnap.exists) {
          const e = new Error("Deposit request not found.");
          e.httpStatus = 404;
          throw e;
        }
        const dep = depSnap.data() || {};
        const statusUpper = String(dep.status || "PENDING").trim().toUpperCase();
        if (guardSnap.exists || dep.balanceCredited === true || statusUpper === "APPROVED" || statusUpper === "SUCCESS") {
          const e = new Error("This deposit has already been credited.");
          e.httpStatus = 409;
          e.code = "ALREADY_CREDITED";
          throw e;
        }
        if (statusUpper === "REJECTED" || statusUpper === "FAILED") {
          const e = new Error("Cannot approve a rejected deposit.");
          e.httpStatus = 409;
          throw e;
        }
        const userId = String(dep.userId || dep.uid || "").trim();
        const amount = Math.round(Number(dep.amount || 0) * 100) / 100;
        if (!userId || !Number.isFinite(amount) || amount <= 0) {
          const e = new Error("Invalid deposit record.");
          e.httpStatus = 400;
          throw e;
        }

        const walletRef = db.collection("wallets").doc(userId);
        const userRef = db.collection("users").doc(userId);
        const txId = String(dep.transactionId || `deposit_${depositId}`).trim();
        const txRef = db.collection("transactions").doc(txId);
        const [walletSnap, userSnap, txSnap] = await Promise.all([
          tx.get(walletRef),
          tx.get(userRef),
          tx.get(txRef),
        ]);
        const userData = userSnap.exists ? userSnap.data() || {} : {};
        const finGuard = assertRealAccountForFinancialAction(userData, "deposit approval");
        if (!finGuard.allowed) {
          const e = new Error(finGuard.message);
          e.httpStatus = finGuard.status;
          throw e;
        }

        const wData = walletSnap.exists ? walletSnap.data() || {} : {};
        const nextMain = Math.round((Number(wData.mainBalance || 0) + amount) * 100) / 100;
        const curBonus = Number(wData.bonusBalance || 0);
        const curWin = Number(wData.winningBalance || 0);
        const nextTotal = Math.round((nextMain + curBonus + curWin) * 100) / 100;
        const nextTotalDeposited = Math.round((Number(wData.totalDeposited || 0) + amount) * 100) / 100;

        tx.set(
          walletRef,
          {
            userId,
            uid: userId,
            mainBalance: nextMain,
            bonusBalance: curBonus,
            winningBalance: curWin,
            walletBalance: nextTotal,
            totalDeposited: nextTotalDeposited,
            updatedAt: nowTs,
          },
          { merge: true }
        );
        if (userSnap.exists) {
          tx.update(userRef, {
            mainBalance: nextMain,
            walletBalance: nextTotal,
            balance: nextTotal,
            totalDeposited: nextTotalDeposited,
            updatedAt: nowTs,
          });
        }
        tx.update(depRef, {
          status: "APPROVED",
          balanceCredited: true,
          approvedBy: adminCaller.email || adminCaller.uid,
          approvedAt: nowTs,
          processedAt: nowTs,
          creditedAt: nowTs,
          updatedAt: nowTs,
        });
        tx.set(guardRef, {
          depositId,
          userId,
          amount,
          action: "APPROVED",
          processedBy: adminCaller.email || adminCaller.uid,
          createdAt: nowTs,
        });
        if (txSnap.exists) {
          tx.update(txRef, {
            status: "SUCCESS",
            updatedBalance: nextTotal,
            processedAt: nowTs,
            updatedAt: nowTs,
          });
        } else {
          tx.set(txRef, {
            id: txId,
            transactionId: txId,
            userId,
            uid: userId,
            type: "DEPOSIT",
            gateway: "manual_upi",
            paymentMethod: "MANUAL_UPI",
            amount,
            balanceType: "MAIN",
            status: "SUCCESS",
            depositId,
            updatedBalance: nextTotal,
            title: "Manual UPI Deposit",
            description: `Manual UPI • UTR: ${dep.utr || ""}`,
            createdAt: nowTs,
            updatedAt: nowTs,
          });
        }
        return { userId, amount, nextMain, nextTotal };
      });

      await writeAdminLog(
        adminCaller,
        "APPROVE_DEPOSIT",
        "deposits",
        depositId,
        `Approved Manual UPI deposit ${depositId} of ₹${outcome.amount}`,
        { userId: outcome.userId, amount: outcome.amount }
      );
      res.status(200).json({ success: true, depositId, status: "APPROVED", ...outcome });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_ADMIN_APPROVE_DEPOSIT]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        code: err?.code || "DEPOSIT_APPROVE_ERROR",
        message: status < 500 ? err.message : "Unable to approve deposit right now.",
      });
    }
  }
);

exports.adminRejectDeposit = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const adminCaller = await verifyAdminCaller(req);
      if (!adminCaller.ok) {
        res.status(adminCaller.status).json({ success: false, message: adminCaller.message });
        return;
      }
      const depositId = typeof req.body?.depositId === "string" ? req.body.depositId.trim() : "";
      const reason = typeof req.body?.reason === "string" ? req.body.reason.trim().slice(0, 200) : "Payment verification failed";
      if (!depositId) {
        res.status(400).json({ success: false, message: "depositId is required." });
        return;
      }

      const db = admin.firestore();
      const depRef = db.collection("deposits").doc(depositId);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      const outcome = await db.runTransaction(async (tx) => {
        const depSnap = await tx.get(depRef);
        if (!depSnap.exists) {
          const e = new Error("Deposit request not found.");
          e.httpStatus = 404;
          throw e;
        }
        const dep = depSnap.data() || {};
        const statusUpper = String(dep.status || "PENDING").trim().toUpperCase();
        if (dep.balanceCredited === true || statusUpper === "APPROVED" || statusUpper === "SUCCESS") {
          const e = new Error("Cannot reject an already approved deposit.");
          e.httpStatus = 409;
          throw e;
        }
        const txId = String(dep.transactionId || `deposit_${depositId}`).trim();
        const txRef = db.collection("transactions").doc(txId);
        const txSnap = await tx.get(txRef);
        tx.update(depRef, {
          status: "REJECTED",
          rejectionReason: reason,
          adminRemark: reason,
          reviewedBy: adminCaller.email || adminCaller.uid,
          reviewedAt: nowTs,
          processedAt: nowTs,
          updatedAt: nowTs,
        });
        if (txSnap.exists) {
          tx.update(txRef, {
            status: "FAILED",
            rejectionReason: reason,
            processedAt: nowTs,
            updatedAt: nowTs,
          });
        }
        return { userId: String(dep.userId || dep.uid || ""), amount: Number(dep.amount || 0) };
      });

      await writeAdminLog(
        adminCaller,
        "REJECT_DEPOSIT",
        "deposits",
        depositId,
        `Rejected deposit ${depositId}: ${reason}`,
        { userId: outcome.userId, amount: outcome.amount, reason }
      );
      res.status(200).json({ success: true, depositId, status: "REJECTED" });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_ADMIN_REJECT_DEPOSIT]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        message: status < 500 ? err.message : "Unable to reject deposit right now.",
      });
    }
  }
);

exports.adminRejectWithdrawal = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const adminCaller = await verifyAdminCaller(req);
      if (!adminCaller.ok) {
        res.status(adminCaller.status).json({ success: false, message: adminCaller.message });
        return;
      }
      const withdrawalId = typeof req.body?.withdrawalId === "string" ? req.body.withdrawalId.trim() : "";
      const reason = typeof req.body?.reason === "string" ? req.body.reason.trim().slice(0, 200) : "Withdrawal rejected by Admin";
      if (!withdrawalId) {
        res.status(400).json({ success: false, message: "withdrawalId is required." });
        return;
      }

      const db = admin.firestore();
      const wRef = db.collection("withdrawals").doc(withdrawalId);
      const guardRef = db.collection("wallet_credits").doc(`${withdrawalId}_withdrawal_action`);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      const outcome = await db.runTransaction(async (tx) => {
        const [wSnap, guardSnap] = await Promise.all([tx.get(wRef), tx.get(guardRef)]);
        if (!wSnap.exists) {
          const e = new Error("Withdrawal request not found.");
          e.httpStatus = 404;
          throw e;
        }
        const w = wSnap.data() || {};
        const statusUpper = String(w.status || "PENDING").trim().toUpperCase();
        if (guardSnap.exists || w.refundProcessed === true || statusUpper === "SUCCESS" || statusUpper === "APPROVED" || statusUpper === "REJECTED") {
          const e = new Error("Withdrawal has already been processed.");
          e.httpStatus = 409;
          throw e;
        }
        const userId = String(w.userId || w.uid || "").trim();
        const amount = Math.round(Number(w.amount || 0) * 100) / 100;
        const walletRef = db.collection("wallets").doc(userId);
        const userRef = db.collection("users").doc(userId);
        const txId = String(w.transactionId || `withdrawal_${withdrawalId}`).trim();
        const txRef = db.collection("transactions").doc(txId);
        const [walletSnap, userSnap, txSnap] = await Promise.all([
          tx.get(walletRef),
          tx.get(userRef),
          tx.get(txRef),
        ]);
        const wData = walletSnap.exists ? walletSnap.data() || {} : {};
        const nextWin = Math.round((Number(wData.winningBalance || 0) + amount) * 100) / 100;
        const nextTotal = Math.round((Number(wData.mainBalance || 0) + Number(wData.bonusBalance || 0) + nextWin) * 100) / 100;

        tx.set(
          walletRef,
          { winningBalance: nextWin, walletBalance: nextTotal, updatedAt: nowTs },
          { merge: true }
        );
        if (userSnap.exists) {
          tx.update(userRef, {
            winningBalance: nextWin,
            walletBalance: nextTotal,
            balance: nextTotal,
            updatedAt: nowTs,
          });
        }
        tx.update(wRef, {
          status: "REJECTED",
          refundProcessed: true,
          rejectionReason: reason,
          reviewedBy: adminCaller.email || adminCaller.uid,
          processedAt: nowTs,
          updatedAt: nowTs,
        });
        tx.set(guardRef, {
          action: "REJECTED_REFUNDED",
          withdrawalId,
          userId,
          amount,
          reason,
          processedBy: adminCaller.email || adminCaller.uid,
          createdAt: nowTs,
        });
        if (txSnap.exists) {
          tx.update(txRef, {
            status: "FAILED",
            rejectionReason: reason,
            updatedBalance: nextTotal,
            processedAt: nowTs,
            updatedAt: nowTs,
          });
        }
        return { userId, amount };
      });

      await writeAdminLog(
        adminCaller,
        "REJECT_WITHDRAWAL",
        "withdrawals",
        withdrawalId,
        `Rejected withdrawal ${withdrawalId} and refunded ₹${outcome.amount}`,
        { userId: outcome.userId, amount: outcome.amount, reason }
      );
      res.status(200).json({ success: true, withdrawalId, status: "REJECTED", refunded: true });
    } catch (err) {
      const status = err && err.httpStatus ? err.httpStatus : 500;
      console.error("[MOIN_ADMIN_REJECT_WITHDRAWAL]", err && err.message ? err.message : err);
      res.status(status).json({
        success: false,
        message: status < 500 ? err.message : "Unable to reject withdrawal right now.",
      });
    }
  }
);

// ---------------------------------------------------------------------------
// Private Room ID & Password Release (Admin) + Authorized Retrieval (Joined Users Only)
// ---------------------------------------------------------------------------
exports.adminReleaseRoom = onRequest(
  {
    region: REGION,
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const adminCaller = await verifyAdminCaller(req);
      if (!adminCaller.ok) {
        res.status(adminCaller.status).json({ success: false, message: adminCaller.message });
        return;
      }
      const tournamentId = typeof req.body?.tournamentId === "string" ? req.body.tournamentId.trim() : "";
      const roomId = typeof req.body?.roomId === "string" ? req.body.roomId.trim().slice(0, 64) : "";
      const roomPassword = typeof req.body?.roomPassword === "string" ? req.body.roomPassword.trim().slice(0, 64) : "";
      if (!tournamentId || !roomId) {
        res.status(400).json({ success: false, message: "tournamentId and roomId are required." });
        return;
      }

      const db = admin.firestore();
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const batch = db.batch();
      batch.set(
        db.collection("room_credentials").doc(tournamentId),
        {
          tournamentId,
          roomId,
          roomPassword,
          releasedBy: adminCaller.email || adminCaller.uid,
          releasedAt: nowTs,
          updatedAt: nowTs,
        },
        { merge: true }
      );
      batch.update(db.collection("tournaments").doc(tournamentId), {
        roomId: "",
        roomPassword: "",
        roomReleased: true,
        status: "live",
        updatedAt: nowTs,
      });
      await batch.commit();

      const regsSnap = await db.collection("registrations").where("tournamentId", "==", tournamentId).get();
      const joinedUids = [...new Set(regsSnap.docs.map((d) => String(d.data()?.userId || "")).filter(Boolean))];
      await Promise.all(
        joinedUids.map((uid) => {
          const notifId = `${uid}_${tournamentId}_LIVE`;
          return db.collection("notifications").doc(notifId).set(
            {
              userId: uid,
              title: "Your match is now LIVE!",
              message: "Your match is now LIVE! Tap to view Room ID & Password.",
              type: "MATCH",
              targetScreen: "my_matches",
              targetId: tournamentId,
              eventId: notifId,
              read: false,
              createdAt: nowTs,
            },
            { merge: true }
          );
        })
      );

      await writeAdminLog(
        adminCaller,
        "RELEASE_ROOM_CREDENTIALS",
        "room_credentials",
        tournamentId,
        `Released private room credentials for match ${tournamentId} (${joinedUids.length} players notified)`,
        { tournamentId, notifiedCount: joinedUids.length }
      );
      res.status(200).json({ success: true, tournamentId, roomReleased: true, notifiedCount: joinedUids.length });
    } catch (err) {
      console.error("[MOIN_ADMIN_RELEASE_ROOM]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to release room details right now." });
    }
  }
);

exports.getMatchRoomCredentials = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const integrity = await enforceAppIntegrity(req, caller.uid, "get_room_credentials");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "get_room_credentials", 30, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const tournamentId = typeof req.body?.tournamentId === "string" ? req.body.tournamentId.trim() : "";
      if (!tournamentId) {
        res.status(400).json({ success: false, message: "tournamentId is required." });
        return;
      }

      const db = admin.firestore();
      const regSnap = await db.collection("registrations").doc(`${tournamentId}_${caller.uid}`).get();
      if (!regSnap.exists) {
        await recordSecurityEvent({
          db,
          type: "UNAUTHORIZED_ROOM_ACCESS_ATTEMPT",
          severity: "MEDIUM",
          uid: caller.uid,
          ip: extractClientIp(req),
          action: "get_room_credentials",
          reason: "Non-joined user attempted to fetch Room ID & Password",
          metadata: { tournamentId },
          serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
        });
        res.status(403).json({
          success: false,
          code: "NOT_JOINED",
          message: "Room ID and Password are only visible to players who joined this match.",
        });
        return;
      }

      const credSnap = await db.collection("room_credentials").doc(tournamentId).get();
      if (!credSnap.exists) {
        res.status(404).json({ success: false, code: "ROOM_NOT_RELEASED", message: "Room details have not been released yet." });
        return;
      }
      const cred = credSnap.data() || {};
      res.status(200).json({
        success: true,
        tournamentId,
        roomId: String(cred.roomId || ""),
        roomPassword: String(cred.roomPassword || ""),
      });
    } catch (err) {
      console.error("[MOIN_GET_ROOM_CREDENTIALS]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to load room details right now." });
    }
  }
);

// ===========================================================================
// MATCH SLOT TEAM INVITATION SYSTEM (30-MIN COUNTDOWN + ATOMIC ACCEPT PAYMENT)
// ===========================================================================

async function enforceTeamAppIntegrity(req, uid, action) {
  const db = admin.firestore();
  const configuredMode = String(process.env.INTEGRITY_ENFORCEMENT_MODE || "").trim().toLowerCase();
  const effectiveMode = configuredMode || "adaptive";
  return verifyAppIntegrity({
    req,
    uid,
    action,
    enforcementMode: effectiveMode,
    verifyAppCheckToken: async (token) => admin.appCheck().verifyToken(token),
    decodePlayIntegrityToken: async (integrityToken) =>
      decodePlayIntegrityTokenViaGoogleApi({
        integrityToken,
        packageName: process.env.PLAY_INTEGRITY_PACKAGE_NAME || "moin.battle.app",
        getAccessToken: getGoogleCloudAccessToken,
      }),
    recordEvent: async (evt) =>
      recordSecurityEvent({
        db,
        ...evt,
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
      }),
  });
}

async function sendSlotInvitePushNotification({ targetUserId, title, message, data = {} }) {
  if (!targetUserId) return;
  try {
    const db = admin.firestore();
    const userRef = db.collection("users").doc(targetUserId);
    const [uSnap, subSnap] = await Promise.all([
      userRef.get(),
      userRef.collection("fcmTokens").where("active", "==", true).limit(10).get(),
    ]);
    const tokenSet = new Set();
    if (uSnap.exists) {
      const uData = uSnap.data() || {};
      if (typeof uData.fcmToken === "string" && uData.fcmToken.trim()) {
        tokenSet.add(uData.fcmToken.trim());
      }
      if (Array.isArray(uData.fcmTokens)) {
        for (const t of uData.fcmTokens) {
          if (typeof t === "string" && t.trim()) tokenSet.add(t.trim());
        }
      }
    }
    for (const d of subSnap.docs) {
      const tok = String((d.data() || {}).token || "").trim();
      if (tok) tokenSet.add(tok);
    }
    const tokens = Array.from(tokenSet);
    if (tokens.length === 0) return;

    const stringData = {};
    for (const [k, v] of Object.entries(data || {})) {
      stringData[k] = String(v ?? "");
    }
    await admin.messaging().sendEachForMulticast({
      tokens,
      notification: { title, body: message },
      data: stringData,
      android: { priority: "high" },
    });
  } catch (err) {
    console.warn("[MOIN_SLOT_INVITE_FCM] non-fatal push warning:", err && err.message ? err.message : err);
  }
}

function sendSlotInviteErrorResponse(res, err, fallbackMessage, logTag) {
  const status = Number(err && err.httpStatus) || 500;
  if (status >= 500) {
    console.error(`[${logTag}]`, err && err.message ? err.message : err);
  }
  const payload = {
    success: false,
    code: (err && err.code) || "INTERNAL_ERROR",
    message: status < 500 && err && err.message ? err.message : fallbackMessage,
  };
  if (err && typeof err.requiredAmount === "number") {
    payload.requiredAmount = err.requiredAmount;
    payload.availableBalance = err.availableBalance;
    payload.shortfall = err.shortfall;
  }
  res.status(status).json(payload);
}

/**
 * Searches Moin Battle's registered user database by Free Fire UID.
 * Returns verified registered Player Name & UID, or 404 Player Not Found.
 */
exports.searchPlayerByFfUid = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const integrity = await enforceTeamAppIntegrity(req, caller.uid, "slot_invite_search_uid");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "slot_invite_search_uid", 35, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const targetFfUid =
        typeof req.body?.targetFfUid === "string" || typeof req.body?.targetFfUid === "number"
          ? String(req.body.targetFfUid)
          : "";

      const result = await executeSearchPlayerByFfUid({
        db: admin.firestore(),
        callerUid: caller.uid,
        targetFfUid,
      });
      res.status(200).json(result);
    } catch (err) {
      sendSlotInviteErrorResponse(res, err, "Unable to search Free Fire UID right now.", "MOIN_SEARCH_FF_UID");
    }
  }
);

/**
 * Sends a FREE match slot invitation for an empty teammate slot (30-min server-timestamp reservation).
 */
exports.sendMatchSlotInvite = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const integrity = await enforceTeamAppIntegrity(req, caller.uid, "slot_invite_send");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "slot_invite_send", 25, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const tournamentId = typeof req.body?.tournamentId === "string" ? req.body.tournamentId.trim() : "";
      const teamNumber = Number(req.body?.teamNumber || 0);
      const slotNumber = Number(req.body?.slotNumber || 0);
      const targetFfUid =
        typeof req.body?.targetFfUid === "string" || typeof req.body?.targetFfUid === "number"
          ? String(req.body.targetFfUid)
          : "";

      const result = await executeSendMatchSlotInvite({
        db: admin.firestore(),
        callerUid: caller.uid,
        tournamentId,
        teamNumber,
        slotNumber,
        targetFfUid,
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
        sendPushFn: sendSlotInvitePushNotification,
      });
      res.status(200).json(result);
    } catch (err) {
      sendSlotInviteErrorResponse(res, err, "Unable to send match slot invitation right now.", "MOIN_SEND_SLOT_INVITE");
    }
  }
);

/**
 * Receiver accepts a match slot invitation with atomic server-side wallet verification,
 * entry fee deduction, slot assignment, idempotency, and inviter notification.
 */
exports.acceptMatchSlotInvite = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const integrity = await enforceTeamAppIntegrity(req, caller.uid, "slot_invite_accept");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "slot_invite_accept", 15, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const inviteId = typeof req.body?.inviteId === "string" ? req.body.inviteId.trim() : "";
      const idempotencyKey = typeof req.body?.idempotencyKey === "string" ? req.body.idempotencyKey.trim() : "";

      const result = await executeAcceptMatchSlotInvite({
        db: admin.firestore(),
        callerUid: caller.uid,
        inviteId,
        idempotencyKey,
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
        sendPushFn: sendSlotInvitePushNotification,
      });
      res.status(200).json(result);
    } catch (err) {
      sendSlotInviteErrorResponse(res, err, "Unable to accept team invitation right now.", "MOIN_ACCEPT_SLOT_INVITE");
    }
  }
);

/**
 * Receiver rejects a PENDING match slot invitation, freeing the reserved slot immediately and notifying inviter.
 */
exports.rejectMatchSlotInvite = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 20,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const integrity = await enforceTeamAppIntegrity(req, caller.uid, "slot_invite_reject");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "slot_invite_reject", 25, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const inviteId = typeof req.body?.inviteId === "string" ? req.body.inviteId.trim() : "";

      const result = await executeRejectMatchSlotInvite({
        db: admin.firestore(),
        callerUid: caller.uid,
        inviteId,
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
        sendPushFn: sendSlotInvitePushNotification,
      });
      res.status(200).json(result);
    } catch (err) {
      sendSlotInviteErrorResponse(res, err, "Unable to reject team invitation right now.", "MOIN_REJECT_SLOT_INVITE");
    }
  }
);

/**
 * Releases expired (30-min) slot invitations immediately on demand and notifies inviters.
 */
exports.expireStaleMatchSlotInvites = onRequest(
  {
    region: REGION,
    invoker: "public",
    maxInstances: 10,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ success: false, message: "Method not allowed. Use POST." });
      return;
    }
    try {
      const caller = await verifyActiveUnblockedCaller(req);
      if (!caller.ok) {
        res.status(caller.status).json({ success: false, code: caller.code || "FORBIDDEN", message: caller.message });
        return;
      }
      const rate = await enforceRateLimit(req, "slot_invite_expire_sync", 30, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }
      const tournamentId = typeof req.body?.tournamentId === "string" ? req.body.tournamentId.trim() : "";
      const result = await executeExpireStaleSlotInvites({
        db: admin.firestore(),
        tournamentId,
        serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
        sendPushFn: sendSlotInvitePushNotification,
      });
      res.status(200).json(result);
    } catch (err) {
      sendSlotInviteErrorResponse(res, err, "Unable to sync expired invitations right now.", "MOIN_EXPIRE_SLOT_INVITES");
    }
  }
);

/**
 * Scheduled cleanup running every 5 minutes in asia-south1 to expire 30-min invites,
 * release reserved slots, and notify inviters automatically even if the app is closed.
 */
exports.cleanupExpiredMatchSlotInvites = onSchedule(
  {
    region: REGION,
    schedule: "every 5 minutes",
  },
  async () => {
    await executeExpireStaleSlotInvites({
      db: admin.firestore(),
      serverTimestampValue: admin.firestore.FieldValue.serverTimestamp(),
      sendPushFn: sendSlotInvitePushNotification,
    });
  }
);

// ---------------------------------------------------------------------------
// Multi-Payment Gateway Integration (PayU, Razorpay, Cashfree, Lumoupi, Manual UPI)
// ---------------------------------------------------------------------------
const { createPaymentGatewayHandlers } = require("./paymentGatewayFunctions");
const gatewayHandlers = createPaymentGatewayHandlers({
  admin,
  verifyAdminCaller,
  verifyActiveUnblockedCaller,
  assertRealAccountForFinancialAction,
  enforceAppIntegrity,
  enforceRateLimit,
  writeAdminLog,
});

exports.adminManagePaymentGateway = onRequest(
  { region: REGION, invoker: "public", maxInstances: 10 },
  gatewayHandlers.adminManagePaymentGateway
);

exports.createPaymentOrder = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.createPaymentOrder
);

exports.renderGatewayCheckout = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.renderGatewayCheckout
);

exports.verifyPaymentStatus = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.verifyPaymentStatus
);

exports.payuCallback = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  (req, res) => gatewayHandlers.handlePayuCallbackOrWebhook(req, res, { isWebhook: false })
);

exports.payuWebhook = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  (req, res) => gatewayHandlers.handlePayuCallbackOrWebhook(req, res, { isWebhook: true })
);

exports.razorpayCallback = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.handleRazorpayCallback
);

exports.razorpayWebhook = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.handleRazorpayWebhook
);

exports.cashfreeReturn = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.handleCashfreeReturn
);

exports.cashfreeWebhook = onRequest(
  { region: REGION, invoker: "public", maxInstances: 20 },
  gatewayHandlers.handleCashfreeWebhook
);
