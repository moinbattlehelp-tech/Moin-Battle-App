const test = require("node:test");
const assert = require("node:assert/strict");
const {
  normalizeReferralCode,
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
} = require("./productionService");

test("Referral validation handles case-insensitivity, trimming, self-referral, duplicate, and invalid codes", () => {
  assert.equal(normalizeReferralCode("  mb136739 "), "MB136739");

  const validRes = evaluateReferralValidation({
    rawCode: "  mb136739 ",
    callerUid: "new_user_1",
    referrerDoc: { referrerId: "owner_1", ownerName: "Moin" },
  });
  assert.equal(validRes.valid, true);
  assert.equal(validRes.normalizedCode, "MB136739");
  assert.equal(validRes.referrerId, "owner_1");

  const selfRes = evaluateReferralValidation({
    rawCode: "MB136739",
    callerUid: "owner_1",
    referrerDoc: { referrerId: "owner_1", ownerName: "Moin" },
  });
  assert.equal(selfRes.valid, false);
  assert.equal(selfRes.code, "SELF_REFERRAL");

  const dupRes = evaluateReferralValidation({
    rawCode: "MB136739",
    callerUid: "new_user_1",
    callerAlreadyReferredBy: "MB999999",
    referrerDoc: { referrerId: "owner_1", ownerName: "Moin" },
  });
  assert.equal(dupRes.valid, false);
  assert.equal(dupRes.code, "ALREADY_REFERRED");

  const invalidRes = evaluateReferralValidation({
    rawCode: "NOPE9999",
    callerUid: "new_user_1",
    referrerDoc: null,
  });
  assert.equal(invalidRes.valid, false);
  assert.equal(invalidRes.code, "INVALID_REFERRAL_CODE");
});

test("Admin detection recognizes super_admin, isAdmin flag, custom claims, and both official admin emails", () => {
  assert.equal(isAdminUserData({ role: "super_admin" }), true);
  assert.equal(isAdminUserData({ role: "admin" }), true);
  assert.equal(isAdminUserData({ isAdmin: true }), true);
  assert.equal(isAdminUserData({ role: "user" }), false);

  assert.equal(isAdminTokenClaims({ email: "moinbattlehelp@gmail.com" }), true);
  assert.equal(isAdminTokenClaims({ email: "allgaming95110@gmail.com" }), true);
  assert.equal(isAdminTokenClaims({ admin: true }), true);
  assert.equal(isAdminTokenClaims({ email: "player@example.com" }), false);
});

test("Test Users are strictly blocked from Deposit and Withdrawal financial requests", () => {
  assert.equal(isTestUserData({ isTestUser: true }), true);
  assert.equal(isTestUserData({ accountType: "TEST" }), true);
  assert.equal(isTestUserData({ role: "test_user" }), true);
  assert.equal(isTestUserData({ accountType: "REAL", isTestUser: false }), false);

  const blockedDeposit = assertRealAccountForFinancialAction({ isTestUser: true }, "deposit request");
  assert.equal(blockedDeposit.allowed, false);
  assert.equal(blockedDeposit.status, 403);
  assert.equal(blockedDeposit.code, "TEST_USER_FINANCIAL_BLOCKED");

  const blockedWithdraw = assertRealAccountForFinancialAction({ accountType: "TEST" }, "withdrawal request");
  assert.equal(blockedWithdraw.allowed, false);
  assert.equal(blockedWithdraw.status, 403);

  const allowedReal = assertRealAccountForFinancialAction({ accountType: "REAL", isTestUser: false }, "deposit request");
  assert.equal(allowedReal.allowed, true);
});

test("Cumulative Leaderboard computes per-match kill rates accurately (Moin: Match 1 ₹2×2=₹4 + Match 2 ₹5×3=₹15 -> 2 Matches, 5 Kills, ₹19)", () => {
  const m1Earnings = computeMatchEarnings({ kills: 2, rewardPerKill: 2 });
  const m2Earnings = computeMatchEarnings({ kills: 3, rewardPerKill: 5 });
  assert.equal(m1Earnings, 4);
  assert.equal(m2Earnings, 15);

  const results = [
    {
      matchId: "match_1",
      userId: "uid_moin",
      playerName: "Moin",
      kills: 2,
      rewardPerKill: 2,
      matchEarnings: m1Earnings,
      status: "approved",
      updatedAtMs: 1000,
    },
    {
      matchId: "match_2",
      userId: "uid_moin",
      playerName: "Moin",
      kills: 3,
      rewardPerKill: 5,
      matchEarnings: m2Earnings,
      status: "approved",
      updatedAtMs: 2000,
    },
  ];

  const leaderboard = aggregateCumulativeLeaderboard(results);
  assert.equal(leaderboard.length, 1);
  assert.equal(leaderboard[0].userId, "uid_moin");
  assert.equal(leaderboard[0].totalMatches, 2);
  assert.equal(leaderboard[0].totalKills, 5);
  assert.equal(leaderboard[0].totalEarnings, 19);
  assert.equal(leaderboard[0].rank, 1);
});

test("Admin editing or rejecting a match result recalculates cumulative leaderboard cleanly and avoids double wallet credit", () => {
  // Admin edits match_2 from 3 kills (₹15) down to 1 kill (₹5)
  const editedResults = [
    { matchId: "match_1", userId: "uid_moin", playerName: "Moin", kills: 2, rewardPerKill: 2, matchEarnings: 4, status: "approved", updatedAtMs: 1000 },
    { matchId: "match_2", userId: "uid_moin", playerName: "Moin", kills: 3, rewardPerKill: 5, matchEarnings: 15, status: "approved", updatedAtMs: 2000 },
    { matchId: "match_2", userId: "uid_moin", playerName: "Moin", kills: 1, rewardPerKill: 5, matchEarnings: 5, status: "approved", updatedAtMs: 3000 },
    { matchId: "match_3", userId: "uid_moin", playerName: "Moin", kills: 4, rewardPerKill: 10, matchEarnings: 40, status: "rejected", updatedAtMs: 4000 },
  ];

  const leaderboard = aggregateCumulativeLeaderboard(editedResults);
  assert.equal(leaderboard.length, 1);
  assert.equal(leaderboard[0].totalMatches, 2);
  assert.equal(leaderboard[0].totalKills, 3); // 2 + 1 (match_3 rejected excluded!)
  assert.equal(leaderboard[0].totalEarnings, 9); // ₹4 + ₹5

  // Idempotent wallet credit verification:
  // 1. Re-saving exact same ₹15 result -> delta 0
  const repeatSave = computeIdempotentWalletDelta({ newMatchEarnings: 15, previouslyCreditedAmount: 15, status: "approved" });
  assert.equal(repeatSave.deltaAmount, 0);
  assert.equal(repeatSave.shouldAdjustWallet, false);

  // 2. Lowering ₹15 to ₹5 -> delta -10
  const lowered = computeIdempotentWalletDelta({ newMatchEarnings: 5, previouslyCreditedAmount: 15, status: "approved" });
  assert.equal(lowered.deltaAmount, -10);
  assert.equal(lowered.shouldAdjustWallet, true);

  // 3. Rejecting ₹15 -> delta -15
  const rejected = computeIdempotentWalletDelta({ newMatchEarnings: 15, previouslyCreditedAmount: 15, status: "rejected" });
  assert.equal(rejected.targetCreditedAmount, 0);
  assert.equal(rejected.deltaAmount, -15);
});

test("Block / Unblock system detects accountStatus=='blocked' and isBlocked==true, returns ACCOUNT_BLOCKED, and preserves wallet balances", () => {
  assert.equal(isBlockedUserData({ accountStatus: "blocked", isBlocked: false }), true);
  assert.equal(isBlockedUserData({ accountStatus: "active", isBlocked: true }), true);
  assert.equal(isBlockedUserData({ accountStatus: "BLOCKED" }), true);
  assert.equal(isBlockedUserData({ accountStatus: "active", isBlocked: false }), false);

  const blockedCheck = assertActiveUnblockedAccount({
    accountStatus: "blocked",
    isBlocked: true,
    blockReason: "Used unauthorized headshot script",
  });
  assert.equal(blockedCheck.allowed, false);
  assert.equal(blockedCheck.status, 403);
  assert.equal(blockedCheck.code, "ACCOUNT_BLOCKED");
  assert.equal(blockedCheck.message, "Your account has been blocked by Admin.");
  assert.equal(blockedCheck.blockReason, "Used unauthorized headshot script");
  assert.equal(blockedCheck.supportEmail, "moinbattlehelp@gmail.com");

  const financialBlocked = assertRealAccountForFinancialAction({
    accountStatus: "blocked",
    isBlocked: false,
    blockReason: "Chargeback fraud",
  }, "withdrawal request");
  assert.equal(financialBlocked.allowed, false);
  assert.equal(financialBlocked.code, "ACCOUNT_BLOCKED");

  const refBlocked = evaluateReferralValidation({
    rawCode: "MB123456",
    callerUid: "u2",
    referrerDoc: { referrerId: "u1", ownerName: "BadActor", accountStatus: "blocked" },
  });
  assert.equal(refBlocked.valid, false);
  assert.equal(refBlocked.code, "REFERRER_INELIGIBLE");

  const blockPatch = buildBlockUserPatch({
    reason: "Teaming in solo match",
    adminUid: "admin_1",
    adminEmail: "moinbattlehelp@gmail.com",
    timestampValue: "SERVER_TS",
  });
  assert.equal(blockPatch.accountStatus, "blocked");
  assert.equal(blockPatch.isBlocked, true);
  assert.equal(blockPatch.blockReason, "Teaming in solo match");
  assert.equal(blockPatch.blockedBy, "moinbattlehelp@gmail.com");
  assert.equal("balance" in blockPatch, false);
  assert.equal("winningBalance" in blockPatch, false);

  const unblockPatch = buildUnblockUserPatch({
    adminUid: "admin_1",
    adminEmail: "moinbattlehelp@gmail.com",
    timestampValue: "SERVER_TS",
  });
  assert.equal(unblockPatch.accountStatus, "active");
  assert.equal(unblockPatch.isBlocked, false);
  assert.equal(unblockPatch.blockReason, "");
  assert.equal("balance" in unblockPatch, false);
  assert.equal("mainBalance" in unblockPatch, false);
  assert.equal("winningBalance" in unblockPatch, false);

  const restored = extractBlockDetails({ accountStatus: "active", isBlocked: false });
  assert.equal(restored.blocked, false);
});

test("Withdrawal approval updates single transaction in-place, blocks Test Users, and prevents duplicate SUCCESS records", () => {
  const { evaluateWithdrawalApprovalDecision } = require("./productionService");

  const realApproved = evaluateWithdrawalApprovalDecision({
    withdrawalData: { id: "w_1", userId: "u_real", status: "PENDING", amount: 150, transactionId: "withdrawal_w_1" },
    userData: { accountType: "REAL", isTestUser: false, accountStatus: "active" },
    actionGuardExists: false,
  });
  assert.equal(realApproved.allowed, true);
  assert.equal(realApproved.canonicalTxId, "withdrawal_w_1");

  const alreadySuccess = evaluateWithdrawalApprovalDecision({
    withdrawalData: { id: "w_1", userId: "u_real", status: "SUCCESS", amount: 150, transactionId: "withdrawal_w_1" },
    userData: { accountType: "REAL", isTestUser: false },
    actionGuardExists: false,
  });
  assert.equal(alreadySuccess.allowed, false);
  assert.equal(alreadySuccess.code, "ALREADY_PROCESSED");

  const guardDup = evaluateWithdrawalApprovalDecision({
    withdrawalData: { id: "w_1", userId: "u_real", status: "PENDING", amount: 150 },
    userData: { accountType: "REAL", isTestUser: false },
    actionGuardExists: true,
  });
  assert.equal(guardDup.allowed, false);
  assert.equal(guardDup.code, "ALREADY_PROCESSED");

  const testBlocked = evaluateWithdrawalApprovalDecision({
    withdrawalData: { id: "w_2", userId: "u_test", status: "PENDING", amount: 150, transactionId: "withdrawal_w_2" },
    userData: { accountType: "TEST", isTestUser: true },
    actionGuardExists: false,
  });
  assert.equal(testBlocked.allowed, false);
  assert.equal(testBlocked.code, "TEST_USER_FINANCIAL_BLOCKED");
});

test("Support ticket chat allows unlimited user messages while open, isolates owners, and permanently locks after Admin close", () => {
  const {
    normalizeSupportStatus,
    evaluateSupportTicketMessage,
    evaluateSupportTicketStatusTransition,
  } = require("./productionService");

  assert.equal(normalizeSupportStatus("In Progress"), "IN_PROGRESS");
  assert.equal(normalizeSupportStatus("closed"), "CLOSED");

  const openTicket = { userId: "u_1", status: "OPEN" };
  const userOpenMsg = evaluateSupportTicketMessage({
    ticketData: openTicket,
    callerUid: "u_1",
    isAdmin: false,
    callerUserData: { accountStatus: "active" },
    message: "Please check UTR 123456789012",
  });
  assert.equal(userOpenMsg.allowed, true);
  assert.equal(userOpenMsg.senderRole, "USER");

  const otherUserMsg = evaluateSupportTicketMessage({
    ticketData: openTicket,
    callerUid: "u_intruder",
    isAdmin: false,
    callerUserData: { accountStatus: "active" },
    message: "Trying to read/reply to another ticket",
  });
  assert.equal(otherUserMsg.allowed, false);
  assert.equal(otherUserMsg.status, 403);

  const userTryClose = evaluateSupportTicketStatusTransition({
    ticketData: openTicket,
    isAdmin: false,
    nextStatus: "CLOSED",
  });
  assert.equal(userTryClose.allowed, false);
  assert.equal(userTryClose.status, 403);

  const adminClose = evaluateSupportTicketStatusTransition({
    ticketData: openTicket,
    isAdmin: true,
    nextStatus: "CLOSED",
  });
  assert.equal(adminClose.allowed, true);
  assert.equal(adminClose.normalizedStatus, "CLOSED");
  assert.equal(adminClose.isClosing, true);

  const closedTicket = { userId: "u_1", status: "CLOSED" };
  const userMsgAfterClose = evaluateSupportTicketMessage({
    ticketData: closedTicket,
    callerUid: "u_1",
    isAdmin: false,
    callerUserData: { accountStatus: "active" },
    message: "Can I reopen this?",
  });
  assert.equal(userMsgAfterClose.allowed, false);
  assert.equal(userMsgAfterClose.code, "TICKET_CLOSED");

  const testReferrerCheck = evaluateReferralValidation({
    rawCode: "MB999888",
    callerUid: "u_new",
    referrerDoc: { referrerId: "u_test", ownerName: "Audit User", isTestUser: true },
  });
  assert.equal(testReferrerCheck.valid, false);
  assert.equal(testReferrerCheck.code, "REFERRER_INELIGIBLE");
});


