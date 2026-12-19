"use strict";

const crypto = require("node:crypto");
const {
  extractTrustedEntryFeePaise,
  extractTrustedTotalSlots,
  extractAuthoritativeWalletPaise,
  validateMatchAvailability,
  computeExactDeductionPaise,
  parseOccupiedSlotsMap,
} = require("./matchJoinService");
const {
  assertActiveUnblockedAccount,
} = require("./productionService");

const SLOT_INVITE_TTL_MS = 30 * 60 * 1000; // 30 minutes exact countdown from server time

const SUPPORTED_SLOT_TEAM_MODES = Object.freeze({
  BR_DUO: { code: "BR_DUO", label: "BR Duo", maxSize: 2, canonicalMatchType: "BR Full Map Duos" },
  BR_SQUAD: { code: "BR_SQUAD", label: "BR Squad", maxSize: 4, canonicalMatchType: "BR Full Map Squads" },
  CS_2V2: { code: "CS_2V2", label: "Clash Squad 2v2", maxSize: 2, canonicalMatchType: "Clash Squad 2vs2" },
  CS_4V4: { code: "CS_4V4", label: "Clash Squad 4v4", maxSize: 4, canonicalMatchType: "Clash Squad 4vs4" },
  LW_2V2: { code: "LW_2V2", label: "Lone Wolf 2v2", maxSize: 2, canonicalMatchType: "Lone Wolf 2vs2" },
});

function normalizeFfUid(raw) {
  if (typeof raw !== "string" && typeof raw !== "number") return "";
  return String(raw).trim().replace(/\s+/g, "");
}

function validateFfUidFormat(raw) {
  const clean = normalizeFfUid(raw);
  if (!clean) {
    return { ok: false, message: "Free Fire UID is required." };
  }
  if (!/^[0-9]{10,13}$/.test(clean)) {
    return { ok: false, message: "Free Fire UID must be 10 to 13 numeric digits." };
  }
  return { ok: true, ffUid: clean };
}

function hashFfUid(cleanFfUid) {
  return crypto.createHash("sha256").update(`ffuid:${cleanFfUid}`).digest("hex");
}

function resolveTournamentTeamMode(matchData) {
  if (!matchData || typeof matchData !== "object") return null;
  const gm = String(matchData.gameMode || "").trim().toLowerCase();
  const mt = String(matchData.matchType || "").trim().toLowerCase();
  const fmt = String(matchData.format || "").trim().toLowerCase();
  const cat = String(matchData.category || "").trim().toLowerCase();
  const totalSlots = extractTrustedTotalSlots(matchData);
  const combined = `${cat} ${mt} ${gm} ${fmt}`;

  const isClashSquad =
    combined.includes("clash") ||
    combined.includes("cs ") ||
    combined.endsWith("cs") ||
    cat.startsWith("cs");
  const isLoneWolf = combined.includes("lone") || combined.includes("wolf");
  const isBR = combined.includes("br") || combined.includes("battle") || combined.includes("full map");

  if (isClashSquad) {
    if (combined.includes("1vs1") || combined.includes("1v1") || fmt === "1" || mt === "1" || totalSlots === 2) return null;
    if (combined.includes("4vs4") || combined.includes("4v4") || fmt === "4" || mt === "4" || totalSlots === 8) return SUPPORTED_SLOT_TEAM_MODES.CS_4V4;
    if (combined.includes("2vs2") || combined.includes("2v2") || fmt === "2" || mt === "2" || totalSlots === 4) return SUPPORTED_SLOT_TEAM_MODES.CS_2V2;
    return SUPPORTED_SLOT_TEAM_MODES.CS_2V2;
  }
  if (isLoneWolf) {
    if (combined.includes("2vs2") || combined.includes("2v2") || fmt === "2" || mt === "2" || totalSlots === 4) return SUPPORTED_SLOT_TEAM_MODES.LW_2V2;
    return null;
  }
  if (isBR) {
    if (combined.includes("solo") || combined.includes("1vs1") || combined.includes("1v1") || totalSlots === 1) return null;
    if (combined.includes("duo") || combined.includes("2vs2") || combined.includes("2v2")) return SUPPORTED_SLOT_TEAM_MODES.BR_DUO;
    if (combined.includes("squad") || combined.includes("4vs4") || combined.includes("4v4")) return SUPPORTED_SLOT_TEAM_MODES.BR_SQUAD;
    return SUPPORTED_SLOT_TEAM_MODES.BR_SQUAD;
  }
  if (cat === "duo" || cat === "duos" || fmt === "duo") return SUPPORTED_SLOT_TEAM_MODES.BR_DUO;
  if (cat === "squad" || cat === "squads" || fmt === "squad") return SUPPORTED_SLOT_TEAM_MODES.BR_SQUAD;
  return null;
}

function makeSlotInviteError(httpStatus, code, message, extra = {}) {
  const err = new Error(message);
  err.httpStatus = httpStatus;
  err.code = code;
  Object.assign(err, extra);
  return err;
}

function paiseToRupees(paise) {
  return Math.round(Number(paise || 0)) / 100;
}

function isTestUserData(uData) {
  if (!uData || typeof uData !== "object") return false;
  if (uData.isTestUser === true || uData.testUser === true) return true;
  const accType = String(uData.accountType || "REAL").trim().toUpperCase();
  const userType = String(uData.userType || "REAL").trim().toUpperCase();
  const role = String(uData.role || "user").trim().toLowerCase();
  return (
    ["TEST", "TEST_USER", "DEMO", "SANDBOX"].includes(accType) ||
    ["TEST", "TEST_USER", "DEMO", "SANDBOX"].includes(userType) ||
    ["test", "test_user", "tester", "demo"].includes(role)
  );
}

/**
 * Resolves a tournament document to one of the 5 supported team modes:
 * - BR Duo (2)
 * - BR Squad (4)
 * - Classic/Clash Squad 2v2 (2)
 * - Classic/Clash Squad 4v4 (4)
 * - Lone Wolf 2v2 (2)
 */
function resolveSlotInviteMode(matchData) {
  if (!matchData || typeof matchData !== "object") return null;
  const direct = resolveTournamentTeamMode(matchData);
  if (direct) return direct;
  const combined = `${matchData.category || ""} ${matchData.matchType || ""} ${matchData.gameMode || ""} ${matchData.format || ""}`
    .trim()
    .toLowerCase();
  if (combined.includes("classic squad")) {
    if (combined.includes("4v4") || combined.includes("4vs4")) {
      return { code: "CS_4V4", label: "Classic Squad 4v4", maxSize: 4, canonicalMatchType: "Clash Squad 4vs4" };
    }
    if (combined.includes("2v2") || combined.includes("2vs2")) {
      return { code: "CS_2V2", label: "Classic Squad 2v2", maxSize: 2, canonicalMatchType: "Clash Squad 2vs2" };
    }
  }
  return null;
}

/**
 * Extracts verified registered player display name ONLY from the stored Moin Battle user record.
 * Never fabricates or guesses a player name.
 */
function extractRegisteredPlayerName(uData) {
  if (!uData || typeof uData !== "object") return "";
  const candidates = [uData.ffName, uData.freeFireName, uData.ingameName, uData.fullName, uData.name];
  for (const c of candidates) {
    if (typeof c === "string" && c.trim().length > 0) {
      return c.trim();
    }
  }
  return "";
}

/**
 * Searches Moin Battle's registered users database for a Free Fire UID.
 * Returns ONLY verified registered user data; throws 404 PLAYER_NOT_FOUND if absent.
 */
async function executeSearchPlayerByFfUid({ db, callerUid, targetFfUid }) {
  const cleanCaller = String(callerUid || "").trim();
  if (!cleanCaller) {
    throw makeSlotInviteError(401, "UNAUTHENTICATED", "Please sign in again.");
  }
  const fmt = validateFfUidFormat(targetFfUid);
  if (!fmt.ok) {
    throw makeSlotInviteError(400, "INVALID_FF_UID", fmt.message);
  }
  const cleanFfUid = fmt.ffUid;
  const uidHash = hashFfUid(cleanFfUid);

  const [regSnap, byFfUidSnap, byFreeFireUidSnap] = await Promise.all([
    db.collection("ffuid_registry").doc(uidHash).get(),
    db.collection("users").where("ffUid", "==", cleanFfUid).limit(3).get(),
    db.collection("users").where("freeFireUid", "==", cleanFfUid).limit(3).get(),
  ]);

  const matchedUsers = new Map();
  for (const doc of byFfUidSnap.docs) {
    matchedUsers.set(doc.id, doc.data() || {});
  }
  for (const doc of byFreeFireUidSnap.docs) {
    if (!matchedUsers.has(doc.id)) {
      matchedUsers.set(doc.id, doc.data() || {});
    }
  }

  if (matchedUsers.size === 0 && regSnap.exists) {
    const regUserId = String((regSnap.data() || {}).userId || "").trim();
    if (regUserId) {
      const uDoc = await db.collection("users").doc(regUserId).get();
      if (uDoc.exists) {
        const uData = uDoc.data() || {};
        const storedUid = normalizeFfUid(uData.ffUid || uData.freeFireUid || "");
        if (storedUid === cleanFfUid) {
          matchedUsers.set(uDoc.id, uData);
        }
      }
    }
  }

  if (matchedUsers.size === 0) {
    throw makeSlotInviteError(404, "PLAYER_NOT_FOUND", "Player Not Found");
  }
  if (matchedUsers.size > 1) {
    throw makeSlotInviteError(
      409,
      "DUPLICATE_FF_UID",
      "This Free Fire UID is linked to multiple accounts and cannot be invited."
    );
  }

  const [[targetUserId, targetUserData]] = Array.from(matchedUsers.entries());
  if (targetUserId === cleanCaller) {
    throw makeSlotInviteError(400, "SELF_INVITE_NOT_ALLOWED", "You cannot invite your own Free Fire UID.");
  }

  const statusCheck = assertActiveUnblockedAccount(targetUserData);
  if (!statusCheck.allowed || isTestUserData(targetUserData)) {
    throw makeSlotInviteError(403, "TARGET_ACCOUNT_UNAVAILABLE", "This player's account is currently unavailable.");
  }

  const registeredName = extractRegisteredPlayerName(targetUserData);
  if (!registeredName) {
    throw makeSlotInviteError(404, "PLAYER_NOT_FOUND", "Player Not Found");
  }

  // Keep ffuid_registry backfilled (non-fatal)
  if (!regSnap.exists) {
    try {
      await db.collection("ffuid_registry").doc(uidHash).set(
        { registered: true, userId: targetUserId },
        { merge: true }
      );
    } catch (_) {
      // Non-fatal
    }
  }

  return {
    success: true,
    userId: targetUserId,
    ffUid: cleanFfUid,
    ffName: registeredName,
    avatarUrl: String(targetUserData.avatarUrl || "").trim(),
  };
}

/**
 * Helper to write in-app Firestore notification and optionally invoke push delivery callback.
 */
async function dispatchInviteNotification({
  db,
  targetUserId,
  eventId,
  title,
  message,
  targetScreen,
  targetId,
  serverTimestampValue,
  sendPushFn = null,
}) {
  if (!targetUserId) return;
  const nowTs = serverTimestampValue !== null ? serverTimestampValue : new Date();
  try {
    await db.collection("notifications").doc(eventId).set(
      {
        userId: targetUserId,
        title,
        message,
        type: "TEAM_INVITE",
        targetScreen,
        targetId,
        eventId,
        read: false,
        createdAt: nowTs,
      },
      { merge: true }
    );
  } catch (err) {
    console.warn("[MOIN_SLOT_INVITE_NOTIF] in-app notification warning:", err && err.message ? err.message : err);
  }
  if (typeof sendPushFn === "function") {
    try {
      await sendPushFn({
        targetUserId,
        title,
        message,
        data: {
          type: "TEAM_INVITE",
          targetScreen: String(targetScreen || "team_invitations"),
          targetId: String(targetId || ""),
        },
      });
    } catch (err) {
      console.warn("[MOIN_SLOT_INVITE_PUSH] push warning:", err && err.message ? err.message : err);
    }
  }
}

/**
 * Sends a FREE match slot invitation for a specific empty teammate slot with a 30-minute reservation.
 * Reserves `tournaments/{tournamentId}.reservedSlots[slotNumber]` atomically so no other user can book it.
 */
async function executeSendMatchSlotInvite({
  db,
  callerUid,
  tournamentId,
  teamNumber,
  slotNumber,
  targetFfUid,
  nowMillis = Date.now(),
  serverTimestampValue = null,
  sendPushFn = null,
}) {
  const cleanCaller = String(callerUid || "").trim();
  const cleanTournamentId = String(tournamentId || "").trim();
  const reqSlot = Math.floor(Number(slotNumber));
  const reqTeam = Math.floor(Number(teamNumber));
  const nowTs = serverTimestampValue !== null ? serverTimestampValue : new Date(nowMillis);

  if (!cleanCaller) {
    throw makeSlotInviteError(401, "UNAUTHENTICATED", "Please sign in again.");
  }
  if (!cleanTournamentId || !Number.isInteger(reqSlot) || reqSlot < 1) {
    throw makeSlotInviteError(400, "INVALID_REQUEST", "Provide a valid match and slot number.");
  }

  // 1. Verify target player from Moin Battle's registered database (never guesses names)
  const targetPlayer = await executeSearchPlayerByFfUid({
    db,
    callerUid: cleanCaller,
    targetFfUid,
  });

  // 2. Pre-query existing PENDING invites for this tournament (duplicate check)
  const existingInvitesSnap = await db
    .collection("match_slot_invites")
    .where("tournamentId", "==", cleanTournamentId)
    .where("status", "==", "PENDING")
    .limit(100)
    .get();

  const callerRef = db.collection("users").doc(cleanCaller);
  const primaryTourRef = db.collection("tournaments").doc(cleanTournamentId);
  const legacyMatchRef = db.collection("matches").doc(cleanTournamentId);
  const targetRegRef = db.collection("registrations").doc(`${cleanTournamentId}_${targetPlayer.userId}`);

  const expiresAtMillis = nowMillis + SLOT_INVITE_TTL_MS;
  const inviteId = `msinv_${cleanTournamentId}_s${reqSlot}_${nowMillis}_${crypto.randomBytes(3).toString("hex")}`;

  const txResult = await db.runTransaction(async (tx) => {
    const [callerSnap, primaryTourSnap, legacyMatchSnap, targetRegSnap] = await Promise.all([
      tx.get(callerRef),
      tx.get(primaryTourRef),
      tx.get(legacyMatchRef),
      tx.get(targetRegRef),
    ]);

    const callerData = callerSnap.exists ? callerSnap.data() || {} : {};
    const callerStatus = assertActiveUnblockedAccount(callerData);
    if (!callerStatus.allowed || isTestUserData(callerData)) {
      throw makeSlotInviteError(403, "ACCOUNT_UNAVAILABLE", "Your account cannot send team invitations right now.");
    }

    let matchRef = null;
    let matchData = null;
    if (primaryTourSnap.exists) {
      matchRef = primaryTourRef;
      matchData = primaryTourSnap.data() || {};
    } else if (legacyMatchSnap.exists) {
      matchRef = legacyMatchRef;
      matchData = legacyMatchSnap.data() || {};
    } else {
      throw makeSlotInviteError(404, "INVALID_TOURNAMENT", "Match is no longer available.");
    }

    const modeObj = resolveSlotInviteMode(matchData);
    if (!modeObj) {
      throw makeSlotInviteError(
        400,
        "UNSUPPORTED_MATCH_MODE",
        "Team invitations are supported only for BR Duo, BR Squad, Classic/Clash Squad 2v2/4v4, and Lone Wolf 2v2."
      );
    }

    const availCheck = validateMatchAvailability(matchData, nowMillis);
    if (!availCheck.ok) {
      throw makeSlotInviteError(availCheck.status, availCheck.code, availCheck.message);
    }

    const totalSlots = extractTrustedTotalSlots(matchData);
    if (reqSlot > totalSlots) {
      throw makeSlotInviteError(400, "INVALID_SLOT", `Slot #${reqSlot} is out of range (1–${totalSlots}).`);
    }

    const slotsPerTeam = modeObj.maxSize;
    const computedTeamNumber = Math.floor((reqSlot - 1) / slotsPerTeam) + 1;
    if (Number.isInteger(reqTeam) && reqTeam >= 1 && reqTeam !== computedTeamNumber) {
      throw makeSlotInviteError(400, "TEAM_SLOT_MISMATCH", `Slot #${reqSlot} belongs to Team ${computedTeamNumber}.`);
    }

    const { bySlot } = parseOccupiedSlotsMap(matchData, totalSlots);
    if (bySlot.has(reqSlot)) {
      throw makeSlotInviteError(409, "SLOT_ALREADY_JOINED", `Slot #${reqSlot} is already joined by a player.`);
    }

    // Check if target player already joined this match (by userId or FF UID)
    const participants = Array.isArray(matchData.participants)
      ? matchData.participants.map((p) => String(p || "").trim()).filter(Boolean)
      : [];
    let targetAlreadyInMatch = targetRegSnap.exists || participants.includes(targetPlayer.userId);
    if (!targetAlreadyInMatch) {
      for (const occ of bySlot.values()) {
        if (occ && typeof occ === "object") {
          const occUid = String(occ.userId || occ.uid || "").trim();
          const occFf = normalizeFfUid(occ.ffUid || occ.freeFireUid || "");
          if (occUid === targetPlayer.userId || (occFf && occFf === targetPlayer.ffUid)) {
            targetAlreadyInMatch = true;
            break;
          }
        }
      }
    }
    if (targetAlreadyInMatch) {
      throw makeSlotInviteError(
        409,
        "PLAYER_ALREADY_JOINED",
        `${targetPlayer.ffName} has already joined this match.`
      );
    }

    // Inspect reservedSlots map for active reservation on reqSlot OR duplicate pending invite to receiver
    const rawReserved =
      matchData.reservedSlots && typeof matchData.reservedSlots === "object"
        ? { ...matchData.reservedSlots }
        : {};
    const slotKey = String(reqSlot);
    const existingReservation = rawReserved[slotKey];
    let staleInviteIdToExpire = null;
    if (existingReservation && typeof existingReservation === "object") {
      const resExp = Number(existingReservation.expiresAtMillis || 0);
      if (String(existingReservation.status || "PENDING") === "PENDING" && resExp > nowMillis) {
        throw makeSlotInviteError(
          409,
          "SLOT_ALREADY_RESERVED",
          `Slot #${reqSlot} already has a pending invitation.`
        );
      }
      if (existingReservation.inviteId) {
        staleInviteIdToExpire = String(existingReservation.inviteId);
      }
      delete rawReserved[slotKey];
    }

    // Block duplicate active PENDING invitation to same player in the same match
    for (const [k, resv] of Object.entries(rawReserved)) {
      if (!resv || typeof resv !== "object") continue;
      const resExp = Number(resv.expiresAtMillis || 0);
      if (String(resv.status || "PENDING") === "PENDING" && resExp > nowMillis) {
        if (
          String(resv.receiverUserId || "") === targetPlayer.userId ||
          normalizeFfUid(resv.receiverFfUid || "") === targetPlayer.ffUid
        ) {
          throw makeSlotInviteError(
            409,
            "DUPLICATE_INVITE",
            `${targetPlayer.ffName} already has a pending invitation for Slot #${resv.slotNumber || k} in this match.`
          );
        }
      }
    }
    for (const doc of existingInvitesSnap.docs) {
      const inv = doc.data() || {};
      const exp = Number(inv.expiresAtMillis || 0);
      if (exp > nowMillis && (inv.receiverUserId === targetPlayer.userId || normalizeFfUid(inv.receiverFfUid || "") === targetPlayer.ffUid)) {
        throw makeSlotInviteError(
          409,
          "DUPLICATE_INVITE",
          `${targetPlayer.ffName} already has a pending invitation in this match.`
        );
      }
    }

    const inviterName = extractRegisteredPlayerName(callerData) || "Player";
    const inviterFfUid = normalizeFfUid(callerData.ffUid || callerData.freeFireUid || "");
    const matchTitle =
      String(matchData.title || matchData.name || matchData.matchName || `Match #${cleanTournamentId}`).trim() ||
      `Match #${cleanTournamentId}`;
    const entryFeePaise = extractTrustedEntryFeePaise(matchData);
    const entryFee = paiseToRupees(entryFeePaise);

    const inviteDoc = {
      id: inviteId,
      inviteId,
      tournamentId: cleanTournamentId,
      matchTitle,
      matchMode: modeObj.code,
      matchModeLabel: modeObj.label,
      canonicalMatchType: modeObj.canonicalMatchType,
      entryFee,
      teamNumber: computedTeamNumber,
      slotNumber: reqSlot,
      slotsPerTeam,
      inviterUserId: cleanCaller,
      inviterName,
      inviterFfUid,
      receiverUserId: targetPlayer.userId,
      receiverName: targetPlayer.ffName,
      receiverFfUid: targetPlayer.ffUid,
      receiverFfUidHash: hashFfUid(targetPlayer.ffUid),
      status: "PENDING",
      createdAtMillis: nowMillis,
      expiresAtMillis,
      createdAt: nowTs,
      updatedAt: nowTs,
    };

    rawReserved[slotKey] = {
      inviteId,
      teamNumber: computedTeamNumber,
      slotNumber: reqSlot,
      inviterUserId: cleanCaller,
      inviterName,
      inviterFfUid,
      receiverUserId: targetPlayer.userId,
      receiverName: targetPlayer.ffName,
      receiverFfUid: targetPlayer.ffUid,
      status: "PENDING",
      createdAtMillis: nowMillis,
      expiresAtMillis,
    };

    if (staleInviteIdToExpire) {
      tx.set(
        db.collection("match_slot_invites").doc(staleInviteIdToExpire),
        { status: "EXPIRED", updatedAt: nowTs },
        { merge: true }
      );
    }
    tx.set(db.collection("match_slot_invites").doc(inviteId), inviteDoc);
    tx.update(matchRef, {
      reservedSlots: rawReserved,
      updatedAt: nowTs,
    });

    return { inviteDoc };
  });

  // Notify receiver (in-app + FCM push)
  await dispatchInviteNotification({
    db,
    targetUserId: txResult.inviteDoc.receiverUserId,
    eventId: `slot_inv_sent_${inviteId}`,
    title: "New Team Match Invitation!",
    message: `${txResult.inviteDoc.inviterName} invited you to ${txResult.inviteDoc.matchTitle} (Team ${txResult.inviteDoc.teamNumber}, Slot ${txResult.inviteDoc.slotNumber}). Accept within 30 mins!`,
    targetScreen: "team_invitations",
    targetId: inviteId,
    serverTimestampValue: nowTs,
    sendPushFn,
  });

  return {
    success: true,
    inviteId,
    invite: txResult.inviteDoc,
  };
}

/**
 * Receiver accepts a PENDING match slot invitation inside a SINGLE atomic server-side transaction:
 * - Verifies receiver ownership, PENDING status, and 30-minute server-time expiry
 * - Checks idempotency key to prevent double accept & double payment
 * - Reads authoritative server-side wallet balance (never trusts client balance)
 * - If balance < entryFee -> rejects with INSUFFICIENT_BALANCE (requiredAmount, availableBalance) & deducts ₹0
 * - Deducts exact entry fee, assigns slot in occupiedSlots, frees reservedSlots, creates registration + transaction
 * - Notifies inviter upon acceptance (or expiration if already expired)
 */
async function executeAcceptMatchSlotInvite({
  db,
  callerUid,
  inviteId,
  idempotencyKey = "",
  nowMillis = Date.now(),
  serverTimestampValue = null,
  sendPushFn = null,
}) {
  const cleanCaller = String(callerUid || "").trim();
  const cleanInviteId = String(inviteId || "").trim();
  const cleanIdem = String(idempotencyKey || "")
    .trim()
    .replace(/[^a-zA-Z0-9._:-]/g, "")
    .slice(0, 128);
  const nowTs = serverTimestampValue !== null ? serverTimestampValue : new Date(nowMillis);

  if (!cleanCaller) {
    throw makeSlotInviteError(401, "UNAUTHENTICATED", "Please sign in again.");
  }
  if (!cleanInviteId) {
    throw makeSlotInviteError(400, "INVALID_REQUEST", "Provide a valid inviteId.");
  }

  const inviteRef = db.collection("match_slot_invites").doc(cleanInviteId);
  const idemHash = cleanIdem
    ? crypto.createHash("sha256").update(`slot_accept:${cleanInviteId}:${cleanCaller}:${cleanIdem}`).digest("hex").slice(0, 32)
    : "";
  const idemRef = idemHash ? db.collection("slot_invite_idempotency").doc(idemHash) : null;

  let expiredNotifyPayload = null;

  const outcome = await db.runTransaction(async (tx) => {
    const initialReads = [tx.get(inviteRef)];
    if (idemRef) initialReads.push(tx.get(idemRef));
    const [inviteSnap, idemSnap] = await Promise.all(initialReads);

    if (idemSnap && idemSnap.exists) {
      return {
        ...(idemSnap.data() || {}),
        success: true,
        idempotentReplay: true,
      };
    }

    if (!inviteSnap.exists) {
      throw makeSlotInviteError(404, "INVITE_NOT_FOUND", "Invitation not found.");
    }
    const invite = inviteSnap.data() || {};
    if (String(invite.receiverUserId || "") !== cleanCaller) {
      throw makeSlotInviteError(403, "FORBIDDEN", "You can only accept invitations sent to your account.");
    }

    const currentStatus = String(invite.status || "").toUpperCase();
    if (currentStatus === "ACCEPTED") {
      if (cleanIdem && invite.acceptedIdempotencyKey === cleanIdem) {
        return {
          success: true,
          idempotentReplay: true,
          inviteId: cleanInviteId,
          tournamentId: invite.tournamentId,
          matchTitle: invite.matchTitle,
          teamNumber: invite.teamNumber,
          slotNumber: invite.slotNumber,
          entryFee: invite.entryFee,
        };
      }
      throw makeSlotInviteError(409, "ALREADY_ACCEPTED", "This invitation has already been accepted.");
    }
    if (currentStatus !== "PENDING") {
      throw makeSlotInviteError(
        409,
        `INVITE_${currentStatus}`,
        `This invitation is already ${currentStatus.toLowerCase()}.`
      );
    }

    const cleanTournamentId = String(invite.tournamentId || "").trim();
    const slotNumber = Math.floor(Number(invite.slotNumber || 0));
    const slotKey = String(slotNumber);
    const primaryTourRef = db.collection("tournaments").doc(cleanTournamentId);
    const legacyMatchRef = db.collection("matches").doc(cleanTournamentId);
    const userRef = db.collection("users").doc(cleanCaller);
    const walletRef = db.collection("wallets").doc(cleanCaller);
    const regId = `${cleanTournamentId}_${cleanCaller}`;
    const txId = `match_entry_${regId}`;
    const regRef = db.collection("registrations").doc(regId);
    const txDocRef = db.collection("transactions").doc(txId);

    const [primaryTourSnap, legacyMatchSnap, userSnap, walletSnap, regSnap, existingTxSnap] = await Promise.all([
      tx.get(primaryTourRef),
      tx.get(legacyMatchRef),
      tx.get(userRef),
      tx.get(walletRef),
      tx.get(regRef),
      tx.get(txDocRef),
    ]);

    let matchRef = null;
    let matchData = null;
    if (primaryTourSnap.exists) {
      matchRef = primaryTourRef;
      matchData = primaryTourSnap.data() || {};
    } else if (legacyMatchSnap.exists) {
      matchRef = legacyMatchRef;
      matchData = legacyMatchSnap.data() || {};
    }

    // 30-minute server-timestamp expiration check
    const expiresAtMillis = Number(invite.expiresAtMillis || 0);
    if (expiresAtMillis > 0 && nowMillis >= expiresAtMillis) {
      tx.update(inviteRef, {
        status: "EXPIRED",
        expiredNotifiedAtMillis: nowMillis,
        updatedAt: nowTs,
      });
      if (matchRef && matchData) {
        const nextReserved =
          matchData.reservedSlots && typeof matchData.reservedSlots === "object"
            ? { ...matchData.reservedSlots }
            : {};
        if (nextReserved[slotKey] && nextReserved[slotKey].inviteId === cleanInviteId) {
          delete nextReserved[slotKey];
          tx.update(matchRef, { reservedSlots: nextReserved, updatedAt: nowTs });
        }
      }
      expiredNotifyPayload = {
        inviterUserId: invite.inviterUserId,
        receiverName: invite.receiverName,
        matchTitle: invite.matchTitle,
        teamNumber: invite.teamNumber,
        slotNumber,
        inviteId: cleanInviteId,
      };
      return { expired: true };
    }

    if (!matchRef || !matchData) {
      throw makeSlotInviteError(404, "INVALID_TOURNAMENT", "Match is no longer available.");
    }

    const userData = userSnap.exists ? userSnap.data() || {} : {};
    const statusCheck = assertActiveUnblockedAccount(userData);
    if (!statusCheck.allowed || isTestUserData(userData)) {
      throw makeSlotInviteError(403, "ACCOUNT_UNAVAILABLE", "Your account cannot join paid matches right now.");
    }

    const availCheck = validateMatchAvailability(matchData, nowMillis);
    if (!availCheck.ok) {
      throw makeSlotInviteError(availCheck.status, availCheck.code, availCheck.message);
    }

    const totalSlots = extractTrustedTotalSlots(matchData);
    const { bySlot, rawCopy: updatedOccupiedSlots } = parseOccupiedSlotsMap(matchData, totalSlots);

    if (bySlot.has(slotNumber)) {
      throw makeSlotInviteError(409, "SLOT_ALREADY_TAKEN", `Slot #${slotNumber} is no longer available.`);
    }

    const participants = Array.isArray(matchData.participants)
      ? matchData.participants.map((p) => String(p || "").trim()).filter(Boolean)
      : [];
    const receiverFfUid = normalizeFfUid(userData.ffUid || userData.freeFireUid || invite.receiverFfUid || "");
    let duplicateInMatch = regSnap.exists || existingTxSnap.exists || participants.includes(cleanCaller);
    if (!duplicateInMatch) {
      for (const occ of bySlot.values()) {
        if (occ && typeof occ === "object") {
          const occUid = String(occ.userId || occ.uid || "").trim();
          const occFf = normalizeFfUid(occ.ffUid || occ.freeFireUid || "");
          if (occUid === cleanCaller || (receiverFfUid && occFf === receiverFfUid)) {
            duplicateInMatch = true;
            break;
          }
        }
      }
    }
    if (duplicateInMatch) {
      throw makeSlotInviteError(409, "ALREADY_JOINED", "You have already joined this match.");
    }

    // Authoritative server-side balance check (NEVER trusts client-side balance)
    const entryFeePaise = extractTrustedEntryFeePaise(matchData);
    const entryFee = paiseToRupees(entryFeePaise);
    const walletData = walletSnap.exists ? walletSnap.data() || {} : {};
    const walletPaise = extractAuthoritativeWalletPaise(walletData, walletSnap.exists);
    const deduction = computeExactDeductionPaise(walletPaise, entryFeePaise);

    if (!deduction.sufficient) {
      throw makeSlotInviteError(
        400,
        "INSUFFICIENT_BALANCE",
        `Insufficient wallet balance. Required: ₹${entryFee}, Available: ₹${paiseToRupees(walletPaise.totalPaise)}. Please add balance to accept this invitation.`,
        {
          requiredAmount: entryFee,
          availableBalance: paiseToRupees(walletPaise.totalPaise),
          shortfall: paiseToRupees(deduction.shortfallPaise),
        }
      );
    }

    // ALL CHECKS PASSED — Execute atomic deduction + slot booking + registration + transaction + invite update
    const receiverName = extractRegisteredPlayerName(userData) || invite.receiverName || "Player";
    const matchTitle =
      String(matchData.title || matchData.name || invite.matchTitle || `Match #${cleanTournamentId}`).trim();
    const resolvedCategory = String(matchData.category || matchData.matchType || invite.canonicalMatchType || "").trim();

    const newMain = paiseToRupees(deduction.newMainPaise);
    const newBonus = paiseToRupees(deduction.newBonusPaise);
    const newWinning = paiseToRupees(deduction.newWinningPaise);
    const newTotal = paiseToRupees(deduction.newTotalPaise);
    const prevTotal = paiseToRupees(deduction.previousTotalPaise);

    if (entryFeePaise > 0) {
      const walletPatch = {
        userId: cleanCaller,
        mainBalance: newMain,
        bonusBalance: newBonus,
        winningBalance: newWinning,
        totalBalance: newTotal,
        lastJoinedMatchId: cleanTournamentId,
        updatedAt: nowTs,
      };
      if (walletData.balance !== undefined) walletPatch.balance = newTotal;
      if (walletData.walletBalance !== undefined) walletPatch.walletBalance = newTotal;
      tx.set(walletRef, walletPatch, { merge: true });

      tx.set(
        userRef,
        {
          userId: cleanCaller,
          uid: cleanCaller,
          mainBalance: newMain,
          bonusBalance: newBonus,
          winningBalance: newWinning,
          balance: newTotal,
          walletBalance: newTotal,
          updatedAt: nowTs,
        },
        { merge: true }
      );
    }

    updatedOccupiedSlots[slotKey] = {
      slotNumber,
      teamBoxNumber: Number(invite.teamNumber || 1),
      userId: cleanCaller,
      uid: cleanCaller,
      ingameName: receiverName,
      ffName: receiverName,
      ffUid: receiverFfUid,
      teamMembers: invite.inviterName || "",
      inviteId: cleanInviteId,
      paymentStatus: "SUCCESS",
      entryFeePaid: entryFee,
      joinedAt: nowTs,
    };

    const nextReserved =
      matchData.reservedSlots && typeof matchData.reservedSlots === "object"
        ? { ...matchData.reservedSlots }
        : {};
    delete nextReserved[slotKey];

    const nextParticipants = participants.includes(cleanCaller) ? participants : [...participants, cleanCaller];
    const nextJoinedSlots = Math.max(
      Number(matchData.joinedSlots || 0) + 1,
      Object.keys(updatedOccupiedSlots).length,
      nextParticipants.length
    );

    tx.update(matchRef, {
      joinedSlots: nextJoinedSlots,
      joinedCount: nextJoinedSlots,
      joined: nextJoinedSlots,
      currentPlayers: nextJoinedSlots,
      registeredCount: nextJoinedSlots,
      occupiedSlots: updatedOccupiedSlots,
      reservedSlots: nextReserved,
      participants: nextParticipants,
      updatedAt: nowTs,
    });

    tx.set(regRef, {
      id: regId,
      registrationId: regId,
      tournamentId: cleanTournamentId,
      matchId: cleanTournamentId,
      matchTitle,
      teamBoxNumber: Number(invite.teamNumber || 1),
      inviteId: cleanInviteId,
      userId: cleanCaller,
      uid: cleanCaller,
      userName: String(userData.fullName || userData.name || receiverName).trim(),
      userEmail: String(userData.email || "").trim(),
      ffName: receiverName,
      ingameName: receiverName,
      ffUid: receiverFfUid,
      freeFireUid: receiverFfUid,
      selectedSlot: slotNumber,
      slotNumber,
      category: resolvedCategory,
      teamMembers: invite.inviterName || "",
      entryFee,
      entryFeePaid: entryFee,
      paymentStatus: "SUCCESS",
      status: "CONFIRMED",
      transactionId: entryFeePaise > 0 ? txId : "",
      idempotencyKey: cleanIdem || regId,
      joinedAt: nowTs,
      createdAt: nowTs,
      updatedAt: nowTs,
    });

    if (entryFeePaise > 0) {
      tx.set(txDocRef, {
        id: txId,
        transactionId: txId,
        referenceId: regId,
        orderId: regId,
        idempotencyKey: cleanIdem || txId,
        requestId: cleanIdem || txId,
        uid: cleanCaller,
        userId: cleanCaller,
        tournamentId: cleanTournamentId,
        matchId: cleanTournamentId,
        inviteId: cleanInviteId,
        type: "MATCH_ENTRY",
        transactionType: "MATCH_ENTRY",
        direction: "DEBIT",
        amount: entryFee,
        amountPaise: entryFeePaise,
        balanceType: deduction.balanceType,
        walletType: deduction.balanceType,
        deductedFrom: {
          bonus: paiseToRupees(deduction.deductedBonusPaise),
          main: paiseToRupees(deduction.deductedMainPaise),
          winning: paiseToRupees(deduction.deductedWinningPaise),
        },
        previousBalance: prevTotal,
        updatedBalance: newTotal,
        title: "Team Invite Match Entry Fee",
        description: `Accepted team invite for ${matchTitle} (Team ${invite.teamNumber}, Slot ${slotNumber})`,
        status: "SUCCESS",
        createdAt: nowTs,
        processedAt: nowTs,
      });
    }

    tx.update(inviteRef, {
      status: "ACCEPTED",
      respondedAtMillis: nowMillis,
      acceptedIdempotencyKey: cleanIdem || regId,
      entryFeePaid: entryFee,
      updatedAt: nowTs,
    });

    const responsePayload = {
      success: true,
      idempotentReplay: false,
      inviteId: cleanInviteId,
      tournamentId: cleanTournamentId,
      matchTitle,
      teamNumber: Number(invite.teamNumber || 1),
      slotNumber,
      entryFee,
      remainingBalance: newTotal,
      registrationId: regId,
      transactionId: entryFeePaise > 0 ? txId : "",
      inviterUserId: invite.inviterUserId,
      receiverName,
      receiverFfUid,
    };

    if (idemRef) {
      tx.set(idemRef, {
        ...responsePayload,
        idempotencyKey: cleanIdem,
        createdAt: nowTs,
      });
    }

    return responsePayload;
  });

  if (outcome && outcome.expired && expiredNotifyPayload) {
    await dispatchInviteNotification({
      db,
      targetUserId: expiredNotifyPayload.inviterUserId,
      eventId: `slot_inv_exp_${expiredNotifyPayload.inviteId}`,
      title: "Team Invitation Expired",
      message: `Your invitation to ${expiredNotifyPayload.receiverName} for ${expiredNotifyPayload.matchTitle} (Team ${expiredNotifyPayload.teamNumber}, Slot ${expiredNotifyPayload.slotNumber}) expired after 30 minutes. Slot is available again.`,
      targetScreen: "team_invitations",
      targetId: expiredNotifyPayload.inviteId,
      serverTimestampValue: nowTs,
      sendPushFn,
    });
    throw makeSlotInviteError(410, "INVITE_EXPIRED", "This invitation has expired after 30 minutes.");
  }

  if (!outcome.idempotentReplay && outcome.inviterUserId) {
    await dispatchInviteNotification({
      db,
      targetUserId: outcome.inviterUserId,
      eventId: `slot_inv_acc_${cleanInviteId}`,
      title: "Team Invitation Accepted!",
      message: `${outcome.receiverName} (${outcome.receiverFfUid}) accepted your invite and joined ${outcome.matchTitle} (Team ${outcome.teamNumber}, Slot ${outcome.slotNumber}).`,
      targetScreen: "my_matches",
      targetId: outcome.tournamentId,
      serverTimestampValue: nowTs,
      sendPushFn,
    });
  }

  return outcome;
}

/**
 * Receiver rejects a PENDING match slot invitation.
 * Atomically marks REJECTED, releases reservedSlots[slotNumber] immediately, and notifies inviter.
 */
async function executeRejectMatchSlotInvite({
  db,
  callerUid,
  inviteId,
  nowMillis = Date.now(),
  serverTimestampValue = null,
  sendPushFn = null,
}) {
  const cleanCaller = String(callerUid || "").trim();
  const cleanInviteId = String(inviteId || "").trim();
  const nowTs = serverTimestampValue !== null ? serverTimestampValue : new Date(nowMillis);

  if (!cleanCaller) {
    throw makeSlotInviteError(401, "UNAUTHENTICATED", "Please sign in again.");
  }
  if (!cleanInviteId) {
    throw makeSlotInviteError(400, "INVALID_REQUEST", "Provide a valid inviteId.");
  }

  const inviteRef = db.collection("match_slot_invites").doc(cleanInviteId);

  const txResult = await db.runTransaction(async (tx) => {
    const inviteSnap = await tx.get(inviteRef);
    if (!inviteSnap.exists) {
      throw makeSlotInviteError(404, "INVITE_NOT_FOUND", "Invitation not found.");
    }
    const invite = inviteSnap.data() || {};
    if (String(invite.receiverUserId || "") !== cleanCaller) {
      throw makeSlotInviteError(403, "FORBIDDEN", "You can only reject invitations sent to your account.");
    }
    if (String(invite.status || "").toUpperCase() !== "PENDING") {
      throw makeSlotInviteError(409, "INVITE_NOT_PENDING", "This invitation is no longer pending.");
    }

    const cleanTournamentId = String(invite.tournamentId || "").trim();
    const slotKey = String(Math.floor(Number(invite.slotNumber || 0)));
    const primaryTourRef = db.collection("tournaments").doc(cleanTournamentId);
    const legacyMatchRef = db.collection("matches").doc(cleanTournamentId);
    const [primaryTourSnap, legacyMatchSnap] = await Promise.all([
      tx.get(primaryTourRef),
      tx.get(legacyMatchRef),
    ]);

    const matchRef = primaryTourSnap.exists ? primaryTourRef : legacyMatchSnap.exists ? legacyMatchRef : null;
    const matchData = primaryTourSnap.exists
      ? primaryTourSnap.data() || {}
      : legacyMatchSnap.exists
        ? legacyMatchSnap.data() || {}
        : null;

    tx.update(inviteRef, {
      status: "REJECTED",
      respondedAtMillis: nowMillis,
      updatedAt: nowTs,
    });

    if (matchRef && matchData) {
      const nextReserved =
        matchData.reservedSlots && typeof matchData.reservedSlots === "object"
          ? { ...matchData.reservedSlots }
          : {};
      if (nextReserved[slotKey] && nextReserved[slotKey].inviteId === cleanInviteId) {
        delete nextReserved[slotKey];
        tx.update(matchRef, { reservedSlots: nextReserved, updatedAt: nowTs });
      }
    }

    return { invite };
  });

  await dispatchInviteNotification({
    db,
    targetUserId: txResult.invite.inviterUserId,
    eventId: `slot_inv_rej_${cleanInviteId}`,
    title: "Team Invitation Rejected",
    message: `${txResult.invite.receiverName} rejected your invitation for ${txResult.invite.matchTitle} (Team ${txResult.invite.teamNumber}, Slot ${txResult.invite.slotNumber}). The slot is available again.`,
    targetScreen: "team_invitations",
    targetId: cleanInviteId,
    serverTimestampValue: nowTs,
    sendPushFn,
  });

  return {
    success: true,
    inviteId: cleanInviteId,
    status: "REJECTED",
  };
}

/**
 * Finds all PENDING invitations whose 30-minute deadline has passed, marks them EXPIRED,
 * frees their reserved slots on tournament docs, and notifies every inviter once.
 */
async function executeExpireStaleSlotInvites({
  db,
  tournamentId = "",
  nowMillis = Date.now(),
  serverTimestampValue = null,
  sendPushFn = null,
}) {
  const nowTs = serverTimestampValue !== null ? serverTimestampValue : new Date(nowMillis);
  let query = db.collection("match_slot_invites").where("status", "==", "PENDING");
  if (tournamentId && String(tournamentId).trim()) {
    query = query.where("tournamentId", "==", String(tournamentId).trim());
  }
  const snap = await query.limit(100).get();
  const expiredIds = [];

  for (const doc of snap.docs) {
    const inv = doc.data() || {};
    const exp = Number(inv.expiresAtMillis || 0);
    if (exp <= 0 || exp > nowMillis) continue;

    const inviteId = doc.id;
    const cleanTourId = String(inv.tournamentId || "").trim();
    const slotKey = String(Math.floor(Number(inv.slotNumber || 0)));

    const didExpire = await db.runTransaction(async (tx) => {
      const invRef = db.collection("match_slot_invites").doc(inviteId);
      const curSnap = await tx.get(invRef);
      if (!curSnap.exists) return false;
      const cur = curSnap.data() || {};
      if (String(cur.status || "").toUpperCase() !== "PENDING") return false;
      if (Number(cur.expiresAtMillis || 0) > nowMillis) return false;

      const primaryTourRef = db.collection("tournaments").doc(cleanTourId);
      const legacyMatchRef = db.collection("matches").doc(cleanTourId);
      const [pSnap, lSnap] = await Promise.all([tx.get(primaryTourRef), tx.get(legacyMatchRef)]);
      const mRef = pSnap.exists ? primaryTourRef : lSnap.exists ? legacyMatchRef : null;
      const mData = pSnap.exists ? pSnap.data() || {} : lSnap.exists ? lSnap.data() || {} : null;

      tx.update(invRef, {
        status: "EXPIRED",
        expiredNotifiedAtMillis: nowMillis,
        updatedAt: nowTs,
      });

      if (mRef && mData) {
        const nextReserved =
          mData.reservedSlots && typeof mData.reservedSlots === "object" ? { ...mData.reservedSlots } : {};
        if (nextReserved[slotKey] && nextReserved[slotKey].inviteId === inviteId) {
          delete nextReserved[slotKey];
          tx.update(mRef, { reservedSlots: nextReserved, updatedAt: nowTs });
        }
      }
      return true;
    });

    if (didExpire) {
      expiredIds.push(inviteId);
      await dispatchInviteNotification({
        db,
        targetUserId: inv.inviterUserId,
        eventId: `slot_inv_exp_${inviteId}`,
        title: "Team Invitation Expired",
        message: `Your invitation to ${inv.receiverName} for ${inv.matchTitle} (Team ${inv.teamNumber}, Slot ${inv.slotNumber}) expired after 30 minutes. The slot is available again.`,
        targetScreen: "team_invitations",
        targetId: inviteId,
        serverTimestampValue: nowTs,
        sendPushFn,
      });
    }
  }

  return {
    success: true,
    expiredCount: expiredIds.length,
    expiredIds,
  };
}

module.exports = {
  SLOT_INVITE_TTL_MS,
  hashFfUid,
  resolveSlotInviteMode,
  executeSearchPlayerByFfUid,
  executeSendMatchSlotInvite,
  executeAcceptMatchSlotInvite,
  executeRejectMatchSlotInvite,
  executeExpireStaleSlotInvites,
};
