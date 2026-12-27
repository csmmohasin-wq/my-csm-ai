"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const {
  affordableReplyCharacters,
  cleanChatInput,
  countInputCharacters,
  creditsForCharacters,
  initialCreditsForNewAccount
} = require("./creditMath");

test("credit cost rounds total characters up for every four characters", () => {
  assert.equal(creditsForCharacters(0), 0);
  assert.equal(creditsForCharacters(4), 1);
  assert.equal(creditsForCharacters(5), 2);
  assert.throws(() => creditsForCharacters(-1), RangeError);
});

test("reply length is capped to the remaining balance so small balances stay usable", () => {
  assert.equal(affordableReplyCharacters(1, 1, 500), 3);
  assert.equal(affordableReplyCharacters(10, 20, 500), 20);
  assert.equal(affordableReplyCharacters(1, 4, 500), 0);
});

test("initial grant policy only controls newly created account balances", () => {
  assert.equal(initialCreditsForNewAccount({ autoGrantInitialCredits: true }), 1000);
  assert.equal(initialCreditsForNewAccount({ autoGrantInitialCredits: false }), 0);
  assert.equal(initialCreditsForNewAccount(undefined), 1000);
});

test("input is bounded and character counts include chat history", () => {
  const chat = cleanChatInput({
    said: "hello",
    history: [{ r: "assistant", t: "hi" }, { r: "other", t: "there" }]
  });
  assert.deepEqual(chat.history, [
    { r: "assistant", t: "hi" },
    { r: "user", t: "there" }
  ]);
  assert.equal(countInputCharacters(chat), 12);
});

test("empty messages and extra history are rejected or bounded", () => {
  assert.throws(() => cleanChatInput({ said: "  " }), TypeError);
  const history = Array.from({ length: 20 }, (_, index) => ({ t: `${index}` }));
  const chat = cleanChatInput({ said: "hello", history });
  assert.equal(chat.history.length, 14);
  assert.equal(chat.history[0].t, "6");
});
