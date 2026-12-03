"use strict";

// 시연 화면. 토큰과 API 키는 입력란과 메모리에만 두고 브라우저 저장소에 쓰지 않는다.
// 서버가 보낸 값은 모두 textContent로 출력해 스크립트로 해석되지 않게 한다.

const $ = (id) => document.getElementById(id);

const state = {
  selectedId: null,
  lastListId: 0,
};

const ACTION_LABELS = {
  ASSIGNED: "배정",
  TRANSFERRED: "인계",
  ACKNOWLEDGED: "확인",
  RESOLVED: "해결",
};

function operator(index) {
  return {
    key: $(`op${index}-key`).value.trim(),
    token: $(`op${index}-token`).value,
  };
}

function currentIndex() {
  return Number(document.querySelector('input[name="operator"]:checked').value);
}

function current() {
  return operator(currentIndex());
}

function other() {
  return operator(1 - currentIndex());
}

function el(tag, options = {}, children = []) {
  const node = document.createElement(tag);
  if (options.className) node.className = options.className;
  if (options.text !== undefined) node.textContent = options.text;
  if (options.type) node.type = options.type;
  for (const child of children) node.append(child);
  return node;
}

function formatTime(iso) {
  return iso ? new Date(iso).toLocaleString("ko-KR", { hour12: false }) : "";
}

function log(label, response, body) {
  const ok = response.ok;
  const status = el("span", { className: ok ? "ok" : "fail", text: String(response.status) });
  const detail = ok ? "" : ` ${body?.code ?? ""} ${body?.message ?? ""}`;
  const item = el("li", {}, [status, ` ${label}${detail}`]);
  $("log").prepend(item);
  while ($("log").children.length > 8) $("log").lastElementChild.remove();
}

async function call(label, path, { method = "GET", body, headers = {} } = {}) {
  const init = { method, headers: { Accept: "application/json", ...headers } };
  if (body !== undefined) {
    init.headers["Content-Type"] = "application/json";
    init.body = JSON.stringify(body);
  }

  let response;
  let text;
  try {
    response = await fetch(path, init);
    text = await response.text();
  } catch {
    log(label, { ok: false, status: "네트워크 오류" }, null);
    return null;
  }

  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = null;
  }

  // 조회 성공은 기록하지 않아 시연에서 중요한 변경과 거절 응답이 잘 보이게 한다.
  if (method !== "GET" || !response.ok) log(label, response, data);
  return response.ok ? data : null;
}

function asOperator(op) {
  return { Authorization: `Bearer ${op.token}` };
}

// 알림 접수
async function sendEvent() {
  const body = {
    serviceKey: $("ev-service").value.trim(),
    title: $("ev-title").value,
    incidentKey: $("ev-key").value.trim() || null,
    externalEventId: `demo-${Date.now()}`,
  };

  const result = await call("알림 접수", "/api/events", {
    method: "POST",
    body,
    headers: { "X-API-Key": $("api-key").value },
  });

  if (!result) return;

  const message = result.incidentCreated
    ? `새 사건 #${result.incidentId} 생성`
    : `기존 사건 #${result.incidentId}에 연결 (${result.status})`;
  log(message, { ok: true, status: "→" }, null);

  state.selectedId = result.incidentId;
  await refreshAll();
}

// 목록
let listRequest = 0;

async function loadList(append = false) {
  const more = $("more");
  if (append && (more.disabled || more.hidden)) return;
  const request = ++listRequest;
  more.disabled = true;
  if (!append) {
    state.lastListId = 0;
    more.hidden = true;
  }
  const filter = $("filter").value;
  const afterId = append ? state.lastListId : 0;
  const query = [filter, afterId ? `afterId=${afterId}` : ""].filter(Boolean).join("&");
  const items = await call("목록 조회", `/api/incidents${query ? `?${query}` : ""}`, {
    headers: asOperator(current()),
  });

  if (request !== listRequest) return;
  more.disabled = false;
  const list = $("incident-list");
  if (!append) list.replaceChildren();
  if (!items) return;

  for (const item of items) {
    const title = el("span", { className: "title", text: `#${item.incidentId} ${item.title}` });
    const badge = el("span", { className: `badge ${item.status}`, text: item.status });
    const meta = el("p", {
      className: "meta",
      text: `${item.serviceKey} · 담당 ${item.assigneeKey ?? "없음"} · ${formatTime(item.createdAt)}`,
    });
    const li = el("li", {}, [el("div", { className: "row" }, [title, badge]), meta]);
    if (item.incidentId === state.selectedId) li.classList.add("selected");
    li.addEventListener("click", () => select(item.incidentId, li));
    list.append(li);
  }

  if (!append && items.length === 0) {
    list.append(el("p", { className: "empty", text: "조건에 맞는 사건이 없습니다." }));
  }

  state.lastListId = items.length ? items[items.length - 1].incidentId : state.lastListId;
  $("more").hidden = items.length < 50;
}

// 상세와 이력
async function select(id, selectedRow) {
  state.selectedId = id;

  for (const row of $("incident-list").children) {
    row.classList.toggle("selected", row === selectedRow);
  }

  await renderDetail();
}

let detailRequest = 0;

async function renderDetail() {
  const request = ++detailRequest;
  const box = $("detail");
  const id = state.selectedId;
  if (!id) return;

  if (box.dataset.incidentId === String(id)) {
    box.querySelectorAll("button").forEach((button) => { button.disabled = true; });
  } else {
    delete box.dataset.incidentId;
    box.replaceChildren(el("p", { className: "empty", text: `사건 #${id} 불러오는 중…` }));
  }

  const headers = asOperator(current());
  const detail = await call(`사건 #${id} 조회`, `/api/incidents/${id}`, { headers });
  const history = await call(`사건 #${id} 이력`, `/api/incidents/${id}/history`, { headers });

  if (request !== detailRequest) return;

  if (!detail) {
    delete box.dataset.incidentId;
    box.replaceChildren(el("p", { className: "empty", text: "사건을 불러오지 못했습니다." }));
    return;
  }

  const assignee = detail.assigneeKey;
  const me = current().key;
  const target = other().key;

  const head = el("div", { className: "row" }, [
    el("h2", { text: `#${detail.incidentId} ${detail.title}` }),
    el("span", { className: `badge ${detail.status}`, text: detail.status }),
  ]);
  const meta = el("p", {
    className: "meta",
    text: `${detail.serviceKey} · 담당 ${assignee ?? "없음"} · ${formatTime(detail.createdAt)}`,
  });

  // 버튼은 서버 규칙을 흉내 내지 않는다. 권한 거절(403)과 상태 충돌(409)도 시연할 수 있게 항상 보낸다.
  const actions = el("div", { className: "actions" }, [
    actionButton(`나에게 배정 (${me})`, () =>
      post(`배정 → ${me}`, `/api/incidents/${id}/assign`, { assigneeKey: me }),
    ),
    actionButton("확인", () => post("확인", `/api/incidents/${id}/acknowledge`)),
    actionButton(`${target}에게 인계`, () =>
      post(`인계 → ${target}`, `/api/incidents/${id}/transfer`, { nextAssignee: target }),
    ),
    actionButton("해결", () => post("해결", `/api/incidents/${id}/resolve`)),
  ]);

  const timeline = el(
    "ol",
    { className: "history" },
    (history ?? []).map((entry) => {
      const what = ACTION_LABELS[entry.actionType] ?? entry.actionType;
      const move = entry.newAssigneeKey
        ? ` ${entry.previousAssigneeKey ?? "없음"} → ${entry.newAssigneeKey}`
        : "";
      return el("li", {}, [
        el("div", { text: `${what}${move}` }),
        el("p", {
          className: "meta",
          text: `수행 ${entry.actorKey ?? "기록 없음"} · ${formatTime(entry.occurredAt)}`,
        }),
      ]);
    }),
  );

  box.dataset.incidentId = String(id);
  box.replaceChildren(
    head,
    meta,
    actions,
    el("h2", { text: "대응 이력 (오래된 순 최대 50건)" }),
    history?.length ? timeline : el("p", {
      className: "empty",
      text: history === null ? "이력을 불러오지 못했습니다." : "아직 이력이 없습니다.",
    }),
  );
}

function actionButton(label, onClick) {
  const button = el("button", { type: "button", text: label });
  button.addEventListener("click", async () => {
    button.disabled = true;
    try {
      await onClick();
    } finally {
      button.disabled = false;
    }
  });
  return button;
}

async function post(label, path, body) {
  await call(`${label} (${current().key})`, path, {
    method: "POST",
    body,
    headers: asOperator(current()),
  });
  await refreshAll();
}

async function refreshAll() {
  await Promise.all([renderDetail(), loadList()]);
}

function syncOperatorNames() {
  for (const index of [0, 1]) {
    document.querySelector(`[data-op-name="${index}"]`).textContent = operator(index).key || "-";
  }
}

document.addEventListener("DOMContentLoaded", () => {
  $("send-event").addEventListener("click", sendEvent);
  $("refresh").addEventListener("click", () => refreshAll());
  $("filter").addEventListener("change", () => loadList());
  $("more").addEventListener("click", () => loadList(true));

  for (const input of ["op0-key", "op1-key"]) $(input).addEventListener("input", syncOperatorNames);

  for (const radio of document.querySelectorAll('input[name="operator"]')) {
    radio.addEventListener("change", () => refreshAll());
  }
});
