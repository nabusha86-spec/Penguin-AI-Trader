const BRIDGE_URL = "http://127.0.0.1:47839";
const attachedTabs = new Set();

async function postEvent(event) {
  try {
    await fetch(`${BRIDGE_URL}/binodex/events`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(event)
    });
  } catch {
    // TITAN ENGINE may be stopped; the bridge will be retried on the next event.
  }
}

function isBinodexTab(tab) {
  const value = `${tab.url || ""} ${tab.title || ""}`.toLowerCase();
  return value.includes("binodex");
}

async function attach(tab) {
  if (!tab.id || attachedTabs.has(tab.id) || !isBinodexTab(tab)) return;
  try {
    await chrome.debugger.attach({ tabId: tab.id }, "1.3");
    await chrome.debugger.sendCommand({ tabId: tab.id }, "Network.enable", {});
    attachedTabs.add(tab.id);
  } catch {
    attachedTabs.delete(tab.id);
  }
}

chrome.tabs.onUpdated.addListener((tabId, changeInfo, tab) => {
  if (changeInfo.status === "complete" || changeInfo.title || changeInfo.url) {
    attach(tab);
  }
});

chrome.tabs.onRemoved.addListener((tabId) => attachedTabs.delete(tabId));

chrome.debugger.onEvent.addListener((source, method, params) => {
  if (!source.tabId || !attachedTabs.has(source.tabId)) return;
  if (method === "Network.webSocketCreated") {
    postEvent({
      type: "websocket-created",
      webSocketUrl: params.url,
      tabId: source.tabId
    });
  } else if (method === "Network.webSocketFrameReceived") {
    postEvent({
      type: "websocket-frame",
      webSocketUrl: params.response.url,
      payload: params.response.payloadData,
      tabId: source.tabId
    });
  }
});

chrome.runtime.onMessage.addListener((message, sender) => {
  if (sender.tab && isBinodexTab(sender.tab)) {
    postEvent({ ...message, type: "tab", tabId: sender.tab.id });
  }
});

async function pollActions() {
  try {
    const response = await fetch(`${BRIDGE_URL}/binodex/actions`);
    const data = await response.json();
    if (data.action) {
      const tabs = await chrome.tabs.query({});
      const tab = tabs.find(isBinodexTab);
      if (tab?.id) {
        const response = await chrome.tabs.sendMessage(tab.id, {
          type: "titan-action",
          id: data.id,
          direction: data.direction
        });
        await postEvent({
          type: "trade-confirmation",
          actionId: data.id,
          direction: data.direction,
          ok: response?.ok === true,
          reason: response?.reason || null
        });
      }
    }
  } catch {
    // The local bridge is optional and may not be running.
  }
  setTimeout(pollActions, 500);
}

chrome.tabs.query({}, (tabs) => tabs.forEach(attach));
pollActions();
