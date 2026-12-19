"use strict";

const crypto = require("node:crypto");
const {
  assertActiveUnblockedAccount,
} = require("./productionService");

function roundPaise(rupees) {
  return Math.round(Number(rupees || 0) * 100);
}

function paiseToRupees(paise) {
  return Math.round(Number(paise || 0)) / 100;
}

const INSUFFICIENT_BALANCE_MESSAGE =
  "Insufficient Wallet Balance. Please Add Money to Join This Match.";

const CLOSED_MATCH_STATUSES = new Set([
  "completed",
  "finished",
  "ended",
  "done",
  "cancelled",
  "canceled",
  "live",
  "ongoing",
  "started",
  "running",
  "in_progress",
  "closed",
  "registration_closed",
]);

const CLOSED_REGISTRATION_VALUES = new Set([
  "closed",
  "disabled",
  "ended",
  "false",
  "0",
  "registration_closed",
]);

/**
 * Parses a positive/non-negative numeric value from numbers or formatted strings (e.g. "20", "₹20").
 * Never returns NaN or negative values.
 */
function parseNonNegativeNumber(raw) {
  if (typeof raw === "number") {
    return Number.isFinite(raw) && raw >= 0 ? raw : null;
  }
  if (typeof raw === "string") {
    const cleaned = raw.trim().replace(/[^0-9.-]/g, "");
    if (!cleaned) return null;
    const parsed = Number(cleaned);
    return Number.isFinite(parsed) && parsed >= 0 ? parsed : null;
  }
  return null;
}

/**
 * Extracts the trusted entry fee (in integer paise) exclusively from the Firestore match document.
 * Supports all Admin Web & Android schema aliases so a string/alias fee can never silently become ₹0.
 */
function extractTrustedEntryFeePaise(matchData) {
  if (!matchData || typeof matchData !== "object") return 0;
  const candidateKeys = [
    "entryFee",
    "entry_fee",
    "matchFee",
    "match_fee",
    "joinFee",
    "join_fee",
    "entryAmount",
    "entry_amount",
    "fee",
    "price",
  ];
  for (const key of candidateKeys) {
    if (matchData[key] === undefined || matchData[key] === null) continue;
    const val = parseNonNegativeNumber(matchData[key]);
    if (val !== null) {
      return Math.max(0, roundPaise(val));
    }
  }
  return 0;
}

/**
 * Extracts the trusted total slot capacity from the Firestore match document.
 */
function extractTrustedTotalSlots(matchData) {
  if (!matchData || typeof matchData !== "object") return 48;
  const candidateKeys = [
    "totalSlots",
    "total_slots",
    "maxSlots",
    "max_slots",
    "slots",
    "capacity",
    "maxPlayers",
    "max_players",
  ];
  for (const key of candidateKeys) {
    if (matchData[key] === undefined || matchData[key] === null) continue;
    const val = parseNonNegativeNumber(matchData[key]);
    if (val !== null && val >= 1) {
      return Math.floor(val);
    }
  }
  return 48;
}

/**
 * Extracts a single non-negative number from the first present key in a document.
 */
function extractFirstPresentNumber(data, keys) {
  if (!data || typeof data !== "object") return 0;
  for (const key of keys) {
    if (data[key] === undefined || data[key] === null) continue;
    const val = parseNonNegativeNumber(data[key]);
    if (val !== null) return val;
  }
  return 0;
}

/**
 * Extracts authoritative wallet component balances in integer paise.
 *
 * CRITICAL SECURITY INVARIANT:
 * - When wallets/{uid} exists, ONLY trust its non-overlapping component balances
 *   (mainBalance + bonusBalance + winningBalance).
 * - NEVER inflate balance by merging stale users/{uid} fields or double-counting
 *   aggregate fields like balance / walletBalance / totalBalance.
 * - If wallets/{uid} has none of the component fields, fall back to its legacy aggregate field.
 * - If wallets/{uid} does NOT exist, treat wallet balance as ₹0 (never allow an uninitialized
 *   client-writable user field to grant free match entries).
 */
function extractAuthoritativeWalletPaise(walletData, walletExists) {
  if (!walletExists || !walletData || typeof walletData !== "object") {
    return {
      mainPaise: 0,
      bonusPaise: 0,
      winningPaise: 0,
      totalPaise: 0,
    };
  }

  const hasComponentFields =
    walletData.mainBalance !== undefined ||
    walletData.depositBalance !== undefined ||
    walletData.bonusBalance !== undefined ||
    walletData.bonus !== undefined ||
    walletData.winningBalance !== undefined ||
    walletData.winnings !== undefined;

  if (!hasComponentFields) {
    const legacyAgg = extractFirstPresentNumber(walletData, [
      "balance",
      "walletBalance",
      "totalBalance",
    ]);
    const mainPaise = Math.max(0, roundPaise(legacyAgg));
    return {
      mainPaise,
      bonusPaise: 0,
      winningPaise: 0,
      totalPaise: mainPaise,
    };
  }

  const mainPaise = Math.max(
    0,
    roundPaise(extractFirstPresentNumber(walletData, ["mainBalance", "depositBalance"]))
  );
  const bonusPaise = Math.max(
    0,
    roundPaise(extractFirstPresentNumber(walletData, ["bonusBalance", "bonus"]))
  );
  const winningPaise = Math.max(
    0,
    roundPaise(extractFirstPresentNumber(walletData, ["winningBalance", "winnings"]))
  );

  return {
    mainPaise,
    bonusPaise,
    winningPaise,
    totalPaise: mainPaise + bonusPaise + winningPaise,
  };
}

/**
 * Parses a Firestore Timestamp, Date, epoch ms/sec number, or ISO string into epoch ms.
 */
function parseTimestampMillis(raw) {
  if (raw === null || raw === undefined) return null;
  if (typeof raw === "object") {
    if (typeof raw.toMillis === "function") {
      const ms = raw.toMillis();
      return Number.isFinite(ms) ? ms : null;
    }
    if (typeof raw.toDate === "function") {
      const ms = raw.toDate().getTime();
      return Number.isFinite(ms) ? ms : null;
    }
    if (raw instanceof Date) {
      const ms = raw.getTime();
      return Number.isFinite(ms) ? ms : null;
    }
    if (typeof raw._seconds === "number") {
      return raw._seconds * 1000 + Math.floor((raw._nanoseconds || 0) / 1e6);
    }
    if (typeof raw.seconds === "number") {
      return raw.seconds * 1000 + Math.floor((raw.nanoseconds || 0) / 1e6);
    }
  }
  if (typeof raw === "number" && Number.isFinite(raw) && raw > 0) {
    return raw < 1e12 ? Math.round(raw * 1000) : Math.round(raw);
  }
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (!trimmed) return null;
    if (/^\d{10,13}$/.test(trimmed)) {
      const n = Number(trimmed);
      return n < 1e12 ? n * 1000 : n;
    }
    const parsed = Date.parse(trimmed);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

function parseOptionalBool(matchData, keys) {
  for (const key of keys) {
    if (matchData[key] === undefined || matchData[key] === null) continue;
    const v = matchData[key];
    if (typeof v === "boolean") return v;
    if (typeof v === "number") return v !== 0;
    if (typeof v === "string") {
      const s = v.trim().toLowerCase();
      if (["true", "1", "yes", "open", "enabled", "active", "published"].includes(s)) return true;
      if (["false", "0", "no", "closed", "disabled", "inactive", "unpublished"].includes(s)) return false;
    }
  }
  return null;
}

/**
 * Validates match availability, status, room release state, and joining deadline.
 */
function validateMatchAvailability(matchData, nowMillis) {
  if (!matchData || typeof matchData !== "object") {
    return { ok: false, status: 404, code: "INVALID_TOURNAMENT", message: "Match is no longer available." };
  }

  const isPublished = parseOptionalBool(matchData, ["isPublished", "published"]);
  const isVisible = parseOptionalBool(matchData, ["visible", "isVisible"]);
  const isActive = parseOptionalBool(matchData, ["active", "isActive"]);
  if (isPublished === false || isVisible === false || isActive === false) {
    return {
      ok: false,
      status: 409,
      code: "MATCH_NOT_OPEN",
      message: isActive === false ? "Match is inactive." : "Match is no longer available.",
    };
  }

  const statuses = [
    matchData.status,
    matchData.rawStatus,
    matchData.matchStatus,
    matchData.tournamentStatus,
  ]
    .filter((s) => typeof s === "string" && s.trim().length > 0)
    .map((s) => s.trim().toLowerCase());

  for (const s of statuses) {
    if (s === "completed" || s === "finished" || s === "ended" || s === "done") {
      return { ok: false, status: 409, code: "MATCH_NOT_OPEN", message: "Match has ended." };
    }
    if (s === "cancelled" || s === "canceled") {
      return { ok: false, status: 409, code: "MATCH_NOT_OPEN", message: "Match was cancelled." };
    }
    if (CLOSED_MATCH_STATUSES.has(s)) {
      return { ok: false, status: 409, code: "REGISTRATION_CLOSED", message: "Match registration has closed." };
    }
  }

  const roomReleased = parseOptionalBool(matchData, ["roomReleased", "isRoomReleased"]);
  if (roomReleased === true) {
    return { ok: false, status: 409, code: "REGISTRATION_CLOSED", message: "Match registration has closed." };
  }

  const regOpen = parseOptionalBool(matchData, ["registrationOpen", "isRegistrationOpen"]);
  if (regOpen === false) {
    return { ok: false, status: 409, code: "REGISTRATION_CLOSED", message: "Match registration has closed." };
  }

  const regStatus =
    typeof matchData.registrationStatus === "string"
      ? matchData.registrationStatus.trim().toLowerCase()
      : "";
  if (regStatus && CLOSED_REGISTRATION_VALUES.has(regStatus)) {
    return { ok: false, status: 409, code: "REGISTRATION_CLOSED", message: "Match registration has closed." };
  }

  // Check explicit registration deadline or match start time minus cutoff
  const closeKeys = [
    "registrationCloseTimestamp",
    "registrationCloseTime",
    "registrationCloseAt",
    "registrationDeadline",
    "joinDeadline",
    "closeTime",
  ];
  let deadlineMs = null;
  for (const key of closeKeys) {
    const parsed = parseTimestampMillis(matchData[key]);
    if (parsed !== null) {
      deadlineMs = parsed;
      break;
    }
  }
  if (deadlineMs === null) {
    const startKeys = [
      "matchStartTimestamp",
      "scheduledTimestamp",
      "startTime",
      "startTimestamp",
      "matchStartTime",
    ];
    for (const key of startKeys) {
      const startMs = parseTimestampMillis(matchData[key]);
      if (startMs !== null) {
        const cutoffMin = parseNonNegativeNumber(
          matchData.registrationCutoffMinutes ?? matchData.cutoffMinutes
        );
        deadlineMs = startMs - (cutoffMin !== null ? cutoffMin : 0) * 60 * 1000;
        break;
      }
    }
  }

  if (deadlineMs !== null && nowMillis >= deadlineMs) {
    return {
      ok: false,
      status: 409,
      code: "DEADLINE_PASSED",
      message: "Match registration has closed.",
    };
  }

  return { ok: true };
}

/**
 * Normalizes occupiedSlots map into a clean Map<slotNumber, occupantObject>
 * handling keys like "1", "slot_1", "Slot 1" and preserving existing entries.
 */
function parseOccupiedSlotsMap(matchData, totalSlots) {
  const raw =
    matchData && typeof matchData.occupiedSlots === "object" && matchData.occupiedSlots !== null
      ? matchData.occupiedSlots
      : {};
  const bySlot = new Map();
  const rawCopy = {};

  for (const [k, v] of Object.entries(raw)) {
    if (v === null || v === undefined) continue;
    rawCopy[String(k)] = v;
    const explicitNum =
      typeof v === "object" && v !== null
        ? parseNonNegativeNumber(v.slotNumber ?? v.selectedSlot)
        : null;
    const keyDigits = String(k).replace(/[^0-9]/g, "");
    const keyNum = keyDigits ? Number(keyDigits) : null;
    const slotNum =
      explicitNum && explicitNum >= 1 && explicitNum <= totalSlots
        ? Math.floor(explicitNum)
        : keyNum && keyNum >= 1 && keyNum <= totalSlots
          ? Math.floor(keyNum)
          : null;
    if (slotNum !== null) {
      bySlot.set(slotNum, v);
    }
  }
  return { bySlot, rawCopy };
}

/**
 * Exact integer-paise wallet deduction (Bonus -> Main -> Winning) preserving
 * Main Balance, Bonus Balance, and Winning Balance invariants with zero rounding drift.
 */
function computeExactDeductionPaise(walletPaise, entryFeePaise) {
  const safeFee = Math.max(0, Math.round(Number(entryFeePaise || 0)));
  const mainPaise = Math.max(0, Math.round(Number(walletPaise.mainPaise || 0)));
  const bonusPaise = Math.max(0, Math.round(Number(walletPaise.bonusPaise || 0)));
  const winningPaise = Math.max(0, Math.round(Number(walletPaise.winningPaise || 0)));
  const totalPaise = mainPaise + bonusPaise + winningPaise;

  if (safeFee > 0 && totalPaise < safeFee) {
    return {
      sufficient: false,
      totalPaise,
      entryFeePaise: safeFee,
      shortfallPaise: safeFee - totalPaise,
    };
  }

  let remaining = safeFee;
  const deductedBonusPaise = Math.min(bonusPaise, remaining);
  remaining -= deductedBonusPaise;

  const deductedMainPaise = Math.min(mainPaise, remaining);
  remaining -= deductedMainPaise;

  const deductedWinningPaise = Math.min(winningPaise, remaining);
  remaining -= deductedWinningPaise;

  if (remaining > 0) {
    return {
      sufficient: false,
      totalPaise,
      entryFeePaise: safeFee,
      shortfallPaise: remaining,
    };
  }

  const newBonusPaise = bonusPaise - deductedBonusPaise;
  const newMainPaise = mainPaise - deductedMainPaise;
  const newWinningPaise = winningPaise - deductedWinningPaise;
  const newTotalPaise = newMainPaise + newBonusPaise + newWinningPaise;

  let balanceType = "FREE";
  if (safeFee > 0) {
    if (deductedMainPaise === safeFee) balanceType = "MAIN";
    else if (deductedBonusPaise === safeFee) balanceType = "BONUS";
    else if (deductedWinningPaise === safeFee) balanceType = "WINNING";
    else balanceType = "COMBINED";
  }

  return {
    sufficient: true,
    entryFeePaise: safeFee,
    previousTotalPaise: totalPaise,
    deductedBonusPaise,
    deductedMainPaise,
    deductedWinningPaise,
    newBonusPaise,
    newMainPaise,
    newWinningPaise,
    newTotalPaise,
    balanceType,
  };
}

function sanitizeIdempotencyKey(rawKey) {
  if (typeof rawKey !== "string") return "";
  return rawKey.trim().replace(/[^a-zA-Z0-9._:-]/g, "").slice(0, 128);
}

function makeJoinError(httpStatus, code, message, extra = {}) {
  const err = new Error(message);
  err.httpStatus = httpStatus;
  err.code = code;
  Object.assign(err, extra);
  return err;
}

/**
 * Executes the complete atomic server-side Match Join inside a single Firestore transaction.
 *
 * Enforces all 12 steps atomically:
 * 1. Authenticated caller UID (verified before invocation).
 * 2. Live blocked/suspended user check on users/{uid}.
 * 3. Fetches latest wallet balance directly from wallets/{uid}.
 * 4. Fetches trusted entry fee from tournaments/{id} (or legacy matches/{id}).
 * 5. Validates match availability, status, roomReleased, and joining deadline.
 * 6. Validates slot range & slot availability (strictly rejects occupied slots — never overwrites).
 * 7. Checks duplicate join AND supports idempotencyKey replay for double-click Join.
 * 8. Checks walletBalancePaise >= entryFeePaise strictly (rejects ₹10 / ₹19 / ₹0 for ₹20 match).
 * 9. Deducts entry fee exactly once in integer paise across wallets/{uid} + mirrors users/{uid}.
 * 10. Reserves the requested slot in occupiedSlots + increments joinedSlots/joinedCount + updates participants.
 * 11. Creates deterministic booking record registrations/{tournamentId}_{uid} (Admin Web + User App compatible).
 * 12. Creates deterministic transaction history record transactions/match_entry_{tournamentId}_{uid}.
 */
async function executeSecureMatchJoin({
  db,
  uid,
  userEmail = "",
  tournamentId,
  slotNumber,
  ingameName = "",
  teamMembers = "",
  idempotencyKey = "",
  nowMillis = Date.now(),
  serverTimestampValue = null,
}) {
  const cleanUid = typeof uid === "string" ? uid.trim() : "";
  const cleanTournamentId = typeof tournamentId === "string" ? tournamentId.trim() : "";
  const requestedSlot = Number(slotNumber);
  const cleanIngameName = typeof ingameName === "string" ? ingameName.trim().slice(0, 60) : "";
  const cleanTeamMembers = typeof teamMembers === "string" ? teamMembers.trim().slice(0, 240) : "";
  const cleanIdempotencyKey = sanitizeIdempotencyKey(idempotencyKey);

  if (!cleanUid) {
    throw makeJoinError(401, "UNAUTHENTICATED", "Please login again.");
  }
  if (!cleanTournamentId) {
    throw makeJoinError(400, "INVALID_TOURNAMENT", "Provide a valid tournamentId.");
  }
  if (!Number.isInteger(requestedSlot) || requestedSlot < 1) {
    throw makeJoinError(400, "INVALID_SLOT", "Please select a valid match slot.");
  }

  const userRef = db.collection("users").doc(cleanUid);
  const walletRef = db.collection("wallets").doc(cleanUid);
  const primaryTourRef = db.collection("tournaments").doc(cleanTournamentId);
  const legacyMatchRef = db.collection("matches").doc(cleanTournamentId);
  const regId = `${cleanTournamentId}_${cleanUid}`;
  const regRef = db.collection("registrations").doc(regId);
  const txId = `match_entry_${regId}`;
  const txRef = db.collection("transactions").doc(txId);
  const idemHash = cleanIdempotencyKey
    ? crypto.createHash("sha256").update(`${cleanUid}:${cleanTournamentId}:${cleanIdempotencyKey}`).digest("hex").slice(0, 32)
    : "";
  const idemRef = idemHash ? db.collection("match_join_idempotency").doc(idemHash) : null;
  const nowTs = serverTimestampValue !== null ? serverTimestampValue : new Date(nowMillis);

  return db.runTransaction(async (tx) => {
    // PHASE 1: ALL READS BEFORE ANY WRITES (strict Firestore transaction invariant)
    const reads = [
      tx.get(userRef),
      tx.get(walletRef),
      tx.get(primaryTourRef),
      tx.get(legacyMatchRef),
      tx.get(regRef),
      tx.get(txRef),
    ];
    if (idemRef) reads.push(tx.get(idemRef));

    const [uSnap, wSnap, primaryTourSnap, legacyMatchSnap, rSnap, existingTxSnap, idemSnap] =
      await Promise.all(reads);

    const uData = uSnap.exists ? uSnap.data() || {} : {};
    const wData = wSnap.exists ? wSnap.data() || {} : {};

    // Step 2: Check blocked/suspended account status
    const liveCheck = assertActiveUnblockedAccount(uData);
    if (!liveCheck.allowed) {
      throw makeJoinError(liveCheck.status, liveCheck.code, liveCheck.message, {
        blockReason: liveCheck.blockReason,
        supportEmail: liveCheck.supportEmail,
      });
    }

    // Step 4: Fetch trusted match document (tournaments/{id} or legacy matches/{id})
    let matchRef = null;
    let matchData = null;
    if (primaryTourSnap.exists) {
      matchRef = primaryTourRef;
      matchData = primaryTourSnap.data() || {};
    } else if (legacyMatchSnap.exists) {
      matchRef = legacyMatchRef;
      matchData = legacyMatchSnap.data() || {};
    } else {
      throw makeJoinError(404, "INVALID_TOURNAMENT", "Match is no longer available.");
    }

    const matchTitle =
      String(
        matchData.title ||
          matchData.name ||
          matchData.matchName ||
          matchData.tournamentName ||
          `Match #${cleanTournamentId}`
      ).trim() || `Match #${cleanTournamentId}`;
    const entryFeePaise = extractTrustedEntryFeePaise(matchData);
    const entryFee = paiseToRupees(entryFeePaise);
    const totalSlots = extractTrustedTotalSlots(matchData);

    // Step 7a: Idempotent replay check (handles double-click Join & network retries safely)
    if (idemSnap && idemSnap.exists) {
      const prev = idemSnap.data() || {};
      const currentWalletPaise = extractAuthoritativeWalletPaise(wData, wSnap.exists);
      return {
        success: true,
        idempotentReplay: true,
        registrationId: prev.registrationId || regId,
        transactionId: prev.transactionId || (entryFeePaise > 0 ? txId : ""),
        tournamentId: cleanTournamentId,
        matchTitle: prev.matchTitle || matchTitle,
        slotNumber: Number(prev.slotNumber || requestedSlot),
        ingameName: prev.ingameName || cleanIngameName || uData.ffName || "Player",
        entryFee: Number(prev.entryFee ?? entryFee),
        remainingBalance: paiseToRupees(currentWalletPaise.totalPaise),
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
      };
    }

    const existingRegData = rSnap.exists ? rSnap.data() || {} : null;
    if (
      existingRegData &&
      cleanIdempotencyKey &&
      existingRegData.idempotencyKey &&
      existingRegData.idempotencyKey === cleanIdempotencyKey
    ) {
      const currentWalletPaise = extractAuthoritativeWalletPaise(wData, wSnap.exists);
      return {
        success: true,
        idempotentReplay: true,
        registrationId: regId,
        transactionId: existingRegData.transactionId || (entryFeePaise > 0 ? txId : ""),
        tournamentId: cleanTournamentId,
        matchTitle,
        slotNumber: Number(existingRegData.selectedSlot || existingRegData.slotNumber || requestedSlot),
        ingameName: existingRegData.ingameName || existingRegData.ffName || cleanIngameName || "Player",
        entryFee: Number(existingRegData.entryFeePaid ?? existingRegData.entryFee ?? entryFee),
        remainingBalance: paiseToRupees(currentWalletPaise.totalPaise),
        paymentStatus: existingRegData.paymentStatus || "SUCCESS",
        status: existingRegData.status || "CONFIRMED",
      };
    }

    // Step 7b: Duplicate join check across registration, match_entry transaction, participants, occupiedSlots
    const participantsRaw = Array.isArray(matchData.participants) ? matchData.participants : [];
    const currentParticipants = participantsRaw
      .map((p) => (p === null || p === undefined ? "" : String(p).trim()))
      .filter(Boolean);
    const { bySlot, rawCopy: updatedOccupiedSlots } = parseOccupiedSlotsMap(matchData, totalSlots);

    let existingUserSlot = null;
    for (const [slotIdx, occ] of bySlot.entries()) {
      if (occ && typeof occ === "object" && String(occ.userId || occ.uid || "").trim() === cleanUid) {
        existingUserSlot = slotIdx;
        break;
      }
    }

    if (rSnap.exists || existingTxSnap.exists || currentParticipants.includes(cleanUid) || existingUserSlot !== null) {
      const prevSlot = Number(
        (existingRegData && (existingRegData.selectedSlot || existingRegData.slotNumber)) ||
          existingUserSlot ||
          0
      );
      const slotSuffix = prevSlot > 0 ? ` (Slot ${prevSlot})` : "";
      throw makeJoinError(
        409,
        "ALREADY_JOINED",
        `You have already joined this match${slotSuffix}.`
      );
    }

    // Step 5: Validate match availability & joining deadline
    const availCheck = validateMatchAvailability(matchData, nowMillis);
    if (!availCheck.ok) {
      throw makeJoinError(availCheck.status, availCheck.code, availCheck.message);
    }

    // Step 6: Validate slot range, capacity, and strict single-winner slot lock
    const currentJoined = Math.max(
      0,
      Math.floor(
        extractFirstPresentNumber(matchData, [
          "joinedSlots",
          "joined_slots",
          "joinedCount",
          "joined",
          "currentPlayers",
          "registeredCount",
        ])
      ),
      bySlot.size,
      currentParticipants.length
    );

    if (currentJoined >= totalSlots) {
      throw makeJoinError(409, "MATCH_FULL", "Match is full.");
    }
    if (requestedSlot > totalSlots) {
      throw makeJoinError(
        400,
        "INVALID_SLOT",
        `Invalid slot #${requestedSlot}. Please select a slot between 1 and ${totalSlots}.`
      );
    }
    if (bySlot.has(requestedSlot)) {
      throw makeJoinError(
        409,
        "SLOT_TAKEN",
        "Selected slot is already occupied. Please choose another available slot."
      );
    }
    const reservedSlotsMap =
      matchData && typeof matchData.reservedSlots === "object" && matchData.reservedSlots !== null
        ? matchData.reservedSlots
        : null;
    const activeReservation = reservedSlotsMap ? reservedSlotsMap[String(requestedSlot)] : null;
    if (
      activeReservation &&
      typeof activeReservation === "object" &&
      String(activeReservation.status || "PENDING").toUpperCase() === "PENDING" &&
      Number(activeReservation.expiresAtMillis || 0) > nowMillis &&
      String(activeReservation.receiverUserId || "") !== cleanUid
    ) {
      throw makeJoinError(
        409,
        "SLOT_RESERVED",
        "This slot is temporarily reserved for a pending team invitation. Please choose another available slot."
      );
    }

    // Step 3 & Step 8: Fetch authoritative wallet balance from wallets/{uid} and enforce wallet >= entryFee
    const walletPaise = extractAuthoritativeWalletPaise(wData, wSnap.exists);
    const deduction = computeExactDeductionPaise(walletPaise, entryFeePaise);
    if (!deduction.sufficient) {
      throw makeJoinError(400, "INSUFFICIENT_BALANCE", INSUFFICIENT_BALANCE_MESSAGE, {
        requiredAmount: entryFee,
        availableBalance: paiseToRupees(walletPaise.totalPaise),
      });
    }

    const newMain = paiseToRupees(deduction.newMainPaise);
    const newBonus = paiseToRupees(deduction.newBonusPaise);
    const newWinning = paiseToRupees(deduction.newWinningPaise);
    const newTotalBalance = paiseToRupees(deduction.newTotalPaise);
    const previousBalance = paiseToRupees(deduction.previousTotalPaise);

    const resolvedIngameName =
      cleanIngameName ||
      String(uData.ffName || uData.freeFireName || uData.fullName || "Player").trim() ||
      `Player ${requestedSlot}`;
    const resolvedUserName =
      String(uData.fullName || uData.name || resolvedIngameName || userEmail || "Player").trim();
    const resolvedFfUid = String(uData.ffUid || uData.freeFireUid || "").trim();
    const resolvedEmail = String(uData.email || userEmail || "").trim();
    const resolvedCategory = String(matchData.category || matchData.matchType || "").trim();
    const slotKey = String(requestedSlot);

    // PHASE 2: ALL WRITES ATOMICALLY INSIDE THE SAME TRANSACTION
    // Step 9: Deduct entry fee exactly once from wallets/{uid} and mirror onto users/{uid}
    if (entryFeePaise > 0) {
      const walletPatch = {
        userId: cleanUid,
        mainBalance: newMain,
        bonusBalance: newBonus,
        winningBalance: newWinning,
        totalBalance: newTotalBalance,
        updatedAt: nowTs,
      };
      if (wData.balance !== undefined) walletPatch.balance = newTotalBalance;
      if (wData.walletBalance !== undefined) walletPatch.walletBalance = newTotalBalance;
      tx.set(walletRef, walletPatch, { merge: true });

      tx.set(
        userRef,
        {
          userId: cleanUid,
          uid: cleanUid,
          mainBalance: newMain,
          bonusBalance: newBonus,
          winningBalance: newWinning,
          balance: newTotalBalance,
          walletBalance: newTotalBalance,
          updatedAt: nowTs,
        },
        { merge: true }
      );
    }

    // Step 10: Reserve the requested slot atomically on the match document
    updatedOccupiedSlots[slotKey] = {
      slotNumber: requestedSlot,
      userId: cleanUid,
      uid: cleanUid,
      ingameName: resolvedIngameName,
      ffName: resolvedIngameName,
      ffUid: resolvedFfUid,
      teamMembers: cleanTeamMembers,
      paymentStatus: "SUCCESS",
      entryFeePaid: entryFee,
      joinedAt: nowTs,
    };
    const nextParticipants = currentParticipants.includes(cleanUid)
      ? currentParticipants
      : [...currentParticipants, cleanUid];
    const nextJoinedSlots = Math.max(
      currentJoined + 1,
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
      participants: nextParticipants,
      updatedAt: nowTs,
    });

    // Step 11: Create Admin Web + Android User App compatible booking record
    const regRecord = {
      id: regId,
      registrationId: regId,
      tournamentId: cleanTournamentId,
      matchId: cleanTournamentId,
      matchTitle,
      userId: cleanUid,
      uid: cleanUid,
      userName: resolvedUserName,
      userEmail: resolvedEmail,
      ffName: resolvedIngameName,
      ingameName: resolvedIngameName,
      ffUid: resolvedFfUid,
      freeFireUid: resolvedFfUid,
      selectedSlot: requestedSlot,
      slotNumber: requestedSlot,
      category: resolvedCategory,
      teamMembers: cleanTeamMembers,
      entryFee,
      entryFeePaid: entryFee,
      paymentStatus: "SUCCESS",
      status: "CONFIRMED",
      transactionId: entryFeePaise > 0 ? txId : "",
      idempotencyKey: cleanIdempotencyKey || regId,
      joinedAt: nowTs,
      createdAt: nowTs,
      updatedAt: nowTs,
    };
    tx.set(regRef, regRecord);

    // Step 12: Create deterministic wallet transaction history record
    if (entryFeePaise > 0) {
      tx.set(txRef, {
        id: txId,
        transactionId: txId,
        referenceId: regId,
        orderId: regId,
        idempotencyKey: cleanIdempotencyKey || txId,
        requestId: cleanIdempotencyKey || txId,
        uid: cleanUid,
        userId: cleanUid,
        tournamentId: cleanTournamentId,
        matchId: cleanTournamentId,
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
        previousBalance,
        updatedBalance: newTotalBalance,
        title: "Match Entry Fee",
        description: `Joined ${matchTitle} (Slot ${requestedSlot})`,
        status: "SUCCESS",
        createdAt: nowTs,
        processedAt: nowTs,
      });
    }

    if (idemRef) {
      tx.set(idemRef, {
        idempotencyKey: cleanIdempotencyKey,
        userId: cleanUid,
        tournamentId: cleanTournamentId,
        registrationId: regId,
        transactionId: entryFeePaise > 0 ? txId : "",
        matchTitle,
        slotNumber: requestedSlot,
        ingameName: resolvedIngameName,
        entryFee,
        paymentStatus: "SUCCESS",
        status: "CONFIRMED",
        createdAt: nowTs,
      });
    }

    return {
      success: true,
      idempotentReplay: false,
      registrationId: regId,
      transactionId: entryFeePaise > 0 ? txId : "",
      tournamentId: cleanTournamentId,
      matchTitle,
      slotNumber: requestedSlot,
      ingameName: resolvedIngameName,
      entryFee,
      remainingBalance: newTotalBalance,
      paymentStatus: "SUCCESS",
      status: "CONFIRMED",
    };
  });
}

module.exports = {
  INSUFFICIENT_BALANCE_MESSAGE,
  extractTrustedEntryFeePaise,
  extractTrustedTotalSlots,
  extractAuthoritativeWalletPaise,
  validateMatchAvailability,
  computeExactDeductionPaise,
  parseOccupiedSlotsMap,
  executeSecureMatchJoin,
};
