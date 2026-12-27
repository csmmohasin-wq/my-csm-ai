(() => {
  if (window.__csmChatInstalled) return;
  window.__csmChatInstalled = true;

  const CHAT_SELECTOR = "#messages, #rc-msgs";
  const MAX_HISTORY = 14;
  const seen = new Set();
  let enabled = false;
  let busy = false;
  let initialized = false;
  let activeChatId = null;
  let fallbackAnchor = null;
  let fallbackId = "";

  function transcript() {
    const list = document.querySelector(CHAT_SELECTOR);
    if (!list) return null;
    const systemCode = list.querySelector(".msg-system.msg-code")?.textContent || "";
    const anchor = list.firstElementChild;
    if (!systemCode && !list.getAttribute("data-chat-id") && anchor !== fallbackAnchor) {
      fallbackAnchor = anchor;
      fallbackId = `chat-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
    }
    const chatId = systemCode.match(/\bchat\s+([a-z0-9-]{3,32})\b/i)?.[1]
      || list.getAttribute("data-chat-id")
      || fallbackId
      || "active-chat";
    const messages = [...list.querySelectorAll(".msg")]
      .filter(node => !node.classList.contains("msg-system"))
      .map((node, index) => {
        const ariaLabel = node.getAttribute("aria-label") || "";
        const classId = [...node.classList].find(name => /^msg-(?:id|data)-/.test(name));
        const id = node.getAttribute("data-id") || classId ||
          (ariaLabel.startsWith("Stranger:") ? `stranger-${index}` : `message-${index}`);
        const role = node.classList.contains("msg-them")
          || node.classList.contains("msg-stranger")
          || node.classList.contains("msg-incoming")
          || ariaLabel.startsWith("Stranger:") ? "user" : "assistant";
        const text = (node.querySelector(".txt")?.textContent || node.textContent || "").trim();
        return { id, role, text };
      })
      .filter(message => message.text);
    return { chatId, messages };
  }

  function keyFor(chatId, message) {
    return `${chatId}|${message.id}|${message.text}`;
  }

  function scan() {
    const current = transcript();
    if (!current) return;
    if (!initialized || current.chatId !== activeChatId) {
      initialized = true;
      activeChatId = current.chatId;
      seen.clear();
      current.messages.filter(message => message.role === "user")
        .forEach(message => seen.add(keyFor(current.chatId, message)));
      return;
    }
    if (!enabled || busy) return;
    const incoming = current.messages.at(-1);
    if (!incoming || incoming.role !== "user") return;
    const key = keyFor(current.chatId, incoming);
    if (seen.has(key)) return;
    seen.add(key);
    busy = true;
    const history = current.messages.slice(-MAX_HISTORY - 1, -1)
      .map(({ role, text }) => ({ r: role, t: text.slice(0, 600) }));
    try {
      window.CsmNative.postMessage(JSON.stringify({
        type: "incoming",
        chatId: current.chatId,
        id: incoming.id,
        said: incoming.text.slice(0, 4000),
        history
      }));
    } catch (error) {
      busy = false;
      window.CsmNative.postMessage(JSON.stringify({
        type: "status",
        message: `AI bridge unavailable: ${error.message}`
      }));
    }
  }

  function currentPageMatches(chatId, messageId) {
    const current = transcript();
    const latest = current?.messages.at(-1);
    return enabled && current?.chatId === chatId && latest?.role === "user"
      && latest.id === messageId;
  }

  function setComposerValue(composer, value) {
    const setter = Object.getOwnPropertyDescriptor(
      HTMLTextAreaElement.prototype, "value"
    )?.set;
    if (!setter) throw new Error("Chat message box is not a supported text area.");
    composer.focus();
    setter.call(composer, value);
    composer.dispatchEvent(new InputEvent("input", {
      bubbles: true, inputType: "insertText", data: value
    }));
    composer.dispatchEvent(new Event("change", { bubbles: true }));
  }

  async function applyReply(
    chatId, messageId, reply, autoSend, slowTyping, replyDelayMs, typingSpeedMs
  ) {
    try {
      if (!currentPageMatches(chatId, messageId)) {
        throw new Error("Chat changed; the reply was not inserted.");
      }
      await new Promise(resolve => setTimeout(resolve, replyDelayMs));
      if (!currentPageMatches(chatId, messageId)) {
        throw new Error("Chat changed during the reply delay.");
      }
      const composer = document.querySelector("#msg-input, #rc-text");
      const send = document.querySelector("#send-btn, #rc-send");
      if (!(composer instanceof HTMLTextAreaElement)
          || !(send instanceof HTMLButtonElement)
          || composer.disabled || composer.value.trim()) {
        throw new Error("Message box is unavailable or already has text.");
      }
      for (let index = 0; index < reply.length; index += 1) {
        if (!currentPageMatches(chatId, messageId)) {
          setComposerValue(composer, "");
          throw new Error("Chat changed; typing was stopped.");
        }
        setComposerValue(composer, reply.slice(0, index + 1));
        if (slowTyping) await new Promise(resolve => setTimeout(resolve, typingSpeedMs));
      }
      if (!autoSend) {
        window.CsmNative.postMessage(JSON.stringify({
          type: "status", message: "Reply is ready to review in the message box."
        }));
        return;
      }
      const deadline = Date.now() + 2500;
      while (send.disabled && Date.now() < deadline) {
        await new Promise(resolve => setTimeout(resolve, 100));
      }
      if (!currentPageMatches(chatId, messageId) || send.disabled) {
        setComposerValue(composer, "");
        throw new Error("Send is unavailable; the reply was not sent.");
      }
      send.click();
      window.CsmNative.postMessage(JSON.stringify({
        type: "status", message: "Send clicked; check the chat to confirm delivery."
      }));
    } catch (error) {
      window.CsmNative.postMessage(JSON.stringify({
        type: "status", message: error.message || "Could not insert reply."
      }));
    } finally {
      busy = false;
      queueMicrotask(scan);
    }
  }

  window.CSMChat = {
    setEnabled(value) {
      enabled = value === true;
      if (!enabled) busy = false;
      if (enabled) scan();
    },
    releaseBusy() {
      busy = false;
      queueMicrotask(scan);
    },
    applyReply,
    scan
  };

  const observer = new MutationObserver(scan);
  observer.observe(document.documentElement, { childList: true, subtree: true });
  scan();
})();
