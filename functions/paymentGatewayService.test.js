"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");

const {
  GATEWAYS,
  normalizeGatewayWire,
  stripForbiddenSecretFields,
  computePayuRequestHash,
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
  signCheckoutSessionToken,
  verifyCheckoutSessionSignature,
  renderCheckoutPageHtml,
  settleVerifiedGatewayDeposit,
  computeGatewayDashboardStats,
} = require("./paymentGatewayService");

const { buildSwitchPatches } = require("./paymentGatewayFunctions");

function createFakeFirestore(initialCollections = {}) {
  const store = {};
  for (const [colName, docs] of Object.entries(initialCollections)) {
    store[colName] = {};
    for (const [docId, data] of Object.entries(docs)) {
      store[colName][docId] = JSON.parse(JSON.stringify(data));
    }
  }
  let autoIdSeq = 1;

  function ensureCol(name) {
    if (!store[name]) store[name] = {};
    return store[name];
  }

  function makeDocRef(colName, docId) {
    return {
      id: docId,
      path: `${colName}/${docId}`,
      async get() {
        const col = ensureCol(colName);
        const data = col[docId];
        return {
          id: docId,
          exists: Boolean(data),
          data: () => (data ? JSON.parse(JSON.stringify(data)) : undefined),
        };
      },
      async set(data, opts = {}) {
        const col = ensureCol(colName);
        if (opts && opts.merge && col[docId]) {
          col[docId] = { ...col[docId], ...JSON.parse(JSON.stringify(data)) };
        } else {
          col[docId] = JSON.parse(JSON.stringify(data));
        }
      },
      async update(data) {
        const col = ensureCol(colName);
        col[docId] = { ...(col[docId] || {}), ...JSON.parse(JSON.stringify(data)) };
      },
    };
  }

  return {
    _store: store,
    collection(colName) {
      return {
        doc(docId) {
          return makeDocRef(colName, docId);
        },
        async add(data) {
          const id = `auto_${autoIdSeq++}`;
          await makeDocRef(colName, id).set(data);
          return { id };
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

// ---------------------------------------------------------------------------
// 1. Normalization & Secret Sanitization
// ---------------------------------------------------------------------------
test("Gateway normalization & secret stripping cover all 5 gateways + strict key scrubbing", () => {
  assert.equal(normalizeGatewayWire("PayU"), GATEWAYS.PAYU);
  assert.equal(normalizeGatewayWire("razorpay"), GATEWAYS.RAZORPAY);
  assert.equal(normalizeGatewayWire("cash_free"), GATEWAYS.CASHFREE);
  assert.equal(normalizeGatewayWire("lumoupi"), GATEWAYS.LUMOUPI);
  assert.equal(normalizeGatewayWire("manual_upi"), GATEWAYS.MANUAL_UPI);
  assert.equal(normalizeGatewayWire("unknown"), "");

  const scrubbed = stripForbiddenSecretFields({
    merchantKey: "pk_123",
    merchantSalt: "secret_salt",
    keySecret: "rzp_secret",
    webhookSecret: "whsec_1",
    cashfree_secret_key: "cf_secret",
    apiToken: "lumo_tok",
    minimumAmount: 20,
  });
  assert.equal(scrubbed.merchantKey, "pk_123");
  assert.equal(scrubbed.minimumAmount, 20);
  assert.equal(scrubbed.merchantSalt, undefined);
  assert.equal(scrubbed.keySecret, undefined);
  assert.equal(scrubbed.webhookSecret, undefined);
  assert.equal(scrubbed.cashfree_secret_key, undefined);
  assert.equal(scrubbed.apiToken, undefined);
});

// ---------------------------------------------------------------------------
// 2. PayU Official Signature, Connection Test, & Verification
// ---------------------------------------------------------------------------
test("PayU request hash, reverse hash (with/without additionalCharges), connection test, and verify_payment API", async () => {
  const key = "gtKFFx";
  const salt = "4R38IvwiV57FwVpsgOvTXBdLE4tHUXFW";
  const txnid = "MBTEST123456";
  const payload = createPayuCheckoutPayload({
    mode: "sandbox",
    merchantKey: key,
    merchantSalt: salt,
    txnid,
    amount: 250,
    productinfo: "MoinBattle_Dep",
    firstname: "Moin",
    email: "moin@example.com",
    phone: "9876543210",
    surl: "https://asia-south1-moinbattle.cloudfunctions.net/payuCallback",
    furl: "https://asia-south1-moinbattle.cloudfunctions.net/payuCallback",
    udf1: txnid,
  });

  assert.equal(payload.actionUrl, "https://test.payu.in/_payment");
  assert.equal(payload.formFields.amount, "250.00");
  assert.equal(
    payload.formFields.hash,
    computePayuRequestHash({
      key,
      txnid,
      amount: "250.00",
      productinfo: "MoinBattle_Dep",
      firstname: "Moin",
      email: "moin@example.com",
      udf1: txnid,
      salt,
    })
  );

  // Reverse hash verification
  const reverseInput = `${salt}|success||||||||||${txnid}|moin@example.com|Moin|MoinBattle_Dep|250.00|${txnid}|${key}`;
  const validRevHash = crypto.createHash("sha512").update(reverseInput).digest("hex");
  assert.equal(
    verifyPayuReverseHash({
      key,
      txnid,
      amount: "250.00",
      productinfo: "MoinBattle_Dep",
      firstname: "Moin",
      email: "moin@example.com",
      status: "success",
      udf1: txnid,
      salt,
      receivedHash: validRevHash,
    }),
    true
  );

  // With additionalCharges
  const withChargesHash = crypto.createHash("sha512").update(`5.50|${reverseInput}`).digest("hex");
  assert.equal(
    verifyPayuReverseHash({
      key,
      txnid,
      amount: "250.00",
      productinfo: "MoinBattle_Dep",
      firstname: "Moin",
      email: "moin@example.com",
      status: "success",
      udf1: txnid,
      salt,
      additionalCharges: "5.50",
      receivedHash: withChargesHash,
    }),
    true
  );

  // Tampered hash fails
  assert.equal(
    verifyPayuReverseHash({
      key,
      txnid,
      amount: "250.00",
      productinfo: "MoinBattle_Dep",
      firstname: "Moin",
      email: "moin@example.com",
      status: "success",
      udf1: txnid,
      salt,
      receivedHash: "0".repeat(128),
    }),
    false
  );

  // Connection test (valid credentials vs invalid checksum)
  const connOk = await testPayuConnection({
    mode: "sandbox",
    merchantKey: key,
    merchantSalt: salt,
    fetchImpl: async () => ({
      status: 200,
      ok: true,
      text: async () => JSON.stringify({ status: 0, msg: "Transaction Not Found" }),
    }),
  });
  assert.equal(connOk.connected, true);
  assert.equal(connOk.status, "CONNECTED");

  const connBad = await testPayuConnection({
    mode: "sandbox",
    merchantKey: key,
    merchantSalt: "wrong",
    fetchImpl: async () => ({
      status: 200,
      ok: true,
      text: async () => JSON.stringify({ status: 0, msg: "Checksum Failed" }),
    }),
  });
  assert.equal(connBad.connected, false);
  assert.equal(connBad.status, "FAILED");

  // verify_payment success & amount mismatch
  const verifiedSuccess = await verifyPayuDepositStatus({
    mode: "sandbox",
    merchantKey: key,
    merchantSalt: salt,
    txnid,
    expectedAmount: 250,
    fetchImpl: async () => ({
      status: 200,
      ok: true,
      text: async () =>
        JSON.stringify({
          status: 1,
          transaction_details: {
            [txnid]: {
              mihpayid: "403993715532",
              txnid,
              status: "success",
              amt: "250.00",
              bank_ref_num: "UTR411223344",
            },
          },
        }),
    }),
  });
  assert.equal(verifiedSuccess.state, "SUCCESS");
  assert.equal(verifiedSuccess.utr, "UTR411223344");

  const verifiedMismatch = await verifyPayuDepositStatus({
    mode: "sandbox",
    merchantKey: key,
    merchantSalt: salt,
    txnid,
    expectedAmount: 250,
    fetchImpl: async () => ({
      status: 200,
      ok: true,
      text: async () =>
        JSON.stringify({
          status: 1,
          transaction_details: {
            [txnid]: { status: "success", amt: "100.00", mihpayid: "999" },
          },
        }),
    }),
  });
  assert.equal(verifiedMismatch.state, "FAILED");
});

// ---------------------------------------------------------------------------
// 3. Razorpay Official Order Creation, Signatures, Webhook & Status Verify
// ---------------------------------------------------------------------------
test("Razorpay connection test, order creation, payment/webhook HMAC signatures, and server verification", async () => {
  const keyId = "rzp_test_1DP5mmOlF5G5ag";
  const keySecret = "rzp_secret_123456";
  const webhookSecret = "whsec_rzp_9988";

  const modeMismatch = await testRazorpayConnection({
    mode: "production",
    keyId,
    keySecret,
    fetchImpl: async () => {
      throw new Error("should not call fetch");
    },
  });
  assert.equal(modeMismatch.connected, false);

  const connOk = await testRazorpayConnection({
    mode: "sandbox",
    keyId,
    keySecret,
    fetchImpl: async (url, init) => {
      assert.equal(url, "https://api.razorpay.com/v1/orders?count=1");
      assert.ok(init.headers.Authorization.startsWith("Basic "));
      return { status: 200, ok: true, json: async () => ({ items: [] }) };
    },
  });
  assert.equal(connOk.connected, true);

  const created = await createRazorpayOrder({
    keyId,
    keySecret,
    amountRupees: 300,
    depositId: "MBORD1",
    userId: "user_1",
    fetchImpl: async (url, init) => {
      assert.equal(url, "https://api.razorpay.com/v1/orders");
      const body = JSON.parse(init.body);
      assert.equal(body.amount, 30000);
      assert.equal(body.currency, "INR");
      return { status: 200, ok: true, json: async () => ({ id: "order_Rzp001", amount: 30000, status: "created" }) };
    },
  });
  assert.equal(created.id, "order_Rzp001");

  const paySig = crypto.createHmac("sha256", keySecret).update("order_Rzp001|pay_Rzp999").digest("hex");
  assert.equal(
    verifyRazorpayPaymentSignature({
      razorpayOrderId: "order_Rzp001",
      razorpayPaymentId: "pay_Rzp999",
      razorpaySignature: paySig,
      keySecret,
    }),
    true
  );
  assert.equal(
    verifyRazorpayPaymentSignature({
      razorpayOrderId: "order_Rzp001",
      razorpayPaymentId: "pay_Rzp999",
      razorpaySignature: "tampered_sig",
      keySecret,
    }),
    false
  );

  const rawBody = JSON.stringify({ event: "order.paid" });
  const whSig = crypto.createHmac("sha256", webhookSecret).update(rawBody).digest("hex");
  assert.equal(verifyRazorpayWebhookSignature({ rawBody, signatureHeader: whSig, webhookSecret }), true);
  assert.equal(verifyRazorpayWebhookSignature({ rawBody, signatureHeader: "bad", webhookSecret }), false);

  const verifiedPaid = await verifyRazorpayDepositStatus({
    keyId,
    keySecret,
    razorpayOrderId: "order_Rzp001",
    expectedAmount: 300,
    fetchImpl: async (url) => {
      if (url.endsWith("/payments")) {
        return {
          status: 200,
          ok: true,
          json: async () => ({
            items: [{ id: "pay_Rzp999", status: "captured", amount: 30000, acquirer_data: { rrn: "5111222333" } }],
          }),
        };
      }
      return {
        status: 200,
        ok: true,
        json: async () => ({ id: "order_Rzp001", amount: 30000, currency: "INR", status: "paid" }),
      };
    },
  });
  assert.equal(verifiedPaid.state, "SUCCESS");
  assert.equal(verifiedPaid.utr, "5111222333");
});

// ---------------------------------------------------------------------------
// 4. Cashfree Official Order Creation, Webhook Base64 Signature, & Status Verify
// ---------------------------------------------------------------------------
test("Cashfree connection test, order creation, webhook HMAC-SHA256 base64 verification, and server status verify", async () => {
  const appId = "CF_APP_123";
  const secretKey = "cfsk_ma_test_secret";

  const connOk = await testCashfreeConnection({
    mode: "sandbox",
    appId,
    secretKey,
    fetchImpl: async (url, init) => {
      assert.ok(url.startsWith("https://sandbox.cashfree.com/pg/orders/"));
      assert.equal(init.headers["x-api-version"], "2023-08-01");
      assert.equal(init.headers["x-client-id"], appId);
      return {
        status: 404,
        ok: false,
        json: async () => ({ code: "order_id_not_found", type: "invalid_request_error", message: "Order is not present" }),
      };
    },
  });
  assert.equal(connOk.connected, true);

  const connFail = await testCashfreeConnection({
    mode: "sandbox",
    appId,
    secretKey: "bad",
    fetchImpl: async () => ({ status: 401, ok: false, json: async () => ({ message: "authentication Failed" }) }),
  });
  assert.equal(connFail.connected, false);

  const cfOrder = await createCashfreeOrder({
    mode: "sandbox",
    appId,
    secretKey,
    orderId: "MBCF1001",
    amountRupees: 500,
    userId: "user_cf",
    customerName: "Moin",
    customerEmail: "moin@example.com",
    customerPhone: "9876543210",
    returnUrl: "https://example.com/return?order_id={order_id}",
    notifyUrl: "https://example.com/webhook",
    fetchImpl: async (url, init) => {
      assert.equal(url, "https://sandbox.cashfree.com/pg/orders");
      const body = JSON.parse(init.body);
      assert.equal(body.order_amount, 500);
      assert.equal(body.order_currency, "INR");
      return {
        status: 200,
        ok: true,
        json: async () => ({ order_id: "MBCF1001", cf_order_id: "2918291", payment_session_id: "session_cf_xyz" }),
      };
    },
  });
  assert.equal(cfOrder.payment_session_id, "session_cf_xyz");

  const ts = "1700000123";
  const rawBody = JSON.stringify({ data: { order: { order_id: "MBCF1001" } } });
  const cfSig = crypto.createHmac("sha256", secretKey).update(`${ts}${rawBody}`).digest("base64");
  assert.equal(
    verifyCashfreeWebhookSignature({
      rawBody,
      timestampHeader: ts,
      signatureHeader: cfSig,
      secretKey,
    }),
    true
  );
  assert.equal(
    verifyCashfreeWebhookSignature({
      rawBody,
      timestampHeader: ts,
      signatureHeader: "invalidBase64Sig==",
      secretKey,
    }),
    false
  );

  const cfVerified = await verifyCashfreeDepositStatus({
    mode: "sandbox",
    appId,
    secretKey,
    orderId: "MBCF1001",
    expectedAmount: 500,
    fetchImpl: async (url) => {
      if (url.endsWith("/payments")) {
        return {
          status: 200,
          ok: true,
          json: async () => [{ cf_payment_id: "888777", payment_status: "SUCCESS", payment_amount: 500, bank_reference: "CFUTR777" }],
        };
      }
      return {
        status: 200,
        ok: true,
        json: async () => ({ order_id: "MBCF1001", cf_order_id: "2918291", order_amount: 500, order_currency: "INR", order_status: "PAID" }),
      };
    },
  });
  assert.equal(cfVerified.state, "SUCCESS");
  assert.equal(cfVerified.utr, "CFUTR777");
});

// ---------------------------------------------------------------------------
// 5. Idempotency, Duplicate Credit Prevention, Failure Isolation, Gateway Switch Preservation & Dashboard Stats
// ---------------------------------------------------------------------------
test("Atomic idempotency prevents duplicate wallet credits & preserves original pending gateway across switches", async () => {
  const db = createFakeFirestore({
    users: {
      u1: { userId: "u1", ffName: "Player1", mainBalance: 100, walletBalance: 150, totalDeposited: 100, accountType: "REAL" },
    },
    wallets: {
      u1: { userId: "u1", mainBalance: 100, bonusBalance: 50, winningBalance: 0, walletBalance: 150, totalDeposited: 100 },
    },
    deposits: {
      ORD_PAYU_1: {
        depositId: "ORD_PAYU_1",
        orderId: "ORD_PAYU_1",
        userId: "u1",
        amount: 200,
        amountPaise: 20000,
        gateway: "payu",
        paymentMethod: "PayU",
        status: "PENDING",
        balanceCredited: false,
        transactionId: "deposit_ORD_PAYU_1",
      },
      ORD_CF_FAIL: {
        depositId: "ORD_CF_FAIL",
        orderId: "ORD_CF_FAIL",
        userId: "u1",
        amount: 500,
        amountPaise: 50000,
        gateway: "cashfree",
        paymentMethod: "Cashfree",
        status: "PENDING",
        balanceCredited: false,
        transactionId: "deposit_ORD_CF_FAIL",
      },
    },
    transactions: {
      deposit_ORD_PAYU_1: {
        id: "deposit_ORD_PAYU_1",
        userId: "u1",
        type: "DEPOSIT",
        amount: 200,
        status: "PENDING",
        gateway: "payu",
      },
      deposit_ORD_CF_FAIL: {
        id: "deposit_ORD_CF_FAIL",
        userId: "u1",
        type: "DEPOSIT",
        amount: 500,
        status: "PENDING",
        gateway: "cashfree",
      },
    },
  });

  // Switch active gateway to razorpay; existing pending deposits keep payu / cashfree
  const switched = buildSwitchPatches("razorpay", 1700000000000);
  assert.equal(switched.safeTarget, "razorpay");
  assert.equal(switched.appPatch.activePaymentGateway, "razorpay");
  assert.equal(switched.perDocPatches.razorpay.enabled, true);
  assert.equal(switched.perDocPatches.payu.enabled, false);
  assert.equal(switched.perDocPatches.cashfree.enabled, false);
  assert.equal(switched.perDocPatches.manualUpi.enabled, false);
  assert.equal(switched.perDocPatches.lumoupi.enabled, false);

  // Settle ORD_PAYU_1 under its original gateway ("payu") even though active gateway is now razorpay
  const firstCredit = await settleVerifiedGatewayDeposit({
    db,
    depositId: "ORD_PAYU_1",
    expectedGateway: "payu",
    outcomeState: "SUCCESS",
    gatewayOrderId: "ORD_PAYU_1",
    gatewayPaymentId: "403999",
    utr: "UTR_PAYU_1",
    verifiedAmount: 200,
    verifiedBy: "PAYU_WEBHOOK",
    serverTimestampValue: 1700000001000,
  });
  assert.equal(firstCredit.creditedNow, true);
  assert.equal(firstCredit.newMainBalance, 300);
  assert.equal(firstCredit.newTotalBalance, 350);
  assert.equal(db._store.deposits.ORD_PAYU_1.gateway, "payu"); // Original gateway preserved!
  assert.equal(db._store.deposits.ORD_PAYU_1.status, "APPROVED");

  // Duplicate webhook / manual verify call MUST NOT credit wallet twice
  const secondCredit = await settleVerifiedGatewayDeposit({
    db,
    depositId: "ORD_PAYU_1",
    expectedGateway: "payu",
    outcomeState: "SUCCESS",
    gatewayOrderId: "ORD_PAYU_1",
    gatewayPaymentId: "403999",
    utr: "UTR_PAYU_1",
    verifiedAmount: 200,
    verifiedBy: "VERIFY_API",
    serverTimestampValue: 1700000002000,
  });
  assert.equal(secondCredit.creditedNow, false);
  assert.equal(secondCredit.alreadyCredited, true);
  assert.equal(db._store.wallets.u1.mainBalance, 300);

  // Failed payment leaves wallet balance untouched
  const failedRes = await settleVerifiedGatewayDeposit({
    db,
    depositId: "ORD_CF_FAIL",
    expectedGateway: "cashfree",
    outcomeState: "FAILED",
    failureReason: "User dropped out of UPI flow",
    verifiedBy: "CASHFREE_WEBHOOK",
    serverTimestampValue: 1700000003000,
  });
  assert.equal(failedRes.creditedNow, false);
  assert.equal(failedRes.status, "FAILED");
  assert.equal(db._store.deposits.ORD_CF_FAIL.status, "FAILED");
  assert.equal(db._store.deposits.ORD_CF_FAIL.balanceCredited, false);
  assert.equal(db._store.wallets.u1.mainBalance, 300);

  // Dashboard statistics aggregation
  const stats = computeGatewayDashboardStats([
    db._store.deposits.ORD_PAYU_1,
    db._store.deposits.ORD_CF_FAIL,
    { gateway: "manual_upi", amount: 150, status: "APPROVED", balanceCredited: true },
    { gateway: "lumoupi", amount: 100, status: "PENDING", balanceCredited: false },
    { gateway: "razorpay", amount: 400, status: "APPROVED", balanceCredited: true },
    { gateway: "payu", amount: 9999, status: "APPROVED", balanceCredited: true, isTestUser: true },
  ]);
  assert.equal(stats.totalDeposits, 5);
  assert.equal(stats.successfulDeposits, 3);
  assert.equal(stats.pendingDeposits, 1);
  assert.equal(stats.failedDeposits, 1);
  assert.equal(stats.totalCollection, 750);
  const payuStat = stats.byGateway.find((g) => g.gateway === "payu");
  assert.equal(payuStat.totalCollection, 200);
});

test("Checkout session token signing and XSS HTML escaping work strictly", () => {
  const secret = "super_strong_server_signing_secret_32bytes";
  const sig = signCheckoutSessionToken("sess_123", secret);
  assert.equal(verifyCheckoutSessionSignature("sess_123", sig, secret), true);
  assert.equal(verifyCheckoutSessionSignature("sess_123", "0".repeat(64), secret), false);

  const html = renderCheckoutPageHtml({
    gateway: "payu",
    orderId: 'ORD"><script>alert(1)</script>',
    amount: 100,
    payu: {
      actionUrl: "https://test.payu.in/_payment",
      formFields: {
        key: "gtKFFx",
        udf1: '"/><script>xss</script>',
      },
    },
  });
  assert.equal(html.includes("<script>alert(1)</script>"), false);
  assert.equal(html.includes("<script>xss</script>"), false);
  assert.ok(html.includes("&quot;&gt;&lt;script&gt;"));
});
