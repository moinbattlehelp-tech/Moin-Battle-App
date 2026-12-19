"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const {
  INSUFFICIENT_BALANCE_MESSAGE,
  extractTrustedEntryFeePaise,
  extractAuthoritativeWalletPaise,
  computeExactDeductionPaise,
  executeSecureMatchJoin,
} = require("./matchJoinService");

/**
 * Transactional in-memory Firestore harness with atomic commit/rollback
 * and serialized transaction locking to accurately test concurrent double-click
 * and multi-user slot race conditions.
 */
function createTransactionalMockDb(initialCollections = {}, options = {}) {
  const store = new Map();
  for (const [col, docs] of Object.entries(initialCollections)) {
    const colMap = new Map();
    for (const [id, data] of Object.entries(docs)) {
      colMap.set(id, structuredClone(data));
    }
    store.set(col, colMap);
  }

  let txQueue = Promise.resolve();
  let commitCounter = 0;

  function getDocData(col, id) {
    const colMap = store.get(col);
    if (!colMap || !colMap.has(id)) return null;
    return structuredClone(colMap.get(id));
  }

  function setDocData(col, id, data, merge) {
    if (!store.has(col)) store.set(col, new Map());
    const colMap = store.get(col);
    if (merge && colMap.has(id)) {
      colMap.set(id, { ...colMap.get(id), ...structuredClone(data) });
    } else {
      colMap.set(id, structuredClone(data));
    }
  }

  function makeRef(col, id) {
    return {
      collection: col,
      id,
      path: `${col}/${id}`,
      async get() {
        const data = getDocData(col, id);
        return {
          id,
          exists: data !== null,
          data: () => (data !== null ? structuredClone(data) : undefined),
        };
      },
    };
  }

  const db = {
    collection(col) {
      return {
        doc(id) {
          return makeRef(col, id);
        },
      };
    },
    runTransaction(fn) {
      const run = txQueue.then(async () => {
        const pendingWrites = [];
        const tx = {
          async get(ref) {
            const data = getDocData(ref.collection, ref.id);
            return {
              id: ref.id,
              exists: data !== null,
              data: () => (data !== null ? structuredClone(data) : undefined),
            };
          },
          set(ref, data, opts = {}) {
            pendingWrites.push({ op: "set", ref, data: structuredClone(data), merge: Boolean(opts && opts.merge) });
          },
          update(ref, data) {
            pendingWrites.push({ op: "update", ref, data: structuredClone(data) });
          },
        };

        const result = await fn(tx);

        // Simulate atomic commit failure when requested (all writes must roll back)
        commitCounter += 1;
        if (typeof options.failOnCommit === "function" && options.failOnCommit(commitCounter, pendingWrites)) {
          throw new Error("Simulated Firestore transaction commit failure");
        }

        // Apply all staged writes atomically
        for (const w of pendingWrites) {
          if (w.op === "update") {
            const existing = getDocData(w.ref.collection, w.ref.id);
            if (existing === null) {
              throw new Error(`Document not found for update: ${w.ref.path}`);
            }
            setDocData(w.ref.collection, w.ref.id, w.data, true);
          } else {
            setDocData(w.ref.collection, w.ref.id, w.data, w.merge);
          }
        }
        return result;
      });
      txQueue = run.catch(() => {});
      return run;
    },
    dump(col) {
      const colMap = store.get(col);
      if (!colMap) return {};
      const out = {};
      for (const [k, v] of colMap.entries()) {
        out[k] = structuredClone(v);
      }
      return out;
    },
  };
  return db;
}

function makeOpenMatch(overrides = {}) {
  const futureMs = Date.now() + 60 * 60 * 1000;
  return {
    title: "BR Full Map Solo ~ Match #10",
    category: "BR Full Map Solo",
    entryFee: 20,
    totalSlots: 48,
    joinedSlots: 0,
    joinedCount: 0,
    status: "upcoming",
    isPublished: true,
    visible: true,
    active: true,
    registrationOpen: true,
    roomReleased: false,
    matchStartTimestamp: futureMs,
    occupiedSlots: {},
    participants: [],
    ...overrides,
  };
}

function makeUser(uid, extra = {}) {
  return {
    userId: uid,
    uid,
    email: `${uid}@moinbattle.com`,
    fullName: `Player ${uid}`,
    ffName: `FF_${uid}`,
    ffUid: "1234567890",
    role: "user",
    isBlocked: false,
    accountStatus: "active",
    ...extra,
  };
}

// ---------------------------------------------------------------------------
// TEST 1: ₹10 balance + ₹20 entry fee = REJECT (No booking, no slot, no deduction)
// ---------------------------------------------------------------------------
test("Scenario 1: ₹10 wallet balance + ₹20 entry fee is strictly REJECTED with zero deduction and zero slot reservation", async () => {
  const db = createTransactionalMockDb({
    users: { u10: makeUser("u10", { balance: 500, walletBalance: 500, mainBalance: 500 }) }, // stale inflated users doc must be ignored!
    wallets: { u10: { userId: "u10", mainBalance: 10, bonusBalance: 0, winningBalance: 0 } },
    tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
  });

  await assert.rejects(
    () =>
      executeSecureMatchJoin({
        db,
        uid: "u10",
        tournamentId: "m20",
        slotNumber: 1,
        ingameName: "FF_u10",
      }),
    (err) => {
      assert.equal(err.httpStatus, 400);
      assert.equal(err.code, "INSUFFICIENT_BALANCE");
      assert.equal(err.message, INSUFFICIENT_BALANCE_MESSAGE);
      return true;
    }
  );

  // Verify NO deduction, NO booking, NO slot reservation, NO transaction record
  assert.equal(db.dump("wallets").u10.mainBalance, 10);
  assert.deepEqual(db.dump("registrations"), {});
  assert.deepEqual(db.dump("transactions"), {});
  assert.equal(db.dump("tournaments").m20.joinedSlots, 0);
  assert.deepEqual(db.dump("tournaments").m20.occupiedSlots, {});
  assert.deepEqual(db.dump("tournaments").m20.participants, []);
});

// ---------------------------------------------------------------------------
// TEST 2: ₹19 balance + ₹20 entry fee (and ₹0 / ₹19.99) = REJECT
// ---------------------------------------------------------------------------
test("Scenario 2: ₹19, ₹19.99, and ₹0 wallet balances for ₹20 entry fee are all REJECTED", async () => {
  for (const [uid, mainBal] of [
    ["u19", 19],
    ["u1999", 19.99],
    ["u0", 0],
  ]) {
    const db = createTransactionalMockDb({
      users: { [uid]: makeUser(uid) },
      wallets: { [uid]: { userId: uid, mainBalance: mainBal, bonusBalance: 0, winningBalance: 0 } },
      tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
    });

    await assert.rejects(
      () =>
        executeSecureMatchJoin({
          db,
          uid,
          tournamentId: "m20",
          slotNumber: 3,
          ingameName: `FF_${uid}`,
        }),
      (err) => {
        assert.equal(err.code, "INSUFFICIENT_BALANCE");
        assert.equal(err.message, INSUFFICIENT_BALANCE_MESSAGE);
        return true;
      }
    );

    assert.equal(db.dump("wallets")[uid].mainBalance, mainBal);
    assert.deepEqual(db.dump("registrations"), {});
    assert.equal(db.dump("tournaments").m20.joinedSlots, 0);
    assert.deepEqual(db.dump("tournaments").m20.occupiedSlots, {});
  }
});

// ---------------------------------------------------------------------------
// TEST 3: ₹20 balance + ₹20 entry fee = SUCCESS
// ---------------------------------------------------------------------------
test("Scenario 3: ₹20 wallet balance + ₹20 entry fee SUCCEEDS, deducts to ₹0, reserves slot, creates booking & tx", async () => {
  const db = createTransactionalMockDb({
    users: { u20: makeUser("u20") },
    wallets: { u20: { userId: "u20", mainBalance: 20, bonusBalance: 0, winningBalance: 0 } },
    tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
  });

  const res = await executeSecureMatchJoin({
    db,
    uid: "u20",
    tournamentId: "m20",
    slotNumber: 4,
    ingameName: "MoinExact20",
    idempotencyKey: "req_u20_1",
  });

  assert.equal(res.success, true);
  assert.equal(res.entryFee, 20);
  assert.equal(res.remainingBalance, 0);
  assert.equal(res.slotNumber, 4);
  assert.equal(res.paymentStatus, "SUCCESS");
  assert.equal(res.status, "CONFIRMED");

  const wallet = db.dump("wallets").u20;
  assert.equal(wallet.mainBalance, 0);
  assert.equal(wallet.totalBalance, 0);

  const user = db.dump("users").u20;
  assert.equal(user.walletBalance, 0);
  assert.equal(user.mainBalance, 0);

  const match = db.dump("tournaments").m20;
  assert.equal(match.joinedSlots, 1);
  assert.equal(match.occupiedSlots["4"].userId, "u20");
  assert.equal(match.occupiedSlots["4"].paymentStatus, "SUCCESS");
  assert.deepEqual(match.participants, ["u20"]);

  const reg = db.dump("registrations")["m20_u20"];
  assert.equal(reg.entryFee, 20);
  assert.equal(reg.entryFeePaid, 20);
  assert.equal(reg.selectedSlot, 4);
  assert.equal(reg.slotNumber, 4);
  assert.equal(reg.paymentStatus, "SUCCESS");
  assert.equal(reg.status, "CONFIRMED");

  const tx = db.dump("transactions")["match_entry_m20_u20"];
  assert.equal(tx.type, "MATCH_ENTRY");
  assert.equal(tx.amount, 20);
  assert.equal(tx.amountPaise, 2000);
  assert.equal(tx.status, "SUCCESS");
  assert.equal(tx.updatedBalance, 0);
});

// ---------------------------------------------------------------------------
// TEST 4: ₹50 balance + ₹20 entry fee = SUCCESS (₹30 remaining)
// ---------------------------------------------------------------------------
test("Scenario 4: ₹50 wallet balance + ₹20 entry fee SUCCEEDS with ₹30 remaining and preserves wallet breakdown", async () => {
  const db = createTransactionalMockDb({
    users: { u50: makeUser("u50") },
    wallets: { u50: { userId: "u50", mainBalance: 35, bonusBalance: 5, winningBalance: 10 } },
    tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
  });

  const res = await executeSecureMatchJoin({
    db,
    uid: "u50",
    tournamentId: "m20",
    slotNumber: 2,
    ingameName: "Moin50",
    idempotencyKey: "req_u50_1",
  });

  assert.equal(res.success, true);
  assert.equal(res.remainingBalance, 30);

  // Bonus (5) + Main (15) deducted; Winning (10) untouched!
  const wallet = db.dump("wallets").u50;
  assert.equal(wallet.bonusBalance, 0);
  assert.equal(wallet.mainBalance, 20);
  assert.equal(wallet.winningBalance, 10);
  assert.equal(wallet.totalBalance, 30);
});

// ---------------------------------------------------------------------------
// TEST 5: Double-click Join = ONLY ONE booking and ONLY ONE deduction
// ---------------------------------------------------------------------------
test("Scenario 5: Double-click Join (concurrent same idempotencyKey + repeat click) produces ONLY ONE booking and ONE ₹20 deduction", async () => {
  const db = createTransactionalMockDb({
    users: { uDup: makeUser("uDup") },
    wallets: { uDup: { userId: "uDup", mainBalance: 50, bonusBalance: 0, winningBalance: 0 } },
    tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
  });

  const [r1, r2] = await Promise.all([
    executeSecureMatchJoin({
      db,
      uid: "uDup",
      tournamentId: "m20",
      slotNumber: 5,
      ingameName: "DoubleClickPro",
      idempotencyKey: "same_click_key_123",
    }),
    executeSecureMatchJoin({
      db,
      uid: "uDup",
      tournamentId: "m20",
      slotNumber: 5,
      ingameName: "DoubleClickPro",
      idempotencyKey: "same_click_key_123",
    }),
  ]);

  assert.equal(r1.success, true);
  assert.equal(r2.success, true);
  assert.equal(r1.idempotentReplay, false);
  assert.equal(r2.idempotentReplay, true);

  // Even a third attempt with a brand new idempotencyKey is rejected as ALREADY_JOINED
  await assert.rejects(
    () =>
      executeSecureMatchJoin({
        db,
        uid: "uDup",
        tournamentId: "m20",
        slotNumber: 6,
        ingameName: "DoubleClickPro",
        idempotencyKey: "different_key_999",
      }),
    (err) => {
      assert.equal(err.httpStatus, 409);
      assert.equal(err.code, "ALREADY_JOINED");
      return true;
    }
  );

  // Exactly ONE deduction (50 - 20 = 30), ONE booking, ONE slot, ONE transaction
  assert.equal(db.dump("wallets").uDup.mainBalance, 30);
  assert.equal(Object.keys(db.dump("registrations")).length, 1);
  assert.equal(Object.keys(db.dump("transactions")).length, 1);
  assert.equal(db.dump("tournaments").m20.joinedSlots, 1);
});

// ---------------------------------------------------------------------------
// TEST 6: Two users requesting the same slot = ONLY ONE successful booking
// ---------------------------------------------------------------------------
test("Scenario 6: Two users requesting the same slot concurrently results in ONLY ONE booking and ZERO deduction for the loser", async () => {
  const db = createTransactionalMockDb({
    users: {
      uA: makeUser("uA"),
      uB: makeUser("uB"),
    },
    wallets: {
      uA: { userId: "uA", mainBalance: 50, bonusBalance: 0, winningBalance: 0 },
      uB: { userId: "uB", mainBalance: 50, bonusBalance: 0, winningBalance: 0 },
    },
    tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
  });

  const settled = await Promise.allSettled([
    executeSecureMatchJoin({
      db,
      uid: "uA",
      tournamentId: "m20",
      slotNumber: 7,
      ingameName: "PlayerA",
      idempotencyKey: "key_uA_slot7",
    }),
    executeSecureMatchJoin({
      db,
      uid: "uB",
      tournamentId: "m20",
      slotNumber: 7,
      ingameName: "PlayerB",
      idempotencyKey: "key_uB_slot7",
    }),
  ]);

  const fulfilled = settled.filter((s) => s.status === "fulfilled");
  const rejected = settled.filter((s) => s.status === "rejected");
  assert.equal(fulfilled.length, 1);
  assert.equal(rejected.length, 1);
  assert.equal(rejected[0].reason.httpStatus, 409);
  assert.equal(rejected[0].reason.code, "SLOT_TAKEN");

  // Winner has ₹30 left, loser still has full ₹50 untouched
  const winnerUid = fulfilled[0].value.registrationId.endsWith("_uA") ? "uA" : "uB";
  const loserUid = winnerUid === "uA" ? "uB" : "uA";
  assert.equal(db.dump("wallets")[winnerUid].mainBalance, 30);
  assert.equal(db.dump("wallets")[loserUid].mainBalance, 50);
  assert.equal(Object.keys(db.dump("registrations")).length, 1);
  assert.equal(db.dump("tournaments").m20.joinedSlots, 1);
  assert.equal(db.dump("tournaments").m20.occupiedSlots["7"].userId, winnerUid);
});

// ---------------------------------------------------------------------------
// TEST 7: Failed booking = NO wallet deduction (rollback + blocked/deadline/full)
// ---------------------------------------------------------------------------
test("Scenario 7: Failed booking (commit error, blocked account, deadline passed, or match full) causes ZERO wallet deduction", async () => {
  // 7a. Simulated Firestore commit failure rolls back everything atomically
  const failingDb = createTransactionalMockDb(
    {
      users: { uFail: makeUser("uFail") },
      wallets: { uFail: { userId: "uFail", mainBalance: 50, bonusBalance: 0, winningBalance: 0 } },
      tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
    },
    { failOnCommit: () => true }
  );

  await assert.rejects(() =>
    executeSecureMatchJoin({
      db: failingDb,
      uid: "uFail",
      tournamentId: "m20",
      slotNumber: 1,
      ingameName: "FailSafe",
    })
  );
  assert.equal(failingDb.dump("wallets").uFail.mainBalance, 50);
  assert.deepEqual(failingDb.dump("registrations"), {});
  assert.equal(failingDb.dump("tournaments").m20.joinedSlots, 0);

  // 7b. Blocked user is rejected with zero deduction
  const blockedDb = createTransactionalMockDb({
    users: { uBlk: makeUser("uBlk", { isBlocked: true, accountStatus: "blocked" }) },
    wallets: { uBlk: { userId: "uBlk", mainBalance: 100, bonusBalance: 0, winningBalance: 0 } },
    tournaments: { m20: makeOpenMatch({ entryFee: 20 }) },
  });
  await assert.rejects(
    () => executeSecureMatchJoin({ db: blockedDb, uid: "uBlk", tournamentId: "m20", slotNumber: 1 }),
    (err) => err.code === "ACCOUNT_BLOCKED" && err.httpStatus === 403
  );
  assert.equal(blockedDb.dump("wallets").uBlk.mainBalance, 100);
  assert.deepEqual(blockedDb.dump("registrations"), {});

  // 7c. Past joining deadline is rejected with zero deduction
  const expiredDb = createTransactionalMockDb({
    users: { uExp: makeUser("uExp") },
    wallets: { uExp: { userId: "uExp", mainBalance: 100, bonusBalance: 0, winningBalance: 0 } },
    tournaments: { mExp: makeOpenMatch({ entryFee: 20, matchStartTimestamp: Date.now() - 60_000 }) },
  });
  await assert.rejects(
    () => executeSecureMatchJoin({ db: expiredDb, uid: "uExp", tournamentId: "mExp", slotNumber: 1 }),
    (err) => err.code === "DEADLINE_PASSED"
  );
  assert.equal(expiredDb.dump("wallets").uExp.mainBalance, 100);
  assert.deepEqual(expiredDb.dump("registrations"), {});
});

// ---------------------------------------------------------------------------
// TEST 8: Anti-bypass checks — Admin Web entry_fee alias, legacy matches collection, missing wallet
// ---------------------------------------------------------------------------
test("Scenario 8: Insufficient balance with Admin Web alias entry_fee='₹20' or legacy matches collection reserves NO slot and deducts ₹0", async () => {
  assert.equal(extractTrustedEntryFeePaise({ entry_fee: "₹20" }), 2000);
  assert.equal(extractTrustedEntryFeePaise({ fee: "20" }), 2000);
  assert.equal(extractAuthoritativeWalletPaise(null, false).totalPaise, 0);
  assert.equal(computeExactDeductionPaise({ mainPaise: 1000, bonusPaise: 0, winningPaise: 0 }, 2000).sufficient, false);

  const db = createTransactionalMockDb({
    users: { uAlias: makeUser("uAlias") },
    wallets: { uAlias: { userId: "uAlias", mainBalance: 10, bonusBalance: 0, winningBalance: 0 } },
    matches: { legacy_m20: makeOpenMatch({ entryFee: undefined, entry_fee: "₹20" }) },
  });

  await assert.rejects(
    () =>
      executeSecureMatchJoin({
        db,
        uid: "uAlias",
        tournamentId: "legacy_m20",
        slotNumber: 1,
        ingameName: "NoBypass",
      }),
    (err) => err.code === "INSUFFICIENT_BALANCE" && err.message === INSUFFICIENT_BALANCE_MESSAGE
  );

  assert.equal(db.dump("wallets").uAlias.mainBalance, 10);
  assert.deepEqual(db.dump("registrations"), {});
  assert.deepEqual(db.dump("matches").legacy_m20.occupiedSlots, {});
});
