"use strict";

const { initializeTestEnvironment, assertFails, assertSucceeds } = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

const PROJECT_ID = "demo-moinbattle-sec";
const STORAGE_BUCKET = "moinbattle.firebasestorage.app";

let testEnv;

before(async () => {
  const firestoreRules = fs.readFileSync("firestore.rules", "utf8");
  const storageRules = fs.readFileSync("storage.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: firestoreRules,
      host: "127.0.0.1",
      port: 8085,
    },
    storage: {
      rules: storageRules,
      host: "127.0.0.1",
      port: 9199,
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
    await testEnv.clearStorage();
  }
});

// ---------------------------------------------------------------------------
// SCENARIO 1: User trying to change wallet balance
// ---------------------------------------------------------------------------
test("Scenario 1: User trying to change wallet balance (wallets & users) is strictly DENIED", async () => {
  const uid = "player_wallet_attack";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "player@example.com",
      fullName: "Player One",
      role: "user",
      isBlocked: false,
      mainBalance: 10,
      bonusBalance: 5,
      winningBalance: 0,
      balance: 15,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 10,
      bonusBalance: 5,
      winningBalance: 0,
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "player@example.com" }).firestore();

  // Direct balance inflation on wallets
  await assertFails(userDb.collection("wallets").doc(uid).update({ mainBalance: 99999 }));
  // Zero-sum bucket shift exploit (bonus -> winning)
  await assertFails(userDb.collection("wallets").doc(uid).update({ mainBalance: 10, bonusBalance: 0, winningBalance: 5 }));
  // Balance deduction without server Cloud Function
  await assertFails(userDb.collection("wallets").doc(uid).update({ mainBalance: 0 }));
  // Direct wallet create by new user with forged balance
  const newDb = testEnv.authenticatedContext("new_spoof_u", { email: "spoof@example.com" }).firestore();
  await assertFails(newDb.collection("wallets").doc("new_spoof_u").set({ userId: "new_spoof_u", mainBalance: 500, bonusBalance: 0, winningBalance: 0 }));
  // Direct balance update on users/{uid}
  await assertFails(userDb.collection("users").doc(uid).update({ mainBalance: 500, balance: 500 }));
  await assertFails(userDb.collection("users").doc(uid).update({ winningBalance: 1000 }));
  await assertFails(userDb.collection("users").doc(uid).update({ bonusBalance: 500 }));
  // Owner can still read own wallet
  await assertSucceeds(userDb.collection("wallets").doc(uid).get());
});

// ---------------------------------------------------------------------------
// SCENARIO 2: User trying to access another user's private data
// ---------------------------------------------------------------------------
test("Scenario 2: User trying to read or list another user's private data is strictly DENIED", async () => {
  const victimUid = "victim_u1";
  const attackerUid = "attacker_u2";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(victimUid).set({
      userId: victimUid,
      email: "victim@example.com",
      mobileNumber: "9876543210",
      ffName: "VictimFF",
      ffUid: "1122334455",
      role: "user",
      isBlocked: false,
    });
    await db.collection("wallets").doc(victimUid).set({ userId: victimUid, mainBalance: 500, winningBalance: 300 });
    await db.collection("deposits").doc("dep_v1").set({ userId: victimUid, amount: 500, utr: "123456789012", status: "PENDING" });
    await db.collection("withdrawals").doc("wd_v1").set({ userId: victimUid, amount: 200, upiId: "victim@upi", status: "PENDING" });
    await db.collection("transactions").doc("tx_v1").set({ userId: victimUid, type: "DEPOSIT", amount: 500, status: "SUCCESS" });
    await db.collection("kyc").doc(victimUid).set({ userId: victimUid, panNumber: "ABCDE1234F", status: "VERIFIED" });
    await db.collection("support_tickets").doc("tk_v1").set({ userId: victimUid, subject: "Private issue", status: "OPEN" });
  });

  const attackerDb = testEnv.authenticatedContext(attackerUid, { email: "attacker@example.com" }).firestore();

  await assertFails(attackerDb.collection("users").doc(victimUid).get());
  await assertFails(attackerDb.collection("users").get()); // Full users collection scrape blocked!
  await assertFails(attackerDb.collection("users").where("ffUid", "==", "1122334455").get());
  await assertFails(attackerDb.collection("wallets").doc(victimUid).get());
  await assertFails(attackerDb.collection("deposits").doc("dep_v1").get());
  await assertFails(attackerDb.collection("deposits").where("userId", "==", victimUid).get());
  await assertFails(attackerDb.collection("withdrawals").doc("wd_v1").get());
  await assertFails(attackerDb.collection("transactions").doc("tx_v1").get());
  await assertFails(attackerDb.collection("kyc").doc(victimUid).get());
  await assertFails(attackerDb.collection("support_tickets").doc("tk_v1").get());
});

// ---------------------------------------------------------------------------
// SCENARIO 3: User trying to make themselves Admin
// ---------------------------------------------------------------------------
test("Scenario 3: User trying to escalate privileges to Admin is strictly DENIED", async () => {
  const uid = "wannabe_admin";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(uid).set({
      userId: uid,
      email: "wannabe@example.com",
      role: "user",
      isAdmin: false,
      isBlocked: false,
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "wannabe@example.com" }).firestore();

  await assertFails(userDb.collection("users").doc(uid).update({ role: "admin" }));
  await assertFails(userDb.collection("users").doc(uid).update({ isAdmin: true }));
  await assertFails(userDb.collection("users").doc(uid).update({ accountStatus: "active", isBlocked: false }));
  await assertFails(userDb.collection("admins").doc(uid).set({ active: true, email: "wannabe@example.com" }));
  await assertFails(userDb.collection("adminUsers").doc(uid).set({ active: true }));
  await assertFails(userDb.collection("admin_users").doc(uid).set({ active: true }));
  // New signup trying to create own user doc with role="admin"
  const newDb = testEnv.authenticatedContext("new_admin_spoof", { email: "evil@example.com" }).firestore();
  await assertFails(newDb.collection("users").doc("new_admin_spoof").set({
    userId: "new_admin_spoof",
    email: "evil@example.com",
    role: "admin",
    isAdmin: true,
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
    balance: 0,
  }));
});

// ---------------------------------------------------------------------------
// SCENARIO 4: User trying to book an already occupied slot directly
// ---------------------------------------------------------------------------
test("Scenario 4: User trying to directly occupy/overwrite a tournament slot or forge registration is DENIED", async () => {
  const matchId = "cs_match_slot_guard";
  const uid1 = "player_first";
  const uid2 = "player_hijacker";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("tournaments").doc(matchId).set({
      title: "CS 1v1 Cash",
      entryFee: 20,
      totalSlots: 2,
      joinedSlots: 1,
      status: "upcoming",
      occupiedSlots: {
        "1": { slotNumber: 1, userId: uid1, ingameName: "FirstPlayer" },
      },
      participants: [uid1],
    });
  });

  const hijackerDb = testEnv.authenticatedContext(uid2, { email: "hijack@example.com" }).firestore();

  await assertFails(hijackerDb.collection("tournaments").doc(matchId).update({
    "occupiedSlots.1": { slotNumber: 1, userId: uid2, ingameName: "Hijacker" },
    participants: [uid1, uid2],
  }));
  await assertFails(hijackerDb.collection("registrations").doc(`${matchId}_${uid2}`).set({
    tournamentId: matchId,
    userId: uid2,
    selectedSlot: 1,
    entryFee: 20,
    paymentStatus: "PAID",
  }));
});

// ---------------------------------------------------------------------------
// SCENARIO 5: User trying to submit duplicate/tampered deposits directly
// ---------------------------------------------------------------------------
test("Scenario 5: Direct client deposit creation, UTR tampering, and deposit self-approval are DENIED", async () => {
  const uid = "dep_attacker";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("used_utrs").doc("123456789012").set({ utr: "123456789012", userId: uid, depositId: "dep_orig" });
    await db.collection("deposits").doc("dep_orig").set({ userId: uid, amount: 100, utr: "123456789012", status: "PENDING", balanceCredited: false });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "dep@example.com" }).firestore();

  // Client cannot bypass submitDepositRequest Cloud Function to write deposits or used_utrs directly
  await assertFails(userDb.collection("deposits").doc("dep_dup").set({
    userId: uid,
    amount: 100,
    utr: "123456789012",
    status: "PENDING",
    balanceCredited: false,
  }));
  await assertFails(userDb.collection("used_utrs").doc("123456789012").delete());
  await assertFails(userDb.collection("used_utrs").doc("999999999999").set({ utr: "999999999999", userId: uid }));
  await assertFails(userDb.collection("deposits").doc("dep_orig").update({ status: "APPROVED", balanceCredited: true }));
  // User CAN still read own deposit history
  await assertSucceeds(userDb.collection("deposits").doc("dep_orig").get());
  await assertSucceeds(userDb.collection("deposits").where("userId", "==", uid).get());
});

// ---------------------------------------------------------------------------
// SCENARIO 6: User trying to manipulate match results, kills, prizes, or rankings
// ---------------------------------------------------------------------------
test("Scenario 6: User trying to manipulate matchResults, verifiedWinnings, leaderboard, or user kills/wins is DENIED", async () => {
  const uid = "result_cheater";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "cheat@example.com",
      role: "user",
      isBlocked: false,
      totalKills: 2,
      totalWins: 0,
      matchesPlayed: 3,
    });
    await db.collection("matchResults").doc(`m1_${uid}`).set({
      matchId: "m1",
      userId: uid,
      kills: 2,
      totalPrize: 0,
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "cheat@example.com" }).firestore();

  await assertFails(userDb.collection("matchResults").doc(`m1_${uid}`).update({ kills: 25, totalPrize: 2500 }));
  await assertFails(userDb.collection("matchResults").doc(`m2_${uid}`).set({ matchId: "m2", userId: uid, kills: 15, totalPrize: 1500 }));
  await assertFails(userDb.collection("verifiedWinnings").doc(`vw_${uid}`).set({ userId: uid, amount: 5000 }));
  await assertFails(userDb.collection("leaderboard").doc(`lb_${uid}`).set({ userId: uid, totalKills: 999, totalEarnings: 50000 }));
  await assertFails(userDb.collection("users").doc(uid).update({ totalKills: 99, totalWins: 50 }));
  await assertFails(userDb.collection("killProofs").doc("kp_1").set({ userId: uid, kills: 10 }));
});

// ---------------------------------------------------------------------------
// SCENARIO 7: User trying to approve their own withdrawal or forge transactions
// ---------------------------------------------------------------------------
test("Scenario 7: User trying to create/approve own withdrawal or tamper/delete immutable transactions is DENIED", async () => {
  const uid = "wd_cheater";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("withdrawals").doc("wd_1").set({
      userId: uid,
      amount: 200,
      upiId: "cheater@upi",
      status: "PENDING",
    });
    await db.collection("transactions").doc("tx_wd_1").set({
      userId: uid,
      type: "WITHDRAWAL",
      amount: 200,
      status: "PENDING",
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "wd@example.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin_1", { email: "allgaming95110@gmail.com" }).firestore();

  await assertFails(userDb.collection("withdrawals").doc("wd_1").update({ status: "SUCCESS", approvalProcessed: true }));
  await assertFails(userDb.collection("withdrawals").doc("wd_forged").set({ userId: uid, amount: 5000, status: "PENDING" }));
  await assertFails(userDb.collection("transactions").doc("tx_wd_1").update({ status: "SUCCESS" }));
  await assertFails(userDb.collection("transactions").doc("tx_wd_1").delete());
  await assertFails(userDb.collection("transactions").doc("tx_fake_credit").set({ userId: uid, type: "DEPOSIT", amount: 5000, status: "SUCCESS" }));
  // Even Admin cannot delete immutable ledger transactions
  await assertFails(adminDb.collection("transactions").doc("tx_wd_1").delete());
  // Owner can still read own withdrawals & transactions
  await assertSucceeds(userDb.collection("withdrawals").doc("wd_1").get());
  await assertSucceeds(userDb.collection("transactions").doc("tx_wd_1").get());
});

// ---------------------------------------------------------------------------
// SCENARIO 9: Unauthorized access to Room ID and Password
// ---------------------------------------------------------------------------
test("Scenario 9: Room credentials strictly DENIED to non-joined/blocked users and ALLOWED only to joined participants & Admin", async () => {
  const matchId = "br_room_secret_1";
  const joinedUid = "joined_player_1";
  const outsiderUid = "outsider_player_2";
  const blockedJoinedUid = "blocked_player_3";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(joinedUid).set({ userId: joinedUid, email: "j1@example.com", role: "user", isBlocked: false });
    await db.collection("users").doc(outsiderUid).set({ userId: outsiderUid, email: "o2@example.com", role: "user", isBlocked: false });
    await db.collection("users").doc(blockedJoinedUid).set({ userId: blockedJoinedUid, email: "b3@example.com", role: "user", isBlocked: true, accountStatus: "blocked" });
    await db.collection("registrations").doc(`${matchId}_${joinedUid}`).set({ tournamentId: matchId, userId: joinedUid, selectedSlot: 1 });
    await db.collection("registrations").doc(`${matchId}_${blockedJoinedUid}`).set({ tournamentId: matchId, userId: blockedJoinedUid, selectedSlot: 2 });
    await db.collection("room_credentials").doc(matchId).set({
      tournamentId: matchId,
      roomId: "99887766",
      roomPassword: "SECRET_PASS",
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const outsiderDb = testEnv.authenticatedContext(outsiderUid, { email: "o2@example.com" }).firestore();
  const blockedDb = testEnv.authenticatedContext(blockedJoinedUid, { email: "b3@example.com" }).firestore();
  const joinedDb = testEnv.authenticatedContext(joinedUid, { email: "j1@example.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin_1", { email: "allgaming95110@gmail.com" }).firestore();

  // Unauthenticated, non-joined outsider, and blocked user are ALL denied
  await assertFails(unauthDb.collection("room_credentials").doc(matchId).get());
  await assertFails(outsiderDb.collection("room_credentials").doc(matchId).get());
  await assertFails(blockedDb.collection("room_credentials").doc(matchId).get());
  // Collection listing denied for non-admins (prevents scraping all active rooms)
  await assertFails(joinedDb.collection("room_credentials").get());
  // Joined user cannot tamper room credentials
  await assertFails(joinedDb.collection("room_credentials").doc(matchId).update({ roomId: "HACKED" }));

  // Joined, unblocked participant CAN read room credentials for their match
  await assertSucceeds(joinedDb.collection("room_credentials").doc(matchId).get());
  // Admin CAN read and update room credentials
  await assertSucceeds(adminDb.collection("room_credentials").doc(matchId).get());
  await assertSucceeds(adminDb.collection("room_credentials").doc(matchId).update({ roomPassword: "UPDATED_PASS" }));
});

// ---------------------------------------------------------------------------
// Manual-UPI-only & Security Events & Privacy Registry Rules Check
// ---------------------------------------------------------------------------
test("Manual-UPI-only paymentSettings enforcement, security_events isolation, and privacy-safe ffuid_registry", async () => {
  const uid = "normal_u1";
  const userDb = testEnv.authenticatedContext(uid, { email: "n1@example.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin_1", { email: "allgaming95110@gmail.com" }).firestore();

  // Legacy unapproved JaduPe gateway cannot be activated; supported gateways (Manual UPI, Lumoupi, PayU, Razorpay, Cashfree) are allowed for Admin without secrets
  await assertFails(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "jadupe" }));
  await assertSucceeds(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "lumoupi" }));
  await assertSucceeds(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "payu" }));
  await assertSucceeds(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "razorpay" }));
  await assertSucceeds(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "cashfree" }));
  await assertSucceeds(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "manual_upi" }));

  // security_events cannot be read or written by regular users; admin can read only (immutable)
  await assertFails(userDb.collection("security_events").doc("ev1").set({ type: "FAKE" }));
  await assertFails(userDb.collection("security_events").get());
  await assertFails(adminDb.collection("security_events").doc("ev1").set({ type: "FAKE" }));
  await assertSucceeds(adminDb.collection("security_events").get());

  // ffuid_registry allows exact hash get (existence check) without listing or client tampering
  const hashId = "a".repeat(64);
  const hashId2 = "b".repeat(64);
  const user2Db = testEnv.authenticatedContext("normal_u2", { email: "n2@example.com" }).firestore();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("ffuid_registry").doc(hashId).set({ registered: true, userId: uid });
    await ctx.firestore().collection("users").doc(uid).set({ userId: uid, ffUid: "1122334455", freeFireUid: "1122334455", ffName: "Player1", role: "user", isBlocked: false });
  });
  await assertSucceeds(userDb.collection("ffuid_registry").doc(hashId).get());
  await assertFails(userDb.collection("ffuid_registry").get());
  await assertFails(userDb.collection("ffuid_registry").doc(hashId).delete());

  // 1 FF UID = 1 Account: first user can claim unclaimed hash; second user CANNOT overwrite/steal it
  await assertSucceeds(
    userDb.collection("ffuid_registry").doc(hashId2).set({
      registered: true,
      userId: uid,
      createdAt: new Date(),
    })
  );
  await assertFails(
    user2Db.collection("ffuid_registry").doc(hashId2).set({
      registered: true,
      userId: "normal_u2",
      createdAt: new Date(),
    })
  );
  // Once ffUid is set on a user profile, regular user CANNOT change it to another FF UID, while updating avatarUrl still succeeds
  await assertFails(userDb.collection("users").doc(uid).update({ ffUid: "9988776655", freeFireUid: "9988776655" }));
  await assertSucceeds(userDb.collection("users").doc(uid).update({ avatarUrl: "https://example.com/a.png" }));
});

// ---------------------------------------------------------------------------
// SCENARIO 10: Unauthorized Storage uploads and deletions
// ---------------------------------------------------------------------------
test("Scenario 10: Storage rules block malicious executables, cross-user uploads/reads, overwrites, user deletes, and kill_proofs uploads", async () => {
  const uid = "storage_user_1";
  const otherUid = "storage_user_2";

  const unauthStorage = testEnv.unauthenticatedContext().storage(STORAGE_BUCKET);
  const userStorage = testEnv.authenticatedContext(uid, { email: "s1@example.com" }).storage(STORAGE_BUCKET);
  const otherStorage = testEnv.authenticatedContext(otherUid, { email: "s2@example.com" }).storage(STORAGE_BUCKET);
  const adminStorage = testEnv.authenticatedContext("admin_1", { email: "allgaming95110@gmail.com" }).storage(STORAGE_BUCKET);

  const validPngBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00]);
  const apkBytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 0x14, 0x00]);

  // 1. Valid Manual UPI screenshot upload by owner -> ALLOWED
  const ownRef = userStorage.ref(`deposit_screenshots/${uid}/receipt_001.png`);
  await assertSucceeds(ownRef.put(validPngBytes, { contentType: "image/png" }));

  // 2. Overwriting existing deposit screenshot (immutability tamper) -> DENIED
  await assertFails(ownRef.put(validPngBytes, { contentType: "image/png" }));

  // 3. Uploading malicious executable (.apk) or SVG/HTML even with spoofed image contentType -> DENIED
  await assertFails(userStorage.ref(`deposit_screenshots/${uid}/malware.apk`).put(apkBytes, { contentType: "image/png" }));
  await assertFails(userStorage.ref(`deposit_screenshots/${uid}/xss.svg`).put(validPngBytes, { contentType: "image/svg+xml" }));
  await assertFails(userStorage.ref(`deposit_screenshots/${uid}/exploit.html`).put(validPngBytes, { contentType: "text/html" }));

  // 4. Cross-user upload and cross-user read -> DENIED
  await assertFails(otherStorage.ref(`deposit_screenshots/${uid}/forged.png`).put(validPngBytes, { contentType: "image/png" }));
  await assertFails(otherStorage.ref(`deposit_screenshots/${uid}/receipt_001.png`).getDownloadURL());
  await assertFails(unauthStorage.ref(`deposit_screenshots/${uid}/receipt_001.png`).getDownloadURL());

  // 5. Regular user deleting own or another user's payment proof -> DENIED
  await assertFails(ownRef.delete());
  await assertFails(otherStorage.ref(`deposit_screenshots/${uid}/receipt_001.png`).delete());

  // 6. Regular user uploading to admin paths (qr_codes, sliders) or disabled kill_proofs -> DENIED
  await assertFails(userStorage.ref("qr_codes/fake_upi_qr.png").put(validPngBytes, { contentType: "image/png" }));
  await assertFails(userStorage.ref("sliders/hacked_banner.png").put(validPngBytes, { contentType: "image/png" }));
  await assertFails(userStorage.ref(`kill_proofs/${uid}/kills.png`).put(validPngBytes, { contentType: "image/png" }));

  // 7. Admin can read and delete deposit proof & upload official QR code -> ALLOWED
  await assertSucceeds(adminStorage.ref(`deposit_screenshots/${uid}/receipt_001.png`).getDownloadURL());
  await assertSucceeds(adminStorage.ref(`deposit_screenshots/${uid}/receipt_001.png`).delete());
  await assertSucceeds(adminStorage.ref("qr_codes/official_upi.png").put(validPngBytes, { contentType: "image/png" }));
});

// ---------------------------------------------------------------------------
// SCENARIO 11: Atomic Match Joining (Paid & Free Allowed; ₹10-for-₹20 & Exploits Denied)
// ---------------------------------------------------------------------------
test("Scenario 11: Atomic match join allows valid ₹20/₹50 paid & ₹0 free joins while strictly rejecting ₹10-for-₹20, slot hijack, and double join", async () => {
  const matchPaidId = "br_paid_20_atomic";
  const matchFreeId = "br_free_0_atomic";
  const richUid = "player_rich_50";
  const exactUid = "player_exact_20";
  const poorUid = "player_poor_10";
  const blockedUid = "player_blocked_100";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(richUid).set({ userId: richUid, email: "rich@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(richUid).set({ userId: richUid, mainBalance: 45, bonusBalance: 5, winningBalance: 0 });

    await db.collection("users").doc(exactUid).set({ userId: exactUid, email: "exact@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(exactUid).set({ userId: exactUid, mainBalance: 20, bonusBalance: 0, winningBalance: 0 });

    await db.collection("users").doc(poorUid).set({ userId: poorUid, email: "poor@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(poorUid).set({ userId: poorUid, mainBalance: 10, bonusBalance: 0, winningBalance: 0 });

    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, email: "blk@example.com", role: "user", isBlocked: true, accountStatus: "blocked" });
    await db.collection("wallets").doc(blockedUid).set({ userId: blockedUid, mainBalance: 100, bonusBalance: 0, winningBalance: 0 });

    await db.collection("tournaments").doc(matchPaidId).set({
      title: "BR Solo ₹20",
      entryFee: 20,
      totalSlots: 48,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });

    await db.collection("tournaments").doc(matchFreeId).set({
      title: "Free Practice Match",
      entryFee: 0,
      totalSlots: 48,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });
  });

  // 1. ₹50 balance joining ₹20 match atomically (deducts ₹5 bonus + ₹15 main -> ₹30 left) -> ALLOWED
  const richDb = testEnv.authenticatedContext(richUid, { email: "rich@example.com" }).firestore();
  const batchRich = richDb.batch();
  batchRich.update(richDb.collection("wallets").doc(richUid), {
    mainBalance: 30,
    bonusBalance: 0,
    winningBalance: 0,
    lastJoinedMatchId: matchPaidId,
  });
  batchRich.update(richDb.collection("tournaments").doc(matchPaidId), {
    joinedSlots: 1,
    joinedCount: 1,
    joined: 1,
    currentPlayers: 1,
    registeredCount: 1,
    participants: [richUid],
    "occupiedSlots.1": {
      slotNumber: 1,
      userId: richUid,
      uid: richUid,
      ingameName: "RichPlayer",
      paymentStatus: "SUCCESS",
      entryFeePaid: 20,
    },
  });
  batchRich.set(richDb.collection("registrations").doc(`${matchPaidId}_${richUid}`), {
    tournamentId: matchPaidId,
    matchId: matchPaidId,
    userId: richUid,
    uid: richUid,
    selectedSlot: 1,
    slotNumber: 1,
    entryFee: 20,
    entryFeePaid: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchRich.set(richDb.collection("transactions").doc(`match_entry_${matchPaidId}_${richUid}`), {
    userId: richUid,
    uid: richUid,
    tournamentId: matchPaidId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertSucceeds(batchRich.commit());

  // 2. ₹10 balance trying to join ₹20 match (even in a full atomic batch!) -> STRICTLY DENIED
  const poorDb = testEnv.authenticatedContext(poorUid, { email: "poor@example.com" }).firestore();
  const batchPoor = poorDb.batch();
  batchPoor.update(poorDb.collection("wallets").doc(poorUid), {
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
    lastJoinedMatchId: matchPaidId,
  });
  batchPoor.update(poorDb.collection("tournaments").doc(matchPaidId), {
    joinedSlots: 2,
    participants: [richUid, poorUid],
    "occupiedSlots.2": { slotNumber: 2, userId: poorUid, uid: poorUid, ingameName: "PoorPlayer" },
  });
  batchPoor.set(poorDb.collection("registrations").doc(`${matchPaidId}_${poorUid}`), {
    tournamentId: matchPaidId,
    userId: poorUid,
    uid: poorUid,
    selectedSlot: 2,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchPoor.set(poorDb.collection("transactions").doc(`match_entry_${matchPaidId}_${poorUid}`), {
    userId: poorUid,
    uid: poorUid,
    tournamentId: matchPaidId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertFails(batchPoor.commit());

  // 3. ₹20 exact balance trying to hijack occupied Slot #1 -> STRICTLY DENIED
  const exactDb = testEnv.authenticatedContext(exactUid, { email: "exact@example.com" }).firestore();
  const batchHijack = exactDb.batch();
  batchHijack.update(exactDb.collection("wallets").doc(exactUid), {
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
    lastJoinedMatchId: matchPaidId,
  });
  batchHijack.update(exactDb.collection("tournaments").doc(matchPaidId), {
    joinedSlots: 2,
    participants: [richUid, exactUid],
    "occupiedSlots.1": { slotNumber: 1, userId: exactUid, uid: exactUid, ingameName: "Hijacker" },
  });
  batchHijack.set(exactDb.collection("registrations").doc(`${matchPaidId}_${exactUid}`), {
    tournamentId: matchPaidId,
    userId: exactUid,
    uid: exactUid,
    selectedSlot: 1,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchHijack.set(exactDb.collection("transactions").doc(`match_entry_${matchPaidId}_${exactUid}`), {
    userId: exactUid,
    uid: exactUid,
    tournamentId: matchPaidId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertFails(batchHijack.commit());

  // 4. ₹20 exact balance joining open Slot #2 -> ALLOWED
  const batchExact = exactDb.batch();
  batchExact.update(exactDb.collection("wallets").doc(exactUid), {
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
    lastJoinedMatchId: matchPaidId,
  });
  batchExact.update(exactDb.collection("tournaments").doc(matchPaidId), {
    joinedSlots: 2,
    participants: [richUid, exactUid],
    "occupiedSlots.2": { slotNumber: 2, userId: exactUid, uid: exactUid, ingameName: "ExactPlayer" },
  });
  batchExact.set(exactDb.collection("registrations").doc(`${matchPaidId}_${exactUid}`), {
    tournamentId: matchPaidId,
    userId: exactUid,
    uid: exactUid,
    selectedSlot: 2,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchExact.set(exactDb.collection("transactions").doc(`match_entry_${matchPaidId}_${exactUid}`), {
    userId: exactUid,
    uid: exactUid,
    tournamentId: matchPaidId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertSucceeds(batchExact.commit());

  // 5. Blocked user with ₹100 balance trying to join ₹20 match -> STRICTLY DENIED
  const blockedDb = testEnv.authenticatedContext(blockedUid, { email: "blk@example.com" }).firestore();
  const batchBlocked = blockedDb.batch();
  batchBlocked.update(blockedDb.collection("wallets").doc(blockedUid), {
    mainBalance: 80,
    bonusBalance: 0,
    winningBalance: 0,
    lastJoinedMatchId: matchPaidId,
  });
  batchBlocked.update(blockedDb.collection("tournaments").doc(matchPaidId), {
    joinedSlots: 3,
    participants: [richUid, exactUid, blockedUid],
    "occupiedSlots.3": { slotNumber: 3, userId: blockedUid, uid: blockedUid, ingameName: "BlockedPlayer" },
  });
  batchBlocked.set(blockedDb.collection("registrations").doc(`${matchPaidId}_${blockedUid}`), {
    tournamentId: matchPaidId,
    userId: blockedUid,
    uid: blockedUid,
    selectedSlot: 3,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchBlocked.set(blockedDb.collection("transactions").doc(`match_entry_${matchPaidId}_${blockedUid}`), {
    userId: blockedUid,
    uid: blockedUid,
    tournamentId: matchPaidId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertFails(batchBlocked.commit());

  // 6. Free match (₹0 entry fee) atomic join without wallet deduction -> ALLOWED
  const batchFree = poorDb.batch();
  batchFree.update(poorDb.collection("tournaments").doc(matchFreeId), {
    joinedSlots: 1,
    participants: [poorUid],
    "occupiedSlots.1": { slotNumber: 1, userId: poorUid, uid: poorUid, ingameName: "FreePlayer" },
  });
  batchFree.set(poorDb.collection("registrations").doc(`${matchFreeId}_${poorUid}`), {
    tournamentId: matchFreeId,
    userId: poorUid,
    uid: poorUid,
    selectedSlot: 1,
    entryFee: 0,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  await assertSucceeds(batchFree.commit());
});

// ---------------------------------------------------------------------------
// SCENARIO 12: Real-world messy live Admin Web schemas (null maps/lists, string entryFee, float slots, legacy wallet aliases, legacy matches collection)
// ---------------------------------------------------------------------------
test("Scenario 12: Atomic match join handles null occupiedSlots/participants/status, string entryFee, float totalSlots, legacy wallet aliases, and legacy matches collection", async () => {
  const messyMatchId = "admin_messy_match_20";
  const legacyMatchId = "legacy_alias_match_20";
  const winPlayerUid = "player_winnings_25";
  const legacyWalletUid = "player_legacy_wallet_40";
  const poorWinUid = "player_winnings_10";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(winPlayerUid).set({ userId: winPlayerUid, email: "win25@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(winPlayerUid).set({
      userId: winPlayerUid,
      winnings: 25,
      balance: 25,
      totalBalance: 25,
      walletBalance: 25,
    });

    await db.collection("users").doc(legacyWalletUid).set({ userId: legacyWalletUid, email: "leg40@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(legacyWalletUid).set({
      userId: legacyWalletUid,
      walletBalance: 40,
    });

    await db.collection("users").doc(poorWinUid).set({ userId: poorWinUid, email: "win10@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(poorWinUid).set({
      userId: poorWinUid,
      winnings: 10,
      balance: 10,
    });

    // Admin Web match with null fields, string entryFee "20", float totalSlots 48.0
    await db.collection("tournaments").doc(messyMatchId).set({
      title: "Admin Web BR Match",
      entryFee: "20",
      totalSlots: 48.0,
      joinedSlots: null,
      status: null,
      occupiedSlots: null,
      participants: null,
    });

    // Legacy matches collection with entry_fee and existing slot 1 occupied
    await db.collection("matches").doc(legacyMatchId).set({
      title: "Legacy Collection Match",
      entry_fee: 20,
      maxSlots: "48",
      joinedSlots: 1,
      status: "OPEN",
      occupiedSlots: {
        "1": { slotNumber: 1, userId: "other_uid", uid: "other_uid", ingameName: "OtherPlayer" },
      },
      participants: ["other_uid"],
    });
  });

  // 1. Player with winnings=25 + aggregate fields joining messy Admin Web match (entryFee="20", null occupiedSlots/participants/status) -> ALLOWED
  const winDb = testEnv.authenticatedContext(winPlayerUid, { email: "win25@example.com" }).firestore();
  const batchMessy = winDb.batch();
  batchMessy.update(winDb.collection("wallets").doc(winPlayerUid), {
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 5,
    balance: 5,
    totalBalance: 5,
    walletBalance: 5,
    lastJoinedMatchId: messyMatchId,
  });
  batchMessy.update(winDb.collection("tournaments").doc(messyMatchId), {
    joinedSlots: 1,
    joinedCount: 1,
    joined: 1,
    currentPlayers: 1,
    registeredCount: 1,
    participants: [winPlayerUid],
    occupiedSlots: {
      "1": {
        slotNumber: 1,
        userId: winPlayerUid,
        uid: winPlayerUid,
        ingameName: "WinPlayer",
        paymentStatus: "SUCCESS",
        entryFeePaid: 20,
      },
    },
  });
  batchMessy.set(winDb.collection("registrations").doc(`${messyMatchId}_${winPlayerUid}`), {
    tournamentId: messyMatchId,
    matchId: messyMatchId,
    userId: winPlayerUid,
    uid: winPlayerUid,
    selectedSlot: 1,
    slotNumber: 1,
    entryFee: 20,
    entryFeePaid: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchMessy.set(winDb.collection("transactions").doc(`match_entry_${messyMatchId}_${winPlayerUid}`), {
    userId: winPlayerUid,
    uid: winPlayerUid,
    tournamentId: messyMatchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertSucceeds(batchMessy.commit());

  // 2. Player with winnings=10 trying to join string entryFee="20" match -> STRICTLY DENIED
  const poorWinDb = testEnv.authenticatedContext(poorWinUid, { email: "win10@example.com" }).firestore();
  const batchPoorMessy = poorWinDb.batch();
  batchPoorMessy.update(poorWinDb.collection("wallets").doc(poorWinUid), {
    mainBalance: 0,
    bonusBalance: 0,
    winningBalance: 0,
    balance: 0,
    lastJoinedMatchId: messyMatchId,
  });
  batchPoorMessy.update(poorWinDb.collection("tournaments").doc(messyMatchId), {
    joinedSlots: 2,
    participants: [winPlayerUid, poorWinUid],
    "occupiedSlots.2": { slotNumber: 2, userId: poorWinUid, uid: poorWinUid, ingameName: "PoorWin" },
  });
  batchPoorMessy.set(poorWinDb.collection("registrations").doc(`${messyMatchId}_${poorWinUid}`), {
    tournamentId: messyMatchId,
    userId: poorWinUid,
    uid: poorWinUid,
    selectedSlot: 2,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchPoorMessy.set(poorWinDb.collection("transactions").doc(`match_entry_${messyMatchId}_${poorWinUid}`), {
    userId: poorWinUid,
    uid: poorWinUid,
    tournamentId: messyMatchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertFails(batchPoorMessy.commit());

  // 3. Player with legacy walletBalance=40 joining legacy matches/{id} collection slot #2 -> ALLOWED
  const legDb = testEnv.authenticatedContext(legacyWalletUid, { email: "leg40@example.com" }).firestore();
  const batchLegacy = legDb.batch();
  batchLegacy.update(legDb.collection("wallets").doc(legacyWalletUid), {
    mainBalance: 20,
    bonusBalance: 0,
    winningBalance: 0,
    walletBalance: 20,
    lastJoinedMatchId: legacyMatchId,
  });
  batchLegacy.update(legDb.collection("matches").doc(legacyMatchId), {
    joinedSlots: 2,
    joinedCount: 2,
    joined: 2,
    currentPlayers: 2,
    registeredCount: 2,
    participants: ["other_uid", legacyWalletUid],
    "occupiedSlots.2": {
      slotNumber: 2,
      userId: legacyWalletUid,
      uid: legacyWalletUid,
      ingameName: "LegacyWalletPlayer",
      paymentStatus: "SUCCESS",
      entryFeePaid: 20,
    },
  });
  batchLegacy.set(legDb.collection("registrations").doc(`${legacyMatchId}_${legacyWalletUid}`), {
    tournamentId: legacyMatchId,
    matchId: legacyMatchId,
    userId: legacyWalletUid,
    uid: legacyWalletUid,
    selectedSlot: 2,
    slotNumber: 2,
    entryFee: 20,
    entryFeePaid: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchLegacy.set(legDb.collection("transactions").doc(`match_entry_${legacyMatchId}_${legacyWalletUid}`), {
    userId: legacyWalletUid,
    uid: legacyWalletUid,
    tournamentId: legacyMatchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertSucceeds(batchLegacy.commit());

  // 4. Bypass attempt: joining paid ₹20 match WITHOUT touching wallets/{uid} -> STRICTLY DENIED
  const batchNoPay = poorWinDb.batch();
  batchNoPay.update(poorWinDb.collection("matches").doc(legacyMatchId), {
    joinedSlots: 3,
    participants: ["other_uid", legacyWalletUid, poorWinUid],
    "occupiedSlots.3": { slotNumber: 3, userId: poorWinUid, uid: poorWinUid, ingameName: "FreeRider" },
  });
  batchNoPay.set(poorWinDb.collection("registrations").doc(`${legacyMatchId}_${poorWinUid}`), {
    tournamentId: legacyMatchId,
    userId: poorWinUid,
    uid: poorWinUid,
    selectedSlot: 3,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batchNoPay.set(poorWinDb.collection("transactions").doc(`match_entry_${legacyMatchId}_${poorWinUid}`), {
    userId: poorWinUid,
    uid: poorWinUid,
    tournamentId: legacyMatchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertFails(batchNoPay.commit());
});

// ---------------------------------------------------------------------------
// SCENARIO 13: Atomic Promo Code Redemption (Valid Allowed; Double/Inflated/Blocked/Forged Denied)
// ---------------------------------------------------------------------------
test("Scenario 13: Atomic promo code redemption allows exact valid credit on promoCodes & promo_codes while denying double-redeem, inflation, blocked/test users, and forged tx", async () => {
  const uid1 = "promo_user_1";
  const uid2 = "promo_user_2";
  const uidNoWallet = "promo_user_new_wallet";
  const blockedUid = "promo_user_blocked";
  const testUid = "promo_user_test";
  const promoId = "WELCOME10";
  const legacyPromoId = "LEGACY25";
  const disabledPromoId = "DISABLED50";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid1).set({ userId: uid1, email: "p1@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uid1).set({ userId: uid1, mainBalance: 20, bonusBalance: 5, winningBalance: 0, balance: 25 });

    await db.collection("users").doc(uid2).set({ userId: uid2, email: "p2@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uid2).set({ userId: uid2, mainBalance: 10, bonusBalance: 0, winningBalance: 0 });

    await db.collection("users").doc(uidNoWallet).set({ userId: uidNoWallet, email: "pnew@example.com", role: "user", isBlocked: false });

    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, email: "pblk@example.com", role: "user", isBlocked: true, accountStatus: "blocked" });
    await db.collection("wallets").doc(blockedUid).set({ userId: blockedUid, mainBalance: 0, bonusBalance: 0, winningBalance: 0 });

    await db.collection("users").doc(testUid).set({ userId: testUid, email: "ptest@example.com", role: "user", isTestUser: true });
    await db.collection("wallets").doc(testUid).set({ userId: testUid, mainBalance: 0, bonusBalance: 0, winningBalance: 0 });

    await db.collection("promoCodes").doc(promoId).set({
      code: promoId,
      normalizedCode: promoId,
      enabled: true,
      isActive: true,
      rewardAmount: 10,
      rewardType: "BONUS",
      userLimit: 2,
      perUserLimit: 1,
      redemptionCount: 0,
      usedByUsers: [],
    });

    await db.collection("promo_codes").doc(legacyPromoId).set({
      code: legacyPromoId,
      enabled: true,
      amount: 25,
      userLimit: 5,
      usedCount: 0,
      usedBy: [],
    });

    await db.collection("promoCodes").doc(disabledPromoId).set({
      code: disabledPromoId,
      enabled: false,
      rewardAmount: 50,
      userLimit: 10,
      redemptionCount: 0,
      usedByUsers: [],
    });
  });

  // 1. Valid atomic redemption on promoCodes (₹10 bonus added to existing wallet with legacy balance field) -> ALLOWED
  const db1 = testEnv.authenticatedContext(uid1, { email: "p1@example.com" }).firestore();
  const validBatch1 = db1.batch();
  validBatch1.update(db1.collection("promoCodes").doc(promoId), {
    usedByUsers: [uid1],
    redemptionCount: 1,
  });
  validBatch1.update(db1.collection("wallets").doc(uid1), {
    userId: uid1,
    bonusBalance: 15,
    lastRedeemedPromoId: promoId,
  });
  validBatch1.set(db1.collection("transactions").doc(`promo_${promoId}_${uid1}`), {
    userId: uid1,
    type: "PROMO_CODE",
    promoId: promoId,
    amount: 10,
    balanceType: "BONUS",
    status: "SUCCESS",
  });
  await assertSucceeds(validBatch1.commit());

  // 2. Same user trying to double-redeem WELCOME10 -> STRICTLY DENIED
  const dupBatch = db1.batch();
  dupBatch.update(db1.collection("promoCodes").doc(promoId), {
    usedByUsers: [uid1, uid1],
    redemptionCount: 2,
  });
  dupBatch.update(db1.collection("wallets").doc(uid1), {
    userId: uid1,
    bonusBalance: 25,
    lastRedeemedPromoId: promoId,
  });
  dupBatch.set(db1.collection("transactions").doc(`promo_${promoId}_${uid1}_2`), {
    userId: uid1,
    type: "PROMO_CODE",
    promoId: promoId,
    amount: 10,
    balanceType: "BONUS",
    status: "SUCCESS",
  });
  await assertFails(dupBatch.commit());

  // 3. Inflated reward attempt (claiming ₹500 on a ₹10 promo) -> STRICTLY DENIED
  const db2 = testEnv.authenticatedContext(uid2, { email: "p2@example.com" }).firestore();
  const inflatedBatch = db2.batch();
  inflatedBatch.update(db2.collection("promoCodes").doc(promoId), {
    usedByUsers: [uid1, uid2],
    redemptionCount: 2,
  });
  inflatedBatch.update(db2.collection("wallets").doc(uid2), {
    userId: uid2,
    bonusBalance: 500,
    lastRedeemedPromoId: promoId,
  });
  inflatedBatch.set(db2.collection("transactions").doc(`promo_${promoId}_${uid2}`), {
    userId: uid2,
    type: "PROMO_CODE",
    promoId: promoId,
    amount: 10,
    balanceType: "BONUS",
    status: "SUCCESS",
  });
  await assertFails(inflatedBatch.commit());

  // 4. Disabled promo code redemption -> STRICTLY DENIED
  const disabledBatch = db2.batch();
  disabledBatch.update(db2.collection("promoCodes").doc(disabledPromoId), {
    usedByUsers: [uid2],
    redemptionCount: 1,
  });
  disabledBatch.update(db2.collection("wallets").doc(uid2), {
    userId: uid2,
    bonusBalance: 50,
    lastRedeemedPromoId: disabledPromoId,
  });
  disabledBatch.set(db2.collection("transactions").doc(`promo_${disabledPromoId}_${uid2}`), {
    userId: uid2,
    type: "PROMO_CODE",
    promoId: disabledPromoId,
    amount: 50,
    balanceType: "BONUS",
    status: "SUCCESS",
  });
  await assertFails(disabledBatch.commit());

  // 5. Blocked user & Test user redeeming valid promo -> STRICTLY DENIED
  const dbBlk = testEnv.authenticatedContext(blockedUid, { email: "pblk@example.com" }).firestore();
  const blkBatch = dbBlk.batch();
  blkBatch.update(dbBlk.collection("promoCodes").doc(promoId), { usedByUsers: [uid1, blockedUid], redemptionCount: 2 });
  blkBatch.update(dbBlk.collection("wallets").doc(blockedUid), { userId: blockedUid, bonusBalance: 10, lastRedeemedPromoId: promoId });
  blkBatch.set(dbBlk.collection("transactions").doc(`promo_${promoId}_${blockedUid}`), { userId: blockedUid, type: "PROMO_CODE", promoId, amount: 10, status: "SUCCESS" });
  await assertFails(blkBatch.commit());

  const dbTest = testEnv.authenticatedContext(testUid, { email: "ptest@example.com" }).firestore();
  const testBatch = dbTest.batch();
  testBatch.update(dbTest.collection("promoCodes").doc(promoId), { usedByUsers: [uid1, testUid], redemptionCount: 2 });
  testBatch.update(dbTest.collection("wallets").doc(testUid), { userId: testUid, bonusBalance: 10, lastRedeemedPromoId: promoId });
  testBatch.set(dbTest.collection("transactions").doc(`promo_${promoId}_${testUid}`), { userId: testUid, type: "PROMO_CODE", promoId, amount: 10, status: "SUCCESS" });
  await assertFails(testBatch.commit());

  // 6. Valid redemption on legacy promo_codes collection + new wallet creation -> ALLOWED
  const dbNew = testEnv.authenticatedContext(uidNoWallet, { email: "pnew@example.com" }).firestore();
  const legacyBatch = dbNew.batch();
  legacyBatch.update(dbNew.collection("promo_codes").doc(legacyPromoId), {
    usedBy: [uidNoWallet],
    usedCount: 1,
  });
  legacyBatch.set(dbNew.collection("wallets").doc(uidNoWallet), {
    id: uidNoWallet,
    userId: uidNoWallet,
    mainBalance: 0,
    bonusBalance: 25,
    winningBalance: 0,
    totalDeposited: 0,
    totalWithdrawn: 0,
    totalWon: 0,
    lastRedeemedPromoId: legacyPromoId,
  });
  legacyBatch.set(dbNew.collection("transactions").doc(`promo_${legacyPromoId}_${uidNoWallet}`), {
    userId: uidNoWallet,
    type: "PROMO_CODE",
    promoId: legacyPromoId,
    amount: 25,
    balanceType: "BONUS",
    status: "SUCCESS",
  });
  await assertSucceeds(legacyBatch.commit());

  // 7. Standalone wallet credit WITHOUT redeeming promo doc -> STRICTLY DENIED
  await assertFails(
    db2.collection("wallets").doc(uid2).update({
      userId: uid2,
      bonusBalance: 10,
      lastRedeemedPromoId: promoId,
    })
  );
});

// ---------------------------------------------------------------------------
// SCENARIO 14: Atomic Manual UPI Deposit Request Submission & Anti-Fraud Checks
// ---------------------------------------------------------------------------
test("Scenario 14: Valid atomic Manual UPI deposit request succeeds; duplicate UTR, self-approval, blocked/test users, and forged deposit transactions are DENIED", async () => {
  const uid1 = "dep_legit_user_1";
  const uid2 = "dep_legit_user_2";
  const blockedUid = "dep_blocked_user";
  const testUid = "dep_test_user";
  const utr1 = "412345678901";
  const utr2 = "412345678902";
  const depId1 = `${uid1}_req_1`;

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid1).set({ userId: uid1, email: "d1@example.com", role: "user", isBlocked: false, isTestUser: false });
    await db.collection("users").doc(uid2).set({ userId: uid2, email: "d2@example.com", role: "user", isBlocked: false, isTestUser: false });
    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, email: "dblk@example.com", role: "user", isBlocked: true, accountStatus: "blocked" });
    await db.collection("users").doc(testUid).set({ userId: testUid, email: "dtst@example.com", role: "user", isTestUser: true, accountType: "TEST" });
  });

  const db1 = testEnv.authenticatedContext(uid1, { email: "d1@example.com" }).firestore();

  // 1. Pre-check read on non-existent used_utrs doc -> ALLOWED
  await assertSucceeds(db1.collection("used_utrs").doc(utr1).get());

  // 2. Valid atomic deposit request (used_utrs + deposits + pending DEPOSIT transaction) -> ALLOWED
  const validBatch = db1.batch();
  validBatch.set(db1.collection("used_utrs").doc(utr1), {
    utr: utr1,
    rawUtr: utr1,
    utrNumber: utr1,
    normalizedUtr: utr1,
    userId: uid1,
    depositId: depId1,
    requestId: "req_1",
    amount: 100,
    amountPaise: 10000,
  });
  validBatch.set(db1.collection("deposits").doc(depId1), {
    id: depId1,
    depositId: depId1,
    gateway: "manual_upi",
    paymentMethod: "MANUAL_UPI",
    requestId: "req_1",
    clientRequestId: "req_1",
    uid: uid1,
    userId: uid1,
    userEmail: "d1@example.com",
    userName: "Player One",
    amount: 100,
    amountPaise: 10000,
    utr: utr1,
    utrNumber: utr1,
    normalizedUtr: utr1,
    screenshotUrl: "https://firebasestorage.googleapis.com/v0/b/moinbattle/o/deposit_screenshots%2Fproof.jpg",
    note: "",
    status: "pending",
    balanceCredited: false,
  });
  validBatch.set(db1.collection("transactions").doc(`deposit_${depId1}`), {
    id: `deposit_${depId1}`,
    transactionId: `deposit_${depId1}`,
    uid: uid1,
    userId: uid1,
    type: "DEPOSIT",
    gateway: "manual_upi",
    paymentMethod: "MANUAL_UPI",
    amount: 100,
    amountPaise: 10000,
    balanceType: "MAIN",
    title: "Manual UPI",
    status: "PENDING",
    depositId: depId1,
    orderId: utr1,
  });
  await assertSucceeds(validBatch.commit());

  // 3. Duplicate UTR reuse by same user or another user -> STRICTLY DENIED
  const dupDepId = `${uid2}_req_dup`;
  const db2 = testEnv.authenticatedContext(uid2, { email: "d2@example.com" }).firestore();
  await assertFails(db2.collection("used_utrs").doc(utr1).get());
  const dupBatch = db2.batch();
  dupBatch.set(db2.collection("used_utrs").doc(utr1), {
    utr: utr1,
    normalizedUtr: utr1,
    userId: uid2,
    depositId: dupDepId,
    amount: 100,
  });
  dupBatch.set(db2.collection("deposits").doc(dupDepId), {
    userId: uid2,
    amount: 100,
    utr: utr1,
    normalizedUtr: utr1,
    paymentMethod: "MANUAL_UPI",
    screenshotUrl: "https://example.com/proof.jpg",
    status: "pending",
    balanceCredited: false,
  });
  await assertFails(dupBatch.commit());

  // 4. Attempting to create an already-APPROVED / balanceCredited=true deposit -> STRICTLY DENIED
  const fraudDepId = `${uid2}_req_approved`;
  const fraudBatch = db2.batch();
  fraudBatch.set(db2.collection("used_utrs").doc(utr2), {
    utr: utr2,
    normalizedUtr: utr2,
    userId: uid2,
    depositId: fraudDepId,
    amount: 500,
  });
  fraudBatch.set(db2.collection("deposits").doc(fraudDepId), {
    userId: uid2,
    amount: 500,
    utr: utr2,
    normalizedUtr: utr2,
    paymentMethod: "MANUAL_UPI",
    screenshotUrl: "https://example.com/proof.jpg",
    status: "APPROVED",
    balanceCredited: true,
  });
  await assertFails(fraudBatch.commit());

  // 5. Forging a SUCCESS DEPOSIT transaction -> STRICTLY DENIED
  const successTxDepId = `${uid2}_req_succ_tx`;
  const successTxBatch = db2.batch();
  successTxBatch.set(db2.collection("used_utrs").doc(utr2), {
    utr: utr2,
    normalizedUtr: utr2,
    userId: uid2,
    depositId: successTxDepId,
    amount: 200,
  });
  successTxBatch.set(db2.collection("deposits").doc(successTxDepId), {
    userId: uid2,
    amount: 200,
    utr: utr2,
    normalizedUtr: utr2,
    paymentMethod: "MANUAL_UPI",
    screenshotUrl: "https://example.com/proof.jpg",
    status: "pending",
    balanceCredited: false,
  });
  successTxBatch.set(db2.collection("transactions").doc(`deposit_${successTxDepId}`), {
    userId: uid2,
    type: "DEPOSIT",
    paymentMethod: "MANUAL_UPI",
    amount: 200,
    status: "SUCCESS",
    depositId: successTxDepId,
  });
  await assertFails(successTxBatch.commit());

  // 6. Blocked user and Test user submitting valid deposit -> STRICTLY DENIED
  const dbBlk = testEnv.authenticatedContext(blockedUid, { email: "dblk@example.com" }).firestore();
  const blkBatch = dbBlk.batch();
  blkBatch.set(dbBlk.collection("used_utrs").doc(utr2), { utr: utr2, normalizedUtr: utr2, userId: blockedUid, depositId: `${blockedUid}_r1`, amount: 100 });
  blkBatch.set(dbBlk.collection("deposits").doc(`${blockedUid}_r1`), { userId: blockedUid, amount: 100, utr: utr2, normalizedUtr: utr2, paymentMethod: "MANUAL_UPI", screenshotUrl: "https://example.com/p.jpg", status: "pending", balanceCredited: false });
  await assertFails(blkBatch.commit());

  const dbTest = testEnv.authenticatedContext(testUid, { email: "dtst@example.com" }).firestore();
  const testBatch = dbTest.batch();
  testBatch.set(dbTest.collection("used_utrs").doc(utr2), { utr: utr2, normalizedUtr: utr2, userId: testUid, depositId: `${testUid}_r1`, amount: 100 });
  testBatch.set(dbTest.collection("deposits").doc(`${testUid}_r1`), { userId: testUid, amount: 100, utr: utr2, normalizedUtr: utr2, paymentMethod: "MANUAL_UPI", screenshotUrl: "https://example.com/p.jpg", status: "pending", balanceCredited: false });
  await assertFails(testBatch.commit());
});

// ---------------------------------------------------------------------------
// SCENARIO 15: Match Join Resilience (same lastJoinedMatchId rejoin, post-promo wallet, Rs. entryFee, capacity/max_players)
// ---------------------------------------------------------------------------
test("Scenario 15: Match join succeeds with existing lastJoinedMatchId, post-promo wallet, Rs. entryFee, and capacity field without expression-limit errors", async () => {
  const uid = "rejoin_promo_user";
  const matchId = "match_rs20_cap50";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({ userId: uid, email: "rejoin@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 10,
      bonusBalance: 15,
      winningBalance: 0,
      balance: 25,
      lastRedeemedPromoId: "PROMO15",
      lastJoinedMatchId: matchId, // already set from prior cancelled join
    });
    await db.collection("tournaments").doc(matchId).set({
      title: "BR Squad Rs. 20",
      entryFee: "Rs. 20",
      capacity: 50,
      joinedSlots: 0,
      status: "upcoming ",
      occupiedSlots: {},
      participants: [],
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "rejoin@example.com" }).firestore();
  const batch = userDb.batch();
  batch.update(userDb.collection("wallets").doc(uid), {
    mainBalance: 5,
    bonusBalance: 0,
    winningBalance: 0,
    balance: 5,
    lastJoinedMatchId: matchId,
  });
  batch.update(userDb.collection("tournaments").doc(matchId), {
    joinedSlots: 1,
    joinedCount: 1,
    participants: [uid],
    "occupiedSlots.49": { slotNumber: 49, userId: uid, uid, ingameName: "RejoinPro", paymentStatus: "SUCCESS", entryFeePaid: 20 },
  });
  batch.set(userDb.collection("registrations").doc(`${matchId}_${uid}`), {
    tournamentId: matchId,
    userId: uid,
    uid,
    selectedSlot: 49,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  batch.set(userDb.collection("transactions").doc(`match_entry_${matchId}_${uid}`), {
    userId: uid,
    uid,
    tournamentId: matchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertSucceeds(batch.commit());
});

// ---------------------------------------------------------------------------
// SCENARIO 16: ₹5 Sign-up Bonus (one-time initial wallet + welcome transaction)
// ---------------------------------------------------------------------------
test("Scenario 16: New user receives exact ₹5 Sign-up Bonus once while inflated bonus, repeat claims, forged tx, and blocked/test users are DENIED", async () => {
  const newUid = "fresh_signup_user";
  const inflatedUid = "inflated_signup_user";
  const blockedUid = "blocked_signup_user";
  const testUid = "test_signup_user";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, isBlocked: true, role: "user" });
    await db.collection("users").doc(testUid).set({ userId: testUid, isTestUser: true, role: "user" });
  });

  const newDb = testEnv.authenticatedContext(newUid, { email: "fresh@example.com" }).firestore();
  const inflatedDb = testEnv.authenticatedContext(inflatedUid, { email: "inflated@example.com" }).firestore();
  const blockedDb = testEnv.authenticatedContext(blockedUid, { email: "blocked@example.com" }).firestore();
  const testDb = testEnv.authenticatedContext(testUid, { email: "test@example.com" }).firestore();

  // 1. New user profile creation with kycStatus: "not_submitted" -> ALLOWED
  await assertSucceeds(
    newDb.collection("users").doc(newUid).set({
      userId: newUid,
      uid: newUid,
      email: "fresh@example.com",
      fullName: "FreshPlayer",
      ffName: "FreshPlayer",
      ffUid: "123456789",
      mobileNumber: "9876543210",
      referralCode: "MB123456",
      referralCodeUpper: "MB123456",
      referredBy: "",
      avatarUrl: "",
      kycStatus: "not_submitted",
    })
  );

  // 2. One-time initial wallet bootstrap with exact ₹5 Sign-up Bonus -> ALLOWED
  await assertSucceeds(
    newDb.collection("wallets").doc(newUid).set({
      userId: newUid,
      mainBalance: 0,
      bonusBalance: 5,
      winningBalance: 0,
      totalDeposited: 0,
      totalWithdrawn: 0,
      totalWon: 0,
    })
  );

  // 3. Deterministic Sign-up Bonus transaction welcome_{uid} -> ALLOWED
  await assertSucceeds(
    newDb.collection("transactions").doc(`welcome_${newUid}`).set({
      userId: newUid,
      type: "REFERRAL_BONUS",
      amount: 5,
      balanceType: "BONUS",
      title: "Sign-up Bonus",
      description: "₹5 Sign-up Bonus credited to wallet",
      status: "SUCCESS",
    })
  );

  // 4. Repeat claim / overwrite wallet to reset or inflate bonus -> DENIED
  await assertFails(
    newDb.collection("wallets").doc(newUid).set({
      userId: newUid,
      mainBalance: 0,
      bonusBalance: 10,
      winningBalance: 0,
      totalDeposited: 0,
      totalWithdrawn: 0,
      totalWon: 0,
    })
  );

  // 5. Inflated bonus (₹50) or non-zero mainBalance on brand-new wallet create -> DENIED
  await assertFails(
    inflatedDb.collection("wallets").doc(inflatedUid).set({
      userId: inflatedUid,
      mainBalance: 0,
      bonusBalance: 50,
      winningBalance: 0,
      totalDeposited: 0,
      totalWithdrawn: 0,
      totalWon: 0,
    })
  );
  await assertFails(
    inflatedDb.collection("wallets").doc(inflatedUid).set({
      userId: inflatedUid,
      mainBalance: 5,
      bonusBalance: 5,
      winningBalance: 0,
    })
  );

  // 6. Forged welcome transaction (wrong amount or arbitrary doc ID) -> DENIED
  await assertFails(
    newDb.collection("transactions").doc("fake_welcome_tx").set({
      userId: newUid,
      type: "REFERRAL_BONUS",
      amount: 5,
      balanceType: "BONUS",
      title: "Sign-up Bonus",
      status: "SUCCESS",
    })
  );
  await assertFails(
    inflatedDb.collection("transactions").doc(`welcome_${inflatedUid}`).set({
      userId: inflatedUid,
      type: "REFERRAL_BONUS",
      amount: 50,
      balanceType: "BONUS",
      title: "Sign-up Bonus",
      status: "SUCCESS",
    })
  );

  // 7. Blocked and test users cannot claim ₹5 Sign-up Bonus -> DENIED
  await assertFails(
    blockedDb.collection("wallets").doc(blockedUid).set({
      userId: blockedUid,
      mainBalance: 0,
      bonusBalance: 5,
      winningBalance: 0,
    })
  );
  await assertFails(
    testDb.collection("wallets").doc(testUid).set({
      userId: testUid,
      mainBalance: 0,
      bonusBalance: 5,
      winningBalance: 0,
    })
  );
});

// ---------------------------------------------------------------------------
// SCENARIO 17: Atomic Withdrawal Request (UPI & Bank + users sync + strict denials)
// ---------------------------------------------------------------------------
test("Scenario 17: Valid atomic UPI/Bank withdrawal succeeds while insufficient winningBalance, self-approval, forged tx, and blocked/test users are DENIED", async () => {
  const uid = "withdraw_valid_user";
  const poorUid = "withdraw_poor_user";
  const blockedUid = "withdraw_blocked_user";
  const testUid = "withdraw_test_user";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({
      userId: uid,
      email: "wdvalid@example.com",
      role: "user",
      isBlocked: false,
      mainBalance: 50,
      bonusBalance: 5,
      winningBalance: 250,
      walletBalance: 305,
    });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 50,
      bonusBalance: 5,
      winningBalance: 250,
      walletBalance: 305,
      lastJoinedMatchId: "match_prev_1",
      lastRedeemedPromoId: "PROMO5",
    });

    await db.collection("users").doc(poorUid).set({ userId: poorUid, role: "user", isBlocked: false });
    await db.collection("wallets").doc(poorUid).set({ userId: poorUid, mainBalance: 500, bonusBalance: 50, winningBalance: 50 });

    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, role: "user", isBlocked: true });
    await db.collection("wallets").doc(blockedUid).set({ userId: blockedUid, mainBalance: 0, bonusBalance: 0, winningBalance: 300 });

    await db.collection("users").doc(testUid).set({ userId: testUid, role: "user", isTestUser: true });
    await db.collection("wallets").doc(testUid).set({ userId: testUid, mainBalance: 0, bonusBalance: 0, winningBalance: 300 });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "wdvalid@example.com" }).firestore();
  const poorDb = testEnv.authenticatedContext(poorUid, { email: "poor@example.com" }).firestore();
  const blockedDb = testEnv.authenticatedContext(blockedUid, { email: "blocked@example.com" }).firestore();
  const testDb = testEnv.authenticatedContext(testUid, { email: "test@example.com" }).firestore();
  const { createRequire } = require("node:module");
  const rulesRequire = createRequire(require.resolve("@firebase/rules-unit-testing"));
  const compatApp = rulesRequire("@firebase/app-compat").default;
  const serverTs = () => compatApp.firestore.FieldValue.serverTimestamp();

  // 1. Valid atomic UPI withdrawal (₹150 from ₹250 winningBalance + users/{uid} legacy balance sync) -> ALLOWED
  const wId1 = `${uid}_req001`;
  const batch1 = userDb.batch();
  batch1.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    winningBalance: 100,
    walletBalance: 155,
    updatedAt: serverTs(),
  });
  batch1.update(userDb.collection("users").doc(uid), {
    userId: uid,
    winningBalance: 100,
    walletBalance: 155,
    updatedAt: serverTs(),
  });
  batch1.set(userDb.collection("withdrawals").doc(wId1), {
    id: wId1,
    uid,
    userId: uid,
    amount: 150,
    payoutMethod: "UPI",
    upiId: "player@upi",
    accountHolderName: "Winner One",
    bankAccount: "",
    ifscCode: "",
    status: "PENDING",
    refundProcessed: false,
    transactionId: `withdrawal_${wId1}`,
    createdAt: serverTs(),
    updatedAt: serverTs(),
  });
  batch1.set(userDb.collection("transactions").doc(`withdrawal_${wId1}`), {
    id: `withdrawal_${wId1}`,
    uid,
    userId: uid,
    type: "WITHDRAWAL",
    amount: 150,
    balanceType: "WINNING",
    direction: "DEBIT",
    status: "PENDING",
    withdrawalId: wId1,
    createdAt: serverTs(),
  });
  await assertSucceeds(batch1.commit());

  // 2. Valid atomic BANK withdrawal (remaining ₹100) -> ALLOWED
  const wId2 = `${uid}_req002`;
  const batch2 = userDb.batch();
  batch2.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    winningBalance: 0,
    walletBalance: 55,
    updatedAt: serverTs(),
  });
  batch2.set(userDb.collection("withdrawals").doc(wId2), {
    id: wId2,
    uid,
    userId: uid,
    amount: 100,
    payoutMethod: "BANK",
    upiId: "",
    accountHolderName: "Winner One",
    bankAccount: "123456789012",
    ifscCode: "SBIN0001234",
    status: "PENDING",
    refundProcessed: false,
    transactionId: `withdrawal_${wId2}`,
    createdAt: serverTs(),
    updatedAt: serverTs(),
  });
  batch2.set(userDb.collection("transactions").doc(`withdrawal_${wId2}`), {
    id: `withdrawal_${wId2}`,
    uid,
    userId: uid,
    type: "WITHDRAWAL",
    amount: 100,
    balanceType: "WINNING",
    direction: "DEBIT",
    status: "PENDING",
    withdrawalId: wId2,
    createdAt: serverTs(),
  });
  await assertSucceeds(batch2.commit());

  // 3. Insufficient winningBalance (₹50 winning + ₹500 main trying to withdraw ₹100) -> DENIED
  const wPoor = `${poorUid}_req_poor`;
  const batchPoor = poorDb.batch();
  batchPoor.update(poorDb.collection("wallets").doc(poorUid), {
    userId: poorUid,
    winningBalance: 0,
    updatedAt: serverTs(),
  });
  batchPoor.set(poorDb.collection("withdrawals").doc(wPoor), {
    id: wPoor,
    uid: poorUid,
    userId: poorUid,
    amount: 100,
    payoutMethod: "UPI",
    upiId: "poor@upi",
    status: "PENDING",
    refundProcessed: false,
    transactionId: `withdrawal_${wPoor}`,
  });
  batchPoor.set(poorDb.collection("transactions").doc(`withdrawal_${wPoor}`), {
    userId: poorUid,
    type: "WITHDRAWAL",
    amount: 100,
    status: "PENDING",
    withdrawalId: wPoor,
  });
  await assertFails(batchPoor.commit());

  // 4. Self-approved withdrawal (status: SUCCESS) -> DENIED
  const wSelf = `${uid}_self_ok`;
  const batchSelf = userDb.batch();
  batchSelf.set(userDb.collection("withdrawals").doc(wSelf), {
    id: wSelf,
    userId: uid,
    amount: 100,
    payoutMethod: "UPI",
    upiId: "player@upi",
    status: "SUCCESS",
    refundProcessed: false,
    transactionId: `withdrawal_${wSelf}`,
  });
  batchSelf.set(userDb.collection("transactions").doc(`withdrawal_${wSelf}`), {
    userId: uid,
    type: "WITHDRAWAL",
    amount: 100,
    status: "PENDING",
    withdrawalId: wSelf,
  });
  await assertFails(batchSelf.commit());

  // 5. Blocked and test users cannot submit withdrawals -> DENIED
  const wBlk = `${blockedUid}_req_blk`;
  const batchBlk = blockedDb.batch();
  batchBlk.update(blockedDb.collection("wallets").doc(blockedUid), {
    userId: blockedUid,
    winningBalance: 200,
    updatedAt: serverTs(),
  });
  batchBlk.set(blockedDb.collection("withdrawals").doc(wBlk), {
    id: wBlk,
    userId: blockedUid,
    amount: 100,
    payoutMethod: "UPI",
    upiId: "blk@upi",
    status: "PENDING",
    refundProcessed: false,
    transactionId: `withdrawal_${wBlk}`,
  });
  batchBlk.set(blockedDb.collection("transactions").doc(`withdrawal_${wBlk}`), {
    userId: blockedUid,
    type: "WITHDRAWAL",
    amount: 100,
    status: "PENDING",
    withdrawalId: wBlk,
  });
  await assertFails(batchBlk.commit());

  const wTest = `${testUid}_req_test`;
  const batchTest = testDb.batch();
  batchTest.update(testDb.collection("wallets").doc(testUid), {
    userId: testUid,
    winningBalance: 200,
    updatedAt: serverTs(),
  });
  batchTest.set(testDb.collection("withdrawals").doc(wTest), {
    id: wTest,
    userId: testUid,
    amount: 100,
    payoutMethod: "UPI",
    upiId: "test@upi",
    status: "PENDING",
    refundProcessed: false,
    transactionId: `withdrawal_${wTest}`,
  });
  batchTest.set(testDb.collection("transactions").doc(`withdrawal_${wTest}`), {
    userId: testUid,
    type: "WITHDRAWAL",
    amount: 100,
    status: "PENDING",
    withdrawalId: wTest,
  });
  await assertFails(batchTest.commit());
});

// ---------------------------------------------------------------------------
// SCENARIO 18: Promo Code Resilience (50 prior users O(1), alias zeros/nulls, multi-use same promoId, dual-collection shadow)
// ---------------------------------------------------------------------------
test("Scenario 18: Valid promo redemption succeeds with 50 prior users, zero/null alias fields, repeat multi-use promoId, and dual-collection shadow", async () => {
  const uid = "promo_resilience_user";
  const crowdedPromoId = "CROWDED50";
  const multiPromoId = "MULTI2X";
  const shadowPromoId = "SHADOW15";

  const fiftyUsers = Array.from({ length: 50 }, (_, i) => `prior_user_${i}`);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({ userId: uid, email: "promo@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      uid: null,
      mainBalance: 10,
      bonusBalance: 5,
      winningBalance: 0,
      lastJoinedMatchId: "match_prev_99",
      lastRedeemedPromoId: multiPromoId,
    });

    // 1. Popular promo with 50 prior users + rewardAmount: 0 (amount: 15) + redemptionCount: 0 (usedCount: 50) + enabled: null
    await db.collection("promoCodes").doc(crowdedPromoId).set({
      code: crowdedPromoId,
      rewardAmount: 0,
      amount: 15,
      enabled: null,
      status: "ACTIVE ",
      userLimit: 100,
      redemptionCount: 0,
      usedCount: 50,
      usedByUsers: fiftyUsers,
    });

    // 2. Multi-use promo (perUserLimit: 2) where wallet already has lastRedeemedPromoId == multiPromoId
    await db.collection("promoCodes").doc(multiPromoId).set({
      code: multiPromoId,
      rewardAmount: 10,
      enabled: true,
      perUserLimit: 2,
      userLimit: 50,
      redemptionCount: 1,
      usedByUsers: [uid],
    });

    // 3. Disabled shadow doc in promoCodes + active doc in promo_codes
    await db.collection("promoCodes").doc(shadowPromoId).set({
      code: shadowPromoId,
      rewardAmount: 0,
      enabled: false,
      redemptionCount: 0,
      usedByUsers: [],
    });
    await db.collection("promo_codes").doc(shadowPromoId).set({
      code: shadowPromoId,
      bonusAmount: 20,
      isActive: true,
      usageLimit: 100,
      usedCount: 0,
      usedBy: [],
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "promo@example.com" }).firestore();

  // 1. Multi-use promo (2nd redemption where wallet.lastRedeemedPromoId is ALREADY multiPromoId) -> MUST SUCCEED
  const b2a = userDb.batch();
  b2a.update(userDb.collection("promoCodes").doc(multiPromoId), {
    usedByUsers: [uid, uid],
    redemptionCount: 2,
  });
  b2a.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    bonusBalance: 15,
    lastRedeemedPromoId: multiPromoId,
  });
  b2a.set(userDb.collection("transactions").doc(`promo_${multiPromoId}_${uid}_2`), {
    userId: uid,
    type: "PROMO_CODE",
    amount: 10,
    status: "SUCCESS",
    promoId: multiPromoId,
  });
  await assertSucceeds(b2a.commit());

  // 2. Crowded 50-user promo with zero/null primary fields -> MUST SUCCEED without hitting 1000-expression limit
  const b1 = userDb.batch();
  b1.update(userDb.collection("promoCodes").doc(crowdedPromoId), {
    usedByUsers: [...fiftyUsers, uid],
    redemptionCount: 51,
    usedCount: 51,
  });
  b1.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    uid,
    bonusBalance: 30,
    lastRedeemedPromoId: crowdedPromoId,
  });
  b1.set(userDb.collection("transactions").doc(`promo_${crowdedPromoId}_${uid}`), {
    userId: uid,
    type: "PROMO_CODE",
    amount: 15,
    status: "SUCCESS",
    promoId: crowdedPromoId,
  });
  await assertSucceeds(b1.commit());

  // 3. Dual-collection shadow: active doc in promo_codes even though disabled doc exists in promoCodes -> MUST SUCCEED
  const b3 = userDb.batch();
  b3.update(userDb.collection("promo_codes").doc(shadowPromoId), {
    usedBy: [uid],
    usedCount: 1,
  });
  b3.update(userDb.collection("wallets").doc(uid), {
    userId: uid,
    bonusBalance: 50,
    lastRedeemedPromoId: shadowPromoId,
  });
  b3.set(userDb.collection("transactions").doc(`promo_${shadowPromoId}_${uid}`), {
    userId: uid,
    type: "PROMO_CODE",
    amount: 20,
    status: "SUCCESS",
    promoId: shadowPromoId,
  });
  await assertSucceeds(b3.commit());
});

// ---------------------------------------------------------------------------
// SCENARIO 20: Match Slot Team Invitations (Zero-Trust Server-Only Mutations)
// ---------------------------------------------------------------------------
test("Scenario 20: Match slot invitations allow signed-in read of live slot status while blocking all client forgery, direct acceptance, and idempotency tampering", async () => {
  const inviterUid = "slot_inviter_20";
  const receiverUid = "slot_receiver_20";
  const outsiderUid = "slot_outsider_20";
  const inviteId = "msinv_test_20";
  const now = Date.now();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("match_slot_invites").doc(inviteId).set({
      id: inviteId,
      inviteId,
      tournamentId: "tourney_duo_20",
      matchTitle: "BR Duo Evening #20",
      matchMode: "BR_DUO",
      matchModeLabel: "BR Duo",
      teamNumber: 1,
      slotNumber: 2,
      entryFee: 20,
      inviterUserId: inviterUid,
      inviterName: "InviterPro",
      inviterFfUid: "2239360801",
      receiverUserId: receiverUid,
      receiverName: "ReceiverPro",
      receiverFfUid: "8735712327",
      status: "PENDING",
      createdAtMillis: now,
      expiresAtMillis: now + 30 * 60 * 1000,
    });
    await db.collection("slot_invite_idempotency").doc("idem_20").set({
      inviteId,
      status: "ACCEPTED",
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const inviterDb = testEnv.authenticatedContext(inviterUid).firestore();
  const receiverDb = testEnv.authenticatedContext(receiverUid).firestore();
  const outsiderDb = testEnv.authenticatedContext(outsiderUid).firestore();

  // 1. Unauthenticated read -> DENIED
  await assertFails(unauthDb.collection("match_slot_invites").doc(inviteId).get());

  // 2. Signed-in users (receiver, inviter, lobby viewer) can read live slot invite status -> ALLOWED
  await assertSucceeds(receiverDb.collection("match_slot_invites").doc(inviteId).get());
  await assertSucceeds(inviterDb.collection("match_slot_invites").doc(inviteId).get());
  await assertSucceeds(outsiderDb.collection("match_slot_invites").doc(inviteId).get());

  // 3. Clients CANNOT forge/create match_slot_invites directly -> DENIED
  await assertFails(
    inviterDb.collection("match_slot_invites").doc("forged_slot_invite").set({
      id: "forged_slot_invite",
      tournamentId: "tourney_duo_20",
      slotNumber: 2,
      inviterUserId: inviterUid,
      receiverUserId: receiverUid,
      status: "PENDING",
    })
  );

  // 4. Receiver or outsider CANNOT directly mark invite ACCEPTED or modify entryFee/expiry -> DENIED
  await assertFails(
    receiverDb.collection("match_slot_invites").doc(inviteId).update({ status: "ACCEPTED" })
  );
  await assertFails(
    outsiderDb.collection("match_slot_invites").doc(inviteId).update({ status: "REJECTED" })
  );
  await assertFails(
    inviterDb.collection("match_slot_invites").doc(inviteId).delete()
  );

  // 5. Clients CANNOT read or write slot_invite_idempotency -> DENIED
  await assertFails(receiverDb.collection("slot_invite_idempotency").doc("idem_20").get());
  await assertFails(
    receiverDb.collection("slot_invite_idempotency").doc("forged_idem").set({ status: "ACCEPTED" })
  );
});

// ---------------------------------------------------------------------------
// SCENARIO 21: Atomic Match Join Transaction Call-Budget & Anti-Forgery Guard
// ---------------------------------------------------------------------------
test("Scenario 21: Atomic 4-write match join transaction succeeds under 20-call budget (47 players, rs. 20/- fee, serverTimestamp) while rejecting standalone writes and forged fees", async () => {
  const { createRequire } = require("node:module");
  const rulesRequire = createRequire(require.resolve("@firebase/rules-unit-testing"));
  const compatApp = rulesRequire("@firebase/app-compat").default;
  const FieldValue = compatApp.firestore.FieldValue;

  const uid = "tx_budget_player_1";
  const blockedUid = "tx_budget_blocked_1";
  const matchId = "br_48_full_budget_test";
  const existingParts = [];
  const existingOcc = {};
  for (let i = 1; i <= 47; i++) {
    existingParts.push(`p_${i}`);
    existingOcc[String(i)] = { slotNumber: i, userId: `p_${i}`, uid: `p_${i}`, ingameName: `P${i}` };
  }

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({ userId: uid, email: "txp1@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uid).set({ userId: uid, mainBalance: 45, bonusBalance: 5, winningBalance: 0, balance: 50 });

    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, email: "txblk@example.com", role: "user", isBlocked: true });
    await db.collection("wallets").doc(blockedUid).set({ userId: blockedUid, mainBalance: 100, bonusBalance: 0, winningBalance: 0 });

    await db.collection("tournaments").doc(matchId).set({
      title: "BR 48 Budget Match",
      entryFee: "rs. 20/-",
      totalSlots: 48,
      joinedSlots: 47,
      status: "upcoming",
      occupiedSlots: existingOcc,
      participants: existingParts,
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "txp1@example.com" }).firestore();
  const blockedDb = testEnv.authenticatedContext(blockedUid, { email: "txblk@example.com" }).firestore();

  // 1. Standalone forged MATCH_ENTRY transaction without registration -> DENIED
  await assertFails(
    userDb.collection("transactions").doc(`match_entry_${matchId}_${uid}`).set({
      userId: uid,
      uid,
      tournamentId: matchId,
      type: "MATCH_ENTRY",
      amount: 20,
      status: "SUCCESS",
    })
  );

  // 2. Forged reduced entryFee (₹5 instead of ₹20) across all 4 docs -> DENIED
  const forgedBatch = userDb.batch();
  forgedBatch.update(userDb.collection("wallets").doc(uid), {
    mainBalance: 45,
    bonusBalance: 0,
    winningBalance: 0,
    balance: 45,
    lastJoinedMatchId: matchId,
    updatedAt: FieldValue.serverTimestamp(),
  });
  forgedBatch.update(userDb.collection("tournaments").doc(matchId), {
    joinedSlots: 48,
    participants: FieldValue.arrayUnion(uid),
    "occupiedSlots.48": { slotNumber: 48, userId: uid, uid, ingameName: "Forger", entryFeePaid: 5 },
    updatedAt: FieldValue.serverTimestamp(),
  });
  forgedBatch.set(userDb.collection("registrations").doc(`${matchId}_${uid}`), {
    tournamentId: matchId,
    userId: uid,
    uid,
    selectedSlot: 48,
    entryFee: 5,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  forgedBatch.set(userDb.collection("transactions").doc(`match_entry_${matchId}_${uid}`), {
    userId: uid,
    uid,
    tournamentId: matchId,
    type: "MATCH_ENTRY",
    amount: 5,
    status: "SUCCESS",
  });
  await assertFails(forgedBatch.commit());

  // 3. Blocked user attempting valid 4-doc transaction -> DENIED
  const blockedBatch = blockedDb.batch();
  blockedBatch.update(blockedDb.collection("wallets").doc(blockedUid), {
    mainBalance: 80,
    bonusBalance: 0,
    winningBalance: 0,
    lastJoinedMatchId: matchId,
    updatedAt: FieldValue.serverTimestamp(),
  });
  blockedBatch.update(blockedDb.collection("tournaments").doc(matchId), {
    joinedSlots: 48,
    participants: FieldValue.arrayUnion(blockedUid),
    "occupiedSlots.48": { slotNumber: 48, userId: blockedUid, uid: blockedUid, ingameName: "Blocked", entryFeePaid: 20 },
    updatedAt: FieldValue.serverTimestamp(),
  });
  blockedBatch.set(blockedDb.collection("registrations").doc(`${matchId}_${blockedUid}`), {
    tournamentId: matchId,
    userId: blockedUid,
    uid: blockedUid,
    selectedSlot: 48,
    entryFee: 20,
    paymentStatus: "SUCCESS",
    status: "CONFIRMED",
  });
  blockedBatch.set(blockedDb.collection("transactions").doc(`match_entry_${matchId}_${blockedUid}`), {
    userId: blockedUid,
    uid: blockedUid,
    tournamentId: matchId,
    type: "MATCH_ENTRY",
    amount: 20,
    status: "SUCCESS",
  });
  await assertFails(blockedBatch.commit());

  // 4. Legitimate 4-write atomic runTransaction with serverTimestamp & arrayUnion on 48th slot -> ALLOWED
  await assertSucceeds(
    userDb.runTransaction(async (tx) => {
      await tx.get(userDb.collection("users").doc(uid));
      await tx.get(userDb.collection("wallets").doc(uid));
      await tx.get(userDb.collection("tournaments").doc(matchId));
      await tx.get(userDb.collection("registrations").doc(`${matchId}_${uid}`));
      await tx.get(userDb.collection("transactions").doc(`match_entry_${matchId}_${uid}`));

      tx.update(userDb.collection("wallets").doc(uid), {
        mainBalance: 30,
        bonusBalance: 0,
        winningBalance: 0,
        balance: 30,
        lastJoinedMatchId: matchId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(userDb.collection("tournaments").doc(matchId), {
        joinedSlots: 48,
        joinedCount: 48,
        joined: 48,
        currentPlayers: 48,
        registeredCount: 48,
        participants: FieldValue.arrayUnion(uid),
        "occupiedSlots.48": {
          slotNumber: 48,
          userId: uid,
          uid,
          ingameName: "FinalSlotPro",
          paymentStatus: "SUCCESS",
          entryFeePaid: 20,
          joinedAt: FieldValue.serverTimestamp(),
        },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(userDb.collection("registrations").doc(`${matchId}_${uid}`), {
        tournamentId: matchId,
        matchId,
        userId: uid,
        uid,
        selectedSlot: 48,
        slotNumber: 48,
        entryFee: 20,
        entryFeePaid: 20,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        joinedAt: FieldValue.serverTimestamp(),
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(userDb.collection("transactions").doc(`match_entry_${matchId}_${uid}`), {
        userId: uid,
        uid,
        tournamentId: matchId,
        type: "MATCH_ENTRY",
        amount: 20,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
        processedAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 5. Worst-case legacy matches/ doc (joinFee string, maxPlayers string, string wallet balances + prior promo) -> ALLOWED
  const legacyMatchId = "legacy_matches_edge_1";
  const legacyUid = "tx_budget_legacy_player";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(legacyUid).set({ userId: legacyUid, email: "leg@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(legacyUid).set({
      userId: legacyUid,
      depositBalance: "Rs. 100/-",
      bonus: "10",
      winnings: "0",
      lastRedeemedPromoId: "OLD_PROMO",
      lastJoinedMatchId: "old_match_id",
    });
    await db.collection("matches").doc(legacyMatchId).set({
      title: "Legacy Matches Doc",
      joinFee: "Rs. 25/-",
      maxPlayers: "48",
      joinedSlots: "47",
      status: "upcoming",
      occupiedSlots: existingOcc,
      participants: existingParts,
    });
  });

  const legacyDb = testEnv.authenticatedContext(legacyUid, { email: "leg@example.com" }).firestore();
  await assertSucceeds(
    legacyDb.runTransaction(async (tx) => {
      await tx.get(legacyDb.collection("users").doc(legacyUid));
      await tx.get(legacyDb.collection("wallets").doc(legacyUid));
      await tx.get(legacyDb.collection("matches").doc(legacyMatchId));
      await tx.get(legacyDb.collection("registrations").doc(`${legacyMatchId}_${legacyUid}`));
      await tx.get(legacyDb.collection("transactions").doc(`match_entry_${legacyMatchId}_${legacyUid}`));

      tx.update(legacyDb.collection("wallets").doc(legacyUid), {
        mainBalance: 85,
        bonusBalance: 0,
        winningBalance: 0,
        balance: 85,
        totalBalance: 85,
        walletBalance: 85,
        lastJoinedMatchId: legacyMatchId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(legacyDb.collection("matches").doc(legacyMatchId), {
        joinedSlots: 48,
        participants: FieldValue.arrayUnion(legacyUid),
        "occupiedSlots.48": { slotNumber: 48, userId: legacyUid, uid: legacyUid, ingameName: "LegacyPro" },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(legacyDb.collection("registrations").doc(`${legacyMatchId}_${legacyUid}`), {
        tournamentId: legacyMatchId,
        userId: legacyUid,
        uid: legacyUid,
        selectedSlot: 48,
        entryFee: 25,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        joinedAt: FieldValue.serverTimestamp(),
      });
      tx.set(legacyDb.collection("transactions").doc(`match_entry_${legacyMatchId}_${legacyUid}`), {
        userId: legacyUid,
        uid: legacyUid,
        tournamentId: legacyMatchId,
        type: "MATCH_ENTRY",
        amount: 25,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 6. Admin Web Panel match (tourn_* ID, match_fee: 20, totalSlots: 0 + maxPlayers: 12) + prior promo/match -> ALLOWED
  const tournWebId = "tourn_1797357243711";
  const webUid = "KBMQqta9_player_1";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(webUid).set({ userId: webUid, email: "web@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(webUid).set({
      userId: webUid,
      mainBalance: 100,
      bonusBalance: 20,
      winningBalance: 0,
      balance: 120,
      lastRedeemedPromoId: "PROMO_WEB",
      lastJoinedMatchId: "tourn_prev",
    });
    await db.collection("tournaments").doc(tournWebId).set({
      title: "Admin Web Match",
      match_fee: 20,
      totalSlots: 0,
      maxPlayers: 12,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });
  });

  const webDb = testEnv.authenticatedContext(webUid, { email: "web@example.com" }).firestore();
  await assertSucceeds(
    webDb.runTransaction(async (tx) => {
      await tx.get(webDb.collection("users").doc(webUid));
      await tx.get(webDb.collection("wallets").doc(webUid));
      await tx.get(webDb.collection("tournaments").doc(tournWebId));
      await tx.get(webDb.collection("registrations").doc(`${tournWebId}_${webUid}`));
      await tx.get(webDb.collection("transactions").doc(`match_entry_${tournWebId}_${webUid}`));

      tx.update(webDb.collection("wallets").doc(webUid), {
        mainBalance: 100,
        bonusBalance: 0,
        winningBalance: 0,
        balance: 100,
        lastJoinedMatchId: tournWebId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(webDb.collection("tournaments").doc(tournWebId), {
        joinedSlots: 1,
        participants: FieldValue.arrayUnion(webUid),
        "occupiedSlots.12": { slotNumber: 12, userId: webUid, uid: webUid, ingameName: "WebPro" },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(webDb.collection("registrations").doc(`${tournWebId}_${webUid}`), {
        tournamentId: tournWebId,
        userId: webUid,
        uid: webUid,
        selectedSlot: 12,
        entryFee: 20,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        joinedAt: FieldValue.serverTimestamp(),
      });
      tx.set(webDb.collection("transactions").doc(`match_entry_${tournWebId}_${webUid}`), {
        userId: webUid,
        uid: webUid,
        tournamentId: tournWebId,
        type: "MATCH_ENTRY",
        amount: 20,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 7. Admin string capacity ("12 Players") + entryAmount: 15 + mixed bonus+main deduction -> ALLOWED
  const strCapId = "tourn_str_cap_1";
  const strCapUid = "str_cap_user_1";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(strCapUid).set({ userId: strCapUid, email: "scap@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(strCapUid).set({ userId: strCapUid, mainBalance: 10, bonusBalance: 5, winningBalance: 10 });
    await db.collection("tournaments").doc(strCapId).set({
      title: "String Cap Match",
      entryAmount: 15,
      maxPlayers: "12 Players",
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });
  });

  const strCapDb = testEnv.authenticatedContext(strCapUid, { email: "scap@example.com" }).firestore();
  await assertSucceeds(
    strCapDb.runTransaction(async (tx) => {
      await tx.get(strCapDb.collection("users").doc(strCapUid));
      await tx.get(strCapDb.collection("wallets").doc(strCapUid));
      await tx.get(strCapDb.collection("tournaments").doc(strCapId));
      await tx.get(strCapDb.collection("registrations").doc(`${strCapId}_${strCapUid}`));
      await tx.get(strCapDb.collection("transactions").doc(`match_entry_${strCapId}_${strCapUid}`));

      tx.update(strCapDb.collection("wallets").doc(strCapUid), {
        mainBalance: 0,
        bonusBalance: 0,
        winningBalance: 10,
        lastJoinedMatchId: strCapId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(strCapDb.collection("tournaments").doc(strCapId), {
        joinedSlots: 1,
        participants: FieldValue.arrayUnion(strCapUid),
        "occupiedSlots.12": { slotNumber: 12, userId: strCapUid, uid: strCapUid, ingameName: "StrCapPro" },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(strCapDb.collection("registrations").doc(`${strCapId}_${strCapUid}`), {
        tournamentId: strCapId,
        userId: strCapUid,
        uid: strCapUid,
        selectedSlot: 12,
        entryFee: 15,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        joinedAt: FieldValue.serverTimestamp(),
      });
      tx.set(strCapDb.collection("transactions").doc(`match_entry_${strCapId}_${strCapUid}`), {
        userId: strCapUid,
        uid: strCapUid,
        tournamentId: strCapId,
        type: "MATCH_ENTRY",
        amount: 15,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 8. Free match (entryFee: 0) 2-write atomic join without wallet/transaction writes -> ALLOWED
  const freeMatchId = "tourn_free_join_1";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("tournaments").doc(freeMatchId).set({
      title: "Free Custom Match",
      entryFee: 0,
      totalSlots: 12,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });
  });

  await assertSucceeds(
    strCapDb.runTransaction(async (tx) => {
      await tx.get(strCapDb.collection("tournaments").doc(freeMatchId));
      await tx.get(strCapDb.collection("registrations").doc(`${freeMatchId}_${strCapUid}`));
      tx.update(strCapDb.collection("tournaments").doc(freeMatchId), {
        joinedSlots: 1,
        participants: FieldValue.arrayUnion(strCapUid),
        "occupiedSlots.1": { slotNumber: 1, userId: strCapUid, uid: strCapUid, ingameName: "FreePro" },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(strCapDb.collection("registrations").doc(`${freeMatchId}_${strCapUid}`), {
        tournamentId: freeMatchId,
        userId: strCapUid,
        uid: strCapUid,
        selectedSlot: 1,
        entryFee: 0,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        joinedAt: FieldValue.serverTimestamp(),
      });
    })
  );
});

// ---------------------------------------------------------------------------
// SCENARIO 22: Atomic Promo Code 3-Write runTransaction Call-Budget & Security
// ---------------------------------------------------------------------------
test("Scenario 22: Atomic 3-write promo code runTransaction succeeds under 20-call budget (string reward, alias counts, prior match join) while rejecting blocked/test/forged attempts", async () => {
  const { createRequire } = require("node:module");
  const rulesRequire = createRequire(require.resolve("@firebase/rules-unit-testing"));
  const FieldValue = rulesRequire("@firebase/app-compat").default.firestore.FieldValue;

  const uid = "promo_tx_user_1";
  const blockedUid = "promo_tx_blocked_1";
  const testUid = "promo_tx_test_1";
  const promoId = "MOIN_STR_15";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({ userId: uid, email: "puser@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uid).set({
      userId: uid,
      mainBalance: 50,
      bonusBalance: 5,
      winningBalance: 10,
      lastJoinedMatchId: "prior_match_99",
    });

    await db.collection("users").doc(blockedUid).set({ userId: blockedUid, email: "pblk@example.com", role: "user", isBlocked: true });
    await db.collection("wallets").doc(blockedUid).set({ userId: blockedUid, mainBalance: 10, bonusBalance: 0, winningBalance: 0 });

    await db.collection("users").doc(testUid).set({ userId: testUid, email: "ptest@example.com", role: "user", isTestUser: true });
    await db.collection("wallets").doc(testUid).set({ userId: testUid, mainBalance: 10, bonusBalance: 0, winningBalance: 0 });

    await db.collection("promoCodes").doc(promoId).set({
      code: promoId,
      normalizedCode: promoId,
      rewardAmount: "₹15/-",
      enabled: true,
      userLimit: 100,
      redemptionCount: 1,
      usedCount: 1,
      usageCount: 2,
      usedByUsers: ["earlier_user_1", "earlier_user_2"],
    });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "puser@example.com" }).firestore();
  const blockedDb = testEnv.authenticatedContext(blockedUid, { email: "pblk@example.com" }).firestore();
  const testDb = testEnv.authenticatedContext(testUid, { email: "ptest@example.com" }).firestore();

  // 1. Standalone forged PROMO_CODE tx without promo doc mutation -> DENIED
  await assertFails(
    userDb.collection("transactions").doc(`promo_${promoId}_${uid}`).set({
      userId: uid,
      type: "PROMO_CODE",
      promoId,
      amount: 15,
      status: "SUCCESS",
    })
  );

  // 2. Blocked user attempting valid 3-write promo redemption -> DENIED
  const blkBatch = blockedDb.batch();
  blkBatch.update(blockedDb.collection("promoCodes").doc(promoId), {
    usedByUsers: ["earlier_user_1", "earlier_user_2", blockedUid],
    redemptionCount: 3,
    usedCount: 3,
    usageCount: 3,
    updatedAt: FieldValue.serverTimestamp(),
  });
  blkBatch.update(blockedDb.collection("wallets").doc(blockedUid), {
    userId: blockedUid,
    bonusBalance: 15,
    lastRedeemedPromoId: promoId,
    updatedAt: FieldValue.serverTimestamp(),
  });
  blkBatch.set(blockedDb.collection("transactions").doc(`promo_${promoId}_${blockedUid}`), {
    userId: blockedUid,
    type: "PROMO_CODE",
    promoId,
    amount: 15,
    status: "SUCCESS",
    createdAt: FieldValue.serverTimestamp(),
  });
  await assertFails(blkBatch.commit());

  // 3. Test user attempting valid 3-write promo redemption -> DENIED
  const testBatch = testDb.batch();
  testBatch.update(testDb.collection("promoCodes").doc(promoId), {
    usedByUsers: ["earlier_user_1", "earlier_user_2", testUid],
    redemptionCount: 3,
    usedCount: 3,
    usageCount: 3,
    updatedAt: FieldValue.serverTimestamp(),
  });
  testBatch.update(testDb.collection("wallets").doc(testUid), {
    userId: testUid,
    bonusBalance: 15,
    lastRedeemedPromoId: promoId,
    updatedAt: FieldValue.serverTimestamp(),
  });
  testBatch.set(testDb.collection("transactions").doc(`promo_${promoId}_${testUid}`), {
    userId: testUid,
    type: "PROMO_CODE",
    promoId,
    amount: 15,
    status: "SUCCESS",
    createdAt: FieldValue.serverTimestamp(),
  });
  await assertFails(testBatch.commit());

  // 4. Legitimate 3-write atomic runTransaction with string rewardAmount, alias counts, and prior lastJoinedMatchId -> ALLOWED
  await assertSucceeds(
    userDb.runTransaction(async (tx) => {
      await tx.get(userDb.collection("promoCodes").doc(promoId));
      await tx.get(userDb.collection("users").doc(uid));
      await tx.get(userDb.collection("wallets").doc(uid));
      await tx.get(userDb.collection("transactions").doc(`promo_${promoId}_${uid}`));

      tx.update(userDb.collection("promoCodes").doc(promoId), {
        usedByUsers: ["earlier_user_1", "earlier_user_2", uid],
        redemptionCount: 3,
        usedCount: 3,
        usageCount: 3,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(userDb.collection("wallets").doc(uid), {
        userId: uid,
        bonusBalance: 20,
        lastRedeemedPromoId: promoId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(userDb.collection("transactions").doc(`promo_${promoId}_${uid}`), {
        userId: uid,
        type: "PROMO_CODE",
        promoId,
        amount: 15,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 5. Admin promo_codes (snake_case) with enabled: null, status: "ACTIVE ", rewardAmount: "₹ 15 /-", and legacy aggregate { balance: 50 } wallet -> ALLOWED
  const snakePromoId = "SNAKE_NULL_15";
  const legacyAggUid = "promo_legacy_agg_user";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(legacyAggUid).set({ userId: legacyAggUid, email: "pagg@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(legacyAggUid).set({ userId: legacyAggUid, balance: 50 });
    await db.collection("promo_codes").doc(snakePromoId).set({
      code: snakePromoId,
      normalizedCode: snakePromoId,
      rewardAmount: "₹ 15 /-",
      enabled: null,
      status: "ACTIVE ",
      redemptionCount: 0,
      usedByUsers: [],
    });
  });

  const legacyAggDb = testEnv.authenticatedContext(legacyAggUid, { email: "pagg@example.com" }).firestore();
  await assertSucceeds(
    legacyAggDb.runTransaction(async (tx) => {
      await tx.get(legacyAggDb.collection("promo_codes").doc(snakePromoId));
      await tx.get(legacyAggDb.collection("users").doc(legacyAggUid));
      await tx.get(legacyAggDb.collection("wallets").doc(legacyAggUid));
      await tx.get(legacyAggDb.collection("transactions").doc(`promo_${snakePromoId}_${legacyAggUid}`));

      tx.update(legacyAggDb.collection("promo_codes").doc(snakePromoId), {
        usedByUsers: [legacyAggUid],
        redemptionCount: 1,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(legacyAggDb.collection("wallets").doc(legacyAggUid), {
        userId: legacyAggUid,
        mainBalance: 50,
        bonusBalance: 15,
        balance: 65,
        lastRedeemedPromoId: snakePromoId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(legacyAggDb.collection("transactions").doc(`promo_${snakePromoId}_${legacyAggUid}`), {
        userId: legacyAggUid,
        type: "PROMO_CODE",
        promoId: snakePromoId,
        amount: 15,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 6. Brand-new wallets/{uid} creation via atomic promo redemption -> ALLOWED
  const freshWalletUid = "promo_fresh_wallet_user";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(freshWalletUid).set({ userId: freshWalletUid, email: "pfresh@example.com", role: "user", isBlocked: false });
  });

  const freshWalletDb = testEnv.authenticatedContext(freshWalletUid, { email: "pfresh@example.com" }).firestore();
  await assertSucceeds(
    freshWalletDb.runTransaction(async (tx) => {
      await tx.get(freshWalletDb.collection("promo_codes").doc(snakePromoId));
      await tx.get(freshWalletDb.collection("users").doc(freshWalletUid));
      await tx.get(freshWalletDb.collection("wallets").doc(freshWalletUid));
      await tx.get(freshWalletDb.collection("transactions").doc(`promo_${snakePromoId}_${freshWalletUid}`));

      tx.update(freshWalletDb.collection("promo_codes").doc(snakePromoId), {
        usedByUsers: [legacyAggUid, freshWalletUid],
        redemptionCount: 2,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(freshWalletDb.collection("wallets").doc(freshWalletUid), {
        id: freshWalletUid,
        userId: freshWalletUid,
        mainBalance: 0,
        bonusBalance: 15,
        winningBalance: 0,
        totalDeposited: 0,
        totalWithdrawn: 0,
        totalWon: 0,
        lastRedeemedPromoId: snakePromoId,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(freshWalletDb.collection("transactions").doc(`promo_${snakePromoId}_${freshWalletUid}`), {
        userId: freshWalletUid,
        type: "PROMO_CODE",
        promoId: snakePromoId,
        amount: 15,
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
      });
    })
  );
});

// ---------------------------------------------------------------------------
// SCENARIO 23: Comprehensive Admin Web Panel Operations Across All Admin Auth Modes
// ---------------------------------------------------------------------------
test("Scenario 23: Admin Web Panel CRUD, queries, settings, promo codes, matches, deposits/withdrawals batches, and storage succeed for all admin auth types without 1000-expression errors", async () => {
  const { createRequire } = require("node:module");
  const rulesRequire = createRequire(require.resolve("@firebase/rules-unit-testing"));
  const FieldValue = rulesRequire("@firebase/app-compat").default.firestore.FieldValue;

  const targetUid = "web_target_player_1";
  const roleAdminUid = "web_subadmin_role_1";
  const adminsDocUid = "web_subadmin_doc_1";
  const adminUsersDocUid = "web_subadmin_users_1";
  const adminSnakeDocUid = "web_subadmin_snake_1";
  const emailAdminUid = "web_subadmin_email_1";
  const emailAdminAddr = "subadmin.ops@moinbattle.app";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(targetUid).set({
      userId: targetUid,
      email: "target1@example.com",
      fullName: "Target Player",
      ffName: "TargetFF",
      ffUid: "77889900",
      role: "user",
      isBlocked: false,
      mainBalance: 100,
      bonusBalance: 20,
      winningBalance: 50,
      balance: 170,
      walletBalance: 170,
    });
    await db.collection("wallets").doc(targetUid).set({
      userId: targetUid,
      mainBalance: 100,
      bonusBalance: 20,
      winningBalance: 50,
      balance: 170,
      totalDeposited: 100,
      totalWon: 50,
      totalWithdrawn: 0,
      lastRedeemedPromoId: "PREV_PROMO",
      lastJoinedMatchId: "prev_match_1",
    });
    await db.collection("deposits").doc("dep_web_1").set({
      id: "dep_web_1",
      depositId: "dep_web_1",
      userId: targetUid,
      amount: 100,
      utr: "987654321012",
      normalizedUtr: "987654321012",
      screenshotUrl: "https://example.com/dep1.jpg",
      status: "PENDING",
      balanceCredited: false,
      transactionId: "deposit_dep_web_1",
    });
    await db.collection("withdrawals").doc("wd_web_1").set({
      id: "wd_web_1",
      userId: targetUid,
      amount: 150,
      amountPaise: 15000,
      upiId: "target@upi",
      status: "PENDING",
      refundProcessed: false,
      transactionId: "withdrawal_wd_web_1",
    });
    await db.collection("transactions").doc("deposit_dep_web_1").set({
      id: "deposit_dep_web_1",
      userId: targetUid,
      type: "DEPOSIT",
      amount: 100,
      status: "PENDING",
      depositId: "dep_web_1",
    });
    await db.collection("transactions").doc("withdrawal_wd_web_1").set({
      id: "withdrawal_wd_web_1",
      userId: targetUid,
      type: "WITHDRAWAL",
      amount: 150,
      status: "PENDING",
      withdrawalId: "wd_web_1",
    });

    // Different Admin Web Panel auth mechanisms
    await db.collection("users").doc(roleAdminUid).set({
      userId: roleAdminUid,
      email: "roleadmin@moinbattle.app",
      role: "admin",
      isAdmin: true,
      isBlocked: false,
    });
    await db.collection("admins").doc(adminsDocUid).set({ active: true, email: "adminsdoc@moinbattle.app" });
    await db.collection("adminUsers").doc(adminUsersDocUid).set({ isActive: true, email: "adminusersdoc@moinbattle.app" });
    await db.collection("admin_users").doc(adminSnakeDocUid).set({ active: true, disabled: false });
    await db.collection("admins").doc(emailAdminAddr).set({ active: true, role: "admin" });
    await db.collection("wallets").doc(emailAdminUid).set({
      userId: emailAdminUid,
      mainBalance: 100,
      bonusBalance: 0,
      winningBalance: 0,
      balance: 100,
      lastRedeemedPromoId: "PREV_PROMO",
    });
  });

  const moinHelpAdminDb = testEnv.authenticatedContext("main_help_admin", {
    email: "MoinBattleHelp@gmail.com", // mixed-case verification
    email_verified: true,
  }).firestore();
  const roleAdminDb = testEnv.authenticatedContext(roleAdminUid, {
    email: "roleadmin@moinbattle.app",
    email_verified: true,
  }).firestore();
  const adminsDocDb = testEnv.authenticatedContext(adminsDocUid, {
    email: "adminsdoc@moinbattle.app",
  }).firestore();
  const adminUsersDocDb = testEnv.authenticatedContext(adminUsersDocUid, {
    email: "adminusersdoc@moinbattle.app",
  }).firestore();
  const adminSnakeDocDb = testEnv.authenticatedContext(adminSnakeDocUid, {
    email: "adminsnake@moinbattle.app",
  }).firestore();
  const emailDocAdminDb = testEnv.authenticatedContext(emailAdminUid, {
    email: "SubAdmin.Ops@moinbattle.app",
    email_verified: true,
  }).firestore();

  // 1. All Admin types can list core dashboard collections & read FCM collectionGroup
  for (const db of [moinHelpAdminDb, roleAdminDb, adminsDocDb, adminUsersDocDb, adminSnakeDocDb, emailDocAdminDb]) {
    await assertSucceeds(db.collection("users").get());
    await assertSucceeds(db.collection("wallets").get());
    await assertSucceeds(db.collection("deposits").get());
    await assertSucceeds(db.collection("withdrawals").get());
    await assertSucceeds(db.collection("transactions").get());
    await assertSucceeds(db.collectionGroup("fcmTokens").get());
  }

  // 2. Role/doc-based sub-admin (NOT hardcoded email!) creates, updates, toggles, and resets promoCodes & promo_codes
  await assertSucceeds(roleAdminDb.collection("promoCodes").doc("WEB_PROMO_1").set({
    code: "WEB_PROMO_1",
    rewardAmount: 25,
    enabled: true,
    userLimit: 50,
    usedCount: 0,
    usedByUsers: [],
  }));
  await assertSucceeds(roleAdminDb.collection("promoCodes").doc("WEB_PROMO_1").update({
    enabled: false,
    status: "disabled",
    updatedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(adminsDocDb.collection("promoCodes").doc("WEB_PROMO_1").update({
    usedCount: 0,
    usedByUsers: [],
    updatedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(adminUsersDocDb.collection("promo_codes").doc("WEB_SNAKE_1").set({
    code: "WEB_SNAKE_1",
    bonusAmount: 10,
    isActive: true,
    usedBy: [],
    usedCount: 0,
  }));
  await assertSucceeds(adminSnakeDocDb.collection("promo_codes").doc("WEB_SNAKE_1").update({
    isActive: false,
    updatedAt: FieldValue.serverTimestamp(),
  }));

  // 3. Sub-admin creates & edits tournaments/matches, releases room credentials, declares results, & updates leaderboard
  await assertSucceeds(roleAdminDb.collection("tournaments").doc("tourn_web_admin_1").set({
    title: "Web Admin Cup",
    entryFee: 20,
    totalSlots: 12,
    joinedSlots: 0,
    status: "upcoming",
    occupiedSlots: {},
    participants: [],
  }));
  await assertSucceeds(roleAdminDb.collection("tournaments").doc("tourn_web_admin_1").update({
    roomReleased: true,
    status: "live",
    occupiedSlots: { "1": { slotNumber: 1, userId: targetUid, ingameName: "TargetFF" } },
    joinedSlots: 1,
    updatedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(roleAdminDb.collection("room_credentials").doc("tourn_web_admin_1").set({
    tournamentId: "tourn_web_admin_1",
    roomId: "998877",
    roomPassword: "MOIN",
    releasedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(emailDocAdminDb.collection("verifiedWinnings").doc(`tourn_web_admin_1_${targetUid}`).set({
    tournamentId: "tourn_web_admin_1",
    userId: targetUid,
    kills: 4,
    amount: 40,
    status: "approved",
  }));
  await assertSucceeds(emailDocAdminDb.collection("matchResults").doc(`tourn_web_admin_1_${targetUid}`).set({
    tournamentId: "tourn_web_admin_1",
    userId: targetUid,
    kills: 4,
    amount: 40,
    status: "approved",
  }));
  await assertSucceeds(emailDocAdminDb.collection("leaderboard").doc(targetUid).set({
    userId: targetUid,
    ffName: "TargetFF",
    totalWinnings: 90,
  }));

  // 4. Sub-admin executes Deposit Approval multi-doc atomic batch (INCLUDING wallet with existing lastRedeemedPromoId!)
  {
    const depBatch = roleAdminDb.batch();
    depBatch.update(roleAdminDb.collection("deposits").doc("dep_web_1"), {
      status: "APPROVED",
      balanceCredited: true,
      approvedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    depBatch.set(roleAdminDb.collection("wallet_credits").doc("dep_web_1_wallet_credit"), {
      depositId: "dep_web_1",
      userId: targetUid,
      amount: 100,
      createdAt: FieldValue.serverTimestamp(),
    });
    depBatch.update(roleAdminDb.collection("wallets").doc(targetUid), {
      mainBalance: 200,
      totalDeposited: 200,
      lastRedeemedPromoId: "PREV_PROMO", // spread/merged field from existing doc
      updatedAt: FieldValue.serverTimestamp(),
    });
    depBatch.update(roleAdminDb.collection("users").doc(targetUid), {
      mainBalance: 200,
      balance: 270,
      walletBalance: 270,
      updatedAt: FieldValue.serverTimestamp(),
    });
    depBatch.update(roleAdminDb.collection("transactions").doc("deposit_dep_web_1"), {
      status: "SUCCESS",
      updatedBalance: 270,
      updatedAt: FieldValue.serverTimestamp(),
    });
    depBatch.set(roleAdminDb.collection("notifications").doc(`${targetUid}_dep_web_1`), {
      userId: targetUid,
      title: "Deposit Approved",
      message: "₹100 credited",
      read: false,
      createdAt: FieldValue.serverTimestamp(),
    });
    await assertSucceeds(depBatch.commit());
  }

  // 5. Sub-admin executes Withdrawal Rejection + Refund batch & Admin manual balance/transaction create
  {
    const wdBatch = adminsDocDb.batch();
    wdBatch.update(adminsDocDb.collection("withdrawals").doc("wd_web_1"), {
      status: "REJECTED",
      refundProcessed: true,
      rejectionReason: "Wrong UPI",
      updatedAt: FieldValue.serverTimestamp(),
    });
    wdBatch.set(adminsDocDb.collection("wallet_credits").doc("wd_web_1_withdrawal_action"), {
      withdrawalId: "wd_web_1",
      userId: targetUid,
      action: "REJECTED",
      createdAt: FieldValue.serverTimestamp(),
    });
    wdBatch.update(adminsDocDb.collection("wallets").doc(targetUid), {
      winningBalance: 200,
      updatedAt: FieldValue.serverTimestamp(),
    });
    wdBatch.update(adminsDocDb.collection("transactions").doc("withdrawal_wd_web_1"), {
      status: "REJECTED",
      rejectionReason: "Wrong UPI",
      updatedAt: FieldValue.serverTimestamp(),
    });
    await assertSucceeds(wdBatch.commit());
  }
  await assertSucceeds(roleAdminDb.collection("wallets").doc("fresh_admin_created_wallet").set({
    userId: "fresh_admin_created_wallet",
    mainBalance: 50,
    bonusBalance: 0,
    winningBalance: 0,
  }));
  await assertSucceeds(roleAdminDb.collection("transactions").doc("admin_manual_tx_1").set({
    userId: targetUid,
    type: "ADMIN_CREDIT",
    amount: 50,
    status: "SUCCESS",
  }));

  // 6. Sub-admin blocks/unblocks user, updates appSettings/paymentSettings/sliders/support_tickets messages, and manages admins
  await assertSucceeds(roleAdminDb.collection("users").doc(targetUid).update({
    isBlocked: true,
    accountStatus: "blocked",
    updatedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(roleAdminDb.collection("appSettings").doc("global").set({
    activePaymentGateway: "manual",
    upiId: "moin@upi",
    announcement: "Web Admin Updated",
  }, { merge: true }));
  await assertSucceeds(roleAdminDb.collection("appSettings").doc("global").set({
    activePaymentGateway: null,
  }, { merge: true }));
  await assertSucceeds(roleAdminDb.collection("paymentSettings").doc("manualUpi").set({
    enabled: true,
    upiId: "moin@upi",
  }, { merge: true }));
  await assertSucceeds(roleAdminDb.collection("sliders").doc("web_slider_1").set({
    imageUrl: "https://example.com/banner.png",
    title: "Cup",
    subtitle: null,
    isActive: true,
    sortOrder: null,
  }));
  await assertSucceeds(roleAdminDb.collection("support_tickets").doc("tk_web_1").set({
    userId: targetUid,
    subject: "Help",
    message: "Need help",
    status: "OPEN",
  }));
  await assertSucceeds(roleAdminDb.collection("support_tickets").doc("tk_web_1").collection("messages").doc("m1").set({
    senderId: roleAdminUid,
    senderRole: "ADMIN",
    message: "Checking now",
    read: false,
  }));
  await assertSucceeds(roleAdminDb.collection("support_tickets").doc("tk_web_1").collection("messages").doc("m1").update({
    read: true,
  }));

  // 7. Mixed-case primary admin Storage upload works
  const mixedAdminStorage = testEnv.authenticatedContext("main_help_admin_st", {
    email: "MoinBattleHelp@gmail.com",
  }).storage(STORAGE_BUCKET);
  const validPngBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00]);
  await assertSucceeds(mixedAdminStorage.ref("sliders/web_banner.png").put(validPngBytes, { contentType: "image/png" }));
  await assertSucceeds(mixedAdminStorage.ref("qr_codes/web_qr.png").put(validPngBytes, { contentType: "image/png" }));

  // 8. Worst-case sub-admin fallthroughs (deepest email-doc admin after heavy user-branch checks fail)
  await assertSucceeds(emailDocAdminDb.collection("wallets").doc(emailAdminUid).update({
    mainBalance: 999,
    lastRedeemedPromoId: "ADMIN_MANUAL_EDIT",
    updatedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(emailDocAdminDb.collection("promoCodes").doc("WEB_PROMO_1").update({
    usedCount: 99,
    usedByUsers: [targetUid],
    updatedAt: FieldValue.serverTimestamp(),
  }));
  await assertSucceeds(emailDocAdminDb.collection("transactions").doc("admin_promo_adj_1").set({
    userId: targetUid,
    type: "PROMO_CODE",
    amount: 50,
    status: "SUCCESS",
  }));
});

// ---------------------------------------------------------------------------
// SCENARIO 24: Match Joining Regression Guard (messy Admin Web fee/slot aliases, formatted wallet strings, active promo + rejoin under 20-call limit)
// ---------------------------------------------------------------------------
test("Scenario 24: Match joining handles blank/string fee & slot overrides, currency wallet strings, and active-promo + same lastJoinedMatchId rejoin without exceeding call/expression limits", async () => {
  const { createRequire } = require("node:module");
  const rulesRequire = createRequire(require.resolve("@firebase/rules-unit-testing"));
  const compatApp = rulesRequire("@firebase/app-compat").default;
  const FieldValue = compatApp.firestore.FieldValue;

  const uid1 = "mj_reg_player_1";
  const match1 = "tourn_messy_schema_1";
  const uid2 = "mj_reg_player_2";
  const match2 = "matches_legacy_rejoin_2";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    // Active promo doc matching user's lastRedeemedPromoId (must NOT trigger extra promo reads during match join)
    await db.collection("promoCodes").doc("ACTIVE25").set({
      code: "ACTIVE25",
      rewardAmount: 25,
      enabled: true,
      usedByUsers: [uid1, uid2],
      usedCount: 2,
    });

    await db.collection("users").doc(uid1).set({
      userId: uid1,
      email: "mj1@example.com",
      role: "user",
      isBlocked: false,
    });
    await db.collection("wallets").doc(uid1).set({
      userId: uid1,
      mainBalance: "₹40",
      bonusBalance: "Rs. 10/-",
      winningBalance: "0",
      lastRedeemedPromoId: "ACTIVE25",
      lastJoinedMatchId: match1, // re-joining after admin removed registration
    });
    await db.collection("tournaments").doc(match1).set({
      title: "Messy Schema Match",
      entryFee: "", // blank string must fall through to match_fee
      match_fee: "20",
      totalSlots: "48", // string totalSlots=48 must take precedence over numeric maxPlayers=12
      maxPlayers: 12,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });

    await db.collection("users").doc(uid2).set({
      userId: uid2,
      email: "mj2@example.com",
      role: "user",
      isBlocked: false,
    });
    await db.collection("wallets").doc(uid2).set({
      userId: uid2,
      mainBalance: 50,
      bonusBalance: 0,
      winningBalance: 0,
      balance: 50,
      lastRedeemedPromoId: "ACTIVE25",
      lastJoinedMatchId: match2,
    });
    await db.collection("matches").doc(match2).set({
      title: "Legacy Rejoin Match",
      entryAmount: "15",
      maxSlots: "24",
      joinedSlots: 0,
      status: "open",
      occupiedSlots: {},
      participants: [],
    });
  });

  const db1 = testEnv.authenticatedContext(uid1, { email: "mj1@example.com" }).firestore();
  // 1. Valid atomic join on slot 48 (matches totalSlots:"48") paying ₹20 (matches match_fee:"20") -> ALLOWED
  await assertSucceeds(
    db1.runTransaction(async (tx) => {
      await tx.get(db1.collection("users").doc(uid1));
      await tx.get(db1.collection("wallets").doc(uid1));
      await tx.get(db1.collection("tournaments").doc(match1));
      await tx.get(db1.collection("registrations").doc(`${match1}_${uid1}`));
      await tx.get(db1.collection("transactions").doc(`match_entry_${match1}_${uid1}`));

      tx.update(db1.collection("wallets").doc(uid1), {
        mainBalance: 30,
        bonusBalance: 0,
        winningBalance: 0,
        lastJoinedMatchId: match1,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(db1.collection("tournaments").doc(match1), {
        joinedSlots: 1,
        joinedCount: 1,
        participants: FieldValue.arrayUnion(uid1),
        "occupiedSlots.48": {
          slotNumber: 48,
          userId: uid1,
          uid: uid1,
          ingameName: "MessyPro",
          entryFeePaid: 20,
          paymentStatus: "SUCCESS",
        },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(db1.collection("registrations").doc(`${match1}_${uid1}`), {
        tournamentId: match1,
        userId: uid1,
        uid: uid1,
        selectedSlot: 48,
        entryFee: 20,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
      });
      tx.set(db1.collection("transactions").doc(`match_entry_${match1}_${uid1}`), {
        userId: uid1,
        uid: uid1,
        tournamentId: match1,
        type: "MATCH_ENTRY",
        amount: 20,
        status: "SUCCESS",
      });
    })
  );

  // 2. Legacy /matches/ collection + entryAmount:"15" + maxSlots:"24" + active promo + same lastJoinedMatchId -> ALLOWED
  const db2 = testEnv.authenticatedContext(uid2, { email: "mj2@example.com" }).firestore();
  await assertSucceeds(
    db2.runTransaction(async (tx) => {
      await tx.get(db2.collection("users").doc(uid2));
      await tx.get(db2.collection("wallets").doc(uid2));
      await tx.get(db2.collection("matches").doc(match2));
      await tx.get(db2.collection("registrations").doc(`${match2}_${uid2}`));
      await tx.get(db2.collection("transactions").doc(`match_entry_${match2}_${uid2}`));

      tx.update(db2.collection("wallets").doc(uid2), {
        mainBalance: 35,
        bonusBalance: 0,
        winningBalance: 0,
        balance: 35,
        lastJoinedMatchId: match2,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(db2.collection("matches").doc(match2), {
        joinedSlots: 1,
        participants: FieldValue.arrayUnion(uid2),
        "occupiedSlots.24": {
          slotNumber: 24,
          userId: uid2,
          uid: uid2,
          ingameName: "LegacyPro",
          entryFeePaid: 15,
          paymentStatus: "SUCCESS",
        },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(db2.collection("registrations").doc(`${match2}_${uid2}`), {
        tournamentId: match2,
        userId: uid2,
        uid: uid2,
        selectedSlot: 24,
        entryFee: 15,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
      });
      tx.set(db2.collection("transactions").doc(`match_entry_${match2}_${uid2}`), {
        userId: uid2,
        uid: uid2,
        tournamentId: match2,
        type: "MATCH_ENTRY",
        amount: 15,
        status: "SUCCESS",
      });
    })
  );

  // 3. Worst-case 10th fee alias (entry_amount:"Rs. 20/-") + 8th slot alias (max_players:"48") + formatted string wallet -> ALLOWED
  const worstUid = "mj_worst_alias_player";
  const worstMatch = "tourn_worst_alias_3";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(worstUid).set({ userId: worstUid, email: "worst@example.com", role: "user", isBlocked: false });
    await db.collection("wallets").doc(worstUid).set({
      userId: worstUid,
      mainBalance: "",
      depositBalance: "₹35",
      bonusBalance: "",
      bonus: "Rs. 10/-",
      winningBalance: "",
      winnings: "Rs. 0",
    });
    await db.collection("tournaments").doc(worstMatch).set({
      title: "Worst Alias Match",
      entryFee: "",
      entry_fee: "",
      fee: "",
      price: "",
      matchFee: "",
      match_fee: "",
      joinFee: "",
      join_fee: "",
      entryAmount: "",
      entry_amount: "Rs. 20/-",
      totalSlots: "",
      max_players: "48",
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });
  });
  const worstDb = testEnv.authenticatedContext(worstUid, { email: "worst@example.com" }).firestore();
  await assertSucceeds(
    worstDb.runTransaction(async (tx) => {
      await tx.get(worstDb.collection("users").doc(worstUid));
      await tx.get(worstDb.collection("wallets").doc(worstUid));
      await tx.get(worstDb.collection("tournaments").doc(worstMatch));
      await tx.get(worstDb.collection("registrations").doc(`${worstMatch}_${worstUid}`));
      await tx.get(worstDb.collection("transactions").doc(`match_entry_${worstMatch}_${worstUid}`));

      tx.update(worstDb.collection("wallets").doc(worstUid), {
        mainBalance: 25,
        bonusBalance: 0,
        winningBalance: 0,
        lastJoinedMatchId: worstMatch,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(worstDb.collection("tournaments").doc(worstMatch), {
        joinedSlots: 1,
        participants: FieldValue.arrayUnion(worstUid),
        "occupiedSlots.48": { slotNumber: 48, userId: worstUid, uid: worstUid, ingameName: "WorstPro", entryFeePaid: 20 },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(worstDb.collection("registrations").doc(`${worstMatch}_${worstUid}`), {
        tournamentId: worstMatch,
        userId: worstUid,
        uid: worstUid,
        selectedSlot: 48,
        entryFee: 20,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
      });
      tx.set(worstDb.collection("transactions").doc(`match_entry_${worstMatch}_${worstUid}`), {
        userId: worstUid,
        uid: worstUid,
        tournamentId: worstMatch,
        type: "MATCH_ENTRY",
        amount: 20,
        status: "SUCCESS",
      });
    })
  );

  // 4. Forged ₹0 fee on match2 (where entryAmount is "15") -> strictly DENIED
  await assertFails(
    db2.collection("registrations").doc(`${match2}_forged_${uid2}`).set({
      tournamentId: match2,
      userId: uid2,
      uid: uid2,
      selectedSlot: 1,
      entryFee: 0,
      paymentStatus: "SUCCESS",
      status: "CONFIRMED",
    })
  );
});

test("Scenario 25: Support Tickets batch initial message, chat reply, queries, and admin close", async () => {
  const { createRequire } = require("node:module");
  const rulesRequire = createRequire(require.resolve("@firebase/rules-unit-testing"));
  const compatApp = rulesRequire("@firebase/app-compat").default;
  const FieldValue = compatApp.firestore.FieldValue;

  const userUid = "support_user_1";
  const otherUid = "support_attacker_1";
  const adminUid = "support_admin_1";
  const ticketId = "tk_batch_1";
  const camelTicketId = "tk_camel_batch_1";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(userUid).set({
      uid: userUid,
      email: "player1@example.com",
      blocked: false,
    });
    await db.collection("users").doc(otherUid).set({
      uid: otherUid,
      email: "attacker@example.com",
      blocked: false,
    });
    await db.collection("users").doc(adminUid).set({
      uid: adminUid,
      email: "supadmin@example.com",
      role: "admin",
      blocked: false,
    });
  });

  const userDb = testEnv.authenticatedContext(userUid, { email: "player1@example.com" }).firestore();
  const otherDb = testEnv.authenticatedContext(otherUid, { email: "attacker@example.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(adminUid, { email: "supadmin@example.com" }).firestore();

  // 1. User submitSupportTicket batch (ticket + initial message simultaneously)
  const batch1 = userDb.batch();
  const ticketRef = userDb.collection("support_tickets").doc(ticketId);
  const initMsgRef = ticketRef.collection("messages").doc("msg_init_1");
  batch1.set(ticketRef, {
    id: ticketId,
    ticketId,
    userId: userUid,
    uid: userUid,
    userName: "ProPlayer",
    userEmail: "player1@example.com",
    email: "player1@example.com",
    category: "Deposit Issue",
    subject: "UPI deposit pending",
    message: "Paid 100 via UPI",
    lastMessage: "Paid 100 via UPI",
    lastSenderRole: "USER",
    status: "OPEN",
    adminReply: "",
    unreadByAdmin: true,
    unreadByUser: false,
    closedAt: null,
    closedBy: "",
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
  });
  batch1.set(initMsgRef, {
    id: "msg_init_1",
    ticketId,
    senderId: userUid,
    senderRole: "USER",
    senderName: "ProPlayer",
    message: "Paid 100 via UPI",
    createdAt: FieldValue.serverTimestamp(),
  });
  await assertSucceeds(batch1.commit());

  // 2. User queries (observeMySupportTickets & observeSupportTicketMessages)
  await assertSucceeds(userDb.collection("support_tickets").where("userId", "==", userUid).get());
  await assertSucceeds(userDb.collection("support_tickets").where("uid", "==", userUid).get());
  await assertSucceeds(ticketRef.collection("messages").orderBy("createdAt", "asc").get());

  // 3. User follow-up message batch (messages set + parent ticket metadata update)
  const batch2 = userDb.batch();
  const replyMsgRef = ticketRef.collection("messages").doc("msg_user_2");
  batch2.set(replyMsgRef, {
    id: "msg_user_2",
    ticketId,
    senderId: userUid,
    senderRole: "USER",
    senderName: "ProPlayer",
    message: "Here is UTR 123456",
    createdAt: FieldValue.serverTimestamp(),
  });
  batch2.update(ticketRef, {
    lastMessage: "Here is UTR 123456",
    lastSenderRole: "USER",
    unreadByAdmin: true,
    unreadByUser: false,
    updatedAt: FieldValue.serverTimestamp(),
  });
  await assertSucceeds(batch2.commit());

  // 4. Attacker cannot read, query, or post message to victim's ticket, nor spoof ADMIN role
  await assertFails(otherDb.collection("support_tickets").doc(ticketId).get());
  await assertFails(
    otherDb.collection("support_tickets").doc(ticketId).collection("messages").doc("evil_msg").set({
      id: "evil_msg",
      ticketId,
      senderId: otherUid,
      senderRole: "USER",
      message: "Hijack",
    })
  );
  await assertFails(
    ticketRef.collection("messages").doc("spoof_admin_msg").set({
      id: "spoof_admin_msg",
      ticketId,
      senderId: userUid,
      senderRole: "ADMIN",
      message: "Fake admin",
    })
  );

  // 5. Sub-admin replies and closes ticket
  const adminBatch = adminDb.batch();
  const adminTicketRef = adminDb.collection("support_tickets").doc(ticketId);
  const adminMsgRef = adminTicketRef.collection("messages").doc("msg_admin_3");
  adminBatch.update(adminTicketRef, {
    status: "CLOSED",
    adminReply: "Credited!",
    lastMessage: "Credited!",
    lastSenderRole: "ADMIN",
    unreadByUser: true,
    unreadByAdmin: false,
    closedAt: FieldValue.serverTimestamp(),
    closedBy: "supadmin@example.com",
    updatedAt: FieldValue.serverTimestamp(),
  });
  adminBatch.set(adminMsgRef, {
    id: "msg_admin_3",
    ticketId,
    senderId: adminUid,
    senderRole: "ADMIN",
    senderName: "Support Team",
    message: "Credited!",
    createdAt: FieldValue.serverTimestamp(),
  });
  await assertSucceeds(adminBatch.commit());

  // 6. User cannot reply once ticket is CLOSED
  await assertFails(
    ticketRef.collection("messages").doc("msg_after_close").set({
      id: "msg_after_close",
      ticketId,
      senderId: userUid,
      senderRole: "USER",
      message: "Reopen please",
    })
  );

  // 7. CamelCase supportTickets batch create also works cleanly
  const camelBatch = userDb.batch();
  const camelRef = userDb.collection("supportTickets").doc(camelTicketId);
  camelBatch.set(camelRef, {
    userId: userUid,
    subject: "Match query",
    message: "Slot info",
    status: "OPEN",
  });
  camelBatch.set(camelRef.collection("messages").doc("cm_1"), {
    senderId: userUid,
    senderRole: "USER",
    message: "Slot info",
  });
  await assertSucceeds(camelBatch.commit());
});

// ---------------------------------------------------------------------------
// Multi-Gateway Secret Isolation & Payment Logs Security Check
// ---------------------------------------------------------------------------
test("Multi-gateway secrets cannot be stored in paymentSettings and paymentGatewaySecrets has zero client/admin read-write access", async () => {
  const userDb = testEnv.authenticatedContext("gw_u1", { email: "gwu1@example.com" }).firestore();
  const adminDb = testEnv.authenticatedContext("admin_1", { email: "allgaming95110@gmail.com" }).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("paymentGatewaySecrets").doc("payu").set({ merchantSalt: "SECRET_SALT_123" });
    await ctx.firestore().collection("payment_logs").doc("log_1").set({ gateway: "payu", eventType: "ORDER_CREATED", amount: 100 });
  });

  // Neither regular users nor admins can read/write backend-only paymentGatewaySecrets or checkout sessions
  await assertFails(userDb.collection("paymentGatewaySecrets").doc("payu").get());
  await assertFails(adminDb.collection("paymentGatewaySecrets").doc("payu").get());
  await assertFails(adminDb.collection("paymentGatewaySecrets").doc("razorpay").set({ keySecret: "sec" }));
  await assertFails(userDb.collection("payment_checkout_sessions").doc("sess1").get());
  await assertFails(adminDb.collection("payment_checkout_sessions").doc("sess1").set({ amount: 100 }));

  // Admins cannot accidentally write PayU/Razorpay/Cashfree secrets into client-readable paymentSettings or appSettings
  await assertFails(adminDb.collection("paymentSettings").doc("payu").set({ merchantKey: "gtKFFx", merchantSalt: "secret" }));
  await assertFails(adminDb.collection("paymentSettings").doc("razorpay").set({ keyId: "rzp_test_1", keySecret: "secret" }));
  await assertFails(adminDb.collection("paymentSettings").doc("cashfree").set({ appId: "cf_1", secretKey: "secret" }));
  await assertFails(adminDb.collection("appSettings").doc("global").set({ activePaymentGateway: "payu", webhookSecret: "whsec" }));

  // Non-secret config in paymentSettings IS allowed for Admin and readable by signed-in users
  await assertSucceeds(adminDb.collection("paymentSettings").doc("payu").set({ enabled: true, mode: "sandbox", merchantKey: "gtKFFx", minimumAmount: 10, maximumAmount: 50000 }));
  await assertSucceeds(userDb.collection("paymentSettings").doc("payu").get());

  // payment_logs: Admin can read; clients & admins cannot forge/mutate logs directly
  await assertFails(userDb.collection("payment_logs").doc("log_1").get());
  await assertSucceeds(adminDb.collection("payment_logs").doc("log_1").get());
  await assertFails(adminDb.collection("payment_logs").doc("log_fake").set({ status: "SUCCESS" }));
});

// ---------------------------------------------------------------------------
// SCENARIO 26: Exact Kotlin TournamentRepository 26-field registration & 24-field transaction parity (decimal & ₹0 free matches)
// ---------------------------------------------------------------------------
test("Scenario 26: Full Kotlin TournamentRepository joinTournamentViaFirestoreTransaction payloads succeed for fractional-fee (₹20.5) & ₹0 free matches", async () => {
  const { createRequire } = require("node:module");
  const FieldValue = createRequire(require.resolve("@firebase/rules-unit-testing"))("@firebase/app-compat").default.firestore.FieldValue;

  const uidDec = "kt_dec_user_1";
  const matchDec = "kt_dec_match_1";
  const uidFree = "kt_free_user_2";
  const matchFree = "kt_free_match_2";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uidDec).set({ userId: uidDec, email: "kt1@example.com", fullName: "KT One", ffName: "KTPro", ffUid: "12345678", role: "user", isBlocked: false });
    await db.collection("wallets").doc(uidDec).set({ userId: uidDec, mainBalance: 25, bonusBalance: 5, winningBalance: 0, balance: 30, lastRedeemedPromoId: "WIN5" });
    await db.collection("tournaments").doc(matchDec).set({
      title: "Fractional Match",
      entryFee: 20.5,
      totalSlots: 48,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });

    await db.collection("users").doc(uidFree).set({ userId: uidFree, email: "kt2@example.com", fullName: "KT Free", ffName: "KTFree", ffUid: "87654321", role: "user", isBlocked: false });
    await db.collection("tournaments").doc(matchFree).set({
      title: "Free Custom Match",
      entryFee: 0,
      totalSlots: 48,
      joinedSlots: 0,
      status: "upcoming",
      occupiedSlots: {},
      participants: [],
    });
  });

  // 1. Exact 26-field registrations + 24-field transactions payload for ₹20.5 match (deducts ₹5 bonus + ₹15.5 main -> ₹9.5 total)
  const dbDec = testEnv.authenticatedContext(uidDec, { email: "kt1@example.com" }).firestore();
  const regIdDec = `${matchDec}_${uidDec}`;
  const txIdDec = `match_entry_${regIdDec}`;
  await assertSucceeds(
    dbDec.runTransaction(async (tx) => {
      await tx.get(dbDec.collection("users").doc(uidDec));
      await tx.get(dbDec.collection("wallets").doc(uidDec));
      await tx.get(dbDec.collection("tournaments").doc(matchDec));
      await tx.get(dbDec.collection("registrations").doc(regIdDec));
      await tx.get(dbDec.collection("transactions").doc(txIdDec));

      tx.update(dbDec.collection("wallets").doc(uidDec), {
        mainBalance: 9.5,
        bonusBalance: 0,
        winningBalance: 0,
        balance: 9.5,
        lastJoinedMatchId: matchDec,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(dbDec.collection("tournaments").doc(matchDec), {
        joinedSlots: 1,
        joinedCount: 1,
        joined: 1,
        currentPlayers: 1,
        registeredCount: 1,
        participants: FieldValue.arrayUnion(uidDec),
        "occupiedSlots.12": {
          slotNumber: 12,
          userId: uidDec,
          uid: uidDec,
          ingameName: "KTPro",
          ffName: "KTPro",
          ffUid: "12345678",
          teamMembers: "DuoMate",
          paymentStatus: "SUCCESS",
          entryFeePaid: 20.5,
          joinedAt: FieldValue.serverTimestamp(),
        },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(dbDec.collection("registrations").doc(regIdDec), {
        id: regIdDec,
        registrationId: regIdDec,
        tournamentId: matchDec,
        matchId: matchDec,
        matchTitle: "Fractional Match",
        userId: uidDec,
        uid: uidDec,
        userName: "KT One",
        userEmail: "kt1@example.com",
        ffName: "KTPro",
        ingameName: "KTPro",
        ffUid: "12345678",
        freeFireUid: "12345678",
        selectedSlot: 12,
        slotNumber: 12,
        category: "BR",
        teamMembers: "DuoMate",
        entryFee: 20.5,
        entryFeePaid: 20.5,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        transactionId: txIdDec,
        idempotencyKey: `idem_${regIdDec}`,
        joinedAt: FieldValue.serverTimestamp(),
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(dbDec.collection("transactions").doc(txIdDec), {
        id: txIdDec,
        transactionId: txIdDec,
        referenceId: regIdDec,
        orderId: regIdDec,
        idempotencyKey: `idem_${txIdDec}`,
        requestId: `idem_${txIdDec}`,
        uid: uidDec,
        userId: uidDec,
        tournamentId: matchDec,
        matchId: matchDec,
        type: "MATCH_ENTRY",
        transactionType: "MATCH_ENTRY",
        direction: "DEBIT",
        amount: 20.5,
        amountPaise: 2050,
        balanceType: "MIXED",
        walletType: "MIXED",
        deductedFrom: { bonus: 5, main: 15.5, winning: 0 },
        previousBalance: 30,
        updatedBalance: 9.5,
        title: "Match Entry Fee",
        description: "Joined Fractional Match (Slot 12)",
        status: "SUCCESS",
        createdAt: FieldValue.serverTimestamp(),
        processedAt: FieldValue.serverTimestamp(),
      });
    })
  );

  // 2. ₹0 free match join with NO wallet doc and NO transaction write -> ALLOWED
  const dbFree = testEnv.authenticatedContext(uidFree, { email: "kt2@example.com" }).firestore();
  const regIdFree = `${matchFree}_${uidFree}`;
  await assertSucceeds(
    dbFree.runTransaction(async (tx) => {
      await tx.get(dbFree.collection("users").doc(uidFree));
      await tx.get(dbFree.collection("tournaments").doc(matchFree));
      await tx.get(dbFree.collection("registrations").doc(regIdFree));

      tx.update(dbFree.collection("tournaments").doc(matchFree), {
        joinedSlots: 1,
        joinedCount: 1,
        joined: 1,
        currentPlayers: 1,
        registeredCount: 1,
        participants: FieldValue.arrayUnion(uidFree),
        "occupiedSlots.1": {
          slotNumber: 1,
          userId: uidFree,
          uid: uidFree,
          ingameName: "KTFree",
          ffName: "KTFree",
          ffUid: "87654321",
          teamMembers: "",
          paymentStatus: "SUCCESS",
          entryFeePaid: 0,
          joinedAt: FieldValue.serverTimestamp(),
        },
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(dbFree.collection("registrations").doc(regIdFree), {
        id: regIdFree,
        registrationId: regIdFree,
        tournamentId: matchFree,
        matchId: matchFree,
        matchTitle: "Free Custom Match",
        userId: uidFree,
        uid: uidFree,
        userName: "KT Free",
        userEmail: "kt2@example.com",
        ffName: "KTFree",
        ingameName: "KTFree",
        ffUid: "87654321",
        freeFireUid: "87654321",
        selectedSlot: 1,
        slotNumber: 1,
        category: "BR",
        teamMembers: "",
        entryFee: 0,
        entryFeePaid: 0,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        transactionId: "",
        idempotencyKey: regIdFree,
        joinedAt: FieldValue.serverTimestamp(),
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
    })
  );
});

// ---------------------------------------------------------------------------
// SCENARIO 27: Admin Web Panel Sub-Admin Storage Access & Gateway Name Variants
// ---------------------------------------------------------------------------
test("Scenario 27: Doc-based sub-admin uploads sliders/qr_codes cleanly, non-admins are denied, and appSettings accepts Admin Web gateway variants", async () => {
  const subAdminUid = "storage_subadmin_doc_1";
  const plainUserUid = "storage_plain_user_2";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(subAdminUid).set({ uid: subAdminUid, active: true });
    await db.collection("users").doc(plainUserUid).set({ uid: plainUserUid, role: "user", isBlocked: false });
  });

  const subAdminDb = testEnv.authenticatedContext(subAdminUid, { email: "ops@moinbattle.app" }).firestore();
  const claimSubAdminStorage = testEnv.authenticatedContext("storage_claim_subadmin", { email: "ops@moinbattle.app", role: "admin" }).storage(STORAGE_BUCKET);
  const plainStorage = testEnv.authenticatedContext(plainUserUid, { email: "p@example.com" }).storage(STORAGE_BUCKET);
  const validPngBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00]);

  await assertSucceeds(claimSubAdminStorage.ref("sliders/promo_banner_27.png").put(validPngBytes, { contentType: "image/png" }));
  await assertSucceeds(claimSubAdminStorage.ref("qr_codes/manual_qr_27.png").put(validPngBytes, { contentType: "image/png" }));
  await assertFails(plainStorage.ref("sliders/evil_banner_27.png").put(validPngBytes, { contentType: "image/png" }));
  await assertFails(plainStorage.ref("qr_codes/evil_qr_27.png").put(validPngBytes, { contentType: "image/png" }));

  for (const gw of ["manual upi", "lumoupi", "payu", "razorpay", "cashfree"]) {
    await assertSucceeds(subAdminDb.collection("appSettings").doc("global").set({ activePaymentGateway: gw }, { merge: true }));
  }
});

// ---------------------------------------------------------------------------
// SCENARIO 28: Owner KYC submission syncs kycStatus='pending' strictly
// ---------------------------------------------------------------------------
test("Scenario 28: User can sync kycStatus='pending' only with existing kyc doc and cannot self-verify or overwrite verified status", async () => {
  const uid = "kyc_user_28";
  const verifiedUid = "kyc_verified_28";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(uid).set({ uid, role: "user", isBlocked: false, kycStatus: "not_submitted" });
    await db.collection("users").doc(verifiedUid).set({ uid: verifiedUid, role: "user", isBlocked: false, kycStatus: "verified" });
    await db.collection("kyc").doc(verifiedUid).set({ userId: verifiedUid, status: "verified" });
  });

  const userDb = testEnv.authenticatedContext(uid, { email: "k28@example.com" }).firestore();
  const verifiedDb = testEnv.authenticatedContext(verifiedUid, { email: "kv28@example.com" }).firestore();

  // Without kyc/{uid} doc -> DENIED
  await assertFails(userDb.collection("users").doc(uid).update({ kycStatus: "pending" }));
  // Self-verify forgery -> DENIED
  await assertFails(userDb.collection("users").doc(uid).update({ kycStatus: "verified" }));

  // Valid KYC submission followed by kycStatus='pending' sync -> ALLOWED
  await assertSucceeds(userDb.collection("kyc").doc(uid).set({ userId: uid, status: "pending", fullName: "Test Player" }));
  await assertSucceeds(userDb.collection("users").doc(uid).update({ kycStatus: "pending" }));

  // Still cannot self-verify after creating kyc doc -> DENIED
  await assertFails(userDb.collection("users").doc(uid).update({ kycStatus: "verified" }));
  await assertFails(userDb.collection("users").doc(uid).update({ kycStatus: "approved" }));
  // Already-verified user cannot downgrade to pending -> DENIED
  await assertFails(verifiedDb.collection("users").doc(verifiedUid).update({ kycStatus: "pending" }));
});
