const ADMIN_EMAILS = new Set([
  "allgaming95110@gmail.com",
  "moinbattlehelp@gmail.com",
]);

const ADMIN_ROLES = new Set([
  "admin",
  "superadmin",
  "super_admin",
]);

const TEST_ACCOUNT_TYPES = new Set([
  "TEST",
  "TEST_USER",
  "DEMO",
  "SANDBOX",
]);

const TEST_ROLES = new Set([
  "test",
  "test_user",
  "tester",
  "demo",
]);

const REJECTED_RESULT_STATUSES = new Set([
  "rejected",
  "declined",
  "cancelled",
  "canceled",
  "failed",
  "pending",
  "unpaid",
  "invalid",
]);

function roundPaise(amount) {
  const num = Number(amount);
  if (!Number.isFinite(num)) return 0;
  return Math.round(num * 100);
}

function paiseToRupees(paise) {
  return Math.round(Number(paise || 0)) / 100;
}

function normalizeReferralCode(rawCode) {
  if (typeof rawCode !== "string") return "";
  return rawCode.trim().toUpperCase().replace(/[^A-Z0-9]/g, "");
}

function isAdminUserData(userData) {
  if (!userData || typeof userData !== "object") return false;
  if (userData.isAdmin === true) return true;
  const role = typeof userData.role === "string" ? userData.role.trim().toLowerCase() : "";
  return ADMIN_ROLES.has(role);
}

function isAdminTokenClaims(decoded) {
  if (!decoded || typeof decoded !== "object") return false;
  if (decoded.admin === true) return true;
  const role = typeof decoded.role === "string" ? decoded.role.trim().toLowerCase() : "";
  if (ADMIN_ROLES.has(role)) return true;
  const email = typeof decoded.email === "string" ? decoded.email.trim().toLowerCase() : "";
  return ADMIN_EMAILS.has(email);
}

function isTestUserData(userData) {
  if (!userData || typeof userData !== "object") return false;
  if (userData.isTestUser === true || userData.testUser === true) return true;
  const acctType = typeof userData.accountType === "string"
    ? userData.accountType.trim().toUpperCase()
    : (typeof userData.userType === "string" ? userData.userType.trim().toUpperCase() : "");
  if (TEST_ACCOUNT_TYPES.has(acctType)) return true;
  const role = typeof userData.role === "string" ? userData.role.trim().toLowerCase() : "";
  return TEST_ROLES.has(role);
}

/**
 * Pure per-match earnings calculator.
 * Always computes using THIS match's own rewardPerKill rate (never a global kill rate).
 */
function computeMatchEarnings({ kills = 0, rewardPerKill = 0, booyahPrize = 0, explicitEarnings = null }) {
  const safeKills = Math.max(0, Math.floor(Number(kills) || 0));
  const safeRate = Math.max(0, Number(rewardPerKill) || 0);
  const safeBooyah = Math.max(0, Number(booyahPrize) || 0);
  if (explicitEarnings !== null && explicitEarnings !== undefined && Number(explicitEarnings) >= 0) {
    const explicitNum = Number(explicitEarnings);
    if (Number.isFinite(explicitNum) && (explicitNum > 0 || (safeKills === 0 && safeBooyah === 0))) {
      return paiseToRupees(roundPaise(explicitNum));
    }
  }
  const totalPaise = roundPaise(safeKills * safeRate) + roundPaise(safeBooyah);
  return paiseToRupees(Math.max(0, totalPaise));
}

/**
 * Computes idempotent wallet adjustment delta when an Admin creates or edits a match result.
 * Prevents double crediting on repeated saves and adjusts cleanly on corrections.
 */
function computeIdempotentWalletDelta({ newMatchEarnings, previouslyCreditedAmount = 0, status = "approved" }) {
  const normalizedStatus = String(status || "approved").trim().toLowerCase();
  const targetEarnings = REJECTED_RESULT_STATUSES.has(normalizedStatus)
    ? 0
    : Math.max(0, Number(newMatchEarnings) || 0);
  const prevCredited = Math.max(0, Number(previouslyCreditedAmount) || 0);
  const deltaPaise = roundPaise(targetEarnings) - roundPaise(prevCredited);
  return {
    targetCreditedAmount: paiseToRupees(roundPaise(targetEarnings)),
    deltaAmount: paiseToRupees(deltaPaise),
    shouldAdjustWallet: Math.abs(deltaPaise) >= 1,
  };
}

/**
 * Aggregates cumulative leaderboard stats from independent per-match results.
 * - Deduplicates by (matchId, userId), choosing the most recently updated result so Admin edits recalculate safely.
 * - Excludes rejected / cancelled / pending / invalid results.
 * - Preserves each match's own rewardPerKill rate.
 * - Ranks using existing rules: totalEarnings desc, then totalKills desc, then totalWins desc, then playerName asc.
 */
function aggregateCumulativeLeaderboard(matchResults = []) {
  const dedupByMatchUser = new Map();

  for (const raw of matchResults) {
    if (!raw || typeof raw !== "object") continue;
    const userId = String(raw.userId || raw.uid || "").trim();
    const matchId = String(raw.matchId || raw.tournamentId || raw.resultId || raw.id || "").trim();
    if (!userId || !matchId) continue;

    const key = `${matchId}__${userId}`;
    const updatedMs = Number(raw.updatedAtMs || raw.createdAtMs || 0);
    const existing = dedupByMatchUser.get(key);
    if (!existing || updatedMs >= existing.updatedMs) {
      dedupByMatchUser.set(key, { raw, updatedMs });
    }
  }

  const byUser = new Map();
  for (const { raw } of dedupByMatchUser.values()) {
    const statusLower = String(raw.status || "approved").trim().toLowerCase();
    if (REJECTED_RESULT_STATUSES.has(statusLower)) continue;

    const userId = String(raw.userId || raw.uid || "").trim();
    const kills = Math.max(0, Math.floor(Number(raw.kills ?? raw.approvedKills ?? 0) || 0));
    const rewardPerKill = Math.max(0, Number(raw.rewardPerKill ?? raw.perKillRate ?? raw.perKill ?? 0) || 0);
    const booyahPrize = Math.max(0, Number(raw.booyahPrize ?? 0) || 0);
    const explicitRaw = raw.matchEarnings ?? raw.amount ?? raw.prizeWon ?? raw.prize;
    const matchEarnings = computeMatchEarnings({
      kills,
      rewardPerKill,
      booyahPrize,
      explicitEarnings: explicitRaw !== undefined && explicitRaw !== null && Number(explicitRaw) > 0 ? Number(explicitRaw) : null,
    });

    if (kills <= 0 && matchEarnings <= 0) continue;

    const current = byUser.get(userId) || {
      userId,
      playerName: String(raw.playerName || raw.ffName || raw.freeFireName || "Pro Player").trim() || "Pro Player",
      freeFireUid: String(raw.freeFireUid || raw.ffUid || "").trim(),
      totalMatches: 0,
      totalKills: 0,
      totalWins: 0,
      totalEarningsPaise: 0,
    };

    if ((!current.playerName || current.playerName === "Pro Player") && (raw.playerName || raw.ffName)) {
      current.playerName = String(raw.playerName || raw.ffName).trim();
    }
    if (!current.freeFireUid && (raw.freeFireUid || raw.ffUid)) {
      current.freeFireUid = String(raw.freeFireUid || raw.ffUid).trim();
    }

    current.totalMatches += 1;
    current.totalKills += kills;
    if (matchEarnings > 0) current.totalWins += 1;
    current.totalEarningsPaise += roundPaise(matchEarnings);
    byUser.set(userId, current);
  }

  const ranked = Array.from(byUser.values())
    .map((entry) => ({
      userId: entry.userId,
      playerName: entry.playerName,
      freeFireUid: entry.freeFireUid,
      totalMatches: entry.totalMatches,
      totalKills: entry.totalKills,
      totalWins: entry.totalWins,
      totalEarnings: paiseToRupees(entry.totalEarningsPaise),
    }))
    .sort((a, b) => {
      if (b.totalEarnings !== a.totalEarnings) return b.totalEarnings - a.totalEarnings;
      if (b.totalKills !== a.totalKills) return b.totalKills - a.totalKills;
      if (b.totalWins !== a.totalWins) return b.totalWins - a.totalWins;
      return a.playerName.toLowerCase().localeCompare(b.playerName.toLowerCase());
    })
    .map((entry, idx) => ({ ...entry, rank: idx + 1 }));

  return ranked;
}

const BLOCKED_STATUSES = new Set([
  "blocked",
  "suspended",
  "banned",
]);

const SUPPORT_EMAIL = "moinbattlehelp@gmail.com";

function isBlockedUserData(userData) {
  if (!userData || typeof userData !== "object") return false;
  if (userData.isBlocked === true) return true;
  const acctStatus = typeof userData.accountStatus === "string"
    ? userData.accountStatus.trim().toLowerCase()
    : "";
  if (BLOCKED_STATUSES.has(acctStatus)) return true;
  const legacyStatus = typeof userData.status === "string"
    ? userData.status.trim().toLowerCase()
    : "";
  return BLOCKED_STATUSES.has(legacyStatus);
}

function extractBlockDetails(userData) {
  const blocked = isBlockedUserData(userData);
  const rawReason = userData && typeof userData.blockReason === "string"
    ? userData.blockReason.trim()
    : (userData && typeof userData.blockedReason === "string" ? userData.blockedReason.trim() : "");
  return {
    blocked,
    accountStatus: blocked ? "blocked" : (String(userData?.accountStatus || "active").trim().toLowerCase() || "active"),
    isBlocked: blocked,
    blockReason: rawReason || (blocked ? "Policy violation or suspicious activity detected by Admin." : ""),
    blockedAt: userData?.blockedAt || null,
    blockedBy: typeof userData?.blockedBy === "string" ? userData.blockedBy.trim() : "",
    supportEmail: SUPPORT_EMAIL,
  };
}

function assertActiveUnblockedAccount(userData) {
  const details = extractBlockDetails(userData);
  if (details.blocked) {
    return {
      allowed: false,
      status: 403,
      code: "ACCOUNT_BLOCKED",
      message: "Your account has been blocked by Admin.",
      blockReason: details.blockReason,
      supportEmail: SUPPORT_EMAIL,
    };
  }
  if (
    userData &&
    (userData.isDeleted === true ||
      String(userData.accountStatus || "").trim().toLowerCase() === "deleted")
  ) {
    return {
      allowed: false,
      status: 403,
      code: "ACCOUNT_DELETED",
      message: "This account has been deleted and can no longer be accessed.",
      supportEmail: SUPPORT_EMAIL,
    };
  }
  return { allowed: true, status: 200, code: "OK" };
}

function buildBlockUserPatch({ reason = "", adminUid = "", adminEmail = "", timestampValue = null }) {
  const cleanReason = String(reason || "").trim().slice(0, 500) ||
    "Violation of MOIN BATTLE Fair Play & Anti-Cheat rules.";
  return {
    accountStatus: "blocked",
    isBlocked: true,
    blockReason: cleanReason,
    blockedBy: String(adminEmail || adminUid || "admin").trim(),
    blockedByUid: String(adminUid || "").trim(),
    blockedAt: timestampValue,
    updatedAt: timestampValue,
  };
}

function buildUnblockUserPatch({ adminUid = "", adminEmail = "", timestampValue = null }) {
  return {
    accountStatus: "active",
    isBlocked: false,
    blockReason: "",
    unblockedBy: String(adminEmail || adminUid || "admin").trim(),
    unblockedByUid: String(adminUid || "").trim(),
    unblockedAt: timestampValue,
    updatedAt: timestampValue,
  };
}

/**
 * Validates a referral code lookup result consistently (case-insensitive, trimmed, no self-referral, no duplicate claim).
 */
function evaluateReferralValidation({
  rawCode,
  callerUid = "",
  callerAlreadyReferredBy = "",
  referrerDoc = null,
}) {
  const cleanCode = normalizeReferralCode(rawCode);
  if (!cleanCode || cleanCode.length < 4) {
    return { valid: false, code: "INVALID_REFERRAL_CODE", message: "Invalid referral code. Please check and try again." };
  }
  if (callerAlreadyReferredBy && String(callerAlreadyReferredBy).trim().length > 0) {
    return { valid: false, code: "ALREADY_REFERRED", message: "A referral code has already been applied to your account." };
  }
  if (!referrerDoc || !referrerDoc.referrerId) {
    return { valid: false, code: "INVALID_REFERRAL_CODE", message: "Invalid referral code. Please check and try again." };
  }
  if (
    isBlockedUserData(referrerDoc) ||
    isTestUserData(referrerDoc) ||
    referrerDoc.isDeleted === true ||
    referrerDoc.referralDisabled === true
  ) {
    return { valid: false, code: "REFERRER_INELIGIBLE", message: "Invalid referral code. Please check and try again." };
  }
  if (callerUid && referrerDoc.referrerId === callerUid) {
    return { valid: false, code: "SELF_REFERRAL", message: "You cannot apply your own referral code." };
  }
  return {
    valid: true,
    code: "VALID",
    normalizedCode: cleanCode,
    referrerId: referrerDoc.referrerId,
    ownerName: String(referrerDoc.ownerName || "Player").trim() || "Player",
  };
}

/**
 * Validates whether a user is allowed to submit real financial requests (Deposit / Withdrawal).
 */
function assertRealAccountForFinancialAction(userData, actionName = "financial request") {
  const activeCheck = assertActiveUnblockedAccount(userData);
  if (!activeCheck.allowed) {
    return activeCheck;
  }
  if (isTestUserData(userData)) {
    return {
      allowed: false,
      status: 403,
      code: "TEST_USER_FINANCIAL_BLOCKED",
      message: `Test accounts cannot submit real ${actionName}s.`,
    };
  }
  return { allowed: true, status: 200, code: "OK" };
}

function normalizeSupportStatus(raw) {
  const clean = String(raw || "OPEN")
    .trim()
    .toUpperCase()
    .replace(/\s+/g, "_");
  if (clean === "CLOSED" || clean === "CLOSE") return "CLOSED";
  if (clean === "RESOLVED") return "RESOLVED";
  if (clean === "IN_PROGRESS" || clean === "INPROGRESS" || clean === "ANSWERED") return "IN_PROGRESS";
  return "OPEN";
}

function evaluateSupportTicketMessage({ ticketData, callerUid, callerUserData, isAdmin, message }) {
  const cleanMsg = String(message || "").trim();
  if (!cleanMsg || cleanMsg.length > 2000) {
    return { allowed: false, status: 400, code: "INVALID_MESSAGE", message: "Message must be between 1 and 2000 characters." };
  }
  if (!ticketData) {
    return { allowed: false, status: 404, code: "TICKET_NOT_FOUND", message: "Support ticket not found." };
  }
  const ownerUid = String(ticketData.userId || ticketData.uid || "").trim();
  if (!isAdmin && ownerUid !== String(callerUid || "").trim()) {
    return { allowed: false, status: 403, code: "FORBIDDEN", message: "You do not have permission to access this ticket." };
  }
  if (!isAdmin) {
    const activeCheck = assertActiveUnblockedAccount(callerUserData || {});
    if (!activeCheck.allowed) {
      return activeCheck;
    }
    if (normalizeSupportStatus(ticketData.status) === "CLOSED") {
      return {
        allowed: false,
        status: 403,
        code: "TICKET_CLOSED",
        message: "This support ticket has been closed by Admin and can no longer receive messages.",
      };
    }
  }
  return {
    allowed: true,
    status: 200,
    code: "OK",
    senderRole: isAdmin ? "ADMIN" : "USER",
    cleanMessage: cleanMsg,
    ownerUid,
  };
}

function evaluateSupportTicketStatusTransition({ ticketData, nextStatus, isAdmin }) {
  if (!isAdmin) {
    return {
      allowed: false,
      status: 403,
      code: "ADMIN_ONLY_STATUS_CHANGE",
      message: "Only Admin can change ticket status or close a support ticket.",
    };
  }
  if (!ticketData) {
    return { allowed: false, status: 404, code: "TICKET_NOT_FOUND", message: "Support ticket not found." };
  }
  const normalizedNext = normalizeSupportStatus(nextStatus);
  return {
    allowed: true,
    status: 200,
    code: "OK",
    normalizedStatus: normalizedNext,
    isClosing: normalizedNext === "CLOSED",
  };
}

function evaluateWithdrawalApprovalDecision({ withdrawalData, userData, actionGuardExists }) {
  if (!withdrawalData) {
    return { allowed: false, status: 404, code: "WITHDRAWAL_NOT_FOUND", message: "Withdrawal record not found." };
  }
  if (isTestUserData(userData || {}) || isTestUserData(withdrawalData)) {
    return {
      allowed: false,
      status: 403,
      code: "TEST_USER_FINANCIAL_BLOCKED",
      message: "Test user withdrawals cannot be approved for real payout.",
    };
  }
  const rawStatus = String(withdrawalData.status || "PENDING").trim().toUpperCase();
  const isTerminal = ["SUCCESS", "APPROVED", "PAID", "COMPLETED", "REJECTED", "FAILED", "CANCELLED"].includes(rawStatus);
  if (isTerminal || withdrawalData.approvalProcessed === true || withdrawalData.refundProcessed === true || actionGuardExists) {
    return {
      allowed: false,
      status: 409,
      code: "ALREADY_PROCESSED",
      message: `Withdrawal has already been processed (${rawStatus}).`,
    };
  }
  const canonicalTxId = String(withdrawalData.transactionId || "").trim() || `withdrawal_${String(withdrawalData.id || "").trim()}`;
  return {
    allowed: true,
    status: 200,
    code: "OK",
    canonicalTxId,
  };
}

module.exports = {
  ADMIN_EMAILS,
  ADMIN_ROLES,
  TEST_ACCOUNT_TYPES,
  TEST_ROLES,
  REJECTED_RESULT_STATUSES,
  BLOCKED_STATUSES,
  SUPPORT_EMAIL,
  normalizeReferralCode,
  normalizeSupportStatus,
  isAdminUserData,
  isAdminTokenClaims,
  isTestUserData,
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
};
