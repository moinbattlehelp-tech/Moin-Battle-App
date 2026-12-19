"use strict";

const crypto = require("node:crypto");

const GATEWAYS = Object.freeze({
  MANUAL_UPI: "manual_upi",
  LUMOUPI: "lumoupi",
  PAYU: "payu",
  RAZORPAY: "razorpay",
  CASHFREE: "cashfree",
  NONE: "none",
});

const GATEWAY_DOC_IDS = Object.freeze({
  [GATEWAYS.MANUAL_UPI]: "manualUpi",
  [GATEWAYS.LUMOUPI]: "lumoupi",
  [GATEWAYS.PAYU]: "payu",
  [GATEWAYS.RAZORPAY]: "razorpay",
  [GATEWAYS.CASHFREE]: "cashfree",
});

const GATEWAY_DISPLAY_NAMES = Object.freeze({
  [GATEWAYS.MANUAL_UPI]: "Manual UPI",
  [GATEWAYS.LUMOUPI]: "Lumoupi UPI",
  [GATEWAYS.PAYU]: "PayU",
  [GATEWAYS.RAZORPAY]: "Razorpay",
  [GATEWAYS.CASHFREE]: "Cashfree",
  [GATEWAYS.NONE]: "Disabled",
});

const ONLINE_GATEWAYS = new Set([
  GATEWAYS.LUMOUPI,
  GATEWAYS.PAYU,
  GATEWAYS.RAZORPAY,
  GATEWAYS.CASHFREE,
]);

const FORBIDDEN_SECRET_FIELDS = new Set([
  "secretkey",
  "secret_key",
  "apisecret",
  "api_secret",
  "apitoken",
  "api_token",
  "privatekey",
  "private_key",
  "salt",
  "payusalt",
  "payu_salt",
  "merchantsalt",
  "merchant_salt",
  "keysecret",
  "key_secret",
  "razorpaysecret",
  "razorpay_secret",
  "razorpaykeysecret",
  "razorpay_key_secret",
  "webhooksecret",
  "webhook_secret",
  "cashfreesecretkey",
  "cashfree_secret_key",
  "clientsecret",
  "client_secret",
  "lumoupisecretkey",
  "lumoupi_secret_key",
  "lumoupipublickey",
  "lumoupi_public_key",
  "public_key",
]);

function normalizeGatewayWire(raw) {
  const s = String(raw || "").trim().toLowerCase().replace(/-/g, "_");
  switch (s) {
    case "manual_upi":
    case "manualupi":
    case "manual":
    case "manual_qr":
    case "qr":
    case "upi":
      return GATEWAYS.MANUAL_UPI;
    case "lumoupi":
    case "lumoupi_upi":
    case "lumoupiupi":
    case "lumo_upi":
    case "lumo":
      return GATEWAYS.LUMOUPI;
    case "payu":
    case "payu_india":
    case "payubiz":
    case "payumoney":
      return GATEWAYS.PAYU;
    case "razorpay":
    case "razor_pay":
    case "rzp":
      return GATEWAYS.RAZORPAY;
    case "cashfree":
    case "cash_free":
    case "cashfree_pg":
      return GATEWAYS.CASHFREE;
    case "none":
    case "disabled":
    case "off":
    case "inactive":
      return GATEWAYS.NONE;
    default:
      return "";
  }
}

function getGatewayDocId(gateway) {
  const norm = normalizeGatewayWire(gateway);
  return GATEWAY_DOC_IDS[norm] || "";
}

function getGatewayDisplayName(gateway) {
  const norm = normalizeGatewayWire(gateway);
  return GATEWAY_DISPLAY_NAMES[norm] || "Manual UPI";
}

function normalizeMode(rawMode) {
  const m = String(rawMode || "sandbox").trim().toLowerCase();
  if (m === "production" || m === "prod" || m === "live") return "production";
  return "sandbox";
}

function stripForbiddenSecretFields(obj) {
  if (!obj || typeof obj !== "object" || Array.isArray(obj)) return {};
  const clean = {};
  for (const [k, v] of Object.entries(obj)) {
    const norm = k.trim().toLowerCase().replace(/-/g, "_");
    const compact = norm.replace(/_/g, "");
    if (!FORBIDDEN_SECRET_FIELDS.has(norm) && !FORBIDDEN_SECRET_FIELDS.has(compact)) {
      clean[k] = v;
    }
  }
  return clean;
}

function timingSafeEqualStr(a, b) {
  const s1 = Buffer.from(String(a || ""), "utf8");
  const s2 = Buffer.from(String(b || ""), "utf8");
  if (s1.length === 0 || s1.length !== s2.length) return false;
  return crypto.timingSafeEqual(s1, s2);
}

function sha512Hex(text) {
  return crypto.createHash("sha512").update(String(text || ""), "utf8").digest("hex");
}

function hmacSha256Hex(secret, payload) {
  return crypto.createHmac("sha256", String(secret || "")).update(payload).digest("hex");
}

function hmacSha256Base64(secret, payload) {
  return crypto.createHmac("sha256", String(secret || "")).update(payload).digest("base64");
}

function sanitizePhone(raw) {
  const digits = String(raw || "").replace(/\D/g, "");
  if (digits.length >= 10) return digits.slice(-10);
  return "9999999999";
}

function sanitizeEmail(raw, uid) {
  const trimmed = String(raw || "").trim();
  if (trimmed.includes("@") && trimmed.includes(".")) return trimmed.slice(0, 100);
  return `player_${String(uid || "user").replace(/[^a-zA-Z0-9]/g, "").slice(0, 16) || "moin"}@moinbattle.app`;
}

function sanitizeCustomerName(raw) {
  const clean = String(raw || "").replace(/[^a-zA-Z0-9 ._-]/g, " ").trim().slice(0, 60);
  return clean || "Moin Battle Player";
}

function escapeHtml(raw) {
  return String(raw ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function formatAmount2(amount) {
  return (Math.round(Number(amount || 0) * 100) / 100).toFixed(2);
}

// ---------------------------------------------------------------------------
// 1. PayU Official API Helpers (https://docs.payu.in/)
// ---------------------------------------------------------------------------

function computePayuRequestHash({
  key,
  txnid,
  amount,
  productinfo,
  firstname,
  email,
  udf1 = "",
  udf2 = "",
  udf3 = "",
  udf4 = "",
  udf5 = "",
  salt,
}) {
  // sha512(key|txnid|amount|productinfo|firstname|email|udf1|udf2|udf3|udf4|udf5||||||SALT)
  const amountStr = typeof amount === "string" ? amount : formatAmount2(amount);
  const raw = [
    key,
    txnid,
    amountStr,
    productinfo,
    firstname,
    email,
    udf1,
    udf2,
    udf3,
    udf4,
    udf5,
    "",
    "",
    "",
    "",
    "",
    salt,
  ].join("|");
  return sha512Hex(raw);
}

function verifyPayuReverseHash({
  key,
  txnid,
  amount,
  productinfo,
  firstname,
  email,
  status,
  udf1 = "",
  udf2 = "",
  udf3 = "",
  udf4 = "",
  udf5 = "",
  salt,
  additionalCharges = "",
  receivedHash = "",
}) {
  if (!key || !salt || !receivedHash) return false;
  const amountStr = typeof amount === "string" ? amount : formatAmount2(amount);
  const baseParts = [
    salt,
    String(status || "").trim(),
    "",
    "",
    "",
    "",
    "",
    udf5,
    udf4,
    udf3,
    udf2,
    udf1,
    email,
    firstname,
    productinfo,
    amountStr,
    txnid,
    key,
  ];
  const baseStr = baseParts.join("|");
  const fullStr = additionalCharges ? `${String(additionalCharges).trim()}|${baseStr}` : baseStr;
  const expected = sha512Hex(fullStr).toLowerCase();
  return timingSafeEqualStr(expected, String(receivedHash).trim().toLowerCase());
}

function getPayuEndpoints(mode) {
  const isProd = normalizeMode(mode) === "production";
  return {
    paymentUrl: isProd ? "https://secure.payu.in/_payment" : "https://test.payu.in/_payment",
    verifyUrl: isProd
      ? "https://info.payu.in/merchant/postservice?form=2"
      : "https://test.payu.in/merchant/postservice?form=2",
  };
}

async function callPayuVerifyPayment({ mode, merchantKey, merchantSalt, txnid, fetchImpl = fetch }) {
  const { verifyUrl } = getPayuEndpoints(mode);
  const command = "verify_payment";
  const var1 = String(txnid || "").trim();
  const hash = sha512Hex(`${merchantKey}|${command}|${var1}|${merchantSalt}`);

  const form = new URLSearchParams({
    key: merchantKey,
    command,
    var1,
    hash,
  });

  const resp = await fetchImpl(verifyUrl, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded", Accept: "application/json" },
    body: form.toString(),
  });
  const rawText = await resp.text();
  let json = null;
  try {
    json = JSON.parse(rawText);
  } catch {
    json = null;
  }
  return { httpStatus: resp.status, ok: resp.ok, json, rawText };
}

async function testPayuConnection({ mode, merchantKey, merchantSalt, fetchImpl = fetch }) {
  if (!merchantKey || !merchantSalt) {
    return { connected: false, status: "FAILED", message: "PayU Merchant Key and Merchant Salt are required." };
  }
  const probeTxn = `MOINPROBE${Date.now()}`;
  const res = await callPayuVerifyPayment({ mode, merchantKey, merchantSalt, txnid: probeTxn, fetchImpl });
  const msg = String(res.json?.msg || res.rawText || "").trim();
  const msgLower = msg.toLowerCase();
  const isAuthError =
    res.httpStatus === 401 ||
    res.httpStatus === 403 ||
    !res.ok ||
    msgLower.includes("invalid key") ||
    msgLower.includes("checksum") ||
    msgLower.includes("invalid hash") ||
    msgLower.includes("authentication") ||
    msgLower.includes("hash mismatch");

  if (!res.json || isAuthError) {
    return {
      connected: false,
      status: "FAILED",
      message: msg ? `PayU verification failed: ${msg.slice(0, 140)}` : `PayU returned HTTP ${res.httpStatus}.`,
    };
  }
  return {
    connected: true,
    status: "CONNECTED",
    message: `PayU ${normalizeMode(mode).toUpperCase()} API credentials verified successfully.`,
  };
}

function createPayuCheckoutPayload({
  mode,
  merchantKey,
  merchantSalt,
  txnid,
  amount,
  productinfo,
  firstname,
  email,
  phone,
  surl,
  furl,
  udf1 = "",
  udf2 = "",
}) {
  const amountStr = formatAmount2(amount);
  const hash = computePayuRequestHash({
    key: merchantKey,
    txnid,
    amount: amountStr,
    productinfo,
    firstname,
    email,
    udf1,
    udf2,
    salt: merchantSalt,
  });
  const { paymentUrl } = getPayuEndpoints(mode);
  return {
    actionUrl: paymentUrl,
    formFields: {
      key: merchantKey,
      txnid,
      amount: amountStr,
      productinfo,
      firstname,
      email,
      phone,
      surl,
      furl,
      udf1,
      udf2,
      udf3: "",
      udf4: "",
      udf5: "",
      hash,
    },
  };
}

async function verifyPayuDepositStatus({ mode, merchantKey, merchantSalt, txnid, expectedAmount, fetchImpl = fetch }) {
  const res = await callPayuVerifyPayment({ mode, merchantKey, merchantSalt, txnid, fetchImpl });
  if (!res.ok || !res.json) {
    return { state: "ERROR", message: "Unable to verify PayU transaction right now." };
  }
  const detailsMap = res.json.transaction_details || {};
  const detail = detailsMap[txnid] || Object.values(detailsMap)[0];
  if (!detail || typeof detail !== "object") {
    return { state: "PENDING", message: "PayU payment is still pending or awaiting checkout completion." };
  }
  const rawStatus = String(detail.status || "").trim().toLowerCase();
  const bankRef = String(detail.bank_ref_num || detail.mihpayid || detail.txnid || "").trim();
  const paidAmt = Number(detail.amt ?? detail.transaction_amount ?? 0);
  const expectedPaise = Math.round(Number(expectedAmount) * 100);
  const paidPaise = Math.round(paidAmt * 100);

  if (rawStatus === "success") {
    if (!Number.isFinite(paidAmt) || Math.abs(paidPaise - expectedPaise) > 1) {
      return {
        state: "FAILED",
        reason: `PayU amount mismatch: expected ₹${formatAmount2(expectedAmount)}, received ₹${formatAmount2(paidAmt)}.`,
        gatewayPaymentId: String(detail.mihpayid || ""),
        utr: bankRef,
      };
    }
    return {
      state: "SUCCESS",
      gatewayOrderId: txnid,
      gatewayPaymentId: String(detail.mihpayid || ""),
      utr: bankRef,
      verifiedAmount: paidAmt,
      raw: detail,
    };
  }
  if (["failure", "failed", "bounced", "dropped", "cancelled", "canceled"].includes(rawStatus)) {
    return {
      state: "FAILED",
      reason: String(detail.error_Message || detail.field9 || "Payment failed on PayU.").slice(0, 180),
      gatewayPaymentId: String(detail.mihpayid || ""),
      utr: bankRef,
      raw: detail,
    };
  }
  return {
    state: "PENDING",
    message: `PayU status: ${rawStatus || "pending"}.`,
    gatewayPaymentId: String(detail.mihpayid || ""),
    raw: detail,
  };
}

// ---------------------------------------------------------------------------
// 2. Razorpay Official API Helpers (https://razorpay.com/docs/api/)
// ---------------------------------------------------------------------------

function buildRazorpayAuthHeader(keyId, keySecret) {
  return `Basic ${Buffer.from(`${keyId}:${keySecret}`, "utf8").toString("base64")}`;
}

async function testRazorpayConnection({ mode, keyId, keySecret, fetchImpl = fetch }) {
  if (!keyId || !keySecret) {
    return { connected: false, status: "FAILED", message: "Razorpay Key ID and Key Secret are required." };
  }
  const normalizedMode = normalizeMode(mode);
  if (normalizedMode === "production" && keyId.startsWith("rzp_test_")) {
    return { connected: false, status: "FAILED", message: "Production mode requires a live Razorpay key (rzp_live_...)." };
  }
  if (normalizedMode === "sandbox" && keyId.startsWith("rzp_live_")) {
    return { connected: false, status: "FAILED", message: "Sandbox mode requires a test Razorpay key (rzp_test_...)." };
  }

  const resp = await fetchImpl("https://api.razorpay.com/v1/orders?count=1", {
    method: "GET",
    headers: {
      Authorization: buildRazorpayAuthHeader(keyId, keySecret),
      Accept: "application/json",
    },
  });
  let json = null;
  try {
    json = await resp.json();
  } catch {
    json = null;
  }
  if (!resp.ok || !json || !Array.isArray(json.items)) {
    const desc = String(json?.error?.description || `HTTP ${resp.status}`).trim();
    return { connected: false, status: "FAILED", message: `Razorpay connection failed: ${desc}` };
  }
  return {
    connected: true,
    status: "CONNECTED",
    message: `Razorpay ${normalizedMode.toUpperCase()} API credentials verified successfully.`,
  };
}

async function createRazorpayOrder({ keyId, keySecret, amountRupees, depositId, userId, fetchImpl = fetch }) {
  const amountPaise = Math.round(Number(amountRupees) * 100);
  const resp = await fetchImpl("https://api.razorpay.com/v1/orders", {
    method: "POST",
    headers: {
      Authorization: buildRazorpayAuthHeader(keyId, keySecret),
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify({
      amount: amountPaise,
      currency: "INR",
      receipt: String(depositId).slice(0, 40),
      notes: {
        depositId: String(depositId),
        userId: String(userId),
        gateway: "razorpay",
      },
    }),
  });
  const json = await resp.json().catch(() => null);
  if (!resp.ok || !json || !json.id) {
    const msg = json?.error?.description || `Razorpay order creation failed (HTTP ${resp.status}).`;
    const err = new Error(msg);
    err.httpStatus = resp.status >= 400 && resp.status < 500 ? 400 : 502;
    throw err;
  }
  return json;
}

function verifyRazorpayPaymentSignature({ razorpayOrderId, razorpayPaymentId, razorpaySignature, keySecret }) {
  if (!razorpayOrderId || !razorpayPaymentId || !razorpaySignature || !keySecret) return false;
  const expected = hmacSha256Hex(keySecret, `${razorpayOrderId}|${razorpayPaymentId}`).toLowerCase();
  return timingSafeEqualStr(expected, String(razorpaySignature).trim().toLowerCase());
}

function verifyRazorpayWebhookSignature({ rawBody, signatureHeader, webhookSecret }) {
  if (!rawBody || !signatureHeader || !webhookSecret) return false;
  const expected = hmacSha256Hex(webhookSecret, rawBody).toLowerCase();
  return timingSafeEqualStr(expected, String(signatureHeader).trim().toLowerCase());
}

async function verifyRazorpayDepositStatus({
  keyId,
  keySecret,
  razorpayOrderId,
  expectedAmount,
  fetchImpl = fetch,
}) {
  const authHeader = buildRazorpayAuthHeader(keyId, keySecret);
  const [orderResp, paymentsResp] = await Promise.all([
    fetchImpl(`https://api.razorpay.com/v1/orders/${encodeURIComponent(razorpayOrderId)}`, {
      method: "GET",
      headers: { Authorization: authHeader, Accept: "application/json" },
    }),
    fetchImpl(`https://api.razorpay.com/v1/orders/${encodeURIComponent(razorpayOrderId)}/payments`, {
      method: "GET",
      headers: { Authorization: authHeader, Accept: "application/json" },
    }),
  ]);

  const orderJson = await orderResp.json().catch(() => null);
  const paymentsJson = await paymentsResp.json().catch(() => null);
  if (!orderResp.ok || !orderJson || !orderJson.id) {
    return { state: "ERROR", message: "Unable to fetch Razorpay order status right now." };
  }

  const expectedPaise = Math.round(Number(expectedAmount) * 100);
  const orderAmountPaise = Number(orderJson.amount || 0);
  if (Math.abs(orderAmountPaise - expectedPaise) > 1 || String(orderJson.currency || "INR").toUpperCase() !== "INR") {
    return {
      state: "FAILED",
      reason: "Razorpay order amount or currency mismatch.",
      gatewayOrderId: razorpayOrderId,
    };
  }

  const items = Array.isArray(paymentsJson?.items) ? paymentsJson.items : [];
  const captured = items.find((p) => String(p.status || "").toLowerCase() === "captured");
  if (captured) {
    if (Math.abs(Number(captured.amount || 0) - expectedPaise) > 1) {
      return {
        state: "FAILED",
        reason: "Razorpay captured payment amount mismatch.",
        gatewayOrderId: razorpayOrderId,
        gatewayPaymentId: String(captured.id || ""),
      };
    }
    const rrn = String(captured.acquirer_data?.rrn || captured.acquirer_data?.upi_transaction_id || captured.id || "").trim();
    return {
      state: "SUCCESS",
      gatewayOrderId: razorpayOrderId,
      gatewayPaymentId: String(captured.id || ""),
      utr: rrn,
      verifiedAmount: Number(captured.amount || 0) / 100,
      raw: captured,
    };
  }

  if (String(orderJson.status || "").toLowerCase() === "paid") {
    const firstPay = items[0] || {};
    return {
      state: "SUCCESS",
      gatewayOrderId: razorpayOrderId,
      gatewayPaymentId: String(firstPay.id || ""),
      utr: String(firstPay.acquirer_data?.rrn || firstPay.id || razorpayOrderId),
      verifiedAmount: Number(orderJson.amount_paid || orderJson.amount || 0) / 100,
      raw: orderJson,
    };
  }

  const hasAuthorizedOrPending = items.some((p) =>
    ["created", "authorized"].includes(String(p.status || "").toLowerCase())
  );
  const failedPay = items.find((p) => String(p.status || "").toLowerCase() === "failed");
  if (failedPay && !hasAuthorizedOrPending && String(orderJson.status || "").toLowerCase() !== "paid") {
    return {
      state: "FAILED",
      reason: String(failedPay.error_description || failedPay.error_reason || "Payment failed on Razorpay.").slice(0, 180),
      gatewayOrderId: razorpayOrderId,
      gatewayPaymentId: String(failedPay.id || ""),
      raw: failedPay,
    };
  }

  return {
    state: "PENDING",
    message: "Razorpay payment is awaiting completion.",
    gatewayOrderId: razorpayOrderId,
  };
}

// ---------------------------------------------------------------------------
// 3. Cashfree Official API Helpers (https://www.cashfree.com/docs/)
// ---------------------------------------------------------------------------

const CASHFREE_API_VERSION = "2023-08-01";

function getCashfreeBaseUrl(mode) {
  return normalizeMode(mode) === "production"
    ? "https://api.cashfree.com/pg"
    : "https://sandbox.cashfree.com/pg";
}

function buildCashfreeHeaders(appId, secretKey) {
  return {
    "Content-Type": "application/json",
    Accept: "application/json",
    "x-api-version": CASHFREE_API_VERSION,
    "x-client-id": String(appId || "").trim(),
    "x-client-secret": String(secretKey || "").trim(),
  };
}

async function testCashfreeConnection({ mode, appId, secretKey, fetchImpl = fetch }) {
  if (!appId || !secretKey) {
    return { connected: false, status: "FAILED", message: "Cashfree App ID and Secret Key are required." };
  }
  const baseUrl = getCashfreeBaseUrl(mode);
  const resp = await fetchImpl(`${baseUrl}/orders/moin_probe_${Date.now()}`, {
    method: "GET",
    headers: buildCashfreeHeaders(appId, secretKey),
  });
  const json = await resp.json().catch(() => null);
  if (resp.status === 401 || resp.status === 403) {
    const desc = String(json?.message || "Invalid Cashfree App ID or Secret Key.").trim();
    return { connected: false, status: "FAILED", message: `Cashfree connection failed: ${desc}` };
  }
  // 404 with order_not_found / invalid_request_error confirms authentication succeeded on Cashfree PG
  const codeLower = String(json?.code || "").toLowerCase();
  const typeLower = String(json?.type || "").toLowerCase();
  if (resp.ok || (resp.status === 404 && (codeLower.includes("order") || typeLower === "invalid_request_error"))) {
    return {
      connected: true,
      status: "CONNECTED",
      message: `Cashfree ${normalizeMode(mode).toUpperCase()} API credentials verified successfully.`,
    };
  }
  return {
    connected: false,
    status: "FAILED",
    message: String(json?.message || `Cashfree API returned HTTP ${resp.status}.`),
  };
}

async function createCashfreeOrder({
  mode,
  appId,
  secretKey,
  orderId,
  amountRupees,
  userId,
  customerName,
  customerEmail,
  customerPhone,
  returnUrl,
  notifyUrl,
  fetchImpl = fetch,
}) {
  const baseUrl = getCashfreeBaseUrl(mode);
  const roundedAmount = Math.round(Number(amountRupees) * 100) / 100;
  const resp = await fetchImpl(`${baseUrl}/orders`, {
    method: "POST",
    headers: buildCashfreeHeaders(appId, secretKey),
    body: JSON.stringify({
      order_id: String(orderId),
      order_amount: roundedAmount,
      order_currency: "INR",
      customer_details: {
        customer_id: String(userId).replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 48) || "player",
        customer_name: sanitizeCustomerName(customerName),
        customer_email: sanitizeEmail(customerEmail, userId),
        customer_phone: sanitizePhone(customerPhone),
      },
      order_meta: {
        return_url: returnUrl,
        notify_url: notifyUrl,
      },
    }),
  });
  const json = await resp.json().catch(() => null);
  if (!resp.ok || !json || !json.payment_session_id) {
    const msg = json?.message || `Cashfree order creation failed (HTTP ${resp.status}).`;
    const err = new Error(msg);
    err.httpStatus = resp.status >= 400 && resp.status < 500 ? 400 : 502;
    throw err;
  }
  return json;
}

function verifyCashfreeWebhookSignature({ rawBody, timestampHeader, signatureHeader, secretKey, webhookSecret = "" }) {
  const secretToUse = String(webhookSecret || secretKey || "").trim();
  if (!rawBody || !timestampHeader || !signatureHeader || !secretToUse) return false;
  const bodyStr = Buffer.isBuffer(rawBody) ? rawBody.toString("utf8") : String(rawBody);
  const expected = hmacSha256Base64(secretToUse, `${String(timestampHeader).trim()}${bodyStr}`);
  return timingSafeEqualStr(expected, String(signatureHeader).trim());
}

async function verifyCashfreeDepositStatus({
  mode,
  appId,
  secretKey,
  orderId,
  expectedAmount,
  fetchImpl = fetch,
}) {
  const baseUrl = getCashfreeBaseUrl(mode);
  const headers = buildCashfreeHeaders(appId, secretKey);
  const [orderResp, paymentsResp] = await Promise.all([
    fetchImpl(`${baseUrl}/orders/${encodeURIComponent(orderId)}`, { method: "GET", headers }),
    fetchImpl(`${baseUrl}/orders/${encodeURIComponent(orderId)}/payments`, { method: "GET", headers }),
  ]);
  const orderJson = await orderResp.json().catch(() => null);
  const paymentsJson = await paymentsResp.json().catch(() => null);

  if (!orderResp.ok || !orderJson || !orderJson.order_id) {
    return { state: "ERROR", message: "Unable to verify Cashfree order right now." };
  }

  const expectedPaise = Math.round(Number(expectedAmount) * 100);
  const orderPaise = Math.round(Number(orderJson.order_amount || 0) * 100);
  if (Math.abs(orderPaise - expectedPaise) > 1 || String(orderJson.order_currency || "INR").toUpperCase() !== "INR") {
    return {
      state: "FAILED",
      reason: "Cashfree order amount or currency mismatch.",
      gatewayOrderId: String(orderJson.cf_order_id || orderId),
    };
  }

  const paymentsList = Array.isArray(paymentsJson) ? paymentsJson : [];
  const successPayment = paymentsList.find(
    (p) => String(p.payment_status || "").toUpperCase() === "SUCCESS"
  );
  const orderStatus = String(orderJson.order_status || "").toUpperCase();

  if (orderStatus === "PAID" && (successPayment || paymentsList.length === 0)) {
    if (successPayment && Math.abs(Math.round(Number(successPayment.payment_amount || 0) * 100) - expectedPaise) > 1) {
      return {
        state: "FAILED",
        reason: "Cashfree payment amount mismatch.",
        gatewayOrderId: String(orderJson.cf_order_id || orderId),
      };
    }
    const utr = String(successPayment?.bank_reference || successPayment?.cf_payment_id || orderJson.cf_order_id || orderId).trim();
    return {
      state: "SUCCESS",
      gatewayOrderId: String(orderJson.cf_order_id || orderId),
      gatewayPaymentId: String(successPayment?.cf_payment_id || ""),
      utr,
      verifiedAmount: Number(orderJson.order_amount || expectedAmount),
      raw: successPayment || orderJson,
    };
  }

  if (["EXPIRED", "TERMINATED", "CANCELLED", "VOID"].includes(orderStatus)) {
    return {
      state: "FAILED",
      reason: `Cashfree order status: ${orderStatus}.`,
      gatewayOrderId: String(orderJson.cf_order_id || orderId),
    };
  }

  const failedPayment = paymentsList.find((p) =>
    ["FAILED", "CANCELLED", "USER_DROPPED", "VOID"].includes(String(p.payment_status || "").toUpperCase())
  );
  const pendingPayment = paymentsList.find((p) =>
    ["PENDING", "NOT_ATTEMPTED"].includes(String(p.payment_status || "").toUpperCase())
  );
  if (failedPayment && !pendingPayment) {
    return {
      state: "FAILED",
      reason: String(failedPayment.payment_message || `Cashfree status: ${failedPayment.payment_status}`).slice(0, 180),
      gatewayOrderId: String(orderJson.cf_order_id || orderId),
      gatewayPaymentId: String(failedPayment.cf_payment_id || ""),
    };
  }

  return {
    state: "PENDING",
    message: `Cashfree order status: ${orderStatus || "ACTIVE"}.`,
    gatewayOrderId: String(orderJson.cf_order_id || orderId),
  };
}

// ---------------------------------------------------------------------------
// 4. Lumoupi Preserved Backend Helpers
// ---------------------------------------------------------------------------

async function testLumoupiConnection({ apiToken, createOrderEndpoint, fetchImpl = fetch }) {
  if (!apiToken) {
    return { connected: false, status: "FAILED", message: "Lumoupi API Token is not configured on backend." };
  }
  const target = String(createOrderEndpoint || "https://lumoupi.online").trim();
  if (!target.startsWith("https://")) {
    return { connected: false, status: "FAILED", message: "Lumoupi endpoint must use HTTPS." };
  }
  try {
    const resp = await fetchImpl(target, { method: "HEAD" });
    if (resp.status >= 500) {
      return { connected: false, status: "FAILED", message: `Lumoupi endpoint returned HTTP ${resp.status}.` };
    }
    return {
      connected: true,
      status: "CONNECTED",
      message: "Lumoupi backend token is configured and endpoint is reachable.",
    };
  } catch (err) {
    return {
      connected: false,
      status: "FAILED",
      message: `Lumoupi connectivity check failed: ${err && err.message ? err.message : "Network error"}`,
    };
  }
}

async function createLumoupiServerOrder({
  apiToken,
  createOrderEndpoint,
  orderId,
  amountRupees,
  customerMobile,
  redirectUrl,
  remark = "Moin Battle Deposit",
  fetchImpl = fetch,
}) {
  const endpoint = String(createOrderEndpoint || "https://lumoupi.online/api/create-order").trim();
  const payload = new URLSearchParams({
    user_token: apiToken,
    amount: String(Math.round(Number(amountRupees))),
    order_id: orderId,
    customer_mobile: sanitizePhone(customerMobile),
    redirect_url: redirectUrl,
    remark1: remark,
  });

  const resp = await fetchImpl(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded", Accept: "application/json" },
    body: payload.toString(),
  });
  const json = await resp.json().catch(() => null);
  const paymentUrl = String(json?.result?.payment_url || json?.payment_url || "").trim();
  if (!resp.ok || !paymentUrl.startsWith("https://")) {
    const msg = json?.message || `Lumoupi order creation failed (HTTP ${resp.status}).`;
    const err = new Error(msg);
    err.httpStatus = 400;
    throw err;
  }
  return {
    orderId: String(json?.result?.orderId || orderId),
    paymentUrl,
    raw: json,
  };
}

async function verifyLumoupiDepositStatus({
  apiToken,
  statusEndpoint,
  orderId,
  expectedAmount,
  fetchImpl = fetch,
}) {
  const endpoint = String(statusEndpoint || "https://lumoupi.online/api/check-order-status").trim();
  const payload = new URLSearchParams({
    user_token: apiToken,
    order_id: orderId,
  });
  const resp = await fetchImpl(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded", Accept: "application/json" },
    body: payload.toString(),
  });
  const json = await resp.json().catch(() => null);
  if (!resp.ok || !json) {
    return { state: "ERROR", message: "Unable to verify Lumoupi order right now." };
  }
  const result = json.result || json;
  const txnStatus = String(result.txnStatus || result.status || json.status || "").trim().toUpperCase();
  if (txnStatus === "COMPLETED" || txnStatus === "SUCCESS" || txnStatus === "PAID") {
    const paidAmt = Number(result.amount ?? expectedAmount);
    if (Math.abs(Math.round(paidAmt * 100) - Math.round(Number(expectedAmount) * 100)) > 1) {
      return { state: "FAILED", reason: "Lumoupi payment amount mismatch." };
    }
    return {
      state: "SUCCESS",
      gatewayOrderId: orderId,
      utr: String(result.utr || result.bank_txn_id || orderId),
      verifiedAmount: paidAmt,
      raw: result,
    };
  }
  if (["FAILED", "FAILURE", "CANCELLED", "EXPIRED"].includes(txnStatus)) {
    return {
      state: "FAILED",
      reason: String(json.message || "Payment failed on Lumoupi."),
      gatewayOrderId: orderId,
    };
  }
  return { state: "PENDING", message: `Lumoupi status: ${txnStatus || "PENDING"}.` };
}

// ---------------------------------------------------------------------------
// 5. Checkout Session Signing & Hosted Checkout HTML Builders (XSS-Safe)
// ---------------------------------------------------------------------------

function signCheckoutSessionToken(sessionId, signingSecret) {
  return hmacSha256Hex(signingSecret, `checkout:${sessionId}`);
}

function verifyCheckoutSessionSignature(sessionId, sigHex, signingSecret) {
  if (!sessionId || !sigHex || !signingSecret) return false;
  return timingSafeEqualStr(signCheckoutSessionToken(sessionId, signingSecret), String(sigHex).trim().toLowerCase());
}

function renderCheckoutPageHtml(sessionData) {
  const gateway = normalizeGatewayWire(sessionData.gateway);
  const amountText = escapeHtml(formatAmount2(sessionData.amount));
  const orderId = escapeHtml(sessionData.orderId || "");

  if (gateway === GATEWAYS.PAYU && sessionData.payu) {
    const actionUrl = escapeHtml(sessionData.payu.actionUrl);
    const fields = sessionData.payu.formFields || {};
    const hiddenInputs = Object.entries(fields)
      .map(([k, v]) => `<input type="hidden" name="${escapeHtml(k)}" value="${escapeHtml(v)}" />`)
      .join("\n");
    return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Moin Battle • PayU Checkout</title>
  <style>body{background:#0b0f19;color:#f8fafc;font-family:system-ui,-apple-system,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0;padding:16px}.card{background:#121826;border:1px solid #263147;border-radius:14px;padding:24px;max-width:400px;width:100%;text-align:center}.amt{font-size:26px;font-weight:800;color:#22c55e;margin:8px 0}.btn{margin-top:16px;width:100%;padding:12px 16px;border:none;border-radius:10px;background:#22c55e;color:#0b0f19;font-weight:800;font-size:15px;cursor:pointer}</style>
</head>
<body>
  <div class="card">
    <div>MOIN BATTLE SECURE CHECKOUT</div>
    <div class="amt">₹${amountText}</div>
    <div style="font-size:12px;color:#94a3b8">Order: ${orderId} • PayU</div>
    <p style="font-size:13px;color:#cbd5e1">Redirecting you to PayU secure payment page...</p>
    <form id="payuForm" method="POST" action="${actionUrl}">
      ${hiddenInputs}
      <button class="btn" type="submit">Proceed to PayU</button>
    </form>
  </div>
  <script>setTimeout(function(){var f=document.getElementById('payuForm');if(f)f.submit();},250);</script>
</body>
</html>`;
  }

  if (gateway === GATEWAYS.RAZORPAY && sessionData.razorpay) {
    const cfg = sessionData.razorpay;
    const safeCfgJson = JSON.stringify({
      key: String(cfg.keyId || ""),
      amount: Number(cfg.amountPaise || 0),
      currency: "INR",
      name: "Moin Battle",
      description: `Wallet Deposit ${sessionData.orderId || ""}`,
      order_id: String(cfg.razorpayOrderId || ""),
      callbackUrl: String(cfg.callbackUrl || ""),
      prefill: {
        name: String(cfg.customerName || "Player"),
        email: String(cfg.customerEmail || ""),
        contact: String(cfg.customerPhone || ""),
      },
      depositId: String(sessionData.depositId || ""),
    }).replace(/</g, "\\u003c");
    return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Moin Battle • Razorpay Checkout</title>
  <script src="https://checkout.razorpay.com/v1/checkout.js"></script>
  <style>body{background:#0b0f19;color:#f8fafc;font-family:system-ui,-apple-system,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0;padding:16px}.card{background:#121826;border:1px solid #263147;border-radius:14px;padding:24px;max-width:400px;width:100%;text-align:center}.amt{font-size:26px;font-weight:800;color:#22c55e;margin:8px 0}.btn{margin-top:16px;width:100%;padding:12px 16px;border:none;border-radius:10px;background:#38bdf8;color:#0b0f19;font-weight:800;font-size:15px;cursor:pointer}</style>
</head>
<body>
  <div class="card">
    <div>MOIN BATTLE SECURE CHECKOUT</div>
    <div class="amt">₹${amountText}</div>
    <div style="font-size:12px;color:#94a3b8">Order: ${orderId} • Razorpay</div>
    <p id="statusMsg" style="font-size:13px;color:#cbd5e1">Opening Razorpay checkout...</p>
    <button class="btn" type="button" onclick="openCheckout()">Pay Now with Razorpay</button>
  </div>
  <form id="rzpCbForm" method="POST" action="${escapeHtml(cfg.callbackUrl || "")}" style="display:none">
    <input type="hidden" name="depositId" id="cbDepositId" />
    <input type="hidden" name="razorpay_order_id" id="cbOrderId" />
    <input type="hidden" name="razorpay_payment_id" id="cbPaymentId" />
    <input type="hidden" name="razorpay_signature" id="cbSignature" />
    <input type="hidden" name="payment_failed" id="cbFailed" value="0" />
    <input type="hidden" name="error_description" id="cbError" value="" />
  </form>
  <script>
    var CFG = ${safeCfgJson};
    function openCheckout(){
      if(typeof Razorpay === 'undefined'){document.getElementById('statusMsg').innerText='Unable to load Razorpay SDK. Check network.';return;}
      var rzp = new Razorpay({
        key: CFG.key,
        amount: CFG.amount,
        currency: CFG.currency,
        name: CFG.name,
        description: CFG.description,
        order_id: CFG.order_id,
        prefill: CFG.prefill,
        theme: { color: '#22c55e' },
        handler: function(res){
          document.getElementById('cbDepositId').value = CFG.depositId;
          document.getElementById('cbOrderId').value = res.razorpay_order_id || CFG.order_id;
          document.getElementById('cbPaymentId').value = res.razorpay_payment_id || '';
          document.getElementById('cbSignature').value = res.razorpay_signature || '';
          document.getElementById('cbFailed').value = '0';
          document.getElementById('rzpCbForm').submit();
        },
        modal: {
          ondismiss: function(){
            document.getElementById('statusMsg').innerText = 'Checkout closed. Tap Pay Now to retry or return to Moin Battle app.';
          }
        }
      });
      rzp.on('payment.failed', function(resp){
        document.getElementById('cbDepositId').value = CFG.depositId;
        document.getElementById('cbOrderId').value = CFG.order_id;
        document.getElementById('cbPaymentId').value = (resp.error && resp.error.metadata && resp.error.metadata.payment_id) || '';
        document.getElementById('cbFailed').value = '1';
        document.getElementById('cbError').value = (resp.error && resp.error.description) || 'Payment failed';
        document.getElementById('rzpCbForm').submit();
      });
      rzp.open();
    }
    setTimeout(openCheckout, 250);
  </script>
</body>
</html>`;
  }

  if (gateway === GATEWAYS.CASHFREE && sessionData.cashfree) {
    const cfg = sessionData.cashfree;
    const cfMode = normalizeMode(cfg.mode) === "production" ? "production" : "sandbox";
    const safeSessionId = JSON.stringify(String(cfg.paymentSessionId || "")).replace(/</g, "\\u003c");
    return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Moin Battle • Cashfree Checkout</title>
  <script src="https://sdk.cashfree.com/js/v3/cashfree.js"></script>
  <style>body{background:#0b0f19;color:#f8fafc;font-family:system-ui,-apple-system,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0;padding:16px}.card{background:#121826;border:1px solid #263147;border-radius:14px;padding:24px;max-width:400px;width:100%;text-align:center}.amt{font-size:26px;font-weight:800;color:#22c55e;margin:8px 0}.btn{margin-top:16px;width:100%;padding:12px 16px;border:none;border-radius:10px;background:#8b5cf6;color:#fff;font-weight:800;font-size:15px;cursor:pointer}</style>
</head>
<body>
  <div class="card">
    <div>MOIN BATTLE SECURE CHECKOUT</div>
    <div class="amt">₹${amountText}</div>
    <div style="font-size:12px;color:#94a3b8">Order: ${orderId} • Cashfree</div>
    <p id="cfStatus" style="font-size:13px;color:#cbd5e1">Launching Cashfree secure payment page...</p>
    <button class="btn" type="button" onclick="launchCashfree()">Continue to Cashfree</button>
  </div>
  <script>
    function launchCashfree(){
      if(typeof Cashfree === 'undefined'){document.getElementById('cfStatus').innerText='Unable to load Cashfree SDK. Check network.';return;}
      var cf = Cashfree({ mode: "${cfMode}" });
      cf.checkout({ paymentSessionId: ${safeSessionId}, redirectTarget: "_self" });
    }
    setTimeout(launchCashfree, 250);
  </script>
</body>
</html>`;
  }

  return "<!doctype html><html><body>Invalid checkout session.</body></html>";
}

function renderResultPageHtml({ status, gateway, orderId, amount, message }) {
  const isSuccess = status === "SUCCESS";
  const isFailed = status === "FAILED";
  const badgeColor = isSuccess ? "#22c55e" : isFailed ? "#ef4444" : "#f59e0b";
  const titleText = isSuccess
    ? "Payment Successful"
    : isFailed
    ? "Payment Failed"
    : "Payment Verification Pending";
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Moin Battle • ${escapeHtml(titleText)}</title>
  <style>body{background:#0b0f19;color:#f8fafc;font-family:system-ui,-apple-system,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0;padding:16px}.card{background:#121826;border:1px solid #263147;border-radius:16px;padding:26px;max-width:420px;width:100%;text-align:center}.badge{display:inline-block;padding:6px 14px;border-radius:999px;font-weight:800;font-size:12px;background:${badgeColor}22;color:${badgeColor};border:1px solid ${badgeColor}}.amt{font-size:28px;font-weight:900;color:#22c55e;margin:12px 0 4px}.meta{font-size:12px;color:#94a3b8;line-height:1.6;margin-top:8px}</style>
</head>
<body>
  <div class="card">
    <div class="badge">${escapeHtml(titleText.toUpperCase())}</div>
    <div class="amt">₹${escapeHtml(formatAmount2(amount))}</div>
    <div style="font-size:14px;font-weight:700">${escapeHtml(getGatewayDisplayName(gateway))}</div>
    <div class="meta">
      Order ID: ${escapeHtml(orderId || "-")}<br/>
      ${escapeHtml(message || "")}
    </div>
    <p style="margin-top:18px;font-size:13px;color:#38bdf8;font-weight:700">
      Please return to the Moin Battle app to view your updated wallet.
    </p>
  </div>
</body>
</html>`;
}

// ---------------------------------------------------------------------------
// 6. Atomic Idempotent Settlement & Dashboard Statistics Aggregation
// ---------------------------------------------------------------------------

async function appendPaymentLog({
  db,
  depositId = "",
  orderId = "",
  userId = "",
  gateway = "",
  eventType = "",
  status = "",
  amount = 0,
  message = "",
  metadata = {},
  serverTimestampValue,
}) {
  try {
    await db.collection("payment_logs").add({
      depositId: String(depositId || ""),
      orderId: String(orderId || ""),
      userId: String(userId || ""),
      gateway: normalizeGatewayWire(gateway) || String(gateway || ""),
      gatewayName: getGatewayDisplayName(gateway),
      eventType: String(eventType || "INFO"),
      status: String(status || ""),
      amount: Number(amount || 0),
      message: String(message || "").slice(0, 400),
      metadata: stripForbiddenSecretFields(metadata),
      createdAt: serverTimestampValue,
    });
  } catch (err) {
    console.warn("[MOIN_PAYMENT_LOG] non-fatal log failure:", err && err.message ? err.message : err);
  }
}

async function settleVerifiedGatewayDeposit({
  db,
  depositId,
  expectedGateway,
  outcomeState, // "SUCCESS" | "FAILED" | "PENDING"
  gatewayOrderId = "",
  gatewayPaymentId = "",
  utr = "",
  verifiedAmount = null,
  failureReason = "",
  verifiedBy = "SERVER_WEBHOOK",
  serverTimestampValue,
}) {
  if (outcomeState === "PENDING") {
    return { status: "PENDING", creditedNow: false, depositId };
  }

  const depRef = db.collection("deposits").doc(depositId);
  const guardRef = db.collection("wallet_credits").doc(`${depositId}_deposit_credit`);

  const txOutcome = await db.runTransaction(async (tx) => {
    const [depSnap, guardSnap] = await Promise.all([tx.get(depRef), tx.get(guardRef)]);
    if (!depSnap.exists) {
      const e = new Error("Deposit order not found.");
      e.httpStatus = 404;
      throw e;
    }
    const dep = depSnap.data() || {};
    const storedGateway = normalizeGatewayWire(dep.gateway || dep.paymentMethod) || expectedGateway;
    if (expectedGateway && storedGateway && storedGateway !== expectedGateway) {
      const e = new Error(`Gateway mismatch for deposit ${depositId}.`);
      e.httpStatus = 400;
      throw e;
    }
    const userId = String(dep.userId || dep.uid || "").trim();
    const expectedAmt = Math.round(Number(dep.amount || 0) * 100) / 100;
    const expectedPaise = Number(dep.amountPaise || Math.round(expectedAmt * 100));
    const currentStatus = String(dep.status || "PENDING").trim().toUpperCase();

    if (guardSnap.exists || dep.balanceCredited === true || currentStatus === "APPROVED" || currentStatus === "SUCCESS") {
      return {
        status: "SUCCESS",
        alreadyCredited: true,
        creditedNow: false,
        depositId,
        orderId: String(dep.orderId || depositId),
        userId,
        amount: expectedAmt,
        gateway: storedGateway,
        utr: String(dep.utr || dep.utrNumber || utr || ""),
      };
    }

    const txId = String(dep.transactionId || `deposit_${depositId}`).trim();
    const txRef = db.collection("transactions").doc(txId);
    const walletRef = db.collection("wallets").doc(userId);
    const userRef = db.collection("users").doc(userId);
    const [txSnap, walletSnap, userSnap] = await Promise.all([
      tx.get(txRef),
      tx.get(walletRef),
      tx.get(userRef),
    ]);

    if (outcomeState === "FAILED") {
      if (currentStatus === "REJECTED" || currentStatus === "FAILED") {
        return {
          status: "FAILED",
          alreadyTerminal: true,
          creditedNow: false,
          depositId,
          orderId: String(dep.orderId || depositId),
          userId,
          amount: expectedAmt,
          gateway: storedGateway,
          reason: String(dep.rejectionReason || failureReason || "Payment failed."),
        };
      }
      const cleanReason = String(failureReason || "Payment failed at gateway.").slice(0, 220);
      tx.update(depRef, {
        status: "FAILED",
        balanceCredited: false,
        rejectionReason: cleanReason,
        adminRemark: cleanReason,
        gatewayPaymentId: String(gatewayPaymentId || dep.gatewayPaymentId || ""),
        processedAt: serverTimestampValue,
        updatedAt: serverTimestampValue,
      });
      if (txSnap.exists) {
        tx.update(txRef, {
          status: "FAILED",
          rejectionReason: cleanReason,
          description: `${getGatewayDisplayName(storedGateway)} Failed (Order: ${String(dep.orderId || depositId)}).`,
          processedAt: serverTimestampValue,
          updatedAt: serverTimestampValue,
        });
      }
      return {
        status: "FAILED",
        creditedNow: false,
        depositId,
        orderId: String(dep.orderId || depositId),
        userId,
        amount: expectedAmt,
        gateway: storedGateway,
        reason: cleanReason,
      };
    }

    // Verify exact amount for SUCCESS
    if (verifiedAmount !== null && verifiedAmount !== undefined) {
      const verifiedPaise = Math.round(Number(verifiedAmount) * 100);
      if (!Number.isFinite(verifiedPaise) || Math.abs(verifiedPaise - expectedPaise) > 1) {
        const e = new Error("Payment amount mismatch during settlement.");
        e.httpStatus = 400;
        throw e;
      }
    }

    const userData = userSnap.exists ? userSnap.data() || {} : {};
    if (userData.isTestUser === true || String(userData.accountType || "").toUpperCase() === "TEST") {
      const e = new Error("Test accounts cannot credit real wallet balance.");
      e.httpStatus = 403;
      throw e;
    }

    const wData = walletSnap.exists ? walletSnap.data() || {} : {};
    const nextMain = Math.round((Number(wData.mainBalance || 0) + expectedAmt) * 100) / 100;
    const curBonus = Number(wData.bonusBalance || 0);
    const curWin = Number(wData.winningBalance || 0);
    const nextTotal = Math.round((nextMain + curBonus + curWin) * 100) / 100;
    const nextTotalDeposited = Math.round((Number(wData.totalDeposited || 0) + expectedAmt) * 100) / 100;
    const finalUtr = String(utr || gatewayPaymentId || dep.utr || dep.orderId || depositId).trim();
    const gwName = getGatewayDisplayName(storedGateway);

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
        updatedAt: serverTimestampValue,
      },
      { merge: true }
    );
    if (userSnap.exists) {
      tx.update(userRef, {
        mainBalance: nextMain,
        walletBalance: nextTotal,
        balance: nextTotal,
        totalDeposited: nextTotalDeposited,
        updatedAt: serverTimestampValue,
      });
    }

    // Preserve original gateway & paymentMethod untouched on existing deposit!
    tx.update(depRef, {
      status: "APPROVED",
      balanceCredited: true,
      utr: finalUtr,
      utrNumber: finalUtr,
      gatewayOrderId: String(gatewayOrderId || dep.gatewayOrderId || dep.orderId || depositId),
      gatewayPaymentId: String(gatewayPaymentId || dep.gatewayPaymentId || ""),
      adminRemark: `Verified via ${gwName}`,
      approvedBy: verifiedBy,
      approvedAt: serverTimestampValue,
      processedAt: serverTimestampValue,
      creditedAt: serverTimestampValue,
      updatedAt: serverTimestampValue,
    });

    tx.set(guardRef, {
      depositId,
      orderId: String(dep.orderId || depositId),
      userId,
      amount: expectedAmt,
      gateway: storedGateway,
      action: "GATEWAY_VERIFIED_CREDIT",
      verifiedBy,
      createdAt: serverTimestampValue,
    });

    if (txSnap.exists) {
      tx.update(txRef, {
        status: "SUCCESS",
        updatedBalance: nextTotal,
        title: `${gwName} Deposit`,
        description: `${gwName} Successful (Order: ${String(dep.orderId || depositId)}). Amount added to wallet.`,
        processedAt: serverTimestampValue,
        updatedAt: serverTimestampValue,
      });
    } else {
      tx.set(txRef, {
        id: txId,
        transactionId: txId,
        userId,
        uid: userId,
        type: "DEPOSIT",
        transactionType: "DEPOSIT",
        walletType: "MAIN",
        balanceType: "MAIN",
        direction: "CREDIT",
        amount: expectedAmt,
        amountPaise: expectedPaise,
        status: "SUCCESS",
        gateway: storedGateway,
        paymentMethod: gwName,
        depositId,
        orderId: String(dep.orderId || depositId),
        referenceId: finalUtr,
        updatedBalance: nextTotal,
        title: `${gwName} Deposit`,
        description: `${gwName} Successful (Order: ${String(dep.orderId || depositId)}). Amount added to wallet.`,
        createdAt: serverTimestampValue,
        processedAt: serverTimestampValue,
        updatedAt: serverTimestampValue,
      });
    }

    return {
      status: "SUCCESS",
      creditedNow: true,
      depositId,
      orderId: String(dep.orderId || depositId),
      userId,
      amount: expectedAmt,
      gateway: storedGateway,
      utr: finalUtr,
      newMainBalance: nextMain,
      newTotalBalance: nextTotal,
    };
  });

  await appendPaymentLog({
    db,
    depositId: txOutcome.depositId,
    orderId: txOutcome.orderId,
    userId: txOutcome.userId,
    gateway: txOutcome.gateway,
    eventType: outcomeState === "SUCCESS" ? "SETTLEMENT_SUCCESS" : "SETTLEMENT_FAILED",
    status: txOutcome.status,
    amount: txOutcome.amount,
    message:
      txOutcome.creditedNow
        ? `Credited ₹${txOutcome.amount} via ${verifiedBy}`
        : txOutcome.alreadyCredited
        ? "Duplicate settlement ignored (idempotent guard)."
        : txOutcome.reason || "Deposit marked failed.",
    metadata: { gatewayOrderId, gatewayPaymentId, utr: txOutcome.utr || "", verifiedBy },
    serverTimestampValue,
  });

  return txOutcome;
}

function computeGatewayDashboardStats(deposits = []) {
  const gatewaysOrder = [
    GATEWAYS.MANUAL_UPI,
    GATEWAYS.LUMOUPI,
    GATEWAYS.PAYU,
    GATEWAYS.RAZORPAY,
    GATEWAYS.CASHFREE,
  ];
  const byGateway = {};
  for (const gw of gatewaysOrder) {
    byGateway[gw] = {
      gateway: gw,
      displayName: getGatewayDisplayName(gw),
      totalCount: 0,
      successCount: 0,
      pendingCount: 0,
      failedCount: 0,
      totalCollection: 0,
    };
  }

  let totalDeposits = 0;
  let successfulDeposits = 0;
  let pendingDeposits = 0;
  let failedDeposits = 0;
  let totalCollection = 0;

  for (const dep of deposits) {
    if (!dep || dep.isTestUser === true || String(dep.accountType || "").toUpperCase() === "TEST") {
      continue;
    }
    const amt = Math.round(Number(dep.amount || 0) * 100) / 100;
    if (!Number.isFinite(amt) || amt <= 0) continue;

    const gw = normalizeGatewayWire(dep.gateway || dep.paymentMethod) || GATEWAYS.MANUAL_UPI;
    const bucket = byGateway[gw] || byGateway[GATEWAYS.MANUAL_UPI];

    const st = String(dep.status || "PENDING").trim().toUpperCase();
    const isSuccess = dep.balanceCredited === true || ["APPROVED", "SUCCESS", "PAID", "COMPLETED"].includes(st);
    const isFailed = !isSuccess && ["REJECTED", "FAILED", "CANCELLED", "DECLINED"].includes(st);

    totalDeposits += 1;
    bucket.totalCount += 1;
    if (isSuccess) {
      successfulDeposits += 1;
      bucket.successCount += 1;
      totalCollection = Math.round((totalCollection + amt) * 100) / 100;
      bucket.totalCollection = Math.round((bucket.totalCollection + amt) * 100) / 100;
    } else if (isFailed) {
      failedDeposits += 1;
      bucket.failedCount += 1;
    } else {
      pendingDeposits += 1;
      bucket.pendingCount += 1;
    }
  }

  return {
    totalDeposits,
    successfulDeposits,
    pendingDeposits,
    failedDeposits,
    totalCollection,
    byGateway: gatewaysOrder.map((gw) => byGateway[gw]),
  };
}

module.exports = {
  GATEWAYS,
  GATEWAY_DOC_IDS,
  GATEWAY_DISPLAY_NAMES,
  ONLINE_GATEWAYS,
  normalizeGatewayWire,
  getGatewayDocId,
  getGatewayDisplayName,
  normalizeMode,
  stripForbiddenSecretFields,
  timingSafeEqualStr,
  computePayuRequestHash,
  verifyPayuReverseHash,
  getPayuEndpoints,
  callPayuVerifyPayment,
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
};
