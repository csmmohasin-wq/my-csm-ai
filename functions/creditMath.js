"use strict";

const INITIAL_CREDITS = 1000;
const CREDIT_CHARS = 4;
const MAX_HISTORY_MESSAGES = 14;
const MAX_MESSAGE_CHARS = 4000;
const MAX_HISTORY_CHARS = 600;

function creditsForCharacters(characters) {
  if (!Number.isSafeInteger(characters) || characters < 0) {
    throw new RangeError("Character count must be a non-negative safe integer.");
  }
  return Math.ceil(characters / CREDIT_CHARS);
}

function initialCreditsForNewAccount(policy) {
  return policy && policy.autoGrantInitialCredits === false ? 0 : INITIAL_CREDITS;
}

function affordableReplyCharacters(credits, inputCharacters, requestedReplyCharacters) {
  if (!Number.isSafeInteger(credits) || credits < 0
      || !Number.isSafeInteger(inputCharacters) || inputCharacters < 0
      || !Number.isSafeInteger(requestedReplyCharacters) || requestedReplyCharacters < 1) {
    throw new RangeError("Credit and character counts must be valid non-negative integers.");
  }
  return Math.max(0, Math.min(requestedReplyCharacters, credits * CREDIT_CHARS - inputCharacters));
}

function cleanChatInput(data) {
  const said = typeof data.said === "string"
    ? Array.from(data.said.trim()).slice(0, MAX_MESSAGE_CHARS).join("")
    : "";
  const history = Array.isArray(data.history)
    ? data.history.slice(-MAX_HISTORY_MESSAGES).flatMap((item) => {
      if (!item || typeof item.t !== "string" || !item.t.trim()) return [];
      return [{
        r: item.r === "assistant" ? "assistant" : "user",
        t: Array.from(item.t.trim()).slice(0, MAX_HISTORY_CHARS).join("")
      }];
    })
    : [];

  if (!said) throw new TypeError("Message text is required.");
  return { said, history };
}

function countInputCharacters(chat) {
  return Array.from(chat.said).length
    + chat.history.reduce((total, item) => total + Array.from(item.t).length, 0);
}

module.exports = {
  INITIAL_CREDITS,
  MAX_HISTORY_MESSAGES,
  MAX_MESSAGE_CHARS,
  affordableReplyCharacters,
  cleanChatInput,
  countInputCharacters,
  creditsForCharacters,
  initialCreditsForNewAccount
};
