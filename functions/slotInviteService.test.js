"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const {
  SLOT_INVITE_TTL_MS,
  resolveSlotInviteMode,
  executeSearchPlayerByFfUid,
  executeSendMatchSlotInvite,
  executeAcceptMatchSlotInvite,
  executeRejectMatchSlotInvite,
  executeExpireStaleSlotInvites,
  hashFfUid,
} = require("./slotInviteService");
const { executeSecureMatchJoin } = require("./matchJoinService");

function createMockFirestore(initialCollections = {}) {
  const store = new Map();
  const clone = (v) => (v === undefined ? undefined : JSON.parse(JSON.stringify(v)));
  const ensure = (name) => {
    if (!store.has(name)) store.set(name, new Map());
    return store.get(name);
  };
  for (const [cName, docs] of Object.entries(initialCollections)) {
    const col = ensure(cName);
    for (const [id, data] of Object.entries(docs)) col.set(id, clone(data));
  }

  function docRef(colName, docId) {
    return {
      colName,
      id: docId,
      async get() {
        const col = ensure(colName);
        const exists = col.has(docId);
        return { id: docId, exists, data: () => (exists ? clone(col.get(docId)) : undefined) };
      },
      async set(data, opts = {}) {
        const col = ensure(colName);
        if (opts && opts.merge && col.has(docId)) {
          col.set(docId, { ...clone(col.get(docId)), ...clone(data) });
        } else {
          col.set(docId, clone(data));
        }
      },
    };
  }

  function queryObj(colName, filters = [], maxLimit = Infinity) {
    return {
      where(field, op, value) {
        return queryObj(colName, [...filters, { field, op, value }], maxLimit);
      },
      limit(n) {
        return queryObj(colName, filters, n);
      },
      async get() {
        const col = ensure(colName);
        const docs = [];
        for (const [id, data] of col.entries()) {
          let ok = true;
          for (const f of filters) {
            if (f.op === "==" && data[f.field] !== f.value) {
              ok = false;
              break;
            }
          }
          if (ok) {
            docs.push({ id, exists: true, data: () => clone(data) });
            if (docs.length >= maxLimit) break;
          }
        }
        return { docs, empty: docs.length === 0, size: docs.length };
      },
    };
  }

  return {
    _dump(colName, docId) {
      const col = ensure(colName);
      return col.has(docId) ? clone(col.get(docId)) : null;
    },
    _all(colName) {
      return Array.from(ensure(colName).entries()).map(([id, data]) => ({ id, ...clone(data) }));
    },
    collection(colName) {
      return {
        doc: (docId) => docRef(colName, docId),
        where: (field, op, value) => queryObj(colName, [{ field, op, value }]),
      };
    },
    async runTransaction(fn) {
      const ops = [];
      const tx = {
        async get(ref) {
          return ref.get();
        },
        set(ref, data, opts = {}) {
          ops.push({ type: "set", ref, data: clone(data), opts });
        },
        update(ref, patch) {
          ops.push({ type: "update", ref, patch: clone(patch) });
        },
        delete(ref) {
          ops.push({ type: "delete", ref });
        },
      };
      const result = await fn(tx);
      for (const op of ops) {
        const col = ensure(op.ref.colName);
        if (op.type === "set") {
          if (op.opts && op.opts.merge && col.has(op.ref.id)) {
            col.set(op.ref.id, { ...clone(col.get(op.ref.id)), ...op.data });
          } else {
            col.set(op.ref.id, op.data);
          }
        } else if (op.type === "update") {
          if (!col.has(op.ref.id)) throw new Error(`Missing doc ${op.ref.colName}/${op.ref.id}`);
          col.set(op.ref.id, { ...clone(col.get(op.ref.id)), ...op.patch });
        } else if (op.type === "delete") {
          col.delete(op.ref.id);
        }
      }
      return result;
    },
  };
}

function seedWorld() {
  return {
    users: {
      inviter1: { userId: "inviter1", ffUid: "2239360801", ffName: "MoinLeader", fullName: "Moin Leader", role: "user", isBlocked: false },
      friend2: { userId: "friend2", ffUid: "8735712327", ffName: "MajnuPro", fullName: "Majnu Pro", role: "user", isBlocked: false },
      other3: { userId: "other3", ffUid: "2352747753", ffName: "ThirdPlayer", fullName: "Third Player", role: "user", isBlocked: false },
    },
    ffuid_registry: {
      [hashFfUid("2239360801")]: { registered: true, userId: "inviter1" },
      [hashFfUid("8735712327")]: { registered: true, userId: "friend2" },
      [hashFfUid("2352747753")]: { registered: true, userId: "other3" },
    },
    wallets: {
      inviter1: { userId: "inviter1", mainBalance: 100, bonusBalance: 0, winningBalance: 0 },
      friend2: { userId: "friend2", mainBalance: 60, bonusBalance: 10, winningBalance: 0 },
      other3: { userId: "other3", mainBalance: 100, bonusBalance: 0, winningBalance: 0 },
    },
    tournaments: {
      tour_duo: {
        id: "tour_duo",
        title: "BR Duo ~ Match #1",
        category: "BR Full Map Duos",
        entryFee: 50,
        totalSlots: 48,
        joinedSlots: 1,
        status: "open",
        occupiedSlots: {
          "1": { slotNumber: 1, userId: "inviter1", ingameName: "MoinLeader", ffUid: "2239360801" },
        },
        participants: ["inviter1"],
      },
    },
  };
}

test("1. Valid & invalid UID search returns ONLY registered Moin Battle player name or Player Not Found", async () => {
  const db = createMockFirestore(seedWorld());

  const found = await executeSearchPlayerByFfUid({ db, callerUid: "inviter1", targetFfUid: "8735712327" });
  assert.equal(found.userId, "friend2");
  assert.equal(found.ffName, "MajnuPro");
  assert.equal(found.ffUid, "8735712327");

  await assert.rejects(
    () => executeSearchPlayerByFfUid({ db, callerUid: "inviter1", targetFfUid: "9999999999" }),
    (err) => err.code === "PLAYER_NOT_FOUND" && err.message === "Player Not Found"
  );

  await assert.rejects(
    () => executeSearchPlayerByFfUid({ db, callerUid: "inviter1", targetFfUid: "2239360801" }),
    (err) => err.code === "SELF_INVITE_NOT_ALLOWED"
  );

  // All 5 modes supported including Classic Squad alias
  assert.equal(resolveSlotInviteMode({ category: "BR Full Map Duos" }).maxSize, 2);
  assert.equal(resolveSlotInviteMode({ category: "BR Full Map Squads" }).maxSize, 4);
  assert.equal(resolveSlotInviteMode({ category: "Classic Squad 2v2" }).maxSize, 2);
  assert.equal(resolveSlotInviteMode({ category: "Classic Squad 4v4" }).maxSize, 4);
  assert.equal(resolveSlotInviteMode({ category: "Lone Wolf 2vs2" }).maxSize, 2);
  assert.equal(resolveSlotInviteMode({ category: "BR Full Map Solo" }), null);
});

test("2. Send invite is FREE, reserves slot for 30 mins, blocks duplicate invite & blocks other user from booking reserved slot", async () => {
  const db = createMockFirestore(seedWorld());
  const pushes = [];
  const t0 = 1_700_000_000_000;

  const sent = await executeSendMatchSlotInvite({
    db,
    callerUid: "inviter1",
    tournamentId: "tour_duo",
    teamNumber: 1,
    slotNumber: 2,
    targetFfUid: "8735712327",
    nowMillis: t0,
    sendPushFn: async (p) => pushes.push(p),
  });

  assert.equal(sent.success, true);
  assert.equal(sent.invite.expiresAtMillis, t0 + SLOT_INVITE_TTL_MS);
  assert.equal(sent.invite.status, "PENDING");
  assert.equal(sent.invite.teamNumber, 1);
  assert.equal(sent.invite.slotNumber, 2);
  assert.equal(sent.invite.entryFee, 50);

  // Sending invite is 100% FREE — inviter wallet untouched!
  assert.equal(db._dump("wallets", "inviter1").mainBalance, 100);
  // Receiver notified via Firestore + push
  assert.equal(pushes.length, 1);
  assert.equal(pushes[0].targetUserId, "friend2");

  // Duplicate invite to same player in same match blocked
  await assert.rejects(
    () => executeSendMatchSlotInvite({
      db,
      callerUid: "inviter1",
      tournamentId: "tour_duo",
      teamNumber: 2,
      slotNumber: 3,
      targetFfUid: "8735712327",
      nowMillis: t0 + 1000,
    }),
    (err) => err.code === "DUPLICATE_INVITE"
  );

  // Another user (other3) attempting to book reserved Slot #2 via normal join is BLOCKED!
  await assert.rejects(
    () => executeSecureMatchJoin({
      db,
      uid: "other3",
      tournamentId: "tour_duo",
      slotNumber: 2,
      ingameName: "ThirdPlayer",
      nowMillis: t0 + 5000,
    }),
    (err) => err.code === "SLOT_RESERVED"
  );
  // Zero rupees deducted from other3
  assert.equal(db._dump("wallets", "other3").mainBalance, 100);
});

test("3. Insufficient balance blocks Accept with exact required & available amounts and deducts ₹0", async () => {
  const seed = seedWorld();
  seed.wallets.friend2 = { userId: "friend2", mainBalance: 20, bonusBalance: 5, winningBalance: 0 }; // ₹25 < ₹50
  const db = createMockFirestore(seed);
  const t0 = 1_700_000_000_000;

  const sent = await executeSendMatchSlotInvite({
    db,
    callerUid: "inviter1",
    tournamentId: "tour_duo",
    teamNumber: 1,
    slotNumber: 2,
    targetFfUid: "8735712327",
    nowMillis: t0,
  });

  await assert.rejects(
    () => executeAcceptMatchSlotInvite({
      db,
      callerUid: "friend2",
      inviteId: sent.inviteId,
      idempotencyKey: "idem_poor_1",
      nowMillis: t0 + 1000,
    }),
    (err) => err.code === "INSUFFICIENT_BALANCE" && err.requiredAmount === 50 && err.availableBalance === 25
  );

  // Wallet untouched, invite still PENDING, slot NOT joined
  assert.equal(db._dump("wallets", "friend2").mainBalance, 20);
  assert.equal(db._dump("wallets", "friend2").bonusBalance, 5);
  assert.equal(db._dump("match_slot_invites", sent.inviteId).status, "PENDING");
  assert.equal(db._dump("registrations", "tour_duo_friend2"), null);
});

test("4. Successful Accept deducts exact entry fee atomically, assigns slot, prevents duplicate accept & duplicate payment, notifies inviter", async () => {
  const db = createMockFirestore(seedWorld());
  const pushes = [];
  const t0 = 1_700_000_000_000;

  const sent = await executeSendMatchSlotInvite({
    db,
    callerUid: "inviter1",
    tournamentId: "tour_duo",
    teamNumber: 1,
    slotNumber: 2,
    targetFfUid: "8735712327",
    nowMillis: t0,
  });

  // Wrong user cannot accept friend2's invite
  await assert.rejects(
    () => executeAcceptMatchSlotInvite({ db, callerUid: "other3", inviteId: sent.inviteId, nowMillis: t0 + 500 }),
    (err) => err.code === "FORBIDDEN"
  );

  // friend2 accepts with ₹60 main + ₹10 bonus = ₹70 -> deducts ₹50 (₹10 bonus + ₹40 main) => ₹20 main, ₹0 bonus
  const accepted = await executeAcceptMatchSlotInvite({
    db,
    callerUid: "friend2",
    inviteId: sent.inviteId,
    idempotencyKey: "idem_ok_1",
    nowMillis: t0 + 2000,
    sendPushFn: async (p) => pushes.push(p),
  });

  assert.equal(accepted.success, true);
  assert.equal(accepted.slotNumber, 2);
  assert.equal(accepted.entryFee, 50);
  assert.equal(accepted.remainingBalance, 20);
  assert.equal(db._dump("wallets", "friend2").bonusBalance, 0);
  assert.equal(db._dump("wallets", "friend2").mainBalance, 20);

  // Slot 2 is now Joined, reservedSlots cleared, registration & transaction created, inviter notified
  const tour = db._dump("tournaments", "tour_duo");
  assert.equal(tour.joinedSlots, 2);
  assert.equal(tour.occupiedSlots["2"].ffName, "MajnuPro");
  assert.equal(tour.occupiedSlots["2"].ffUid, "8735712327");
  assert.equal(tour.reservedSlots["2"], undefined);
  assert.ok(db._dump("registrations", "tour_duo_friend2"));
  assert.equal(db._dump("transactions", "match_entry_tour_duo_friend2").amount, 50);
  assert.equal(pushes.length, 1);
  assert.equal(pushes[0].targetUserId, "inviter1");

  // Idempotent retry with same key -> ZERO double deduction
  const replay = await executeAcceptMatchSlotInvite({
    db,
    callerUid: "friend2",
    inviteId: sent.inviteId,
    idempotencyKey: "idem_ok_1",
    nowMillis: t0 + 3000,
  });
  assert.equal(replay.idempotentReplay, true);
  assert.equal(db._dump("wallets", "friend2").mainBalance, 20);

  // Duplicate accept with NEW key -> strictly rejected
  await assert.rejects(
    () => executeAcceptMatchSlotInvite({
      db,
      callerUid: "friend2",
      inviteId: sent.inviteId,
      idempotencyKey: "idem_ok_2",
      nowMillis: t0 + 4000,
    }),
    (err) => err.code === "ALREADY_ACCEPTED"
  );
  assert.equal(db._dump("wallets", "friend2").mainBalance, 20);
});

test("5. Reject frees reserved slot immediately & notifies inviter; 30-min Expiry blocks Accept, frees slot & notifies inviter", async () => {
  const db = createMockFirestore(seedWorld());
  const pushes = [];
  const t0 = 1_700_000_000_000;

  // Reject test
  const sent1 = await executeSendMatchSlotInvite({
    db,
    callerUid: "inviter1",
    tournamentId: "tour_duo",
    teamNumber: 1,
    slotNumber: 2,
    targetFfUid: "8735712327",
    nowMillis: t0,
  });
  const rej = await executeRejectMatchSlotInvite({
    db,
    callerUid: "friend2",
    inviteId: sent1.inviteId,
    nowMillis: t0 + 5000,
    sendPushFn: async (p) => pushes.push(p),
  });
  assert.equal(rej.status, "REJECTED");
  assert.equal(db._dump("tournaments", "tour_duo").reservedSlots["2"], undefined);
  assert.equal(pushes[0].targetUserId, "inviter1");

  // Slot #2 is now available again! Re-invite other3 to Slot #2, then let 30 mins expire
  const sent2 = await executeSendMatchSlotInvite({
    db,
    callerUid: "inviter1",
    tournamentId: "tour_duo",
    teamNumber: 1,
    slotNumber: 2,
    targetFfUid: "2352747753",
    nowMillis: t0 + 10_000,
  });

  // Attempting to accept after 30 minutes -> INVITE_EXPIRED, ₹0 deducted, slot freed, inviter notified!
  await assert.rejects(
    () => executeAcceptMatchSlotInvite({
      db,
      callerUid: "other3",
      inviteId: sent2.inviteId,
      nowMillis: t0 + 10_000 + SLOT_INVITE_TTL_MS + 1000,
      sendPushFn: async (p) => pushes.push(p),
    }),
    (err) => err.code === "INVITE_EXPIRED"
  );
  assert.equal(db._dump("wallets", "other3").mainBalance, 100);
  assert.equal(db._dump("match_slot_invites", sent2.inviteId).status, "EXPIRED");
  assert.equal(db._dump("tournaments", "tour_duo").reservedSlots["2"], undefined);

  // Scheduled cleanup also expires stale invites and notifies inviter
  const sent3 = await executeSendMatchSlotInvite({
    db,
    callerUid: "inviter1",
    tournamentId: "tour_duo",
    teamNumber: 1,
    slotNumber: 2,
    targetFfUid: "8735712327",
    nowMillis: t0 + 20_000,
  });
  const cleaned = await executeExpireStaleSlotInvites({
    db,
    nowMillis: t0 + 20_000 + SLOT_INVITE_TTL_MS + 5000,
    sendPushFn: async (p) => pushes.push(p),
  });
  assert.equal(cleaned.expiredCount, 1);
  assert.equal(db._dump("match_slot_invites", sent3.inviteId).status, "EXPIRED");
  assert.equal(db._dump("tournaments", "tour_duo").reservedSlots["2"], undefined);
});
