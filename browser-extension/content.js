const BRIDGE_TEXT_KEYS = ["buy", "sell", "купить", "продать"];

function getText(element) {
  return (element.innerText || element.textContent || "").trim().replace(/\s+/g, " ");
}

function extractPair() {
  const candidates = [
    ...document.querySelectorAll("[data-symbol], [data-pair], [data-instrument], [aria-label]")
  ];
  for (const element of candidates) {
    const value = element.getAttribute("data-symbol") ||
      element.getAttribute("data-pair") ||
      element.getAttribute("data-instrument") ||
      element.getAttribute("aria-label") || "";
    if (/^[A-Z]{3}\s*[/-]\s*[A-Z]{3}(?:\s*(OTC))?$/i.test(value.trim())) {
      return value.trim();
    }
  }
  const titlePair = document.title.match(/[A-Z]{3}\s*[/-]\s*[A-Z]{3}(?:\s*(OTC))?/i);
  return titlePair?.[0] || null;
}

function extractExpiry() {
  const text = document.body?.innerText || "";
  const match = text.match(/(?:expiration|expiry|экспирац(?:ия|и)|таймер)[^\d]{0,20}(\d+)\s*(s|sec|сек|m|min|мин)/i);
  if (!match) return null;
  const value = Number(match[1]);
  const unit = match[2].toLowerCase();
  return unit.startsWith("m") || unit.startsWith("м") || unit === "min" || unit === "мин"
    ? value * 60
    : value;
}

function extractTimeframe() {
  const text = document.body?.innerText || "";
  const match = text.match(/(?:таймфрейм|timeframe|interval)[^\d]{0,20}(\d+)\s*(s|sec|сек|m|min|мин)/i);
  if (!match) return null;
  const value = Number(match[1]);
  const unit = match[2].toLowerCase();
  return unit.startsWith("m") || unit.startsWith("м") || unit === "min" || unit === "мин"
    ? value * 60
    : value;
}

function collectButtons() {
  return [...document.querySelectorAll("button, [role='button']")]
    .map((element) => {
      const rect = element.getBoundingClientRect();
      return {
        text: getText(element),
        id: element.id || null,
        ariaLabel: element.getAttribute("aria-label"),
        dataAction: element.getAttribute("data-action"),
        enabled: !element.disabled && element.getAttribute("aria-disabled") !== "true",
        visible: rect.width > 0 && rect.height > 0
      };
    })
    .filter((button) => button.visible && button.text);
}

function sendTabState() {
  chrome.runtime.sendMessage({
    url: location.href,
    title: document.title,
    pair: extractPair(),
    expirySeconds: extractExpiry(),
    timeframeSeconds: extractTimeframe(),
    buttons: collectButtons()
  });
}

function findActionButton(direction) {
  const words = direction === "BUY" ? ["buy", "купить"] : ["sell", "продать"];
  return collectButtons()
    .filter((button) => button.enabled && words.some((word) =>
      button.text.toLowerCase() === word || button.text.toLowerCase().includes(word)))
    .find((button) => button.text);
}

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  if (message.type !== "titan-action") return;
  const button = findActionButton(message.direction);
  if (!button) {
    sendResponse({ ok: false, reason: "confirmed-button-not-found" });
    return;
  }
  const candidates = [...document.querySelectorAll("button, [role='button']")]
    .filter((element) => getText(element) === button.text);
  const target = candidates.find((element) => {
    const rect = element.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0 && !element.disabled;
  });
  if (!target) {
    sendResponse({ ok: false, reason: "button-not-visible" });
    return;
  }
  target.click();
  sendResponse({ ok: true });
});

sendTabState();
setInterval(sendTabState, 1000);
