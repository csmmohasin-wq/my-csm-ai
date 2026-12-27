"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { generateReplyWithFailover, parseWorkerEndpoints } = require("./workerClient");

const primary = "https://primary.example.workers.dev";
const backup = "https://backup.example.workers.dev";

function jsonResponse(status, result) {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => result
  };
}

test("worker URLs accept one URL or up to three unique newline-separated origins", () => {
  assert.deepEqual(parseWorkerEndpoints(` ${primary} \r\n${backup}\n`), [primary, backup]);
  assert.deepEqual(parseWorkerEndpoints(primary), [primary]);
  assert.throws(() => parseWorkerEndpoints(`${primary}\n${primary}`), /unique/);
  assert.throws(() => parseWorkerEndpoints(`${primary}\n${backup}\nhttps://third.example.workers.dev\nhttps://fourth.example.workers.dev`), /between 1 and 3/);
  assert.throws(() => parseWorkerEndpoints("http://unsafe.example.workers.dev"), /HTTPS/);
  assert.throws(() => parseWorkerEndpoints("https://workers.dev"), /HTTPS/);
});

test("a reply failure on the primary Worker retries login and reply on the backup", async () => {
  const calls = [];
  const fetchImpl = async (url, options) => {
    const body = JSON.parse(options.body);
    calls.push({ url, type: body.type });
    if (url === primary) {
      return body.type === "login"
        ? jsonResponse(200, { sessionToken: "primary-session", expiresIn: 60 })
        : jsonResponse(503, { error: "temporarily unavailable" });
    }
    return body.type === "login"
      ? jsonResponse(200, { sessionToken: "backup-session", expiresIn: 60 })
      : jsonResponse(200, { reply: "backup reply" });
  };

  const reply = await generateReplyWithFailover({
    workerUrls: `${primary}\n${backup}`,
    password: "test-password",
    chat: { said: "hello", history: [] },
    maxReplyChars: 100,
    fetchImpl
  });

  assert.equal(reply, "backup reply");
  assert.deepEqual(calls, [
    { url: primary, type: "login" },
    { url: primary, type: "cat" },
    { url: backup, type: "login" },
    { url: backup, type: "cat" }
  ]);
});

test("a login failure skips to the next Worker, while all failures are reported", async () => {
  const calls = [];
  const fetchImpl = async (url, options) => {
    calls.push({ url, type: JSON.parse(options.body).type });
    if (url === primary) return jsonResponse(401, { error: "unauthorized" });
    return jsonResponse(200, { sessionToken: "backup-session", expiresIn: 60 });
  };

  await assert.rejects(
    generateReplyWithFailover({
      workerUrls: `${primary}\n${backup}`,
      password: "test-password",
      chat: { said: "hello", history: [] },
      maxReplyChars: 100,
      fetchImpl
    }),
    (error) => {
      assert.equal(error.message, "All configured Workers failed.");
      assert.equal(error.workerFailures.length, 2);
      assert.deepEqual(error.workerFailures.map((failure) => failure.stage), ["login", "reply"]);
      return true;
    }
  );
  assert.deepEqual(calls, [
    { url: primary, type: "login" },
    { url: backup, type: "login" },
    { url: backup, type: "cat" }
  ]);
});

test("a network error on one Worker falls through to the next Worker", async () => {
  const calls = [];
  const fetchImpl = async (url, options) => {
    const body = JSON.parse(options.body);
    calls.push({ url, type: body.type });
    if (url === primary) throw new TypeError("fetch failed");
    return body.type === "login"
      ? jsonResponse(200, { sessionToken: "backup-session", expiresIn: 60 })
      : jsonResponse(200, { reply: "backup reply" });
  };

  const reply = await generateReplyWithFailover({
    workerUrls: `${primary}\n${backup}`,
    password: "test-password",
    chat: { said: "hello", history: [] },
    maxReplyChars: 100,
    fetchImpl
  });

  assert.equal(reply, "backup reply");
  assert.deepEqual(calls, [
    { url: primary, type: "login" },
    { url: backup, type: "login" },
    { url: backup, type: "cat" }
  ]);
});
