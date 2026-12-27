"use strict";

const MAX_WORKER_ENDPOINTS = 3;
const LOGIN_TIMEOUT_MS = 10000;
const REPLY_TIMEOUT_MS = 25000;

function parseWorkerEndpoints(value) {
  if (typeof value !== "string") {
    throw new TypeError("Worker URLs must be provided as a newline-separated string.");
  }

  const urls = value.split(/\r?\n/).map((url) => url.trim()).filter(Boolean);
  if (urls.length === 0 || urls.length > MAX_WORKER_ENDPOINTS) {
    throw new TypeError(`Configure between 1 and ${MAX_WORKER_ENDPOINTS} Worker URLs.`);
  }

  const endpoints = urls.map((url) => {
    let endpoint;
    try {
      endpoint = new URL(url);
    } catch {
      throw new TypeError("Worker URLs must be valid HTTPS *.workers.dev origins.");
    }
    if (endpoint.protocol !== "https:"
        || !endpoint.hostname.toLowerCase().endsWith(".workers.dev")
        || endpoint.username || endpoint.password || endpoint.search || endpoint.hash
        || (endpoint.pathname !== "/" && endpoint.pathname !== "")) {
      throw new TypeError("Worker URLs must be plain HTTPS *.workers.dev origins.");
    }
    return endpoint.origin;
  });

  if (new Set(endpoints).size !== endpoints.length) {
    throw new TypeError("Worker URLs must be unique.");
  }
  return endpoints;
}

async function postJson(fetchImpl, endpoint, body, timeoutMs) {
  const response = await fetchImpl(endpoint, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(timeoutMs)
  });
  const result = await response.json().catch(() => ({}));
  return { response, result };
}

async function generateReplyWithFailover({
  workerUrls,
  password,
  chat,
  maxReplyChars,
  fetchImpl = fetch
}) {
  const endpoints = parseWorkerEndpoints(workerUrls);
  const workerFailures = [];

  for (const endpoint of endpoints) {
    let stage = "login";
    try {
      const login = await postJson(fetchImpl, endpoint, { type: "login", password }, LOGIN_TIMEOUT_MS);
      if (!login.response.ok || typeof login.result.sessionToken !== "string"
          || !login.result.sessionToken || !Number.isFinite(login.result.expiresIn)) {
        const error = new Error("Worker login failed.");
        error.status = login.response.status;
        throw error;
      }

      stage = "reply";
      const result = await postJson(fetchImpl, endpoint, {
        type: "cat",
        source: "twostrangers",
        sessionToken: login.result.sessionToken,
        said: chat.said,
        history: chat.history,
        firstAutoReply: false
      }, REPLY_TIMEOUT_MS);
      if (!result.response.ok || result.result.error) {
        const error = new Error("Worker reply request failed.");
        error.status = result.response.status;
        throw error;
      }
      const reply = typeof result.result.reply === "string"
        ? Array.from(result.result.reply.trim()).slice(0, maxReplyChars).join("")
        : "";
      if (!reply) throw new Error("Worker returned an empty reply.");
      return reply;
    } catch (error) {
      workerFailures.push({
        host: new URL(endpoint).hostname,
        stage,
        status: Number.isInteger(error.status) ? error.status : null,
        error: error.name || "Error"
      });
    }
  }

  const error = new Error("All configured Workers failed.");
  error.workerFailures = workerFailures;
  throw error;
}

module.exports = { generateReplyWithFailover, parseWorkerEndpoints };
