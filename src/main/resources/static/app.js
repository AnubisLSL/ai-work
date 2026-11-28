const $ = (selector) => document.querySelector(selector);
const state = { tickets: [], filter: "ALL", busy: false };
let toastTimer;

function newRequestId() {
  return window.crypto?.randomUUID?.() || `web-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}
async function api(url, options = {}) {
  const requestId = newRequestId();
  const response = await fetch(url, {
    ...options,
    headers: { "Content-Type": "application/json", "X-Request-Id": requestId, ...(options.headers || {}) }
  });
  const traceId = response.headers.get("X-Request-Id") || requestId;
  let data = null;
  if (response.status !== 204) {
    try { data = await response.json(); } catch { data = null; }
  }
  if (!response.ok) {
    const error = new Error(data?.message || `请求失败（HTTP ${response.status}）`);
    error.traceId = traceId;
    throw error;
  }
  return { data, traceId };
}
function showToast(message) {
  const toast = $("#toast"); toast.textContent = message; toast.classList.add("show");
  clearTimeout(toastTimer); toastTimer = setTimeout(() => toast.classList.remove("show"), 2600);
}
function dateText(value) {
  if (!value) return "—";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString("zh-CN", { month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit" });
}
function appendTextCell(row, value, className = "") {
  const cell = document.createElement("td"); cell.textContent = value ?? "—"; if (className) cell.className = className; row.append(cell); return cell;
}
function renderTickets() {
  const body = $("#ticketRows"); body.replaceChildren();
  const visible = state.tickets.filter(t => state.filter === "ALL" || t.status === state.filter);
  $("#emptyState").hidden = visible.length !== 0;
  $("#listSummary").textContent = `显示 ${visible.length} 条 · 共 ${state.tickets.length} 条`;
  for (const ticket of visible) {
    const row = document.createElement("tr");
    appendTextCell(row, `#${ticket.id}  ${ticket.title}`, "ticket-name");
    const priorityCell = document.createElement("td");
    const priority = document.createElement("span"); priority.className = `priority priority-${ticket.priority}`;
    priority.textContent = ({ HIGH: "高", NORMAL: "普通", LOW: "低" })[ticket.priority] || ticket.priority; priorityCell.append(priority); row.append(priorityCell);
    const statusCell = document.createElement("td");
    const status = document.createElement("span"); status.className = `status status-${ticket.status}`;
    status.textContent = ticket.status === "OPEN" ? "处理中" : "已关闭"; statusCell.append(status); row.append(statusCell);
    appendTextCell(row, dateText(ticket.createdAt));
    const actionCell = document.createElement("td");
    if (ticket.status === "OPEN") {
      const close = document.createElement("button"); close.className = "close-button"; close.textContent = "关闭";
      close.setAttribute("aria-label", `关闭工单 ${ticket.id}`); close.addEventListener("click", () => closeTicket(ticket.id)); actionCell.append(close);
    } else actionCell.textContent = "—";
    row.append(actionCell); body.append(row);
  }
  const openCount = state.tickets.filter(t => t.status === "OPEN").length;
  $("#totalCount").textContent = state.tickets.length;
  $("#openCount").textContent = openCount;
  $("#closedCount").textContent = state.tickets.length - openCount;
}
async function loadTickets() {
  $("#listSummary").textContent = "正在加载…";
  try {
    const result = await api("/api/tickets"); state.tickets = result.data || []; renderTickets();
    $("#serviceState").classList.remove("offline"); $("#serviceState").lastChild.textContent = "服务正常";
  } catch (error) {
    $("#listSummary").textContent = "加载失败"; $("#serviceState").classList.add("offline"); $("#serviceState").lastChild.textContent = "服务异常";
    showToast(`${error.message} · Trace ID ${error.traceId || "未知"}`);
  }
}
async function closeTicket(id) {
  try {
    const result = await api(`/api/tickets/${id}/close`, { method: "POST" });
    showToast(`工单 #${result.data.id} 已关闭 · Trace ID ${result.traceId}`); await loadTickets();
  } catch (error) { showToast(`${error.message} · Trace ID ${error.traceId || "未知"}`); }
}
function setBusy(busy, button, label) {
  button.disabled = busy; button.dataset.originalLabel ||= button.textContent; button.textContent = busy ? label : button.dataset.originalLabel;
}
$("#createForm").addEventListener("submit", async (event) => {
  event.preventDefault(); const formElement = event.currentTarget; const button = $("#createButton"); setBusy(true, button, "正在创建…");
  const form = new FormData(formElement);
  try {
    const result = await api("/api/tickets", { method: "POST", body: JSON.stringify({ title: form.get("title"), description: form.get("description"), priority: form.get("priority") }) });
    formElement.reset(); showToast(`工单 #${result.data.id} 已创建 · Trace ID ${result.traceId}`); await loadTickets();
  } catch (error) { showToast(`${error.message} · Trace ID ${error.traceId || "未知"}`); }
  finally { setBusy(false, button, ""); }
});
function addChatBubble(role, label, text = "") {
  const history = $("#chatHistory"); $("#chatEmpty")?.remove();
  const bubble = document.createElement("div"); bubble.className = `chat-bubble ${role}`;
  const name = document.createElement("span"); name.className = "bubble-label"; name.textContent = label;
  const content = document.createElement("div"); content.className = "bubble-content"; content.textContent = text;
  bubble.append(name, content); history.append(bubble); history.scrollTop = history.scrollHeight;
  return { bubble, content };
}
async function submitAssistantStream() {
  const input = $("#assistantInput"); const message = input.value.trim(); if (!message) { input.focus(); return; }
  const button = $("#sendAssistant"); const badge = $("#sseBadge"); const badgeText = $("#sseStatus");
  const setStatus = (kind, text) => { badge.className = `sse-badge ${kind}`; badgeText.textContent = text; };
  addChatBubble("user", "你", message);
  const assistantBubble = addChatBubble("assistant streaming", "千问 · SSE", "正在建立 SSE 连接…");
  setBusy(true, button, "连接中…"); setStatus("connecting", "SSE 连接中");
  const requestId = newRequestId(); let gotToken = false;
  try {
    const response = await fetch("/api/assistant/stream", {
      method: "POST", headers: { "Content-Type": "application/json", "Accept": "text/event-stream", "X-Request-Id": requestId },
      body: JSON.stringify({ message })
    });
    const traceId = response.headers.get("X-Request-Id") || requestId;
    if (!response.ok || !response.body) throw new Error(`请求失败（HTTP ${response.status}），Trace ID ${traceId}`);
    if (!(response.headers.get("Content-Type") || "").includes("text/event-stream")) throw new Error(`服务未返回 SSE 流，Trace ID ${traceId}`);
    setStatus("connecting", "已连接 · 正在识别意图");
    const reader = response.body.getReader(); const decoder = new TextDecoder(); let buffer = ""; let finalResult = null; let streamFinished = false;
    while (true) {
      const { value, done } = await reader.read(); buffer += decoder.decode(value || new Uint8Array(), { stream: !done });
      const blocks = buffer.split(/\r?\n\r?\n/); buffer = blocks.pop() || "";
      for (const block of blocks) {
        let eventName = "message"; const data = [];
        for (const line of block.split(/\r?\n/)) {
          if (line.startsWith("event:")) eventName = line.slice(6).trim();
          else if (line.startsWith("data:")) data.push(line.slice(5).trimStart());
        }
        const payload = data.join("\n");
        if (eventName === "start") assistantBubble.content.textContent = "千问已连接，正在识别意图并处理工单…";
        if (eventName === "token") { if (!gotToken) { assistantBubble.content.textContent = ""; gotToken = true; setStatus("streaming", "SSE 正在逐段输出"); } assistantBubble.content.textContent += payload; $("#chatHistory").scrollTop = $("#chatHistory").scrollHeight; }
        if (eventName === "result") { try { finalResult = JSON.parse(payload); } catch {} }
        if (eventName === "done") streamFinished = true;
        if (eventName === "error") { let messageText = "AI 处理失败"; try { messageText = JSON.parse(payload).message || messageText; } catch {} throw new Error(`${messageText} · Trace ID ${traceId}`); }
      }
      if (done) break;
    }
    if (!gotToken && finalResult?.message) assistantBubble.content.textContent = finalResult.message;
    if (finalResult) { assistantBubble.bubble.classList.remove("streaming"); setStatus("", "SSE 已完成"); input.value = ""; showToast(`处理完成 · Trace ID ${traceId}`); await loadTickets(); }
    else if (!streamFinished) throw new Error(`SSE 连接提前结束 · Trace ID ${traceId}`);
  } catch (error) { assistantBubble.content.textContent = error.message; assistantBubble.bubble.classList.remove("streaming"); assistantBubble.bubble.classList.add("error"); setStatus("failed", "SSE 连接失败"); }
  finally { setBusy(false, button, ""); }
}$("#sendAssistant").addEventListener("click", submitAssistantStream);$("#assistantInput").addEventListener("keydown", event => { if ((event.ctrlKey || event.metaKey) && event.key === "Enter") $("#sendAssistant").click(); });
document.querySelectorAll(".example-chip").forEach(button => button.addEventListener("click", () => { $("#assistantInput").value = button.dataset.prompt; $("#assistantInput").focus(); }));
document.querySelectorAll(".filter-tab").forEach(button => button.addEventListener("click", () => {
  state.filter = button.dataset.filter; document.querySelectorAll(".filter-tab").forEach(tab => tab.classList.toggle("active", tab === button)); renderTickets();
}));
$("#refreshButton").addEventListener("click", loadTickets);
loadTickets();
