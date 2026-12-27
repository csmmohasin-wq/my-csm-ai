"use strict";

const { initializeApp } = require("firebase-admin/app");
const { FieldValue, Timestamp, getFirestore } = require("firebase-admin/firestore");
const { defineSecret } = require("firebase-functions/params");
const { HttpsError, onCall } = require("firebase-functions/v2/https");
const {
  affordableReplyCharacters,
  cleanChatInput,
  countInputCharacters,
  creditsForCharacters,
  initialCreditsForNewAccount
} = require("./creditMath");

initializeApp();

const db = getFirestore();
const WORKER_URL = defineSecret("WORKER_URL");
const WORKER_PASSWORD = defineSecret("WORKER_PASSWORD");
const ADMIN_EMAIL = "csm.mohasin@gmail.com";
const CREDIT_GRANT = 1000;
const MAX_REPLY_CHARS = 1000;
const DEFAULT_POLICY = Object.freeze({ autoGrantInitialCredits: true });

function requireUser(request) {
  if (!request.auth || request.auth.token.firebase?.sign_in_provider !== "google.com") {
    throw new HttpsError("unauthenticated", "Google sign-in is required.");
  }
  const email = String(request.auth.token.email || "").toLowerCase();
  if (request.auth.token.email_verified !== true || !email) {
    throw new HttpsError("permission-denied", "A verified Google account is required.");
  }
  return { uid: request.auth.uid, email, token: request.auth.token };
}

async function ensureProfile(user) {
  const userRef = db.collection("users").doc(user.uid);
  const policyRef = db.collection("settings").doc("policy");
  return db.runTransaction(async (transaction) => {
    const [userSnapshot, policySnapshot] = await Promise.all([
      transaction.get(userRef),
      transaction.get(policyRef)
    ]);
    if (userSnapshot.exists) {
      const existing = userSnapshot.data();
      const role = user.email === ADMIN_EMAIL ? "admin" : "user";
      if (existing.email !== user.email || existing.role !== role) {
        transaction.update(userRef, {
          email: user.email,
          displayName: user.token.name || "",
          role,
          updatedAt: FieldValue.serverTimestamp()
        });
        existing.role = role;
      }
      return { ...existing, email: user.email };
    }

    const policy = policySnapshot.exists ? policySnapshot.data() : DEFAULT_POLICY;
    const role = user.email === ADMIN_EMAIL ? "admin" : "user";
    const credits = initialCreditsForNewAccount(policy);
    const profile = {
      uid: user.uid,
      email: user.email,
      displayName: user.token.name || "",
      photoUrl: user.token.picture || "",
      role,
      enabled: true,
      credits,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp()
    };
    transaction.set(userRef, profile);
    if (!policySnapshot.exists) transaction.set(policyRef, DEFAULT_POLICY);
    return profile;
  });
}

async function requireAdmin(user) {
  const snapshot = await db.collection("users").doc(user.uid).get();
  if (!snapshot.exists || snapshot.data().role !== "admin"
      || user.email !== ADMIN_EMAIL) {
    throw new HttpsError("permission-denied", "Admin access is required.");
  }
  return snapshot.data();
}

function workerEndpoint() {
  const endpoint = new URL(WORKER_URL.value());
  if (endpoint.protocol !== "https:" || !endpoint.hostname.toLowerCase().endsWith(".workers.dev")
      || endpoint.username || endpoint.password || endpoint.search || endpoint.hash
      || (endpoint.pathname !== "/" && endpoint.pathname !== "")) {
    throw new Error("Worker URL must be a plain HTTPS *.workers.dev origin.");
  }
  return endpoint.origin;
}

async function getWorkerSession() {
  const endpoint = workerEndpoint();
  const response = await fetch(endpoint, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ type: "login", password: WORKER_PASSWORD.value() }),
    signal: AbortSignal.timeout(15000)
  });
  const result = await response.json().catch(() => ({}));
  if (!response.ok || typeof result.sessionToken !== "string"
      || !result.sessionToken || !Number.isFinite(result.expiresIn)) {
    throw new Error(result.error || `Worker login failed (HTTP ${response.status}).`);
  }
  return result.sessionToken;
}

async function askWorker(chat, maxReplyChars) {
  const endpoint = workerEndpoint();
  const sessionToken = await getWorkerSession();
  const response = await fetch(endpoint, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      type: "cat",
      source: "twostrangers",
      sessionToken,
      said: chat.said,
      history: chat.history,
      firstAutoReply: false
    }),
    signal: AbortSignal.timeout(30000)
  });
  const result = await response.json().catch(() => ({}));
  if (!response.ok || result.error) {
    throw new Error(result.error || `Worker request failed (HTTP ${response.status}).`);
  }
  const reply = typeof result.reply === "string"
    ? Array.from(result.reply.trim()).slice(0, maxReplyChars).join("")
    : "";
  if (!reply) throw new Error("Worker returned an empty reply.");
  return reply;
}

exports.getAccount = onCall(async (request) => {
  const user = requireUser(request);
  const profile = await ensureProfile(user);
  const requestSnapshot = await db.collection("creditRequests").doc(user.uid).get();
  let autoGrantInitialCredits;
  if (profile.role === "admin") {
    const policySnapshot = await db.collection("settings").doc("policy").get();
    autoGrantInitialCredits = policySnapshot.exists
      ? policySnapshot.data().autoGrantInitialCredits !== false
      : DEFAULT_POLICY.autoGrantInitialCredits;
  }
  return {
    uid: user.uid,
    email: user.email,
    displayName: profile.displayName || "",
    role: profile.role,
    enabled: profile.enabled !== false,
    credits: profile.credits || 0,
    autoGrantInitialCredits,
    creditRequest: requestSnapshot.exists ? requestSnapshot.data() : null
  };
});

exports.requestCredits = onCall(async (request) => {
  const user = requireUser(request);
  const profileRef = db.collection("users").doc(user.uid);
  const requestRef = db.collection("creditRequests").doc(user.uid);
  await db.runTransaction(async (transaction) => {
    const [profileSnapshot, requestSnapshot] = await Promise.all([
      transaction.get(profileRef),
      transaction.get(requestRef)
    ]);
    if (!profileSnapshot.exists || profileSnapshot.data().enabled === false) {
      throw new HttpsError("permission-denied", "This account is unavailable.");
    }
    if (profileSnapshot.data().role === "admin") {
      throw new HttpsError("failed-precondition", "Admins adjust their own credits from the admin panel.");
    }
    if ((profileSnapshot.data().credits || 0) > 0) {
      throw new HttpsError("failed-precondition", "Request more credits after your balance reaches zero.");
    }
    if (requestSnapshot.exists && requestSnapshot.data().status === "pending") {
      throw new HttpsError("already-exists", "You already have a pending credit request.");
    }
    transaction.set(requestRef, {
      userId: user.uid,
      email: user.email,
      displayName: user.token.name || "",
      status: "pending",
      requestedAt: FieldValue.serverTimestamp(),
      reviewedAt: null,
      reviewedBy: null
    });
  });
  return { status: "pending" };
});

exports.generateReply = onCall(
  { secrets: [WORKER_URL, WORKER_PASSWORD], timeoutSeconds: 60 },
  async (request) => {
    const user = requireUser(request);
    let chat;
    try {
      chat = cleanChatInput(request.data || {});
    } catch (error) {
      throw new HttpsError("invalid-argument", error.message);
    }
    const requestedReplyChars = Math.max(1, Math.min(
      MAX_REPLY_CHARS,
      Number.isInteger(request.data?.maxReplyChars) ? request.data.maxReplyChars : 500
    ));
    const inputChars = countInputCharacters(chat);
    const userRef = db.collection("users").doc(user.uid);
    const usageRef = db.collection("usage").doc();
    let reservedCredits;
    let allowedReplyChars;

    await db.runTransaction(async (transaction) => {
      const userSnapshot = await transaction.get(userRef);
      if (!userSnapshot.exists) throw new HttpsError("failed-precondition", "Account setup is incomplete.");
      const profile = userSnapshot.data();
      if (profile.enabled === false) throw new HttpsError("permission-denied", "This account has been disabled.");
      allowedReplyChars = affordableReplyCharacters(
        profile.credits || 0,
        inputChars,
        requestedReplyChars
      );
      if (allowedReplyChars <= 0) {
        throw new HttpsError("resource-exhausted", "Not enough credits. Request more from admin.");
      }
      reservedCredits = creditsForCharacters(inputChars + allowedReplyChars);
      if ((profile.credits || 0) < reservedCredits) {
        throw new HttpsError("resource-exhausted", "Not enough credits. Request more from admin.");
      }
      transaction.update(userRef, {
        credits: profile.credits - reservedCredits,
        updatedAt: FieldValue.serverTimestamp()
      });
      transaction.set(usageRef, {
        userId: user.uid,
        email: user.email,
        inputChars,
        reservedCredits,
        creditsUsed: reservedCredits,
        status: "reserved",
        createdAt: FieldValue.serverTimestamp()
      });
    });

    try {
      const reply = await askWorker(chat, allowedReplyChars);
      const creditsUsed = creditsForCharacters(inputChars + Array.from(reply).length);
      const remainingCredits = await db.runTransaction(async (transaction) => {
        const userSnapshot = await transaction.get(userRef);
        if (!userSnapshot.exists) throw new HttpsError("not-found", "Account not found.");
        const profile = userSnapshot.data();
        if (profile.enabled === false) throw new HttpsError("permission-denied", "This account was disabled.");
        const balance = Math.max(0, (profile.credits || 0) + reservedCredits - creditsUsed);
        transaction.update(userRef, {
          credits: balance,
          updatedAt: FieldValue.serverTimestamp()
        });
        transaction.update(usageRef, {
          creditsUsed,
          replyChars: Array.from(reply).length,
          status: "success",
          completedAt: FieldValue.serverTimestamp()
        });
        return balance;
      });
      return { reply, creditsUsed, remainingCredits };
    } catch (error) {
      await db.runTransaction(async (transaction) => {
        const [userSnapshot, usageSnapshot] = await Promise.all([
          transaction.get(userRef),
          transaction.get(usageRef)
        ]);
        if (userSnapshot.exists && usageSnapshot.exists
            && usageSnapshot.data().status === "reserved") {
          transaction.update(userRef, {
            credits: (userSnapshot.data().credits || 0) + reservedCredits,
            updatedAt: FieldValue.serverTimestamp()
          });
          transaction.update(usageRef, {
            creditsUsed: 0,
            status: "failed",
            completedAt: FieldValue.serverTimestamp(),
            error: String(error.message || "Worker request failed").slice(0, 300)
          });
        }
      });
      if (error instanceof HttpsError) throw error;
      console.error("AI generation failed", { uid: user.uid, message: error.message });
      throw new HttpsError("unavailable", "AI reply failed. Reserved credits were returned.");
    }
  }
);

exports.adminDashboard = onCall(async (request) => {
  const user = requireUser(request);
  await requireAdmin(user);
  const [usersSnapshot, requestsSnapshot, usageSnapshot, policySnapshot] = await Promise.all([
    db.collection("users").orderBy("createdAt", "desc").limit(200).get(),
    db.collection("creditRequests").where("status", "==", "pending").limit(200).get(),
    db.collection("usage").orderBy("createdAt", "desc").limit(100).get(),
    db.collection("settings").doc("policy").get()
  ]);
  return {
    users: usersSnapshot.docs.map((doc) => ({ uid: doc.id, ...doc.data() })),
    requests: requestsSnapshot.docs.map((doc) => ({ uid: doc.id, ...doc.data() })),
    usage: usageSnapshot.docs.map((doc) => ({ id: doc.id, ...doc.data() })),
    autoGrantInitialCredits: policySnapshot.exists
      ? policySnapshot.data().autoGrantInitialCredits !== false
      : DEFAULT_POLICY.autoGrantInitialCredits
  };
});

exports.adminAction = onCall(async (request) => {
  const actor = requireUser(request);
  await requireAdmin(actor);
  const { action, targetUid } = request.data || {};
  if (action === "setAutoGrant") {
    if (typeof request.data.enabled !== "boolean") {
      throw new HttpsError("invalid-argument", "enabled must be true or false.");
    }
    await db.collection("settings").doc("policy").set({
      autoGrantInitialCredits: request.data.enabled,
      updatedAt: FieldValue.serverTimestamp(),
      updatedBy: actor.uid
    }, { merge: true });
    return { autoGrantInitialCredits: request.data.enabled };
  }
  if (typeof targetUid !== "string" || !targetUid
      || (targetUid === actor.uid && action !== "adjustCredits")) {
    throw new HttpsError("invalid-argument", "Choose a valid non-admin account.");
  }

  const targetRef = db.collection("users").doc(targetUid);
  const requestRef = db.collection("creditRequests").doc(targetUid);
  const actionRef = db.collection("usage").doc();
  return db.runTransaction(async (transaction) => {
    const [targetSnapshot, requestSnapshot] = await Promise.all([
      transaction.get(targetRef),
      transaction.get(requestRef)
    ]);
    if (!targetSnapshot.exists
        || (targetSnapshot.data().role === "admin" && targetUid !== actor.uid)) {
      throw new HttpsError("not-found", "User not found.");
    }
    const profile = targetSnapshot.data();
    let changes;
    if (action === "approveRequest" || action === "rejectRequest") {
      if (!requestSnapshot.exists || requestSnapshot.data().status !== "pending") {
        throw new HttpsError("failed-precondition", "There is no pending request for this user.");
      }
      const approved = action === "approveRequest";
      transaction.update(requestRef, {
        status: approved ? "approved" : "rejected",
        reviewedAt: FieldValue.serverTimestamp(),
        reviewedBy: actor.uid
      });
      if (approved) {
        transaction.update(targetRef, {
          credits: (profile.credits || 0) + CREDIT_GRANT,
          updatedAt: FieldValue.serverTimestamp()
        });
      }
      changes = { status: approved ? "approved" : "rejected", creditDelta: approved ? CREDIT_GRANT : 0 };
    } else if (action === "setEnabled") {
      if (typeof request.data.enabled !== "boolean") {
        throw new HttpsError("invalid-argument", "enabled must be true or false.");
      }
      transaction.update(targetRef, {
        enabled: request.data.enabled,
        updatedAt: FieldValue.serverTimestamp()
      });
      changes = { enabled: request.data.enabled };
    } else if (action === "adjustCredits") {
      const amount = request.data.amount;
      const nextCredits = (profile.credits || 0) + amount;
      if (!Number.isInteger(amount) || amount < -100000 || amount > 100000
          || nextCredits < 0 || nextCredits > 100000) {
        throw new HttpsError("invalid-argument", "Credit adjustment must keep balance between 0 and 100,000.");
      }
      transaction.update(targetRef, {
        credits: profile.credits + amount,
        updatedAt: FieldValue.serverTimestamp()
      });
      changes = { creditDelta: amount };
    } else {
      throw new HttpsError("invalid-argument", "Unsupported admin action.");
    }

    transaction.set(actionRef, {
      userId: targetUid,
      email: profile.email,
      action: `admin:${action}`,
      adminUid: actor.uid,
      details: changes,
      createdAt: Timestamp.now()
    });
    return { ok: true, ...changes };
  });
});
