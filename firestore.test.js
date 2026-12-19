const { initializeTestEnvironment, assertFails, assertSucceeds } = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

const PROJECT_ID = "demo-no-project";
let testEnv;

before(async () => {
  const rules = fs.readFileSync("firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: "127.0.0.1",
      port: 8085,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated read on users is denied", async () => {
  const unauthedDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthedDb.collection("users").doc("user1").get());
});

test("Signed in user can read appSettings", async () => {
  const authedDb = testEnv.authenticatedContext("user1", { email: "player@game.com" }).firestore();
  await assertSucceeds(authedDb.collection("appSettings").doc("global").get());
});

test("User can read their own wallet", async () => {
  const authedDb = testEnv.authenticatedContext("user1", { email: "player@game.com" }).firestore();
  await assertSucceeds(authedDb.collection("wallets").doc("user1").get());
});

test("User cannot read another user's existing wallet", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("wallets").doc("user1").set({
      userId: "user1",
      mainBalance: 50,
      bonusBalance: 0,
      winningBalance: 34,
    });
  });
  const authedDb = testEnv.authenticatedContext("user2", { email: "player2@game.com" }).firestore();
  await assertFails(authedDb.collection("wallets").doc("user1").get());
});

test("Admin user can read another user's wallet", async () => {
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();
  await assertSucceeds(adminDb.collection("wallets").doc("user1").get());
});

test("Direct client match-join bypasses (tournament slot, registration, MATCH_ENTRY tx, inflated wallet create) are denied while server/admin flows remain intact", async () => {
  const uid = "player_uid_84";
  const matchId = "cs_2v2_match_1";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "player84@gmail.com",
      fullName: "Moin Player",
      ffName: "MoinFF",
      ffUid: "123456789",
      role: "user",
      isBlocked: false,
      balance: 10,
      mainBalance: 10,
      winningBalance: 0,
      bonusBalance: 0,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 10,
      bonusBalance: 0,
      winningBalance: 0,
      totalDeposited: 10,
      totalWon: 0,
    });
    await db.collection("tournaments").doc(matchId).set({
      title: "Clash Squad 2vs2 ~ Match #1",
      category: "Clash Squad 2vs2",
      entryFee: 20,
      totalSlots: 4,
      joinedSlots: 0,
      status: "upcoming",
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "player84@gmail.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  // 1. Direct client tournament slot reservation MUST fail (server Cloud Function handles join)
  await assertFails(userDb.collection("tournaments").doc(matchId).update({
    joinedSlots: 1,
    "occupiedSlots.1": {
      slotNumber: 1,
      userId: uid,
      ingameName: "MoinFF",
    },
    participants: [uid],
  }));

  // 2. Direct client registration creation MUST fail (prevents joining ₹20 match with ₹10 balance)
  await assertFails(userDb.collection("registrations").doc(`${matchId}_${uid}`).set({
    tournamentId: matchId,
    userId: uid,
    ffName: "MoinFF",
    selectedSlot: 1,
    entryFee: 20,
    paymentStatus: "PAID",
  }));

  // 3. Direct client MATCH_ENTRY transaction creation MUST fail
  await assertFails(userDb.collection("transactions").doc("tx_1").set({
    userId: uid,
    tournamentId: matchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  }));

  // 4. Direct client read/write on match_join_idempotency MUST fail
  await assertFails(userDb.collection("match_join_idempotency").doc("idem_1").set({ uid }));
  await assertFails(userDb.collection("match_join_idempotency").doc("idem_1").get());

  // 5. Client cannot mint fake wallet balance on initial create
  const spooferUid = "balance_spoofer_uid";
  const spooferDb = testEnv.authenticatedContext(spooferUid, { email: "spoof@gmail.com" }).firestore();
  await assertFails(spooferDb.collection("wallets").doc(spooferUid).set({
    userId: spooferUid,
    mainBalance: 500,
    bonusBalance: 0,
    winningBalance: 0,
  }));
  await assertFails(spooferDb.collection("users").doc(spooferUid).set({
    userId: spooferUid,
    email: "spoof@gmail.com",
    role: "user",
    isBlocked: false,
    mainBalance: 500,
    bonusBalance: 0,
    winningBalance: 0,
    balance: 500,
  }));

  // 6. Legitimate new-user signup with ₹5 bonus (mainBalance=0, winningBalance=0) STILL succeeds
  const legitUid = "legit_signup_uid";
  const legitDb = testEnv.authenticatedContext(legitUid, { email: "legit@gmail.com" }).firestore();
  await assertSucceeds(legitDb.collection("wallets").doc(legitUid).set({
    userId: legitUid,
    mainBalance: 0,
    bonusBalance: 5,
    winningBalance: 0,
    totalDeposited: 0,
    totalWon: 0,
    totalWithdrawn: 0,
  }));
  await assertSucceeds(legitDb.collection("users").doc(legitUid).set({
    userId: legitUid,
    email: "legit@gmail.com",
    role: "user",
    isBlocked: false,
    mainBalance: 0,
    bonusBalance: 5,
    winningBalance: 0,
    balance: 5,
  }));

  // 7. Admin still retains full access to manage tournaments and registrations
  await assertSucceeds(adminDb.collection("tournaments").doc(matchId).update({
    joinedSlots: 1,
    "occupiedSlots.1": {
      slotNumber: 1,
      userId: uid,
      ingameName: "MoinFF",
    },
    participants: [uid],
  }));
  await assertSucceeds(adminDb.collection("registrations").doc(`${matchId}_${uid}`).set({
    tournamentId: matchId,
    userId: uid,
    ffName: "MoinFF",
    selectedSlot: 1,
    entryFee: 20,
    paymentStatus: "PAID",
  }));
  await assertSucceeds(userDb.collection("registrations").doc(`${matchId}_${uid}`).get());
});

test("Deposits enforce owner pending create with Admin-configurable amounts 1..500000 and reject out-of-range amounts or tampering", async () => {
  const uid = "deposit_user_1";
  const otherUid = "deposit_user_2";
  const userDb = testEnv.authenticatedContext(uid, { email: "dep1@test.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(otherUid, { email: "dep2@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  // Valid Admin-configurable deposit amounts (including custom amounts like 10, 75, 1000, 50000)
  for (const amount of [10, 50, 75, 100, 250, 500, 1000, 5000, 50000]) {
    await assertSucceeds(userDb.collection("deposits").doc(`dep_${amount}`).set({
      userId: uid,
      uid,
      gateway: "manual_upi",
      paymentMethod: "MANUAL_UPI",
      amount,
      utr: `12345678${String(amount).padStart(4, "0")}`,
      utrNumber: `12345678${String(amount).padStart(4, "0")}`,
      status: "PENDING",
      balanceCredited: false,
      rejectionReason: "",
    }));
  }

  // Zero, negative, or out-of-range (>500000) amounts rejected
  for (const badAmount of [-50, 0, 500001, 1000000]) {
    await assertFails(userDb.collection("deposits").doc(`dep_bad_${badAmount}`).set({
      userId: uid,
      amount: badAmount,
      utr: `999912345678`,
      status: "PENDING",
      balanceCredited: false,
    }));
  }

  // Pre-approved or self-credited deposit rejected
  await assertFails(userDb.collection("deposits").doc("dep_hack_approved").set({
    userId: uid,
    amount: 100,
    utr: "UTR100HACK",
    status: "approved",
    balanceCredited: true,
  }));

  // Owner can query own deposits; cross-user query fails
  await assertSucceeds(userDb.collection("deposits").where("userId", "==", uid).get());
  await assertFails(otherDb.collection("deposits").where("userId", "==", uid).get());
  await assertFails(otherDb.collection("deposits").doc("dep_100").get());

  // User cannot self-approve deposit; admin can
  await assertFails(userDb.collection("deposits").doc("dep_100").update({ status: "approved", balanceCredited: true }));
  await assertSucceeds(adminDb.collection("deposits").doc("dep_100").update({ status: "approved", balanceCredited: true }));
});

test("Withdrawals allow valid owner request and deduction across wallets/users even when users doc has 0 balance", async () => {
  const uid = "withdraw_user_1";
  const otherUid = "withdraw_user_2";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "w1@test.com",
      fullName: "Winner",
      role: "user",
      isBlocked: false,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 50,
      bonusBalance: 0,
      winningBalance: 200,
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "w1@test.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(otherUid, { email: "w2@test.com" }).firestore();

  // Deduct 100 from wallet winningBalance
  await assertSucceeds(userDb.collection("wallets").doc(uid).update({
    userId: uid,
    winningBalance: 100,
  }));

  // Create pending withdrawal >= 100
  await assertSucceeds(userDb.collection("withdrawals").doc("w_1").set({
    userId: uid,
    amount: 100,
    upiId: "winner@upi",
    status: "pending",
    rejectionReason: "",
    paymentReference: "",
  }));

  // Create transaction
  await assertSucceeds(userDb.collection("transactions").doc("tx_w_1").set({
    userId: uid,
    type: "WITHDRAWAL",
    amount: 100,
    status: "PENDING",
  }));

  // Query alignment
  await assertSucceeds(userDb.collection("withdrawals").where("userId", "==", uid).get());
  await assertFails(otherDb.collection("withdrawals").where("userId", "==", uid).get());

  // User cannot approve own withdrawal or inflate winningBalance
  await assertFails(userDb.collection("withdrawals").doc("w_1").update({ status: "success" }));
  await assertFails(userDb.collection("wallets").doc(uid).update({ winningBalance: 999 }));
});

test("Notifications rule-aligned queries work for personal & broadcast while unfiltered list is blocked for regular user", async () => {
  const uid = "notif_user_1";
  const userDb = testEnv.authenticatedContext(uid, { email: "n1@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  await assertSucceeds(adminDb.collection("notifications").doc("bcast_lower").set({
    userId: "all",
    title: "Maintenance",
    message: "Server update tonight",
    type: "BROADCAST",
    read: false,
  }));
  await assertSucceeds(adminDb.collection("notifications").doc("bcast_upper").set({
    userId: "ALL",
    title: "Bonus",
    message: "New tournament live",
    type: "BROADCAST",
    read: false,
  }));
  await assertSucceeds(adminDb.collection("notifications").doc("bcast_flag").set({
    userId: "broadcast",
    isBroadcast: true,
    title: "Announcement",
    message: "Join CS 2vs2 now",
    read: false,
  }));
  await assertSucceeds(adminDb.collection("notifications").doc("personal_1").set({
    userId: uid,
    title: "Wallet",
    message: "Credited",
    read: false,
  }));

  // Unfiltered list must fail for non-admin, succeed for admin
  await assertFails(userDb.collection("notifications").get());
  await assertSucceeds(adminDb.collection("notifications").get());

  // All 4 client listener queries must succeed for regular user
  await assertSucceeds(userDb.collection("notifications").where("userId", "==", uid).get());
  await assertSucceeds(userDb.collection("notifications").where("userId", "==", "all").get());
  await assertSucceeds(userDb.collection("notifications").where("userId", "==", "ALL").get());
  await assertSucceeds(userDb.collection("notifications").where("isBroadcast", "==", true).get());

  // Non-admin cannot forge broadcast notifications
  await assertFails(userDb.collection("notifications").doc("fake_bcast").set({
    userId: "all",
    isBroadcast: true,
    title: "Fake",
    message: "Spam",
  }));
});

test("Announcements & AppSettings allow admin write and signed-in user read, deny non-admin write", async () => {
  const userDb = testEnv.authenticatedContext("u1", { email: "u1@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  await assertSucceeds(adminDb.collection("appSettings").doc("global").set({
    announcement: "Big Cash Match Tonight!",
  }));
  await assertSucceeds(adminDb.collection("announcements").doc("global_banner").set({
    title: "Announcement",
    message: "Big Cash Match Tonight!",
    active: true,
    priority: 10,
  }));

  await assertSucceeds(userDb.collection("appSettings").doc("global").get());
  await assertSucceeds(userDb.collection("announcements").get());

  await assertFails(userDb.collection("appSettings").doc("global").set({ announcement: "Hacked" }));
  await assertFails(userDb.collection("announcements").doc("global_banner").set({ message: "Hacked" }));
});

test("Unauthenticated read on tournaments is denied while signed-in read is allowed", async () => {
  const unauthedDb = testEnv.unauthenticatedContext().firestore();
  const authedDb = testEnv.authenticatedContext("u1", { email: "u1@test.com" }).firestore();
  await assertFails(unauthedDb.collection("tournaments").doc("t1").get());
  await assertSucceeds(authedDb.collection("tournaments").doc("t1").get());
});

test("Deposit create supports uppercase PENDING with utrNumber, screenshotUrl, adminRemark, and processedAt", async () => {
  const uid = "dep_upper_user";
  const userDb = testEnv.authenticatedContext(uid, { email: "dep_upper@test.com" }).firestore();
  await assertSucceeds(userDb.collection("deposits").doc("dep_upper_100").set({
    depositId: "dep_upper_100",
    userId: uid,
    amount: 100,
    utr: "UTR100UPPER99",
    utrNumber: "UTR100UPPER99",
    screenshotUrl: "https://storage.googleapis.com/demo/screenshot.jpg",
    status: "PENDING",
    balanceCredited: false,
    adminRemark: "",
    rejectionReason: "",
    processedAt: null,
  }));
});

test("User meta clockSync allows owner get/create/update and denies cross-user access", async () => {
  const uid1 = "clock_user_1";
  const uid2 = "clock_user_2";
  const db1 = testEnv.authenticatedContext(uid1, { email: "c1@test.com" }).firestore();
  const db2 = testEnv.authenticatedContext(uid2, { email: "c2@test.com" }).firestore();

  const ref1 = db1.collection("users").doc(uid1).collection("meta").doc("clockSync");
  await assertSucceeds(ref1.set({ userId: uid1, serverTime: new Date() }));
  await assertSucceeds(ref1.get());
  await assertSucceeds(ref1.update({ userId: uid1, serverTime: new Date() }));

  const crossRef = db2.collection("users").doc(uid1).collection("meta").doc("clockSync");
  await assertFails(crossRef.get());
  await assertFails(crossRef.set({ userId: uid1, serverTime: new Date() }));
});

test("Legacy matches collection allows signed-in reads, admin writes, and blocks client direct slot/document writes and unauthenticated reads", async () => {
  const unauthedDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext("u_m1", { email: "um1@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  await assertSucceeds(adminDb.collection("matches").doc("legacy_m1").set({
    title: "CS 1vs1",
    totalSlots: 2,
    joinedSlots: 0,
    status: "upcoming",
    isPublished: true,
  }));

  await assertFails(unauthedDb.collection("matches").doc("legacy_m1").get());
  await assertSucceeds(userDb.collection("matches").doc("legacy_m1").get());
  await assertFails(userDb.collection("matches").doc("user_forged").set({ title: "Fake" }));
  await assertFails(userDb.collection("matches").doc("legacy_m1").update({
    joinedSlots: 1,
    "occupiedSlots.1": { slotNumber: 1, userId: "u_m1", ingameName: "PlayerM1" },
    participants: ["u_m1"],
  }));
});

test("Withdrawals rules block huge concatenated amounts, mismatched paise, pre-refunded create, and protect wallet_credits", async () => {
  const uid = "w_rule_user";
  const userDb = testEnv.authenticatedContext(uid, { email: "wr@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  // Oversized amount 180008000 must fail
  await assertFails(userDb.collection("withdrawals").doc("w_huge").set({
    userId: uid,
    amount: 180008000,
    amountPaise: 18000800000,
    upiId: "wr@upi",
    status: "pending",
    refundProcessed: false,
  }));

  // Pre-set refundProcessed=true must fail
  await assertFails(userDb.collection("withdrawals").doc("w_prerefund").set({
    userId: uid,
    amount: 200,
    amountPaise: 20000,
    upiId: "wr@upi",
    status: "pending",
    refundProcessed: true,
  }));

  // Valid boundary create (50000) succeeds
  await assertSucceeds(userDb.collection("withdrawals").doc("w_max_ok").set({
    userId: uid,
    amount: 50000,
    amountPaise: 5000000,
    upiId: "wr@upi",
    status: "pending",
    refundProcessed: false,
    rejectionReason: "",
    paymentReference: "",
  }));

  // Regular user cannot read/write wallet_credits; admin can
  await assertFails(userDb.collection("wallet_credits").doc("dep1_wallet_credit").set({ amount: 500 }));
  await assertFails(userDb.collection("wallet_credits").doc("dep1_wallet_credit").get());
  await assertSucceeds(adminDb.collection("wallet_credits").doc("dep1_wallet_credit").set({ amount: 500 }));
});

test("Daily Spin & Win enforces admin-only config, 2-step ad sessions, server IST date quota, allowed rewards, and atomic wallet credit", async () => {
  const rulesTestingPath = require.resolve("@firebase/rules-unit-testing");
  const fbCompat = require(require.resolve("firebase/compat/app", { paths: [rulesTestingPath] })).default;
  require(require.resolve("firebase/compat/firestore", { paths: [rulesTestingPath] }));
  const serverTimestamp = () => fbCompat.firestore.FieldValue.serverTimestamp();
  const uid = "spin_user_1";
  const otherUid = "spin_user_2";
  const userDb = testEnv.authenticatedContext(uid, { email: "spin1@test.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(otherUid, { email: "spin2@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  // Compute current server-aligned IST date key (UTC + 5h30m)
  const istNow = new Date(Date.now() + 330 * 60 * 1000);
  const istDateKey = `${istNow.getUTCFullYear()}-${String(istNow.getUTCMonth() + 1).padStart(2, "0")}-${String(istNow.getUTCDate()).padStart(2, "0")}`;

  // 1. spin_config: non-admin write denied, admin write allowed, user read allowed
  await assertFails(userDb.collection("spin_config").doc("global").set({ dailySpins: 99 }));
  await assertSucceeds(adminDb.collection("spin_config").doc("global").set({
    enabled: true,
    dailySpins: 3,
    adsRequiredPerSpin: 2,
    allowedRewardAmounts: [1, 1.5, 2, 5, 10, 20],
    rewards: [
      { id: "r1", amount: 1, probability: 35, active: true },
      { id: "r2", amount: 1.5, probability: 25, active: true },
      { id: "r3", amount: 2, probability: 20, active: true },
      { id: "r4", amount: 5, probability: 12, active: true },
      { id: "r5", amount: 10, probability: 6, active: true },
      { id: "r6", amount: 20, probability: 2, active: true },
    ],
  }));
  await assertSucceeds(userDb.collection("spin_config").doc("global").get());

  // Seed user and wallet
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "spin1@test.com",
      role: "user",
      isBlocked: false,
      mainBalance: 10,
      balance: 10,
      walletBalance: 10,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 10,
      bonusBalance: 0,
      winningBalance: 0,
    });
  });

  // 2. Direct client wallet credit without spin doc must fail
  await assertFails(userDb.collection("wallets").doc(uid).update({
    userId: uid,
    mainBalance: 30,
    bonusBalance: 0,
    winningBalance: 0,
  }));

  // 3. Ad session cannot be forged at adsCompleted=2 on create or skip from 1 -> 3
  await assertFails(userDb.collection("spin_sessions").doc("sess_skip_create").set({
    sessionId: "sess_skip_create",
    userId: uid,
    adsCompleted: 2,
    requiredAds: 2,
    status: "READY",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  }));

  await assertSucceeds(userDb.collection("spin_sessions").doc("sess_1").set({
    sessionId: "sess_1",
    userId: uid,
    adsCompleted: 1,
    requiredAds: 2,
    status: "IN_PROGRESS",
    spinId: "",
    dateKey: istDateKey,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  }));

  // Cross-user read/update on session fails
  await assertFails(otherDb.collection("spin_sessions").doc("sess_1").get());

  // Increment 1 -> 2 succeeds
  await assertSucceeds(userDb.collection("spin_sessions").doc("sess_1").update({
    adsCompleted: 2,
    requiredAds: 2,
    status: "READY",
    updatedAt: serverTimestamp(),
  }));

  // 4. Forged reward amount (₹500) in atomic batch must fail
  {
    const badBatch = userDb.batch();
    badBatch.set(userDb.collection("spins").doc("SPIN_BAD_500"), {
      spinId: "SPIN_BAD_500",
      transactionId: "TX_SPIN_BAD_500",
      sessionId: "sess_1",
      userId: uid,
      spinNumber: 1,
      rewardAmount: 500,
      status: "SUCCESS",
      createdAt: serverTimestamp(),
    });
    badBatch.set(userDb.collection("transactions").doc("TX_SPIN_BAD_500"), {
      transactionId: "TX_SPIN_BAD_500",
      spinId: "SPIN_BAD_500",
      userId: uid,
      type: "SPIN_REWARD",
      amount: 500,
      status: "SUCCESS",
    });
    badBatch.set(userDb.collection("spin_daily_limits").doc(`${uid}_${istDateKey}`), {
      userId: uid,
      date: istDateKey,
      spinsUsed: 1,
      totalEarnings: 500,
      lastSpinId: "SPIN_BAD_500",
      updatedAt: serverTimestamp(),
    });
    badBatch.update(userDb.collection("spin_sessions").doc("sess_1"), {
      status: "CONSUMED",
      spinId: "SPIN_BAD_500",
      updatedAt: serverTimestamp(),
    });
    badBatch.update(userDb.collection("wallets").doc(uid), {
      userId: uid,
      mainBalance: 510,
      bonusBalance: 0,
      winningBalance: 0,
      lastSpinId: "SPIN_BAD_500",
      updatedAt: serverTimestamp(),
    });
    await assertFails(badBatch.commit());
  }

  // 5. Spoofed wrong IST date key (yesterday) must fail
  {
    const badDateBatch = userDb.batch();
    const fakeDate = "2020-01-01";
    badDateBatch.set(userDb.collection("spins").doc("SPIN_BAD_DATE"), {
      spinId: "SPIN_BAD_DATE",
      transactionId: "TX_SPIN_BAD_DATE",
      sessionId: "sess_1",
      userId: uid,
      spinNumber: 1,
      rewardAmount: 5,
      status: "SUCCESS",
      createdAt: serverTimestamp(),
    });
    badDateBatch.set(userDb.collection("transactions").doc("TX_SPIN_BAD_DATE"), {
      transactionId: "TX_SPIN_BAD_DATE",
      spinId: "SPIN_BAD_DATE",
      userId: uid,
      type: "SPIN_REWARD",
      amount: 5,
      status: "SUCCESS",
    });
    badDateBatch.set(userDb.collection("spin_daily_limits").doc(`${uid}_${fakeDate}`), {
      userId: uid,
      date: fakeDate,
      spinsUsed: 1,
      totalEarnings: 5,
      lastSpinId: "SPIN_BAD_DATE",
      updatedAt: serverTimestamp(),
    });
    badDateBatch.update(userDb.collection("spin_sessions").doc("sess_1"), {
      status: "CONSUMED",
      spinId: "SPIN_BAD_DATE",
      updatedAt: serverTimestamp(),
    });
    await assertFails(badDateBatch.commit());
  }

  // 6. Valid atomic spin batch succeeds and credits Main Balance (+₹5 => ₹15)
  {
    const okBatch = userDb.batch();
    okBatch.set(userDb.collection("spins").doc("SPIN_OK_1"), {
      spinId: "SPIN_OK_1",
      transactionId: "TX_SPIN_OK_1",
      sessionId: "sess_1",
      userId: uid,
      spinNumber: 1,
      rewardAmount: 5,
      rewardLabel: "₹5",
      adsWatched: 2,
      dateKey: istDateKey,
      status: "SUCCESS",
      createdAt: serverTimestamp(),
    });
    okBatch.set(userDb.collection("transactions").doc("TX_SPIN_OK_1"), {
      transactionId: "TX_SPIN_OK_1",
      spinId: "SPIN_OK_1",
      userId: uid,
      type: "SPIN_REWARD",
      amount: 5,
      balanceType: "MAIN",
      status: "SUCCESS",
      createdAt: serverTimestamp(),
    });
    okBatch.set(userDb.collection("spin_daily_limits").doc(`${uid}_${istDateKey}`), {
      userId: uid,
      date: istDateKey,
      spinsUsed: 1,
      totalEarnings: 5,
      lastSpinId: "SPIN_OK_1",
      updatedAt: serverTimestamp(),
    });
    okBatch.update(userDb.collection("spin_sessions").doc("sess_1"), {
      status: "CONSUMED",
      spinId: "SPIN_OK_1",
      updatedAt: serverTimestamp(),
    });
    okBatch.update(userDb.collection("wallets").doc(uid), {
      userId: uid,
      mainBalance: 15,
      bonusBalance: 0,
      winningBalance: 0,
      lastSpinId: "SPIN_OK_1",
      updatedAt: serverTimestamp(),
    });
    okBatch.update(userDb.collection("users").doc(uid), {
      userId: uid,
      mainBalance: 15,
      balance: 15,
      walletBalance: 15,
      lastSpinId: "SPIN_OK_1",
      updatedAt: serverTimestamp(),
    });
    await assertSucceeds(okBatch.commit());
  }

  // 7. Re-using CONSUMED session fails
  {
    const replayBatch = userDb.batch();
    replayBatch.set(userDb.collection("spins").doc("SPIN_REPLAY"), {
      spinId: "SPIN_REPLAY",
      transactionId: "TX_SPIN_REPLAY",
      sessionId: "sess_1",
      userId: uid,
      spinNumber: 2,
      rewardAmount: 5,
      status: "SUCCESS",
      createdAt: serverTimestamp(),
    });
    replayBatch.set(userDb.collection("transactions").doc("TX_SPIN_REPLAY"), {
      transactionId: "TX_SPIN_REPLAY",
      spinId: "SPIN_REPLAY",
      userId: uid,
      type: "SPIN_REWARD",
      amount: 5,
      status: "SUCCESS",
    });
    replayBatch.set(userDb.collection("spin_daily_limits").doc(`${uid}_${istDateKey}`), {
      userId: uid,
      date: istDateKey,
      spinsUsed: 2,
      totalEarnings: 10,
      lastSpinId: "SPIN_REPLAY",
      updatedAt: serverTimestamp(),
    });
    replayBatch.update(userDb.collection("spin_sessions").doc("sess_1"), {
      status: "CONSUMED",
      spinId: "SPIN_REPLAY",
      updatedAt: serverTimestamp(),
    });
    await assertFails(replayBatch.commit());
  }
});

test("Atomic deposit writes used_utrs, deposits, and transactions together and blocks cross-user utr forging", async () => {
  const uid = "dep_atomic_u1";
  const otherUid = "dep_atomic_u2";
  const userDb = testEnv.authenticatedContext(uid, { email: "depatom1@test.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(otherUid, { email: "depatom2@test.com" }).firestore();
  const depId = `${uid}_req123`;
  const txId = `deposit_${depId}`;

  const batch = userDb.batch();
  batch.set(userDb.collection("used_utrs").doc("450012345678"), {
    utr: "450012345678",
    rawUtr: "450012345678",
    userId: uid,
    depositId: depId,
    amount: 500.0,
  });
  batch.set(userDb.collection("deposits").doc(depId), {
    id: depId,
    depositId: depId,
    userId: uid,
    amount: 500.0,
    utr: "450012345678",
    utrNumber: "450012345678",
    screenshotUrl: "https://example.com/ss.jpg",
    status: "PENDING",
    balanceCredited: false,
    rejectionReason: "",
    adminRemark: "",
  });
  batch.set(userDb.collection("transactions").doc(txId), {
    userId: uid,
    type: "DEPOSIT",
    amount: 500.0,
    status: "PENDING",
    depositId: depId,
  });
  await assertSucceeds(batch.commit());

  // Cross-user cannot overwrite existing used_utrs or forge used_utrs with another userId
  await assertFails(otherDb.collection("used_utrs").doc("450012345678").set({ userId: otherUid }));
  await assertFails(otherDb.collection("used_utrs").doc("999912345678").set({ userId: uid }));
});

test("Join match succeeds with decimal wallet balance and extra legacy fields on user profile", async () => {
  const uid = "player_decimal_1";
  const matchId = "match_decimal_1";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "dec@test.com",
      role: "user",
      isBlocked: false,
      fcmToken: "legacy_token_abc",
      phone: "9999999999",
      mainBalance: 1.5,
      winningBalance: 48.5,
      bonusBalance: 0,
      balance: 50.0,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 1.5,
      bonusBalance: 0,
      winningBalance: 48.5,
      totalDeposited: 1.5,
      totalWon: 48.5,
    });
    await db.collection("tournaments").doc(matchId).set({
      title: "BR Solo Decimal Test",
      entryFee: 50,
      totalSlots: 48,
      joinedSlots: 0,
      status: "upcoming",
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "dec@test.com" }).firestore();
  await assertSucceeds(userDb.collection("wallets").doc(uid).update({
    userId: uid,
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
  }));
  await assertSucceeds(userDb.collection("users").doc(uid).update({
    userId: uid,
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
    balance: 0,
    walletBalance: 0,
  }));
  // Direct client tournament mutation is now blocked (server Cloud Function handles match join)
  await assertFails(userDb.collection("tournaments").doc(matchId).update({
    joinedSlots: 1,
    occupiedSlots: { "1": { slotNumber: 1, userId: uid, ingameName: "DecPlayer" } },
    participants: [uid],
  }));
});

test("User profile enforces 60-day cooldown on Free Fire Name (ffName) change while allowing avatarUrl update anytime", async () => {
  const uid = "ffname_user_1";
  const nowMs = Date.now();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "ff@test.com",
      fullName: "Moin Pro",
      ffName: "OldFFName",
      freeFireName: "OldFFName",
      ffUid: "11223344",
      role: "user",
      isBlocked: false,
      avatarUrl: "",
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "ff@test.com" }).firestore();

  // 1. Updating avatarUrl succeeds anytime
  await assertSucceeds(userDb.collection("users").doc(uid).update({
    userId: uid,
    avatarUrl: "data:image/jpeg;base64,/9j/4AAQSkZJRg==",
    updatedAt: new Date(nowMs),
  }));

  // 2. First Free Fire Name change (no prior ffNameLastChangedAt) succeeds
  await assertSucceeds(userDb.collection("users").doc(uid).update({
    userId: uid,
    ffName: "NewFFName1",
    freeFireName: "NewFFName1",
    ffNameLastChangedAt: new Date(nowMs),
    updatedAt: new Date(nowMs),
  }));

  // 3. Second Free Fire Name change within 60 days (since ffNameLastChangedAt is now) is DENIED by rules
  await assertFails(userDb.collection("users").doc(uid).update({
    userId: uid,
    ffName: "EarlyFFName2",
    freeFireName: "EarlyFFName2",
    ffNameLastChangedAt: new Date(nowMs),
    updatedAt: new Date(nowMs),
  }));

  // 4. Updating avatarUrl while keeping ffName unchanged still succeeds during cooldown
  await assertSucceeds(userDb.collection("users").doc(uid).update({
    userId: uid,
    avatarUrl: "https://storage.googleapis.com/demo/avatar2.jpg",
    updatedAt: new Date(nowMs),
  }));

  // 5. Simulate 61 days elapsed -> Free Fire Name change succeeds again
  const sixtyOneDaysAgo = new Date(nowMs - 61 * 24 * 60 * 60 * 1000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(uid).update({
      ffNameLastChangedAt: sixtyOneDaysAgo,
    });
  });

  await assertSucceeds(userDb.collection("users").doc(uid).update({
    userId: uid,
    ffName: "AllowedAfter60Days",
    freeFireName: "AllowedAfter60Days",
    ffNameLastChangedAt: new Date(nowMs),
    updatedAt: new Date(nowMs),
  }));
});

test("Deposit submission succeeds for normal user even when users/{uid} lacks role field or auth token lacks email", async () => {
  const uidNoRole = "dep_no_role_user";
  const uidNoEmail = "dep_no_email_user";

  // Seed user doc WITHOUT a role field (previously caused isAdmin() runtime PERMISSION_DENIED on transactions create!)
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(uidNoRole).set({
      userId: uidNoRole,
      email: "norole@gmail.com",
      ffName: "NoRolePlayer",
      ffUid: "1234567890",
      accountStatus: "active",
    });
  });

  const userNoRoleDb = testEnv.authenticatedContext(uidNoRole, { email: "norole@gmail.com" }).firestore();
  const depId1 = `${uidNoRole}_req001`;
  const txId1 = `deposit_${depId1}`;

  const batch1 = userNoRoleDb.batch();
  batch1.set(userNoRoleDb.collection("used_utrs").doc("510012345678"), {
    utr: "510012345678",
    rawUtr: "510012345678",
    userId: uidNoRole,
    depositId: depId1,
    amount: 100.0,
  });
  batch1.set(userNoRoleDb.collection("deposits").doc(depId1), {
    id: depId1,
    depositId: depId1,
    userId: uidNoRole,
    amount: 100.0,
    utr: "510012345678",
    utrNumber: "510012345678",
    status: "PENDING",
    balanceCredited: false,
    rejectionReason: "",
    adminRemark: "",
  });
  batch1.set(userNoRoleDb.collection("transactions").doc(txId1), {
    id: txId1,
    transactionId: txId1,
    userId: uidNoRole,
    type: "DEPOSIT",
    amount: 100.0,
    status: "PENDING",
    depositId: depId1,
  });
  await assertSucceeds(batch1.commit());

  // User with no users/{uid} doc and no email claim in auth token also succeeds
  const userNoEmailDb = testEnv.authenticatedContext(uidNoEmail, {}).firestore();
  const depId2 = `${uidNoEmail}_req002`;
  const txId2 = `deposit_${depId2}`;
  const batch2 = userNoEmailDb.batch();
  batch2.set(userNoEmailDb.collection("used_utrs").doc("520012345678"), {
    utr: "520012345678",
    userId: uidNoEmail,
    depositId: depId2,
    amount: 200.0,
  });
  batch2.set(userNoEmailDb.collection("deposits").doc(depId2), {
    id: depId2,
    userId: uidNoEmail,
    amount: 200.0,
    utr: "520012345678",
    status: "PENDING",
    balanceCredited: false,
  });
  batch2.set(userNoEmailDb.collection("transactions").doc(txId2), {
    id: txId2,
    userId: uidNoEmail,
    type: "DEPOSIT",
    amount: 200.0,
    status: "PENDING",
    depositId: depId2,
  });
  await assertSucceeds(batch2.commit());

  // Security enforcement: regular user CANNOT forge SUCCESS deposit/withdrawal tx or WITHDRAWAL_REFUND tx
  await assertFails(userNoRoleDb.collection("transactions").doc("forged_dep_ok").set({
    userId: uidNoRole,
    type: "DEPOSIT",
    amount: 500,
    status: "SUCCESS",
  }));
  await assertFails(userNoRoleDb.collection("transactions").doc("forged_wd_ok").set({
    userId: uidNoRole,
    type: "WITHDRAWAL",
    amount: 500,
    status: "SUCCESS",
  }));
  await assertFails(userNoRoleDb.collection("transactions").doc("forged_wd_ref").set({
    userId: uidNoRole,
    type: "WITHDRAWAL_REFUND",
    amount: 500,
    status: "SUCCESS",
  }));
  // Regular user cannot self-approve deposit
  await assertFails(userNoRoleDb.collection("deposits").doc(depId1).update({
    status: "APPROVED",
    balanceCredited: true,
  }));
});

test("Withdrawal single-transaction lifecycle supports PENDING -> PROCESSING -> SUCCESS and PENDING -> REJECTED with rejectionReason + wallet_credits guard", async () => {
  const uid = "wd_single_tx_user";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "wdsingle@test.com",
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 0,
      bonusBalance: 0,
      winningBalance: 500,
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "wdsingle@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  const wId = `${uid}_req_single`;
  const txId = `withdrawal_${wId}`;

  // User creates single withdrawal (uppercase PENDING) + single transaction + deducts wallet
  const reqBatch = userDb.batch();
  reqBatch.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    winningBalance: 300,
  });
  reqBatch.set(userDb.collection("withdrawals").doc(wId), {
    id: wId,
    userId: uid,
    amount: 200,
    amountPaise: 20000,
    upiId: "single@upi",
    referenceId: "WD-SINGLE01",
    transactionId: txId,
    status: "PENDING",
    refundProcessed: false,
    rejectionReason: "",
    paymentReference: "",
  });
  reqBatch.set(userDb.collection("transactions").doc(txId), {
    id: txId,
    transactionId: txId,
    referenceId: "WD-SINGLE01",
    withdrawalId: wId,
    userId: uid,
    type: "WITHDRAWAL",
    amount: 200,
    status: "PENDING",
  });
  await assertSucceeds(reqBatch.commit());

  // Regular user cannot change withdrawal or transaction status or forge withdrawal_action guard
  await assertFails(userDb.collection("withdrawals").doc(wId).update({ status: "SUCCESS" }));
  await assertFails(userDb.collection("transactions").doc(txId).update({ status: "SUCCESS" }));
  await assertFails(userDb.collection("wallet_credits").doc(`${wId}_withdrawal_action`).set({ action: "APPROVED" }));

  // Admin transitions PENDING -> PROCESSING -> SUCCESS on the SAME single transaction doc
  await assertSucceeds(adminDb.collection("withdrawals").doc(wId).update({ status: "PROCESSING" }));
  await assertSucceeds(adminDb.collection("transactions").doc(txId).update({ status: "PROCESSING" }));

  await assertSucceeds(adminDb.collection("wallet_credits").doc(`${wId}_withdrawal_action`).set({
    withdrawalId: wId,
    userId: uid,
    action: "APPROVED",
  }));
  await assertSucceeds(adminDb.collection("withdrawals").doc(wId).update({ status: "SUCCESS", approvalProcessed: true }));
  await assertSucceeds(adminDb.collection("transactions").doc(txId).update({ status: "SUCCESS" }));

  // Second withdrawal: PENDING -> REJECTED with rejectionReason saved on the SAME single transaction doc (no refund tx)
  const wId2 = `${uid}_req_reject`;
  const txId2 = `withdrawal_${wId2}`;
  const rejReqBatch = userDb.batch();
  rejReqBatch.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    winningBalance: 200,
  });
  rejReqBatch.set(userDb.collection("withdrawals").doc(wId2), {
    id: wId2,
    userId: uid,
    amount: 100,
    amountPaise: 10000,
    upiId: "bad-vpa",
    referenceId: "WD-SINGLE02",
    transactionId: txId2,
    status: "PENDING",
    refundProcessed: false,
    rejectionReason: "",
    paymentReference: "",
  });
  rejReqBatch.set(userDb.collection("transactions").doc(txId2), {
    id: txId2,
    transactionId: txId2,
    referenceId: "WD-SINGLE02",
    withdrawalId: wId2,
    userId: uid,
    type: "WITHDRAWAL",
    amount: 100,
    status: "PENDING",
  });
  await assertSucceeds(rejReqBatch.commit());

  await assertSucceeds(adminDb.collection("wallet_credits").doc(`${wId2}_withdrawal_action`).set({
    withdrawalId: wId2,
    userId: uid,
    action: "REJECTED",
    rejectionReason: "Invalid UPI ID or VPA format",
  }));
  await assertSucceeds(adminDb.collection("withdrawals").doc(wId2).update({
    status: "REJECTED",
    refundProcessed: true,
    rejectionReason: "Invalid UPI ID or VPA format",
  }));
  await assertSucceeds(adminDb.collection("transactions").doc(txId2).update({
    status: "REJECTED",
    rejectionReason: "Invalid UPI ID or VPA format",
  }));
  await assertSucceeds(adminDb.collection("wallets").doc(uid).update({
    winningBalance: 300,
  }));
});

test("Backend otp_verifications collection denies all client reads and writes", async () => {
  const docId = "test_otp_hash_doc";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("otp_verifications").doc(docId).set({
      purpose: "REGISTER",
      email: "player@gmail.com",
      otpHash: "sha256_hash_value",
      verified: false,
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext("otp_user_1", { email: "player@gmail.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  await assertFails(unauthDb.collection("otp_verifications").doc(docId).get());
  await assertFails(unauthDb.collection("otp_verifications").doc("new_doc").set({ verified: true }));
  await assertFails(userDb.collection("otp_verifications").doc(docId).get());
  await assertFails(userDb.collection("otp_verifications").doc(docId).update({ verified: true }));
  await assertFails(userDb.collection("otp_verifications").doc("forged").set({ verified: true }));
  await assertFails(adminDb.collection("otp_verifications").doc(docId).get());
  await assertFails(adminDb.collection("otp_verifications").doc(docId).delete());
});

test("Sliders collection allows signed-in users to read sliders, restricts CRUD to admin, and blocks non-HTTP URLs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext("slider_user_1", { email: "player@gmail.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  const activeSlider = {
    imageUrl: "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs1%2Fimage?alt=media",
    title: "Grand Free Fire Cup",
    subtitle: "Win ₹10,000 Cash Prize",
    link: "https://moinbattle.app",
    isActive: true,
    sortOrder: 1,
    createdAt: new Date(Date.now() - 1000),
    updatedAt: new Date(Date.now() - 1000),
  };

  const inactiveSlider = {
    imageUrl: "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs2%2Fimage?alt=media",
    title: "Draft Event",
    subtitle: "Coming soon",
    isActive: false,
    sortOrder: 2,
    createdAt: new Date(Date.now() - 1000),
    updatedAt: new Date(Date.now() - 1000),
  };

  // Admin can create active & inactive sliders with valid https URLs
  await assertSucceeds(adminDb.collection("sliders").doc("s1").set(activeSlider));
  await assertSucceeds(adminDb.collection("sliders").doc("s2").set(inactiveSlider));

  // Admin CANNOT save blob:, file://, or blank imageUrl
  await assertFails(adminDb.collection("sliders").doc("bad_blob").set({
    ...activeSlider,
    imageUrl: "blob:https://admin.moinbattle.app/1234",
  }));
  await assertFails(adminDb.collection("sliders").doc("bad_file").set({
    ...activeSlider,
    imageUrl: "file:///storage/emulated/0/banner.jpg",
  }));
  await assertFails(adminDb.collection("sliders").doc("bad_empty").set({
    ...activeSlider,
    imageUrl: "",
  }));

  // Unauthenticated client cannot read or write sliders
  await assertFails(unauthDb.collection("sliders").doc("s1").get());
  await assertFails(unauthDb.collection("sliders").where("isActive", "==", true).get());
  await assertFails(unauthDb.collection("sliders").doc("s3").set(activeSlider));

  // Regular signed-in user CAN read sliders (get, filtered query, and collection list)
  await assertSucceeds(userDb.collection("sliders").doc("s1").get());
  await assertSucceeds(userDb.collection("sliders").where("isActive", "==", true).get());
  await assertSucceeds(userDb.collection("sliders").get());

  // Regular signed-in user CANNOT create, update, or delete sliders
  await assertFails(userDb.collection("sliders").doc("s3").set(activeSlider));
  await assertFails(userDb.collection("sliders").doc("s1").update({ title: "Hacked" }));
  await assertFails(userDb.collection("sliders").doc("s1").delete());

  // Admin can list all sliders, activate inactive slider, and delete slider
  await assertSucceeds(adminDb.collection("sliders").get());
  await assertSucceeds(adminDb.collection("sliders").doc("s2").update({
    isActive: true,
    updatedAt: new Date(Date.now() - 500),
  }));
  await assertSucceeds(userDb.collection("sliders").doc("s2").get());
  await assertSucceeds(adminDb.collection("sliders").doc("s2").delete());
});

test("FCM tokens subcollection and user fcmTokens array allow owner and admin management while blocking cross-user access", async () => {
  const uid1 = "fcm_user_1";
  const uid2 = "fcm_user_2";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid1).set({
      userId: uid1,
      email: "fcm1@gmail.com",
      ffName: "PlayerOne",
      ffUid: "1234567890",
      mainBalance: 10,
      bonusBalance: 5,
      winningBalance: 0,
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const user1Db = testEnv.authenticatedContext(uid1, { email: "fcm1@gmail.com" }).firestore();
  const user2Db = testEnv.authenticatedContext(uid2, { email: "fcm2@gmail.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  const tokenRecord = {
    token: "fcm_device_token_abc_123",
    platform: "android",
    active: true,
    deviceId: "device_install_1",
    updatedAt: new Date(),
  };

  // Owner can register device token in users/{uid}/fcmTokens/{tokenId} and update fcmTokens on users/{uid}
  await assertSucceeds(
    user1Db.collection("users").doc(uid1).collection("fcmTokens").doc("tok_hash_1").set(tokenRecord)
  );
  await assertSucceeds(
    user1Db.collection("users").doc(uid1).update({
      fcmTokens: ["fcm_device_token_abc_123"],
      updatedAt: new Date(),
    })
  );

  // Owner can deactivate token on logout without deleting other devices' tokens
  await assertSucceeds(
    user1Db.collection("users").doc(uid1).collection("fcmTokens").doc("tok_hash_1").update({
      token: "fcm_device_token_abc_123",
      platform: "android",
      active: false,
      updatedAt: new Date(),
    })
  );

  // Invalid token record (blank token or non-android platform) is rejected for user
  await assertFails(
    user1Db.collection("users").doc(uid1).collection("fcmTokens").doc("tok_bad").set({
      token: "",
      platform: "android",
      active: true,
    })
  );

  // Another user and unauthenticated client cannot read or write user1's fcmTokens
  await assertFails(
    user2Db.collection("users").doc(uid1).collection("fcmTokens").doc("tok_hash_1").get()
  );
  await assertFails(
    user2Db.collection("users").doc(uid1).collection("fcmTokens").doc("tok_steal").set(tokenRecord)
  );
  await assertFails(
    unauthDb.collection("users").doc(uid1).collection("fcmTokens").doc("tok_hash_1").get()
  );

  // Admin can read user1's fcmTokens for sending push notifications
  await assertSucceeds(
    adminDb.collection("users").doc(uid1).collection("fcmTokens").get()
  );
});

test("referral_codes allows unauthenticated exact get for registration lookup, blocks list, and restricts writes to owner", async () => {
  const uid1 = "ref_owner_1";
  const uid2 = "ref_other_2";
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ownerDb = testEnv.authenticatedContext(uid1, { email: "owner1@gmail.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(uid2, { email: "other2@gmail.com" }).firestore();

  await assertSucceeds(
    ownerDb.collection("referral_codes").doc("MB772910").set({
      referralCode: "MB772910",
      ownerName: "Moin Gaming",
      referrerId: uid1,
      updatedAt: new Date(),
    })
  );

  await assertSucceeds(unauthDb.collection("referral_codes").doc("MB772910").get());
  await assertFails(unauthDb.collection("referral_codes").get());
  await assertFails(otherDb.collection("referral_codes").get());

  await assertFails(
    otherDb.collection("referral_codes").doc("MB772910").set({
      referralCode: "MB772910",
      ownerName: "Spoof",
      referrerId: uid1,
      updatedAt: new Date(),
    })
  );
  await assertFails(
    ownerDb.collection("referral_codes").doc("MB999888").set({
      referralCode: "MB999888",
      ownerName: "Moin Gaming",
      referrerId: uid1,
      email: "pii@gmail.com",
      updatedAt: new Date(),
    })
  );
  await assertFails(unauthDb.collection("referral_codes").doc("MB111222").set({
    referralCode: "MB111222",
    ownerName: "Anon",
    referrerId: "anon",
    updatedAt: new Date(),
  }));
});

test("Deposit transaction pre-reads (non-existent deposit, tx, used_utrs) + integer amount create succeed while used_utrs list stays admin-only", async () => {
  const uid = "dep_tx_user_1";
  const userDb = testEnv.authenticatedContext(uid, { email: "deptx1@gmail.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();
  const depId = `${uid}_dep_tx_001`;
  const txId = `deposit_${depId}`;
  const utr = "610012345678";

  // Pre-reads on non-existent docs inside deposit runTransaction must succeed
  await assertSucceeds(userDb.collection("deposits").doc(depId).get());
  await assertSucceeds(userDb.collection("transactions").doc(txId).get());
  await assertSucceeds(userDb.collection("used_utrs").doc(utr).get());

  // Regular user cannot list all used_utrs; admin can
  await assertFails(userDb.collection("used_utrs").get());
  await assertSucceeds(adminDb.collection("used_utrs").get());

  // Atomic transaction write with integer amount 100
  await assertSucceeds(userDb.runTransaction(async (tx) => {
    const depRef = userDb.collection("deposits").doc(depId);
    const txRef = userDb.collection("transactions").doc(txId);
    const utrRef = userDb.collection("used_utrs").doc(utr);
    await tx.get(depRef);
    await tx.get(utrRef);
    await tx.get(txRef);
    tx.set(utrRef, { utr, rawUtr: utr, userId: uid, depositId: depId, amount: 100 });
    tx.set(depRef, {
      id: depId,
      depositId: depId,
      userId: uid,
      amount: 100,
      utr,
      utrNumber: utr,
      screenshotUrl: "https://example.com/proof.jpg",
      status: "PENDING",
      balanceCredited: false,
      rejectionReason: "",
      adminRemark: "",
    });
    tx.set(txRef, {
      id: txId,
      transactionId: txId,
      userId: uid,
      type: "DEPOSIT",
      amount: 100,
      status: "PENDING",
      depositId: depId,
    });
  }));

  // Admin rejects deposit -> REJECTED + rejectionReason on both docs
  await assertSucceeds(adminDb.collection("deposits").doc(depId).update({
    status: "REJECTED",
    rejectionReason: "Invalid UTR screenshot",
    adminRemark: "Invalid UTR screenshot",
  }));
  await assertSucceeds(adminDb.collection("transactions").doc(txId).update({
    status: "REJECTED",
    rejectionReason: "Invalid UTR screenshot",
  }));
});

test("promo_codes rules support Admin Web schema, exact rewards, disabled states, and usage limits", async () => {
  const rulesTestingPath = require.resolve("@firebase/rules-unit-testing");
  const fbCompat = require(require.resolve("firebase/compat/app", { paths: [rulesTestingPath] })).default;
  require(require.resolve("firebase/compat/firestore", { paths: [rulesTestingPath] }));
  const serverTimestamp = () => fbCompat.firestore.FieldValue.serverTimestamp();
  const adminDb = testEnv.authenticatedContext("admin-promo", { email: "allgaming95110@gmail.com" }).firestore();
  const u1 = "promo-u1";
  const u2 = "promo-u2";
  const u3 = "promo-u3";
  const u1Db = testEnv.authenticatedContext(u1, { email: "u1@test.com" }).firestore();
  const u2Db = testEnv.authenticatedContext(u2, { email: "u2@test.com" }).firestore();
  const u3Db = testEnv.authenticatedContext(u3, { email: "u3@test.com" }).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    for (const uid of [u1, u2, u3]) {
      await db.collection("users").doc(uid).set({
        userId: uid,
        email: `${uid}@test.com`,
        mainBalance: 0,
        bonusBalance: 0,
        winningBalance: 0,
        walletBalance: 0,
      });
      await db.collection("wallets").doc(uid).set({
        userId: uid,
        mainBalance: 0,
        bonusBalance: 0,
        winningBalance: 0,
      });
    }
  });

  // Admin creates promo using Admin Web schema: bonusAmount=5, usageLimit=2, usedCount=0, usedBy=[], isActive=true
  await assertSucceeds(adminDb.collection("promo_codes").doc("MBONUS5").set({
    code: "MBONUS5",
    bonusAmount: 5,
    usageLimit: 2,
    usedCount: 0,
    usedBy: [],
    isActive: true,
    status: "active",
  }));

  // Forged credit (+50 on a ₹5 promo) must FAIL
  {
    const badBatch = u1Db.batch();
    badBatch.update(u1Db.collection("promo_codes").doc("MBONUS5"), {
      usedBy: [u1],
      usedCount: 1,
      updatedAt: serverTimestamp(),
    });
    badBatch.update(u1Db.collection("wallets").doc(u1), {
      userId: u1,
      mainBalance: 0,
      bonusBalance: 50,
      winningBalance: 0,
      lastRedeemedPromoId: "MBONUS5",
      updatedAt: serverTimestamp(),
    });
    await assertFails(badBatch.commit());
  }

  // Valid atomic redemption for exact ₹5 using ONLY existing Admin fields (usedBy, usedCount, updatedAt) must SUCCEED
  {
    const okBatch = u1Db.batch();
    okBatch.update(u1Db.collection("promo_codes").doc("MBONUS5"), {
      usedBy: [u1],
      usedCount: 1,
      updatedAt: serverTimestamp(),
    });
    okBatch.update(u1Db.collection("wallets").doc(u1), {
      userId: u1,
      mainBalance: 0,
      bonusBalance: 5,
      winningBalance: 0,
      lastRedeemedPromoId: "MBONUS5",
      updatedAt: serverTimestamp(),
    });
    okBatch.update(u1Db.collection("users").doc(u1), {
      userId: u1,
      bonusBalance: 5,
      walletBalance: 5,
      lastRedeemedPromoId: "MBONUS5",
      updatedAt: serverTimestamp(),
    });
    await assertSucceeds(okBatch.commit());
  }

  // Duplicate redemption by u1 must FAIL
  await assertFails(u1Db.collection("promo_codes").doc("MBONUS5").update({
    usedBy: [u1, u1],
    usedCount: 2,
    updatedAt: serverTimestamp(),
  }));

  // Admin disables promo via isActive=false -> u2 must FAIL
  await assertSucceeds(adminDb.collection("promo_codes").doc("MBONUS5").update({ isActive: false }));
  await assertFails(u2Db.collection("promo_codes").doc("MBONUS5").update({
    usedBy: [u1, u2],
    usedCount: 2,
    updatedAt: serverTimestamp(),
  }));

  // Admin sets isActive=true but status="disabled" -> u2 must FAIL
  await assertSucceeds(adminDb.collection("promo_codes").doc("MBONUS5").update({
    isActive: true,
    status: "disabled",
  }));
  await assertFails(u2Db.collection("promo_codes").doc("MBONUS5").update({
    usedBy: [u1, u2],
    usedCount: 2,
    updatedAt: serverTimestamp(),
  }));

  // Admin re-enables (status="active") -> u2 succeeds and hits limit (2/2)
  await assertSucceeds(adminDb.collection("promo_codes").doc("MBONUS5").update({ status: "active" }));
  await assertSucceeds(u2Db.collection("promo_codes").doc("MBONUS5").update({
    usedBy: [u1, u2],
    usedCount: 2,
    updatedAt: serverTimestamp(),
  }));

  // Limit reached (2/2) -> u3 must FAIL
  await assertFails(u3Db.collection("promo_codes").doc("MBONUS5").update({
    usedBy: [u1, u2, u3],
    usedCount: 3,
    updatedAt: serverTimestamp(),
  }));

  // Zero-reward promo (no hardcoded ₹10 fallback) -> must FAIL
  await assertSucceeds(adminDb.collection("promo_codes").doc("ZERO_REWARD").set({
    code: "ZERO_REWARD",
    bonusAmount: 0,
    isActive: true,
    usedBy: [],
    usedCount: 0,
  }));
  await assertFails(u3Db.collection("promo_codes").doc("ZERO_REWARD").update({
    usedBy: [u3],
    usedCount: 1,
    updatedAt: serverTimestamp(),
  }));
});

test("Payment gateways enforce strict mutual exclusion (Manual UPI vs JaduPe), preserve saved config, and block API secrets in Firestore", async () => {
  const userDb = testEnv.authenticatedContext("gw_user_1", { email: "gw1@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  // 1. Admin enables Manual UPI and disables JaduPe atomically
  {
    const batch = adminDb.batch();
    batch.set(adminDb.collection("appSettings").doc("global"), {
      activePaymentGateway: "manual_upi",
      manualUpiEnabled: true,
      jadupeEnabled: false,
    }, { merge: true });
    batch.set(adminDb.collection("paymentSettings").doc("manualUpi"), {
      enabled: true,
      isActive: true,
      upiId: "moinbattle@upi",
      merchantName: "MOIN BATTLE",
      minDeposit: 50,
      maxDeposit: 5000,
    }, { merge: true });
    batch.set(adminDb.collection("paymentSettings").doc("jadupe"), {
      enabled: false,
      isActive: false,
      displayName: "JaduPe Instant UPI",
      apiBaseUrl: "https://api.moinbattle.app",
    }, { merge: true });
    await assertSucceeds(batch.commit());
  }

  // 2. Enabling JaduPe WITHOUT disabling Manual UPI must FAIL (mutual exclusion enforced in Firestore rules)
  await assertFails(adminDb.collection("paymentSettings").doc("jadupe").set({
    enabled: true,
    isActive: true,
  }, { merge: true }));

  // 3. Setting both manualUpiEnabled=true and jadupeEnabled=true in appSettings must FAIL
  await assertFails(adminDb.collection("appSettings").doc("global").set({
    activePaymentGateway: "jadupe",
    manualUpiEnabled: true,
    jadupeEnabled: true,
  }, { merge: true }));

  // 4. Switching atomically to JaduPe (disabling Manual UPI while preserving Manual UPI fields) succeeds
  {
    const switchBatch = adminDb.batch();
    switchBatch.set(adminDb.collection("appSettings").doc("global"), {
      activePaymentGateway: "jadupe",
      manualUpiEnabled: false,
      jadupeEnabled: true,
    }, { merge: true });
    switchBatch.set(adminDb.collection("paymentSettings").doc("manualUpi"), {
      enabled: false,
      isActive: false,
    }, { merge: true });
    switchBatch.set(adminDb.collection("paymentSettings").doc("jadupe"), {
      enabled: true,
      isActive: true,
    }, { merge: true });
    await assertSucceeds(switchBatch.commit());
  }

  // 5. Saving JADUPE_API_TOKEN or any API secret in Firestore must FAIL even for admin
  await assertFails(adminDb.collection("paymentSettings").doc("jadupe").set({
    JADUPE_API_TOKEN: "secret_token_should_never_be_stored",
  }, { merge: true }));
  await assertFails(adminDb.collection("appSettings").doc("global").set({
    jadupeApiToken: "secret_token",
  }, { merge: true }));

  // 6. Regular user can read paymentSettings, cannot modify them
  await assertSucceeds(userDb.collection("paymentSettings").doc("manualUpi").get());
  await assertSucceeds(userDb.collection("paymentSettings").doc("jadupe").get());
  await assertFails(userDb.collection("paymentSettings").doc("manualUpi").set({ enabled: true }, { merge: true }));
});

test("DPDP consents, immutable consent history, notificationPreferences, and dataRequests enforce strict zero-trust ownership and protected field guards", async () => {
  const uid1 = "dpdp_user_1";
  const uid2 = "dpdp_user_2";
  const u1Db = testEnv.authenticatedContext(uid1, { email: "dpdp1@test.com" }).firestore();
  const u2Db = testEnv.authenticatedContext(uid2, { email: "dpdp2@test.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin1", { email: "allgaming95110@gmail.com" }).firestore();

  // 1. Consents: owner can create/read/update own consent; other user denied; user cannot delete
  await assertSucceeds(u1Db.collection("consents").doc(uid1).set({
    userId: uid1,
    privacyPolicyAccepted: true,
    termsAccepted: true,
    marketingConsent: false,
    notificationConsent: true,
    consentVersion: "2026-12-v1",
  }));
  await assertSucceeds(u1Db.collection("consents").doc(uid1).get());
  await assertFails(u2Db.collection("consents").doc(uid1).get());
  await assertFails(u2Db.collection("consents").doc(uid1).set({ userId: uid1, marketingConsent: true }));
  await assertFails(u1Db.collection("consents").doc(uid1).delete());

  // Consent history is append-only (immutable)
  const histRef = u1Db.collection("consents").doc(uid1).collection("history").doc("evt_1");
  await assertSucceeds(histRef.set({
    userId: uid1,
    action: "INITIAL_CONSENT",
    marketingConsent: false,
  }));
  await assertFails(histRef.update({ action: "TAMPERED" }));
  await assertFails(histRef.delete());
  await assertFails(u2Db.collection("consents").doc(uid1).collection("history").doc("evt_1").get());

  // 2. Notification preferences: securityNotifications must remain true; owner-only
  await assertSucceeds(u1Db.collection("notificationPreferences").doc(uid1).set({
    userId: uid1,
    tournamentNotifications: true,
    matchNotifications: true,
    paymentNotifications: true,
    securityNotifications: true,
    promotionalNotifications: false,
  }));
  await assertFails(u1Db.collection("notificationPreferences").doc(uid1).set({
    userId: uid1,
    tournamentNotifications: true,
    matchNotifications: true,
    paymentNotifications: true,
    securityNotifications: false,
    promotionalNotifications: false,
  }));
  await assertFails(u2Db.collection("notificationPreferences").doc(uid1).get());

  // 3. Data requests: owner can create PENDING ACCESS, permitted CORRECTION, and DELETION
  await assertSucceeds(u1Db.collection("dataRequests").doc("req_access_1").set({
    requestId: "req_access_1",
    userId: uid1,
    type: "ACCESS",
    status: "PENDING",
    completedAt: null,
    processedBy: "",
  }));
  await assertSucceeds(u1Db.collection("dataRequests").doc("req_corr_ok").set({
    requestId: "req_corr_ok",
    userId: uid1,
    type: "CORRECTION",
    status: "PENDING",
    requestedField: "ffName",
    requestedValue: "UpdatedName",
    completedAt: null,
    processedBy: "",
  }));
  await assertSucceeds(u1Db.collection("dataRequests").doc("req_del_1").set({
    requestId: "req_del_1",
    userId: uid1,
    type: "DELETION",
    status: "PENDING",
    completedAt: null,
    processedBy: "",
  }));

  // 4. Client CANNOT submit CORRECTION for protected financial/admin fields
  for (const forbiddenField of ["walletBalance", "winningBalance", "role", "transactionStatus", "matchResult"]) {
    await assertFails(u1Db.collection("dataRequests").doc(`req_bad_${forbiddenField}`).set({
      requestId: `req_bad_${forbiddenField}`,
      userId: uid1,
      type: "CORRECTION",
      status: "PENDING",
      requestedField: forbiddenField,
      requestedValue: "99999",
      completedAt: null,
      processedBy: "",
    }));
  }

  // 5. Client CANNOT create pre-COMPLETED request or mark own request COMPLETED
  await assertFails(u1Db.collection("dataRequests").doc("req_self_done").set({
    requestId: "req_self_done",
    userId: uid1,
    type: "ACCESS",
    status: "COMPLETED",
    completedAt: null,
    processedBy: uid1,
  }));
  await assertFails(u1Db.collection("dataRequests").doc("req_access_1").update({
    status: "COMPLETED",
    processedBy: uid1,
  }));

  // 6. Cross-user access to dataRequests denied; owner & admin allowed
  await assertSucceeds(u1Db.collection("dataRequests").where("userId", "==", uid1).get());
  await assertFails(u2Db.collection("dataRequests").where("userId", "==", uid1).get());
  await assertFails(u2Db.collection("dataRequests").doc("req_access_1").get());
  await assertSucceeds(adminDb.collection("dataRequests").doc("req_access_1").update({
    status: "COMPLETED",
    processedBy: "admin1",
  }));
});

test("End-to-end atomic transactions succeed for Match Join, Withdraw Cash, Manual UPI Deposit, and Wallet/Transaction sync queries without expression overflow", async () => {
  const uid = "e2e_player_1";
  const otherUid = "e2e_player_2";
  const matchId = "e2e_match_1";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "e2e1@test.com",
      fullName: "Moin Player",
      ffName: "MoinFF",
      ffUid: "987654321",
      role: "user",
      isBlocked: false,
      mainBalance: 100,
      bonusBalance: 10,
      winningBalance: 250,
      balance: 360,
      walletBalance: 360,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 100,
      bonusBalance: 10,
      winningBalance: 250,
      totalDeposited: 100,
      totalWithdrawn: 0,
      totalWon: 250,
    });
    await db.collection("tournaments").doc(matchId).set({
      title: "BR Solo #1",
      category: "BR Full Map Solo",
      entryFee: 50,
      totalSlots: 48,
      joinedSlots: 0,
      status: "upcoming",
      participants: [],
      occupiedSlots: {},
    });
    // Legacy transaction doc containing ONLY uid (no userId field) to verify query-prover safety
    await db.collection("transactions").doc("legacy_uid_only_tx").set({
      uid,
      type: "DEPOSIT",
      amount: 100,
      status: "SUCCESS",
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "e2e1@test.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(otherUid, { email: "e2e2@test.com" }).firestore();

  // 1. Direct client Match Join batch is now blocked (must execute through server Cloud Function)
  {
    const joinBatch = userDb.batch();
    joinBatch.update(userDb.collection("wallets").doc(uid), {
      userId: uid,
      mainBalance: 60,
      bonusBalance: 0,
      winningBalance: 250,
      updatedAt: new Date(),
    });
    joinBatch.update(userDb.collection("users").doc(uid), {
      userId: uid,
      mainBalance: 60,
      bonusBalance: 0,
      winningBalance: 250,
      balance: 310,
      walletBalance: 310,
      updatedAt: new Date(),
    });
    joinBatch.update(userDb.collection("tournaments").doc(matchId), {
      joinedSlots: 1,
      occupiedSlots: { "1": { slotNumber: 1, userId: uid, ingameName: "MoinFF" } },
      participants: [uid],
      updatedAt: new Date(),
    });
    joinBatch.set(userDb.collection("registrations").doc(`${matchId}_${uid}`), {
      tournamentId: matchId,
      matchId,
      userId: uid,
      ffName: "MoinFF",
      selectedSlot: 1,
      entryFee: 50,
      status: "CONFIRMED",
    });
    joinBatch.set(userDb.collection("transactions").doc("tx_join_e2e"), {
      uid,
      userId: uid,
      tournamentId: matchId,
      type: "MATCH_ENTRY",
      amount: 50,
      status: "SUCCESS",
    });
    await assertFails(joinBatch.commit());
  }

  // Simulate server-side match join completion so subsequent withdrawal test sees post-join balances
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("wallets").doc(uid).update({
      mainBalance: 60,
      bonusBalance: 0,
      winningBalance: 250,
    });
    await db.collection("users").doc(uid).update({
      mainBalance: 60,
      bonusBalance: 0,
      winningBalance: 250,
      balance: 310,
      walletBalance: 310,
    });
  });

  // 2. Withdraw Cash atomic batch (mirrors TournamentRepository.submitWithdrawalRequest 4-write transaction)
  {
    const wId = `${uid}_wd_e2e`;
    const txId = `withdrawal_${wId}`;
    const wdBatch = userDb.batch();
    wdBatch.update(userDb.collection("wallets").doc(uid), {
      userId: uid,
      winningBalance: 150,
      updatedAt: new Date(),
    });
    wdBatch.update(userDb.collection("users").doc(uid), {
      userId: uid,
      winningBalance: 150,
      balance: 210,
      walletBalance: 210,
      updatedAt: new Date(),
    });
    wdBatch.set(userDb.collection("withdrawals").doc(wId), {
      id: wId,
      uid,
      userId: uid,
      amount: 100.0,
      amountPaise: 10000,
      upiId: "player@upi",
      status: "PENDING",
      refundProcessed: false,
      rejectionReason: "",
      paymentReference: "",
      transactionId: txId,
    });
    wdBatch.set(userDb.collection("transactions").doc(txId), {
      id: txId,
      uid,
      userId: uid,
      type: "WITHDRAWAL",
      amount: 100.0,
      amountPaise: 10000,
      status: "PENDING",
      withdrawalId: wId,
    });
    await assertSucceeds(wdBatch.commit());
  }

  // 3. Manual UPI Deposit atomic batch (mirrors TournamentRepository.submitDepositRequest 3-write transaction)
  {
    const depId = `${uid}_dep_e2e`;
    const txId = `deposit_${depId}`;
    const depBatch = userDb.batch();
    depBatch.set(userDb.collection("used_utrs").doc("412345678901"), {
      utr: "412345678901",
      rawUtr: "412345678901",
      utrNumber: "412345678901",
      normalizedUtr: "412345678901",
      userId: uid,
      depositId: depId,
      amount: 75,
      amountPaise: 7500,
    });
    depBatch.set(userDb.collection("deposits").doc(depId), {
      id: depId,
      depositId: depId,
      gateway: "manual_upi",
      paymentMethod: "MANUAL_UPI",
      uid,
      userId: uid,
      amount: 75,
      amountPaise: 7500,
      utr: "412345678901",
      utrNumber: "412345678901",
      normalizedUtr: "412345678901",
      screenshotUrl: "data:image/jpeg;base64,/9j/4AAQSkZJRg==",
      status: "PENDING",
      balanceCredited: false,
      rejectionReason: "",
      adminRemark: "",
    });
    depBatch.set(userDb.collection("transactions").doc(txId), {
      id: txId,
      transactionId: txId,
      uid,
      userId: uid,
      type: "DEPOSIT",
      gateway: "manual_upi",
      paymentMethod: "MANUAL_UPI",
      amount: 75,
      amountPaise: 7500,
      status: "PENDING",
      depositId: depId,
    });
    await assertSucceeds(depBatch.commit());
  }

  // 4. Wallet & Transaction sync queries (both userId and uid queries succeed for owner, fail for other user)
  await assertSucceeds(userDb.collection("wallets").doc(uid).get());
  await assertSucceeds(userDb.collection("users").doc(uid).get());
  await assertSucceeds(userDb.collection("transactions").where("userId", "==", uid).get());
  await assertSucceeds(userDb.collection("transactions").where("uid", "==", uid).get());
  await assertSucceeds(userDb.collection("withdrawals").where("userId", "==", uid).get());
  await assertSucceeds(userDb.collection("deposits").where("userId", "==", uid).get());

  // Cross-user isolation & unauthorized balance inflation still strictly blocked (without expression overflow!)
  await assertFails(otherDb.collection("wallets").doc(uid).get());
  await assertFails(otherDb.collection("transactions").where("userId", "==", uid).get());
  await assertFails(otherDb.collection("transactions").where("uid", "==", uid).get());
  await assertFails(otherDb.collection("withdrawals").where("userId", "==", uid).get());
  await assertFails(otherDb.collection("deposits").where("userId", "==", uid).get());
  await assertFails(userDb.collection("wallets").doc(uid).update({ mainBalance: 99999 }));
});

test("promoCodes (camelCase Admin Panel collection) rules support random doc IDs, Admin fields, atomic redemption, and duplicate protection", async () => {
  const rulesTestingPath = require.resolve("@firebase/rules-unit-testing");
  const fbCompat = require(require.resolve("firebase/compat/app", { paths: [rulesTestingPath] })).default;
  require(require.resolve("firebase/compat/firestore", { paths: [rulesTestingPath] }));
  const serverTimestamp = () => fbCompat.firestore.FieldValue.serverTimestamp();
  const adminDb = testEnv.authenticatedContext("admin-promocodes", { email: "allgaming95110@gmail.com" }).firestore();
  const u1 = "pc-u1";
  const u2 = "pc-u2";
  const u1Db = testEnv.authenticatedContext(u1, { email: "pcu1@test.com" }).firestore();
  const u2Db = testEnv.authenticatedContext(u2, { email: "pcu2@test.com" }).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    for (const uid of [u1, u2]) {
      await db.collection("users").doc(uid).set({
        userId: uid,
        email: `${uid}@test.com`,
        mainBalance: 0,
        bonusBalance: 0,
        winningBalance: 0,
        walletBalance: 0,
      });
      await db.collection("wallets").doc(uid).set({
        userId: uid,
        mainBalance: 0,
        bonusBalance: 0,
        winningBalance: 0,
      });
    }
  });

  const promoDocId = "admin_auto_doc_id_123";
  await assertSucceeds(adminDb.collection("promoCodes").doc(promoDocId).set({
    code: "MOIN20",
    normalizedCode: "MOIN20",
    amount: 20,
    balanceType: "BONUS",
    maxUses: 1,
    maxUsesPerUser: 1,
    usedCount: 0,
    usedBy: [],
    active: true,
    status: "ACTIVE",
  }));

  // Signed-in user can read and query promoCodes
  await assertSucceeds(u1Db.collection("promoCodes").doc(promoDocId).get());
  await assertSucceeds(u1Db.collection("promoCodes").where("normalizedCode", "==", "MOIN20").get());

  // User 1 atomic redemption on promoCodes/{promoDocId} succeeds and credits exact ₹20
  {
    const batch = u1Db.batch();
    batch.update(u1Db.collection("promoCodes").doc(promoDocId), {
      usedBy: [u1],
      usedCount: 1,
      updatedAt: serverTimestamp(),
    });
    batch.update(u1Db.collection("wallets").doc(u1), {
      userId: u1,
      mainBalance: 0,
      bonusBalance: 20,
      winningBalance: 0,
      lastRedeemedPromoId: promoDocId,
      updatedAt: serverTimestamp(),
    });
    batch.set(u1Db.collection("transactions").doc(`promo_${promoDocId}_${u1}`), {
      id: `promo_${promoDocId}_${u1}`,
      userId: u1,
      type: "PROMO",
      amount: 20,
      status: "SUCCESS",
    });
    await assertSucceeds(batch.commit());
  }

  // Duplicate redemption by u1 or exceeding maxUses (1/1) by u2 must FAIL at rules level
  {
    const dupBatch = u2Db.batch();
    dupBatch.update(u2Db.collection("promoCodes").doc(promoDocId), {
      usedBy: [u1, u2],
      usedCount: 2,
      updatedAt: serverTimestamp(),
    });
    await assertFails(dupBatch.commit());
  }
});

test("promoCodes full 4-doc atomic redemption succeeds for email_verified user (Attempt 1 Kotlin parity + worst-case schema) without expression overflow", async () => {
  const rulesTestingPath = require.resolve("@firebase/rules-unit-testing");
  const fbCompat = require(require.resolve("firebase/compat/app", { paths: [rulesTestingPath] })).default;
  require(require.resolve("firebase/compat/firestore", { paths: [rulesTestingPath] }));
  const serverTimestamp = () => fbCompat.firestore.FieldValue.serverTimestamp();
  const adminDb = testEnv.authenticatedContext("admin-promo-parity", {
    email: "allgaming95110@gmail.com",
    email_verified: true,
  }).firestore();
  const uid = "verified_player_promo_1";
  const userDb = testEnv.authenticatedContext(uid, {
    email: "verifiedplayer1@gmail.com",
    email_verified: true,
  }).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      uid,
      email: "verifiedplayer1@gmail.com",
      ffName: "MoinPro",
      mainBalance: 10,
      bonusBalance: 5,
      winningBalance: 0,
      walletBalance: 15,
      totalDeposited: 10,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 10,
      bonusBalance: 5,
      winningBalance: 0,
      totalDeposited: 10,
      totalWon: 0,
    });
  });

  // Exact adminSavePromoCode schema
  await assertSucceeds(adminDb.collection("promoCodes").doc("WIN50").set({
    code: "WIN50",
    normalizedCode: "WIN50",
    amount: 50,
    rewardAmount: 50,
    balanceType: "BONUS",
    rewardType: "BONUS",
    userLimit: 100,
    maxUses: 100,
    maxRedemptions: 100,
    perUserLimit: 1,
    maxUsesPerUser: 1,
    redemptionCount: 0,
    usedCount: 0,
    enabled: true,
    active: true,
    isActive: true,
    status: "active",
    usedByUsers: [],
  }));

  // Exact Attempt 1 Kotlin redeemPromoCode 4-doc atomic transaction
  {
    const batch = userDb.batch();
    batch.update(userDb.collection("promoCodes").doc("WIN50"), {
      usedByUsers: [uid],
      redemptionCount: 1,
      usedCount: 1,
      updatedAt: serverTimestamp(),
    });
    batch.update(userDb.collection("wallets").doc(uid), {
      userId: uid,
      bonusBalance: 55,
      lastRedeemedPromoId: "WIN50",
      updatedAt: serverTimestamp(),
    });
    batch.update(userDb.collection("users").doc(uid), {
      userId: uid,
      bonusBalance: 55,
      walletBalance: 65,
      lastRedeemedPromoId: "WIN50",
      updatedAt: serverTimestamp(),
    });
    batch.set(userDb.collection("transactions").doc(`promo_WIN50_${uid}`), {
      id: `promo_WIN50_${uid}`,
      transactionId: `promo_WIN50_${uid}`,
      userId: uid,
      type: "PROMO_CODE",
      transactionType: "PROMO_CODE",
      direction: "CREDIT",
      title: "Promo Code: WIN50",
      amount: 50,
      balanceType: "BONUS",
      status: "SUCCESS",
      promoId: "WIN50",
      createdAt: serverTimestamp(),
    });
    await assertSucceeds(batch.commit());
  }

  // Admin can still update promo fields (enabled/amount) cleanly
  await assertSucceeds(adminDb.collection("promoCodes").doc("WIN50").update({
    enabled: false,
    status: "disabled",
  }));

  // Worst-case fallback keys (discountAmount, limit, userMaxUses, redeemedCount, redeemedUsers)
  await assertSucceeds(adminDb.collection("promoCodes").doc("FALLBACK25").set({
    code: "FALLBACK25",
    discountAmount: 25,
    limit: 5,
    userMaxUses: 1,
    redeemedCount: 0,
    redeemedUsers: [],
    status: "ACTIVE",
  }));
  {
    const batch = userDb.batch();
    batch.update(userDb.collection("promoCodes").doc("FALLBACK25"), {
      redeemedUsers: [uid],
      redeemedCount: 1,
      updatedAt: serverTimestamp(),
    });
    batch.update(userDb.collection("wallets").doc(uid), {
      userId: uid,
      bonusBalance: 80,
      lastRedeemedPromoId: "FALLBACK25",
      updatedAt: serverTimestamp(),
    });
    await assertSucceeds(batch.commit());
  }
});

test("mobile_registry enforces 1 account per mobile hash, allows unauth get, blocks list, and blocks duplicate claims", async () => {
  const hash = "a".repeat(64);
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const u1Db = testEnv.authenticatedContext("mob_user_1", { email: "mob1@gmail.com" }).firestore();
  const u2Db = testEnv.authenticatedContext("mob_user_2", { email: "mob2@gmail.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin_mob", { email: "allgaming95110@gmail.com" }).firestore();

  // Pre-auth get on non-existent hash succeeds; list is strictly denied
  await assertSucceeds(unauthDb.collection("mobile_registry").doc(hash).get());
  await assertFails(unauthDb.collection("mobile_registry").get());
  await assertFails(u1Db.collection("mobile_registry").get());

  // User 1 claims the mobile hash
  await assertSucceeds(u1Db.collection("mobile_registry").doc(hash).set({
    registered: true,
    userId: "mob_user_1",
    createdAt: new Date(),
  }));

  // Pre-auth get sees registered=true
  await assertSucceeds(unauthDb.collection("mobile_registry").doc(hash).get());

  // User 2 CANNOT overwrite/re-claim the same mobile hash (enforces 1 account per mobile!)
  await assertFails(u2Db.collection("mobile_registry").doc(hash).set({
    registered: true,
    userId: "mob_user_2",
    createdAt: new Date(),
  }));
  await assertFails(u2Db.collection("mobile_registry").doc(hash).update({
    userId: "mob_user_2",
  }));

  // Spoofing another user's UID or adding plaintext PII fails
  const hash2 = "b".repeat(64);
  await assertFails(u2Db.collection("mobile_registry").doc(hash2).set({
    registered: true,
    userId: "mob_user_1",
    createdAt: new Date(),
  }));
  await assertFails(u2Db.collection("mobile_registry").doc(hash2).set({
    registered: true,
    userId: "mob_user_2",
    mobileNumber: "9876543210",
    createdAt: new Date(),
  }));

  // Admin can delete if ever needed
  await assertSucceeds(adminDb.collection("mobile_registry").doc(hash).delete());
});

test("Registration flow: unauth referral_codes + bounded users limit(1) and brand-new user mobile_registry + users limit(2) all succeed", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const brandNewUid = "brand_new_reg_user_999";
  const brandNewDb = testEnv.authenticatedContext(brandNewUid, { email: "newreg999@gmail.com" }).firestore();
  const existingUid = "existing_referrer_1";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(existingUid).set({
      userId: existingUid,
      email: "ref1@gmail.com",
      ffName: "RefOwner",
      mobileNumber: "9876543210",
      referralCode: "MB123456",
      referralCodeUpper: "MB123456",
    });
    await db.collection("referral_codes").doc("MB123456").set({
      referralCode: "MB123456",
      ownerName: "RefOwner",
      referrerId: existingUid,
      updatedAt: new Date(),
    });
  });

  // Unauthenticated pre-login referral & mobile checks
  await assertSucceeds(unauthDb.collection("referral_codes").doc("MB123456").get());
  await assertSucceeds(unauthDb.collection("referral_codes").doc("MB000000").get());
  await assertSucceeds(unauthDb.collection("users").where("referralCode", "==", "MB123456").limit(1).get());
  await assertSucceeds(unauthDb.collection("users").where("mobileNumber", "==", "9876543210").limit(2).get());
  await assertSucceeds(unauthDb.collection("mobile_registry").doc("c".repeat(64)).get());

  // Brand-new authenticated user (NO /users/{brandNewUid} doc yet!)
  await assertSucceeds(brandNewDb.collection("mobile_registry").doc("c".repeat(64)).get());
  await assertSucceeds(brandNewDb.collection("users").where("mobileNumber", "==", "9876543210").limit(2).get());
  await assertSucceeds(brandNewDb.collection("mobile_registry").doc("c".repeat(64)).set({
    registered: true,
    userId: brandNewUid,
    createdAt: new Date(),
  }));
});








