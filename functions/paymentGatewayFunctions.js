"use strict";

const crypto = require("node:crypto");
const {
  GATEWAYS,
  ONLINE_GATEWAYS,
  normalizeGatewayWire,
  getGatewayDocId,
  getGatewayDisplayName,
  normalizeMode,
  stripForbiddenSecretFields,
  verifyPayuReverseHash,
  testPayuConnection,
  createPayuCheckoutPayload,
  verifyPayuDepositStatus,
  testRazorpayConnection,
  createRazorpayOrder,
  verifyRazorpayPaymentSignature,
  verifyRazorpayWebhookSignature,
  verifyRazorpayDepositStatus,
  testCashfreeConnection,
  createCashfreeOrder,
  verifyCashfreeWebhookSignature,
  verifyCashfreeDepositStatus,
  testLumoupiConnection,
  createLumoupiServerOrder,
  verifyLumoupiDepositStatus,
  signCheckoutSessionToken,
  verifyCheckoutSessionSignature,
  renderCheckoutPageHtml,
  renderResultPageHtml,
  appendPaymentLog,
  settleVerifiedGatewayDeposit,
  computeGatewayDashboardStats,
} = require("./paymentGatewayService");

function resolveProjectId(admin) {
  return (
    process.env.GCLOUD_PROJECT ||
    process.env.GOOGLE_CLOUD_PROJECT ||
    admin.app().options.projectId ||
    "moinbattle"
  );
}

function buildFunctionUrl(admin, functionName) {
  const projectId = resolveProjectId(admin);
  return `https://asia-south1-${projectId}.cloudfunctions.net/${functionName}`;
}

function setCorsHeaders(req, res, methods = "GET, POST, OPTIONS") {
  const origin = req.headers.origin;
  if (origin) {
    res.set("Access-Control-Allow-Origin", origin);
    res.set("Vary", "Origin");
  }
  res.set("Access-Control-Allow-Methods", methods);
  res.set("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Firebase-AppCheck, X-Play-Integrity");
}

function generateCompactOrderId() {
  // Alphanumeric <= 20 chars: compatible with PayU (<=25), Cashfree (<=45), Razorpay receipt (<=40), Lumoupi
  const tsPart = Date.now().toString(36).toUpperCase();
  const randPart = crypto.randomBytes(3).toString("hex").toUpperCase();
  return `MB${tsPart}${randPart}`;
}

async function getOrCreateCheckoutSigningSecret(db, admin) {
  if (process.env.CHECKOUT_SIGNING_SECRET && process.env.CHECKOUT_SIGNING_SECRET.trim().length >= 16) {
    return process.env.CHECKOUT_SIGNING_SECRET.trim();
  }
  const ref = db.collection("paymentGatewaySecrets").doc("_checkout_signing");
  const snap = await ref.get();
  const existing = snap.exists ? String(snap.data()?.signingSecret || "").trim() : "";
  if (existing.length >= 32) return existing;
  const generated = crypto.randomBytes(32).toString("hex");
  await ref.set(
    {
      signingSecret: generated,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    },
    { merge: true }
  );
  return generated;
}

async function loadGatewayRuntimeConfig(db, gateway) {
  const norm = normalizeGatewayWire(gateway);
  const docId = getGatewayDocId(norm);
  if (!norm || !docId) return null;

  const [pubSnap, secSnap] = await Promise.all([
    db.collection("paymentSettings").doc(docId).get(),
    db.collection("paymentGatewaySecrets").doc(docId).get(),
  ]);

  const pub = pubSnap.exists ? pubSnap.data() || {} : {};
  const sec = secSnap.exists ? secSnap.data() || {} : {};
  const mode = normalizeMode(pub.mode || "sandbox");
  const minimumAmount = Math.max(1, Number(pub.minimumAmount || pub.minDeposit || 10));
  const maximumAmount = Math.max(minimumAmount, Number(pub.maximumAmount || pub.maxDeposit || 50000));

  if (norm === GATEWAYS.PAYU) {
    return {
      gateway: norm,
      docId,
      mode,
      enabled: pub.enabled === true,
      minimumAmount,
      maximumAmount,
      merchantKey: String(pub.merchantKey || process.env.PAYU_MERCHANT_KEY || "").trim(),
      merchantSalt: String(sec.merchantSalt || sec.salt || process.env.PAYU_SALT || "").trim(),
      connectionStatus: String(pub.connectionStatus || "UNTESTED"),
      instructions: String(pub.instructions || ""),
    };
  }
  if (norm === GATEWAYS.RAZORPAY) {
    return {
      gateway: norm,
      docId,
      mode,
      enabled: pub.enabled === true,
      minimumAmount,
      maximumAmount,
      keyId: String(pub.keyId || pub.merchantKey || process.env.RAZORPAY_KEY_ID || "").trim(),
      keySecret: String(sec.keySecret || sec.secretKey || process.env.RAZORPAY_KEY_SECRET || "").trim(),
      webhookSecret: String(sec.webhookSecret || process.env.RAZORPAY_WEBHOOK_SECRET || "").trim(),
      connectionStatus: String(pub.connectionStatus || "UNTESTED"),
      instructions: String(pub.instructions || ""),
    };
  }
  if (norm === GATEWAYS.CASHFREE) {
    return {
      gateway: norm,
      docId,
      mode,
      enabled: pub.enabled === true,
      minimumAmount,
      maximumAmount,
      appId: String(pub.appId || pub.merchantKey || process.env.CASHFREE_APP_ID || "").trim(),
      secretKey: String(sec.secretKey || sec.clientSecret || process.env.CASHFREE_SECRET_KEY || "").trim(),
      webhookSecret: String(sec.webhookSecret || process.env.CASHFREE_WEBHOOK_SECRET || "").trim(),
      connectionStatus: String(pub.connectionStatus || "UNTESTED"),
      instructions: String(pub.instructions || ""),
    };
  }
  if (norm === GATEWAYS.LUMOUPI) {
    return {
      gateway: norm,
      docId,
      mode,
      enabled: pub.enabled === true,
      minimumAmount,
      maximumAmount,
      createOrderEndpoint: String(pub.createOrderEndpoint || process.env.LUMOUPI_CREATE_ORDER_URL || "https://lumoupi.online/api/create-order").trim(),
      statusEndpoint: String(pub.statusEndpoint || process.env.LUMOUPI_STATUS_URL || "https://lumoupi.online/api/check-order-status").trim(),
      apiToken: String(sec.apiToken || sec.secretKey || process.env.LUMOUPI_API_TOKEN || "").trim(),
      connectionStatus: String(pub.connectionStatus || "UNTESTED"),
      instructions: String(pub.instructions || ""),
    };
  }
  return {
    gateway: norm,
    docId,
    mode,
    enabled: pub.enabled === true,
    minimumAmount,
    maximumAmount,
    upiId: String(pub.upiId || "").trim(),
    qrCodeUrl: String(pub.qrCodeUrl || "").trim(),
  };
}

function buildSwitchPatches(targetGateway, nowTs) {
  const safeTarget = normalizeGatewayWire(targetGateway) || GATEWAYS.NONE;
  const appPatch = {
    activePaymentGateway: safeTarget,
    manualUpiEnabled: safeTarget === GATEWAYS.MANUAL_UPI,
    lumoupiEnabled: safeTarget === GATEWAYS.LUMOUPI,
    payuEnabled: safeTarget === GATEWAYS.PAYU,
    razorpayEnabled: safeTarget === GATEWAYS.RAZORPAY,
    cashfreeEnabled: safeTarget === GATEWAYS.CASHFREE,
    gatewayEnabled: safeTarget !== GATEWAYS.NONE,
    updatedAt: nowTs,
  };
  const perDocPatches = {};
  for (const gw of [
    GATEWAYS.MANUAL_UPI,
    GATEWAYS.LUMOUPI,
    GATEWAYS.PAYU,
    GATEWAYS.RAZORPAY,
    GATEWAYS.CASHFREE,
  ]) {
    const enabled = safeTarget === gw;
    perDocPatches[getGatewayDocId(gw)] = {
      enabled,
      gatewayEnabled: enabled,
      isActive: enabled,
      activePaymentGateway: safeTarget,
      updatedAt: nowTs,
    };
  }
  return { safeTarget, appPatch, perDocPatches };
}

async function resolveActiveGateway(db) {
  const [appSnap, ...gwSnaps] = await Promise.all([
    db.collection("appSettings").doc("global").get(),
    db.collection("paymentSettings").doc("manualUpi").get(),
    db.collection("paymentSettings").doc("lumoupi").get(),
    db.collection("paymentSettings").doc("payu").get(),
    db.collection("paymentSettings").doc("razorpay").get(),
    db.collection("paymentSettings").doc("cashfree").get(),
  ]);
  const appData = appSnap.exists ? appSnap.data() || {} : {};
  const explicit = normalizeGatewayWire(appData.activePaymentGateway);
  if (explicit === GATEWAYS.NONE) return GATEWAYS.NONE;
  const docMap = {
    [GATEWAYS.MANUAL_UPI]: gwSnaps[0].exists ? gwSnaps[0].data() || {} : {},
    [GATEWAYS.LUMOUPI]: gwSnaps[1].exists ? gwSnaps[1].data() || {} : {},
    [GATEWAYS.PAYU]: gwSnaps[2].exists ? gwSnaps[2].data() || {} : {},
    [GATEWAYS.RAZORPAY]: gwSnaps[3].exists ? gwSnaps[3].data() || {} : {},
    [GATEWAYS.CASHFREE]: gwSnaps[4].exists ? gwSnaps[4].data() || {} : {},
  };
  if (explicit && docMap[explicit]) {
    if (docMap[explicit].enabled === false) return GATEWAYS.NONE;
    return explicit;
  }
  for (const gw of [GATEWAYS.PAYU, GATEWAYS.RAZORPAY, GATEWAYS.CASHFREE, GATEWAYS.LUMOUPI, GATEWAYS.MANUAL_UPI]) {
    if (docMap[gw].enabled === true) return gw;
  }
  return GATEWAYS.MANUAL_UPI;
}

async function findDepositDoc(db, orderIdOrDepositId) {
  const cleanId = String(orderIdOrDepositId || "").trim();
  if (!cleanId) return null;
  const direct = await db.collection("deposits").doc(cleanId).get();
  if (direct.exists) return direct;

  const byOrder = await db.collection("deposits").where("orderId", "==", cleanId).limit(1).get();
  if (!byOrder.empty) return byOrder.docs[0];

  const byGatewayOrder = await db.collection("deposits").where("gatewayOrderId", "==", cleanId).limit(1).get();
  if (!byGatewayOrder.empty) return byGatewayOrder.docs[0];
  return null;
}

function createPaymentGatewayHandlers({
  admin,
  verifyAdminCaller,
  verifyActiveUnblockedCaller,
  assertRealAccountForFinancialAction,
  enforceAppIntegrity,
  enforceRateLimit,
  writeAdminLog,
}) {
  // 1. Admin Management Endpoint (Save Config, Test API Connection, Switch Active Gateway, Overview)
  const adminManagePaymentGateway = async (req, res) => {
    setCorsHeaders(req, res, "POST, OPTIONS");
    if (req.method === "OPTIONS") {
      res.status(204).send("");
      return;
    }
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

      const db = admin.firestore();
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const action = String(req.body?.action || "").trim().toLowerCase();

      if (action === "get_admin_overview") {
        const [activeGw, settingsSnap, depositsSnap] = await Promise.all([
          resolveActiveGateway(db),
          db.collection("paymentSettings").get(),
          db.collection("deposits").get(),
        ]);
        const settings = {};
        settingsSnap.docs.forEach((d) => {
          settings[d.id] = stripForbiddenSecretFields(d.data() || {});
        });
        const depositRows = depositsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) }));
        const dashboardStats = computeGatewayDashboardStats(depositRows);
        res.status(200).json({
          success: true,
          activePaymentGateway: activeGw,
          settings,
          dashboardStats,
        });
        return;
      }

      if (action === "switch_active_gateway") {
        const targetRaw = String(req.body?.gateway || req.body?.activePaymentGateway || "").trim();
        const target = normalizeGatewayWire(targetRaw);
        if (!target) {
          res.status(400).json({ success: false, message: "Unsupported payment gateway specified." });
          return;
        }
        if (ONLINE_GATEWAYS.has(target)) {
          const runtime = await loadGatewayRuntimeConfig(db, target);
          const hasCreds =
            (target === GATEWAYS.PAYU && runtime?.merchantKey && runtime?.merchantSalt) ||
            (target === GATEWAYS.RAZORPAY && runtime?.keyId && runtime?.keySecret) ||
            (target === GATEWAYS.CASHFREE && runtime?.appId && runtime?.secretKey) ||
            (target === GATEWAYS.LUMOUPI && runtime?.apiToken);
          if (!hasCreds) {
            res.status(400).json({
              success: false,
              message: `Please configure and save ${getGatewayDisplayName(target)} API credentials before activating it.`,
            });
            return;
          }
        }

        const { safeTarget, appPatch, perDocPatches } = buildSwitchPatches(target, nowTs);
        await db.runTransaction(async (tx) => {
          const appRef = db.collection("appSettings").doc("global");
          tx.set(appRef, appPatch, { merge: true });
          for (const [docId, patch] of Object.entries(perDocPatches)) {
            tx.set(db.collection("paymentSettings").doc(docId), patch, { merge: true });
          }
        });

        await writeAdminLog(
          adminCaller,
          "SWITCH_PAYMENT_GATEWAY",
          "appSettings",
          "global",
          `Switched active payment gateway to ${getGatewayDisplayName(safeTarget)}`,
          { activePaymentGateway: safeTarget }
        );
        await appendPaymentLog({
          db,
          gateway: safeTarget,
          eventType: "GATEWAY_SWITCHED",
          status: "SUCCESS",
          message: `Active payment gateway changed to ${getGatewayDisplayName(safeTarget)} by ${adminCaller.email || adminCaller.uid}.`,
          serverTimestampValue: nowTs,
        });

        res.status(200).json({
          success: true,
          activePaymentGateway: safeTarget,
          displayName: getGatewayDisplayName(safeTarget),
          message: `Active payment gateway switched to ${getGatewayDisplayName(safeTarget)}.`,
        });
        return;
      }

      if (action === "save_config") {
        const gateway = normalizeGatewayWire(req.body?.gateway);
        const docId = getGatewayDocId(gateway);
        if (!gateway || !docId || gateway === GATEWAYS.NONE) {
          res.status(400).json({ success: false, message: "Invalid payment gateway specified." });
          return;
        }

        const mode = normalizeMode(req.body?.mode || "sandbox");
        const minAmount = Math.max(1, Math.round(Number(req.body?.minimumAmount ?? 10)));
        const maxAmount = Math.max(minAmount, Math.round(Number(req.body?.maximumAmount ?? 50000)));
        const enableNow = req.body?.enabled === true;
        const instructions = String(req.body?.instructions || "").trim().slice(0, 600);
        const displayName = String(req.body?.displayName || getGatewayDisplayName(gateway)).trim().slice(0, 60);

        const existingSecSnap = await db.collection("paymentGatewaySecrets").doc(docId).get();
        const existingSec = existingSecSnap.exists ? existingSecSnap.data() || {} : {};

        let publicPatch = {
          gateway,
          displayName,
          mode,
          minimumAmount: minAmount,
          maximumAmount: maxAmount,
          minDeposit: minAmount,
          maxDeposit: maxAmount,
          instructions,
          updatedBy: adminCaller.email || adminCaller.uid,
          updatedAt: nowTs,
        };
        const secretPatch = { updatedAt: nowTs, updatedBy: adminCaller.email || adminCaller.uid };

        if (gateway === GATEWAYS.PAYU) {
          const merchantKey = String(req.body?.merchantKey || "").trim();
          const newSalt = String(req.body?.merchantSalt || req.body?.secretKey || "").trim();
          if (!merchantKey) {
            res.status(400).json({ success: false, message: "PayU Merchant Key is required." });
            return;
          }
          const finalSalt = newSalt || String(existingSec.merchantSalt || "").trim();
          if (!finalSalt) {
            res.status(400).json({ success: false, message: "PayU Merchant Salt is required." });
            return;
          }
          publicPatch.merchantKey = merchantKey;
          publicPatch.hasSecretKey = true;
          secretPatch.merchantSalt = finalSalt;
        } else if (gateway === GATEWAYS.RAZORPAY) {
          const keyId = String(req.body?.keyId || req.body?.merchantKey || "").trim();
          const newSecret = String(req.body?.keySecret || req.body?.secretKey || "").trim();
          const newWebhookSecret = String(req.body?.webhookSecret || "").trim();
          if (!keyId) {
            res.status(400).json({ success: false, message: "Razorpay Key ID is required." });
            return;
          }
          const finalSecret = newSecret || String(existingSec.keySecret || "").trim();
          if (!finalSecret) {
            res.status(400).json({ success: false, message: "Razorpay Key Secret is required." });
            return;
          }
          publicPatch.keyId = keyId;
          publicPatch.hasSecretKey = true;
          publicPatch.hasWebhookSecret = Boolean(newWebhookSecret || existingSec.webhookSecret);
          secretPatch.keySecret = finalSecret;
          if (newWebhookSecret) secretPatch.webhookSecret = newWebhookSecret;
        } else if (gateway === GATEWAYS.CASHFREE) {
          const appId = String(req.body?.appId || req.body?.merchantKey || "").trim();
          const newSecret = String(req.body?.secretKey || "").trim();
          const newWebhookSecret = String(req.body?.webhookSecret || "").trim();
          if (!appId) {
            res.status(400).json({ success: false, message: "Cashfree App ID is required." });
            return;
          }
          const finalSecret = newSecret || String(existingSec.secretKey || "").trim();
          if (!finalSecret) {
            res.status(400).json({ success: false, message: "Cashfree Secret Key is required." });
            return;
          }
          publicPatch.appId = appId;
          publicPatch.hasSecretKey = true;
          publicPatch.hasWebhookSecret = Boolean(newWebhookSecret || existingSec.webhookSecret);
          secretPatch.secretKey = finalSecret;
          if (newWebhookSecret) secretPatch.webhookSecret = newWebhookSecret;
        } else if (gateway === GATEWAYS.LUMOUPI) {
          const createOrderEndpoint = String(req.body?.createOrderEndpoint || "https://lumoupi.online/api/create-order").trim();
          const statusEndpoint = String(req.body?.statusEndpoint || "https://lumoupi.online/api/check-order-status").trim();
          const newToken = String(req.body?.apiToken || req.body?.secretKey || "").trim();
          const finalToken = newToken || String(existingSec.apiToken || "").trim();
          if (!finalToken) {
            res.status(400).json({ success: false, message: "Lumoupi API Token is required." });
            return;
          }
          publicPatch.createOrderEndpoint = createOrderEndpoint;
          publicPatch.statusEndpoint = statusEndpoint;
          publicPatch.hasSecretKey = true;
          secretPatch.apiToken = finalToken;
        } else if (gateway === GATEWAYS.MANUAL_UPI) {
          publicPatch.upiId = String(req.body?.upiId || "").trim();
          publicPatch.merchantName = String(req.body?.merchantName || "").trim();
          publicPatch.qrCodeUrl = String(req.body?.qrCodeUrl || "").trim();
        }

        // Persist secret ONLY in backend-locked paymentGatewaySecrets/{docId}
        if (Object.keys(secretPatch).length > 2) {
          await db.collection("paymentGatewaySecrets").doc(docId).set(secretPatch, { merge: true });
        }

        await db.runTransaction(async (tx) => {
          const gwRef = db.collection("paymentSettings").doc(docId);
          tx.set(gwRef, publicPatch, { merge: true });
          if (enableNow) {
            const { appPatch, perDocPatches } = buildSwitchPatches(gateway, nowTs);
            tx.set(db.collection("appSettings").doc("global"), appPatch, { merge: true });
            for (const [dId, patch] of Object.entries(perDocPatches)) {
              tx.set(db.collection("paymentSettings").doc(dId), patch, { merge: true });
            }
          }
        });

        await writeAdminLog(
          adminCaller,
          "SAVE_PAYMENT_GATEWAY_CONFIG",
          "paymentSettings",
          docId,
          `Saved ${getGatewayDisplayName(gateway)} configuration (mode=${mode}, min=₹${minAmount}, max=₹${maxAmount})`,
          { gateway, mode, minAmount, maxAmount, enabled: enableNow }
        );

        res.status(200).json({
          success: true,
          gateway,
          docId,
          mode,
          minimumAmount: minAmount,
          maximumAmount: maxAmount,
          enabled: enableNow,
          message: `${getGatewayDisplayName(gateway)} configuration saved securely.`,
        });
        return;
      }

      if (action === "test_connection") {
        const gateway = normalizeGatewayWire(req.body?.gateway);
        const docId = getGatewayDocId(gateway);
        if (!gateway || !docId || gateway === GATEWAYS.NONE) {
          res.status(400).json({ success: false, message: "Invalid payment gateway specified." });
          return;
        }
        const stored = await loadGatewayRuntimeConfig(db, gateway);
        const mode = normalizeMode(req.body?.mode || stored?.mode || "sandbox");
        let probeResult = { connected: false, status: "FAILED", message: "Unsupported gateway." };

        if (gateway === GATEWAYS.PAYU) {
          const merchantKey = String(req.body?.merchantKey || stored?.merchantKey || "").trim();
          const merchantSalt = String(req.body?.merchantSalt || req.body?.secretKey || stored?.merchantSalt || "").trim();
          probeResult = await testPayuConnection({ mode, merchantKey, merchantSalt });
        } else if (gateway === GATEWAYS.RAZORPAY) {
          const keyId = String(req.body?.keyId || req.body?.merchantKey || stored?.keyId || "").trim();
          const keySecret = String(req.body?.keySecret || req.body?.secretKey || stored?.keySecret || "").trim();
          probeResult = await testRazorpayConnection({ mode, keyId, keySecret });
        } else if (gateway === GATEWAYS.CASHFREE) {
          const appId = String(req.body?.appId || req.body?.merchantKey || stored?.appId || "").trim();
          const secretKey = String(req.body?.secretKey || stored?.secretKey || "").trim();
          probeResult = await testCashfreeConnection({ mode, appId, secretKey });
        } else if (gateway === GATEWAYS.LUMOUPI) {
          const apiToken = String(req.body?.apiToken || req.body?.secretKey || stored?.apiToken || "").trim();
          const createOrderEndpoint = String(req.body?.createOrderEndpoint || stored?.createOrderEndpoint || "").trim();
          probeResult = await testLumoupiConnection({ apiToken, createOrderEndpoint });
        } else if (gateway === GATEWAYS.MANUAL_UPI) {
          const hasUpi = Boolean((req.body?.upiId || stored?.upiId) || (req.body?.qrCodeUrl || stored?.qrCodeUrl));
          probeResult = {
            connected: hasUpi,
            status: hasUpi ? "CONNECTED" : "FAILED",
            message: hasUpi ? "Manual UPI ID/QR configured." : "Enter UPI ID or QR Code URL first.",
          };
        }

        const testedAtMs = Date.now();
        await db.collection("paymentSettings").doc(docId).set(
          {
            connectionStatus: probeResult.status,
            lastTestedAt: nowTs,
            lastTestedAtMs: testedAtMs,
            lastError: probeResult.connected ? "" : probeResult.message.slice(0, 220),
            updatedAt: nowTs,
          },
          { merge: true }
        );

        await appendPaymentLog({
          db,
          gateway,
          eventType: "TEST_CONNECTION",
          status: probeResult.status,
          message: probeResult.message,
          metadata: { mode, testedBy: adminCaller.email || adminCaller.uid },
          serverTimestampValue: nowTs,
        });

        res.status(200).json({
          success: true,
          gateway,
          connected: probeResult.connected,
          status: probeResult.status,
          message: probeResult.message,
          lastTestedAtMs: testedAtMs,
        });
        return;
      }

      res.status(400).json({ success: false, message: "Unknown adminManagePaymentGateway action." });
    } catch (err) {
      console.error("[MOIN_ADMIN_PAYMENT_GATEWAY]", err && err.message ? err.message : err);
      res.status(Number(err?.httpStatus) || 500).json({
        success: false,
        message: err && err.httpStatus && err.httpStatus < 500 ? err.message : "Payment gateway operation failed.",
      });
    }
  };

  // 2. Create Secure Online Payment Order (PayU / Razorpay / Cashfree / Lumoupi)
  const createPaymentOrder = async (req, res) => {
    setCorsHeaders(req, res, "POST, OPTIONS");
    if (req.method === "OPTIONS") {
      res.status(204).send("");
      return;
    }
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
      const finGuard = assertRealAccountForFinancialAction(caller.userData, "wallet deposit");
      if (!finGuard.allowed) {
        res.status(finGuard.status).json({ success: false, code: finGuard.code, message: finGuard.message });
        return;
      }
      const integrity = await enforceAppIntegrity(req, caller.uid, "create_payment_order");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "create_payment_order", 20, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const db = admin.firestore();
      const nowTs = admin.firestore.FieldValue.serverTimestamp();
      const activeGateway = await resolveActiveGateway(db);

      if (!ONLINE_GATEWAYS.has(activeGateway)) {
        res.status(400).json({
          success: false,
          code: "ONLINE_GATEWAY_INACTIVE",
          message:
            activeGateway === GATEWAYS.MANUAL_UPI
              ? "Manual UPI is currently active. Please complete your deposit via Manual UPI."
              : "Online deposits are currently unavailable.",
        });
        return;
      }

      const cfg = await loadGatewayRuntimeConfig(db, activeGateway);
      if (!cfg) {
        res.status(400).json({ success: false, message: "Active payment gateway is not configured." });
        return;
      }

      const rawAmount = Number(req.body?.amount);
      if (!Number.isFinite(rawAmount) || rawAmount <= 0) {
        res.status(400).json({ success: false, message: "Enter a valid deposit amount." });
        return;
      }
      const amount = Math.round(rawAmount * 100) / 100;
      const amountPaise = Math.round(amount * 100);
      if (amount < cfg.minimumAmount || amount > cfg.maximumAmount) {
        res.status(400).json({
          success: false,
          message: `Deposit amount must be between ₹${cfg.minimumAmount} and ₹${cfg.maximumAmount}.`,
        });
        return;
      }

      const clientRequestId = String(req.body?.clientRequestId || req.body?.requestId || "")
        .trim()
        .replace(/[^a-zA-Z0-9_-]/g, "")
        .slice(0, 64);

      if (clientRequestId) {
        const reqGuardSnap = await db.collection("payment_order_requests").doc(`${caller.uid}_${clientRequestId}`).get();
        if (reqGuardSnap.exists) {
          const prev = reqGuardSnap.data() || {};
          if (prev.orderId && prev.paymentUrl) {
            res.status(200).json({
              success: true,
              orderId: prev.orderId,
              depositId: prev.depositId || prev.orderId,
              transactionId: prev.transactionId || `deposit_${prev.orderId}`,
              gateway: prev.gateway || activeGateway,
              gatewayName: getGatewayDisplayName(prev.gateway || activeGateway),
              amount: Number(prev.amount || amount),
              status: "PENDING",
              paymentUrl: prev.paymentUrl,
            });
            return;
          }
        }
      }

      const orderId = generateCompactOrderId();
      const depositId = orderId;
      const txId = `deposit_${depositId}`;
      const gwName = getGatewayDisplayName(activeGateway);
      const userData = caller.userData || {};
      const customerName = String(userData.ffName || userData.fullName || userData.name || "Moin Player").trim();
      const customerEmail = String(userData.email || caller.email || "").trim();
      const customerPhone = String(userData.mobileNumber || userData.phone || "").trim();
      const freeFireName = String(userData.ffName || "").trim();
      const freeFireUid = String(userData.ffUid || "").trim();

      let paymentUrl = "";
      let gatewayOrderId = orderId;
      let sessionDocPayload = null;
      const sessionId = crypto.randomBytes(16).toString("hex");

      if (activeGateway === GATEWAYS.PAYU) {
        if (!cfg.merchantKey || !cfg.merchantSalt) {
          res.status(400).json({ success: false, message: "PayU credentials are not configured on backend." });
          return;
        }
        const callbackUrl = buildFunctionUrl(admin, "payuCallback");
        const payuPayload = createPayuCheckoutPayload({
          mode: cfg.mode,
          merchantKey: cfg.merchantKey,
          merchantSalt: cfg.merchantSalt,
          txnid: orderId,
          amount,
          productinfo: `MoinBattle_${depositId}`,
          firstname: customerName.split(/\s+/)[0] || "Player",
          email: customerEmail || `player_${caller.uid.slice(0, 10)}@moinbattle.app`,
          phone: customerPhone.replace(/\D/g, "").slice(-10) || "9999999999",
          surl: callbackUrl,
          furl: callbackUrl,
          udf1: depositId,
          udf2: caller.uid,
        });
        sessionDocPayload = {
          gateway: GATEWAYS.PAYU,
          orderId,
          depositId,
          userId: caller.uid,
          amount,
          payu: payuPayload,
        };
      } else if (activeGateway === GATEWAYS.RAZORPAY) {
        if (!cfg.keyId || !cfg.keySecret) {
          res.status(400).json({ success: false, message: "Razorpay credentials are not configured on backend." });
          return;
        }
        const rzpOrder = await createRazorpayOrder({
          keyId: cfg.keyId,
          keySecret: cfg.keySecret,
          amountRupees: amount,
          depositId,
          userId: caller.uid,
        });
        gatewayOrderId = rzpOrder.id;
        sessionDocPayload = {
          gateway: GATEWAYS.RAZORPAY,
          orderId,
          depositId,
          userId: caller.uid,
          amount,
          razorpay: {
            keyId: cfg.keyId, // Public Key ID only — Key Secret NEVER included!
            amountPaise,
            razorpayOrderId: rzpOrder.id,
            callbackUrl: buildFunctionUrl(admin, "razorpayCallback"),
            customerName,
            customerEmail: customerEmail || `player_${caller.uid.slice(0, 10)}@moinbattle.app`,
            customerPhone: customerPhone.replace(/\D/g, "").slice(-10) || "9999999999",
          },
        };
      } else if (activeGateway === GATEWAYS.CASHFREE) {
        if (!cfg.appId || !cfg.secretKey) {
          res.status(400).json({ success: false, message: "Cashfree credentials are not configured on backend." });
          return;
        }
        const cfReturnUrl = `${buildFunctionUrl(admin, "cashfreeReturn")}?order_id={order_id}`;
        const cfNotifyUrl = buildFunctionUrl(admin, "cashfreeWebhook");
        const cfOrder = await createCashfreeOrder({
          mode: cfg.mode,
          appId: cfg.appId,
          secretKey: cfg.secretKey,
          orderId,
          amountRupees: amount,
          userId: caller.uid,
          customerName,
          customerEmail,
          customerPhone,
          returnUrl: cfReturnUrl,
          notifyUrl: cfNotifyUrl,
        });
        gatewayOrderId = String(cfOrder.cf_order_id || orderId);
        sessionDocPayload = {
          gateway: GATEWAYS.CASHFREE,
          orderId,
          depositId,
          userId: caller.uid,
          amount,
          cashfree: {
            mode: cfg.mode,
            paymentSessionId: cfOrder.payment_session_id,
          },
        };
      } else if (activeGateway === GATEWAYS.LUMOUPI) {
        if (!cfg.apiToken) {
          res.status(400).json({ success: false, message: "Lumoupi API Token is not configured on backend." });
          return;
        }
        const lumoOrder = await createLumoupiServerOrder({
          apiToken: cfg.apiToken,
          createOrderEndpoint: cfg.createOrderEndpoint,
          orderId,
          amountRupees: amount,
          customerMobile: customerPhone,
          redirectUrl: `${buildFunctionUrl(admin, "verifyPaymentStatus")}?order_id=${encodeURIComponent(orderId)}`,
          remark: `MoinBattle_${depositId}`,
        });
        gatewayOrderId = lumoOrder.orderId || orderId;
        paymentUrl = lumoOrder.paymentUrl;
      }

      if (sessionDocPayload) {
        const signingSecret = await getOrCreateCheckoutSigningSecret(db, admin);
        const sig = signCheckoutSessionToken(sessionId, signingSecret);
        await db.collection("payment_checkout_sessions").doc(sessionId).set({
          ...sessionDocPayload,
          createdAt: nowTs,
          expiresAtMs: Date.now() + 30 * 60 * 1000,
        });
        paymentUrl = `${buildFunctionUrl(admin, "renderGatewayCheckout")}?token=${encodeURIComponent(sessionId)}&sig=${encodeURIComponent(sig)}`;
      }

      const batch = db.batch();
      batch.set(db.collection("deposits").doc(depositId), {
        depositId,
        orderId,
        gatewayOrderId,
        userId: caller.uid,
        uid: caller.uid,
        userName: customerName,
        userEmail: customerEmail,
        freeFireName,
        freeFireUid,
        amount,
        amountPaise,
        gateway: activeGateway,
        paymentMethod: gwName,
        mode: cfg.mode,
        status: "PENDING",
        balanceCredited: false,
        paymentUrl,
        utr: orderId,
        utrNumber: orderId,
        requestId: clientRequestId || orderId,
        transactionId: txId,
        isTestUser: userData.isTestUser === true,
        accountType: userData.accountType || "REAL",
        createdAt: nowTs,
        updatedAt: nowTs,
      });

      batch.set(db.collection("transactions").doc(txId), {
        id: txId,
        transactionId: txId,
        userId: caller.uid,
        uid: caller.uid,
        type: "DEPOSIT",
        transactionType: "DEPOSIT",
        walletType: "MAIN",
        balanceType: "MAIN",
        direction: "CREDIT",
        amount,
        amountPaise,
        status: "PENDING",
        gateway: activeGateway,
        paymentMethod: gwName,
        depositId,
        orderId,
        referenceId: orderId,
        requestId: clientRequestId || orderId,
        title: `${gwName} Deposit`,
        description: `${gwName} • Order: ${orderId} • Pending verification.`,
        createdAt: nowTs,
        updatedAt: nowTs,
      });

      if (clientRequestId) {
        batch.set(db.collection("payment_order_requests").doc(`${caller.uid}_${clientRequestId}`), {
          userId: caller.uid,
          orderId,
          depositId,
          transactionId: txId,
          gateway: activeGateway,
          amount,
          paymentUrl,
          createdAt: nowTs,
        });
      }

      await batch.commit();
      await appendPaymentLog({
        db,
        depositId,
        orderId,
        userId: caller.uid,
        gateway: activeGateway,
        eventType: "ORDER_CREATED",
        status: "PENDING",
        amount,
        message: `Created ${gwName} order ${orderId} (gatewayOrderId=${gatewayOrderId})`,
        metadata: { mode: cfg.mode, gatewayOrderId },
        serverTimestampValue: nowTs,
      });

      res.status(200).json({
        success: true,
        orderId,
        depositId,
        transactionId: txId,
        gateway: activeGateway,
        gatewayName: gwName,
        amount,
        status: "PENDING",
        paymentUrl,
      });
    } catch (err) {
      console.error("[MOIN_CREATE_PAYMENT_ORDER]", err && err.message ? err.message : err);
      res.status(Number(err?.httpStatus) || 500).json({
        success: false,
        message: err && err.httpStatus && err.httpStatus < 500 ? err.message : "Unable to initiate payment order right now.",
      });
    }
  };

  // 3. Hosted Gateway Checkout Renderer (PayU / Razorpay / Cashfree)
  const renderGatewayCheckout = async (req, res) => {
    try {
      const token = String(req.query?.token || "").trim();
      const sig = String(req.query?.sig || "").trim();
      if (!token || !sig) {
        res.status(400).send("Missing checkout session parameters.");
        return;
      }
      const db = admin.firestore();
      const signingSecret = await getOrCreateCheckoutSigningSecret(db, admin);
      if (!verifyCheckoutSessionSignature(token, sig, signingSecret)) {
        res.status(403).send("Invalid or tampered checkout session signature.");
        return;
      }
      const snap = await db.collection("payment_checkout_sessions").doc(token).get();
      if (!snap.exists) {
        res.status(404).send("Checkout session not found or expired.");
        return;
      }
      const data = snap.data() || {};
      if (Number(data.expiresAtMs || 0) < Date.now()) {
        res.status(410).send("Checkout session has expired. Please start a new payment from the Moin Battle app.");
        return;
      }
      res.set("Content-Type", "text/html; charset=utf-8");
      res.set("Cache-Control", "no-store");
      res.set("X-Content-Type-Options", "nosniff");
      res.set("X-Frame-Options", "DENY");
      res.set("Referrer-Policy", "no-referrer");
      res.status(200).send(renderCheckoutPageHtml(data));
    } catch (err) {
      console.error("[MOIN_RENDER_CHECKOUT]", err && err.message ? err.message : err);
      res.status(500).send("Unable to open checkout right now.");
    }
  };

  // Helper: Perform strict server-side verification for ANY gateway deposit using stored deposit.gateway
  async function verifyDepositViaOriginalGateway({ db, depDoc, callerLabel = "SERVER_API" }) {
    const dep = depDoc.data() || {};
    const depositId = depDoc.id;
    const originalGateway = normalizeGatewayWire(dep.gateway || dep.paymentMethod);
    const currentStatus = String(dep.status || "PENDING").trim().toUpperCase();

    if (dep.balanceCredited === true || currentStatus === "APPROVED" || currentStatus === "SUCCESS") {
      return {
        status: "SUCCESS",
        balanceCredited: true,
        depositId,
        orderId: String(dep.orderId || depositId),
        gateway: originalGateway,
        amount: Number(dep.amount || 0),
        utr: String(dep.utr || dep.utrNumber || ""),
        message: "Payment verified and credited to your wallet.",
      };
    }

    if (currentStatus === "REJECTED" || currentStatus === "FAILED") {
      return {
        status: "FAILED",
        balanceCredited: false,
        depositId,
        orderId: String(dep.orderId || depositId),
        gateway: originalGateway,
        amount: Number(dep.amount || 0),
        utr: String(dep.utr || dep.utrNumber || ""),
        message: String(dep.rejectionReason || dep.adminRemark || "Payment failed."),
      };
    }

    const cfg = await loadGatewayRuntimeConfig(db, originalGateway);
    if (!cfg) {
      return {
        status: "PENDING",
        balanceCredited: false,
        depositId,
        orderId: String(dep.orderId || depositId),
        gateway: originalGateway,
        amount: Number(dep.amount || 0),
        message: "Gateway configuration unavailable for verification.",
      };
    }

    const nowTs = admin.firestore.FieldValue.serverTimestamp();
    let verification = { state: "PENDING", message: "Payment pending." };

    if (originalGateway === GATEWAYS.PAYU) {
      verification = await verifyPayuDepositStatus({
        mode: dep.mode || cfg.mode,
        merchantKey: cfg.merchantKey,
        merchantSalt: cfg.merchantSalt,
        txnid: String(dep.orderId || depositId),
        expectedAmount: Number(dep.amount || 0),
      });
    } else if (originalGateway === GATEWAYS.RAZORPAY) {
      verification = await verifyRazorpayDepositStatus({
        keyId: cfg.keyId,
        keySecret: cfg.keySecret,
        razorpayOrderId: String(dep.gatewayOrderId || dep.orderId || depositId),
        expectedAmount: Number(dep.amount || 0),
      });
    } else if (originalGateway === GATEWAYS.CASHFREE) {
      verification = await verifyCashfreeDepositStatus({
        mode: dep.mode || cfg.mode,
        appId: cfg.appId,
        secretKey: cfg.secretKey,
        orderId: String(dep.orderId || depositId),
        expectedAmount: Number(dep.amount || 0),
      });
    } else if (originalGateway === GATEWAYS.LUMOUPI) {
      verification = await verifyLumoupiDepositStatus({
        apiToken: cfg.apiToken,
        statusEndpoint: cfg.statusEndpoint,
        orderId: String(dep.gatewayOrderId || dep.orderId || depositId),
        expectedAmount: Number(dep.amount || 0),
      });
    }

    if (verification.state === "ERROR") {
      return {
        status: "PENDING",
        balanceCredited: false,
        depositId,
        orderId: String(dep.orderId || depositId),
        gateway: originalGateway,
        amount: Number(dep.amount || 0),
        message: verification.message || "Payment gateway temporarily unavailable for status check.",
      };
    }

    if (verification.state === "SUCCESS" || verification.state === "FAILED") {
      const settled = await settleVerifiedGatewayDeposit({
        db,
        depositId,
        expectedGateway: originalGateway,
        outcomeState: verification.state,
        gatewayOrderId: verification.gatewayOrderId,
        gatewayPaymentId: verification.gatewayPaymentId,
        utr: verification.utr,
        verifiedAmount: verification.verifiedAmount ?? null,
        failureReason: verification.reason || "",
        verifiedBy: callerLabel,
        serverTimestampValue: nowTs,
      });
      return {
        status: settled.status,
        balanceCredited: settled.status === "SUCCESS",
        depositId,
        orderId: settled.orderId,
        gateway: originalGateway,
        amount: settled.amount,
        utr: settled.utr || "",
        message:
          settled.status === "SUCCESS"
            ? "Payment verified! Amount has been added to your Main Balance."
            : settled.reason || "Payment failed. Wallet was not credited.",
      };
    }

    return {
      status: "PENDING",
      balanceCredited: false,
      depositId,
      orderId: String(dep.orderId || depositId),
      gateway: originalGateway,
      amount: Number(dep.amount || 0),
      utr: String(dep.utr || ""),
      message: verification.message || "Payment is still pending confirmation.",
    };
  }

  // 4. Verify Payment Status (Authenticated POST API or server-verified GET browser return from Lumoupi)
  const verifyPaymentStatus = async (req, res) => {
    setCorsHeaders(req, res, "GET, POST, OPTIONS");
    if (req.method === "OPTIONS") {
      res.status(204).send("");
      return;
    }
    if (req.method === "GET") {
      try {
        const orderId = String(req.query?.order_id || req.query?.orderId || req.query?.client_txn_id || "").trim();
        if (!orderId) {
          res.status(400).send("Missing order_id.");
          return;
        }
        const db = admin.firestore();
        const depDoc = await findDepositDoc(db, orderId);
        if (!depDoc) {
          res.status(404).send("Deposit order not found.");
          return;
        }
        const verified = await verifyDepositViaOriginalGateway({
          db,
          depDoc,
          callerLabel: "GATEWAY_RETURN_REDIRECT",
        });
        res.set("Content-Type", "text/html; charset=utf-8");
        res.status(200).send(renderResultPageHtml({
          status: verified.status,
          gateway: verified.gateway,
          orderId: verified.orderId,
          amount: verified.amount,
          message: verified.message,
        }));
        return;
      } catch (err) {
        console.error("[MOIN_VERIFY_RETURN_GET]", err && err.message ? err.message : err);
        res.status(500).send("Payment verification error. Please return to the app and tap Check Status.");
        return;
      }
    }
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
      const integrity = await enforceAppIntegrity(req, caller.uid, "verify_payment_status");
      if (!integrity.ok) {
        res.status(integrity.status).json({ success: false, code: integrity.code, message: integrity.message });
        return;
      }
      const rate = await enforceRateLimit(req, "verify_payment_status", 30, 5 * 60 * 1000, caller.uid);
      if (!rate.allowed) {
        res.status(429).json({ success: false, code: "RATE_LIMITED", message: rate.message });
        return;
      }

      const orderId = String(req.body?.orderId || req.body?.depositId || "").trim();
      if (!orderId) {
        res.status(400).json({ success: false, message: "orderId is required." });
        return;
      }

      const db = admin.firestore();
      const depDoc = await findDepositDoc(db, orderId);
      if (!depDoc) {
        res.status(404).json({ success: false, message: "Deposit order not found." });
        return;
      }
      const dep = depDoc.data() || {};
      const ownerId = String(dep.userId || dep.uid || "").trim();
      if (ownerId !== caller.uid) {
        const adminCheck = await verifyAdminCaller(req);
        if (!adminCheck.ok) {
          res.status(403).json({ success: false, message: "You are not authorized to verify this order." });
          return;
        }
      }

      const result = await verifyDepositViaOriginalGateway({
        db,
        depDoc,
        callerLabel: `VERIFY_API_${caller.uid.slice(0, 8)}`,
      });
      res.status(200).json({
        success: true,
        orderId: result.orderId,
        depositId: result.depositId,
        transactionId: String(dep.transactionId || `deposit_${depDoc.id}`),
        gateway: result.gateway,
        amount: result.amount,
        status: result.status,
        balanceCredited: result.balanceCredited,
        utr: result.utr || "",
        message: result.message,
      });
    } catch (err) {
      console.error("[MOIN_VERIFY_PAYMENT_STATUS]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Unable to verify payment status right now." });
    }
  };

  // 5. PayU Redirect Callback & Server-to-Server Webhook
  const handlePayuCallbackOrWebhook = async (req, res, { isWebhook }) => {
    try {
      const payload = req.body && typeof req.body === "object" ? req.body : {};
      const txnid = String(payload.txnid || payload.udf1 || "").trim();
      if (!txnid) {
        res.status(400).send("Missing PayU txnid.");
        return;
      }
      const db = admin.firestore();
      const depDoc = await findDepositDoc(db, txnid);
      if (!depDoc) {
        res.status(404).send("Deposit order not found.");
        return;
      }
      const dep = depDoc.data() || {};
      const cfg = await loadGatewayRuntimeConfig(db, GATEWAYS.PAYU);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      const hashValid = verifyPayuReverseHash({
        key: String(payload.key || cfg?.merchantKey || ""),
        txnid,
        amount: String(payload.amount || dep.amount || ""),
        productinfo: String(payload.productinfo || ""),
        firstname: String(payload.firstname || ""),
        email: String(payload.email || ""),
        status: String(payload.status || ""),
        udf1: String(payload.udf1 || ""),
        udf2: String(payload.udf2 || ""),
        udf3: String(payload.udf3 || ""),
        udf4: String(payload.udf4 || ""),
        udf5: String(payload.udf5 || ""),
        salt: cfg?.merchantSalt || "",
        additionalCharges: String(payload.additionalCharges || ""),
        receivedHash: String(payload.hash || ""),
      });

      if (!hashValid) {
        await appendPaymentLog({
          db,
          depositId: depDoc.id,
          orderId: dep.orderId || depDoc.id,
          userId: dep.userId || "",
          gateway: GATEWAYS.PAYU,
          eventType: isWebhook ? "WEBHOOK_INVALID_SIGNATURE" : "CALLBACK_INVALID_HASH",
          status: "REJECTED",
          amount: Number(dep.amount || 0),
          message: "PayU reverse hash signature verification failed.",
          serverTimestampValue: nowTs,
        });
        if (isWebhook) {
          res.status(401).json({ success: false, message: "Invalid PayU signature." });
        } else {
          res.status(403).send(renderResultPageHtml({
            status: "FAILED",
            gateway: GATEWAYS.PAYU,
            orderId: txnid,
            amount: dep.amount || 0,
            message: "PayU response signature could not be verified.",
          }));
        }
        return;
      }

      // Cross-verify server-to-server via PayU verify_payment API before crediting!
      const verified = await verifyDepositViaOriginalGateway({
        db,
        depDoc,
        callerLabel: isWebhook ? "PAYU_WEBHOOK" : "PAYU_CALLBACK",
      });

      if (isWebhook) {
        res.status(200).json({ success: true, status: verified.status, orderId: verified.orderId });
        return;
      }
      res.set("Content-Type", "text/html; charset=utf-8");
      res.status(200).send(renderResultPageHtml({
        status: verified.status,
        gateway: GATEWAYS.PAYU,
        orderId: verified.orderId,
        amount: verified.amount,
        message: verified.message,
      }));
    } catch (err) {
      console.error("[MOIN_PAYU_HANDLER]", err && err.message ? err.message : err);
      res.status(500).send("PayU processing error.");
    }
  };

  // 6. Razorpay Callback & Webhook
  const handleRazorpayCallback = async (req, res) => {
    try {
      const payload = req.body && typeof req.body === "object" ? req.body : {};
      const orderId = String(payload.razorpay_order_id || payload.depositId || "").trim();
      const paymentId = String(payload.razorpay_payment_id || "").trim();
      const signature = String(payload.razorpay_signature || "").trim();
      const isExplicitFail = String(payload.payment_failed || "0") === "1";

      const db = admin.firestore();
      const depDoc = await findDepositDoc(db, orderId);
      if (!depDoc) {
        res.status(404).send("Deposit order not found.");
        return;
      }
      const dep = depDoc.data() || {};
      const cfg = await loadGatewayRuntimeConfig(db, GATEWAYS.RAZORPAY);
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      if (!isExplicitFail && paymentId && signature) {
        const sigOk = verifyRazorpayPaymentSignature({
          razorpayOrderId: String(dep.gatewayOrderId || orderId),
          razorpayPaymentId: paymentId,
          razorpaySignature: signature,
          keySecret: cfg?.keySecret || "",
        });
        if (!sigOk) {
          await appendPaymentLog({
            db,
            depositId: depDoc.id,
            orderId: dep.orderId || depDoc.id,
            userId: dep.userId || "",
            gateway: GATEWAYS.RAZORPAY,
            eventType: "CALLBACK_INVALID_SIGNATURE",
            status: "REJECTED",
            amount: Number(dep.amount || 0),
            message: "Razorpay checkout HMAC signature mismatch.",
            serverTimestampValue: nowTs,
          });
          res.status(403).send(renderResultPageHtml({
            status: "FAILED",
            gateway: GATEWAYS.RAZORPAY,
            orderId: dep.orderId || depDoc.id,
            amount: dep.amount || 0,
            message: "Invalid payment signature.",
          }));
          return;
        }
      }

      // Cross-verify server-to-server via Razorpay Orders/Payments API before crediting!
      const verified = await verifyDepositViaOriginalGateway({
        db,
        depDoc,
        callerLabel: "RAZORPAY_CALLBACK",
      });
      res.set("Content-Type", "text/html; charset=utf-8");
      res.status(200).send(renderResultPageHtml({
        status: verified.status,
        gateway: GATEWAYS.RAZORPAY,
        orderId: verified.orderId,
        amount: verified.amount,
        message: verified.message,
      }));
    } catch (err) {
      console.error("[MOIN_RAZORPAY_CALLBACK]", err && err.message ? err.message : err);
      res.status(500).send("Razorpay callback processing error.");
    }
  };

  const handleRazorpayWebhook = async (req, res) => {
    try {
      const db = admin.firestore();
      const cfg = await loadGatewayRuntimeConfig(db, GATEWAYS.RAZORPAY);
      const rawBody = req.rawBody || Buffer.from(JSON.stringify(req.body || {}), "utf8");
      const sigHeader = String(req.headers["x-razorpay-signature"] || "").trim();
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      if (!verifyRazorpayWebhookSignature({ rawBody, signatureHeader: sigHeader, webhookSecret: cfg?.webhookSecret || cfg?.keySecret || "" })) {
        await appendPaymentLog({
          db,
          gateway: GATEWAYS.RAZORPAY,
          eventType: "WEBHOOK_INVALID_SIGNATURE",
          status: "REJECTED",
          message: "X-Razorpay-Signature verification failed.",
          serverTimestampValue: nowTs,
        });
        res.status(401).json({ success: false, message: "Invalid webhook signature." });
        return;
      }

      const event = req.body || {};
      const paymentEntity = event?.payload?.payment?.entity || {};
      const orderEntity = event?.payload?.order?.entity || {};
      const rzpOrderId = String(paymentEntity.order_id || orderEntity.id || "").trim();
      const depIdHint = String(paymentEntity.notes?.depositId || orderEntity.notes?.depositId || rzpOrderId).trim();

      const depDoc = (await findDepositDoc(db, depIdHint)) || (await findDepositDoc(db, rzpOrderId));
      if (!depDoc) {
        res.status(200).json({ success: true, ignored: true, reason: "Order not found in deposits" });
        return;
      }

      const verified = await verifyDepositViaOriginalGateway({
        db,
        depDoc,
        callerLabel: "RAZORPAY_WEBHOOK",
      });
      res.status(200).json({ success: true, status: verified.status, orderId: verified.orderId });
    } catch (err) {
      console.error("[MOIN_RAZORPAY_WEBHOOK]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Razorpay webhook error." });
    }
  };

  // 7. Cashfree Return & Webhook
  const handleCashfreeReturn = async (req, res) => {
    try {
      const orderId = String(req.query?.order_id || req.body?.order_id || "").trim();
      if (!orderId) {
        res.status(400).send("Missing Cashfree order_id.");
        return;
      }
      const db = admin.firestore();
      const depDoc = await findDepositDoc(db, orderId);
      if (!depDoc) {
        res.status(404).send("Deposit order not found.");
        return;
      }
      const verified = await verifyDepositViaOriginalGateway({
        db,
        depDoc,
        callerLabel: "CASHFREE_RETURN",
      });
      res.set("Content-Type", "text/html; charset=utf-8");
      res.status(200).send(renderResultPageHtml({
        status: verified.status,
        gateway: GATEWAYS.CASHFREE,
        orderId: verified.orderId,
        amount: verified.amount,
        message: verified.message,
      }));
    } catch (err) {
      console.error("[MOIN_CASHFREE_RETURN]", err && err.message ? err.message : err);
      res.status(500).send("Cashfree return processing error.");
    }
  };

  const handleCashfreeWebhook = async (req, res) => {
    try {
      const db = admin.firestore();
      const cfg = await loadGatewayRuntimeConfig(db, GATEWAYS.CASHFREE);
      const rawBody = req.rawBody || Buffer.from(JSON.stringify(req.body || {}), "utf8");
      const timestampHeader = String(req.headers["x-webhook-timestamp"] || "").trim();
      const sigHeader = String(req.headers["x-webhook-signature"] || "").trim();
      const nowTs = admin.firestore.FieldValue.serverTimestamp();

      if (!verifyCashfreeWebhookSignature({
        rawBody,
        timestampHeader,
        signatureHeader: sigHeader,
        secretKey: cfg?.secretKey || "",
        webhookSecret: cfg?.webhookSecret || "",
      })) {
        await appendPaymentLog({
          db,
          gateway: GATEWAYS.CASHFREE,
          eventType: "WEBHOOK_INVALID_SIGNATURE",
          status: "REJECTED",
          message: "Cashfree x-webhook-signature verification failed.",
          serverTimestampValue: nowTs,
        });
        res.status(401).json({ success: false, message: "Invalid webhook signature." });
        return;
      }

      const data = req.body?.data || {};
      const orderId = String(data?.order?.order_id || "").trim();
      const depDoc = await findDepositDoc(db, orderId);
      if (!depDoc) {
        res.status(200).json({ success: true, ignored: true, reason: "Order not found in deposits" });
        return;
      }

      const verified = await verifyDepositViaOriginalGateway({
        db,
        depDoc,
        callerLabel: "CASHFREE_WEBHOOK",
      });
      res.status(200).json({ success: true, status: verified.status, orderId: verified.orderId });
    } catch (err) {
      console.error("[MOIN_CASHFREE_WEBHOOK]", err && err.message ? err.message : err);
      res.status(500).json({ success: false, message: "Cashfree webhook error." });
    }
  };

  return {
    adminManagePaymentGateway,
    createPaymentOrder,
    renderGatewayCheckout,
    verifyPaymentStatus,
    handlePayuCallbackOrWebhook,
    handleRazorpayCallback,
    handleRazorpayWebhook,
    handleCashfreeReturn,
    handleCashfreeWebhook,
  };
}

module.exports = {
  createPaymentGatewayHandlers,
  resolveActiveGateway,
  buildSwitchPatches,
  generateCompactOrderId,
};
