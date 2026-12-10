const PROFILE_ID = "p_default";

const state = {
  view: "dashboard",
  mapRoute: "PRIMARY_A",
  drivingMode: false,
  presets: [],
  dashboard: null,
  alerts: [],
  keyStatus: { hasTrafficKey: false, hasIncidentKey: false, hasItsKey: false },
};

function esc(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function gradeMeta(grade) {
  switch (grade) {
    case "CAUTION":
      return { symbol: "[!]", label: "주의", colorVar: "var(--hud-amber)", cls: "amber-text" };
    case "WARNING":
      return { symbol: "[!!]", label: "경고", colorVar: "var(--hud-warning)", cls: "warning-text" };
    case "DANGER":
      return { symbol: "[X]", label: "위험", colorVar: "var(--hud-danger)", cls: "danger-text" };
    default:
      return { symbol: "[OK]", label: "정상", colorVar: "var(--hud-cyan)", cls: "cyan-text" };
  }
}

async function apiJson(url, options = {}) {
  const res = await fetch(url, {
    headers: { "Content-Type": "application/json", ...(options.headers ?? {}) },
    ...options,
  });
  const data = await res.json();
  if (!res.ok) throw new Error(data.error || `HTTP_${res.status}`);
  return data;
}

function showToast(title, body, grade = "NORMAL") {
  const toast = document.getElementById("toast-banner");
  const meta = gradeMeta(grade);
  toast.style.borderColor = meta.colorVar;
  toast.innerHTML = `<div class="mono-label ${meta.cls}">${esc(title)}</div><div style="margin-top:6px;">${esc(body)}</div>`;
  toast.classList.remove("hidden");
  clearTimeout(showToast._timer);
  showToast._timer = setTimeout(() => toast.classList.add("hidden"), 5500);
}

function triggerDesktopNotification(notif) {
  const meta = gradeMeta(notif.grade);
  const title = `${meta.symbol} 대구 교통 ${meta.label} (${notif.recommendedLeaveAt} 출발)`;
  const body = notif.messageOneLine;
  showToast(title, body, notif.grade);

  if (window.webkit?.messageHandlers?.daeguNotify) {
    window.webkit.messageHandlers.daeguNotify.postMessage({
      title,
      body,
      grade: notif.grade,
    });
  } else if ("Notification" in window && Notification.permission === "granted") {
    new Notification(title, { body });
  }
}

function switchView(viewName) {
  state.view = viewName;
  document.querySelectorAll(".nav-btn").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.view === viewName);
  });
  document.querySelectorAll(".view").forEach((el) => {
    el.classList.toggle("active", el.id === `view-${viewName}`);
  });
  if (viewName === "map") renderMapCanvas();
}

function renderDashboard() {
  const root = document.getElementById("dashboard-root");
  const d = state.dashboard;

  if (!d) {
    root.innerHTML = `
      <div class="hud-panel stack" style="--accent: var(--hud-cyan);">
        <img src="/assets/state_error_pistons.png" alt="경로 미설정" style="width:100%;max-height:220px;object-fit:cover;opacity:0.75;" />
        <h2 style="margin:0;">등록된 출퇴근 경로가 없습니다</h2>
        <p class="muted-text" style="margin:0;">상세 집/회사 주소 없이 대구 출퇴근 축 프리셋(예: 수성구 → 달서구)을 1-탭으로 등록하세요.</p>
        <div class="btn-group">
          <button id="btn-empty-setup" class="action-btn primary">출퇴근 경로 설정 시작</button>
          <button id="btn-quick-preset" class="action-btn">수성구→달서구(07:40) 즉시 등록</button>
        </div>
      </div>
    `;
    document.getElementById("btn-empty-setup").onclick = () => switchView("setup");
    document.getElementById("btn-quick-preset").onclick = () => saveDefaultPreset();
    return;
  }

  const meta = gradeMeta(d.grade);
  const bgImg = d.apiStatus === "OUTAGE" ? "/assets/state_error_pistons.png" : "/assets/bg_dashboard_t800.png";
  const headline = d.deltaMin > 0 ? `${d.deltaMin}분 일찍 출발` : "정시 출발";
  const freshCls = d.freshnessMin >= 10 || d.apiStatus === "OUTAGE" ? "danger-text" : d.freshnessMin >= 5 ? "amber-text" : "cyan-text";

  root.innerHTML = `
    <div class="stack">
      <div class="hud-panel hero-card" style="--accent: ${meta.colorVar};">
        <img src="${bgImg}" alt="T-800 HUD" class="hero-bg" />
        <div class="hero-overlay"></div>
        <div class="hero-body">
          <div class="hero-top">
            <span class="mono-label ${meta.cls}">${meta.symbol} ${meta.label} · ${esc(d.displayArea)}</span>
            <span class="mono-label ${freshCls}">${d.freshnessMin}분 전 갱신 (${esc(d.updatedAtLabel)})</span>
          </div>
          <div class="big-metric ${state.drivingMode ? "driving" : ""} ${meta.cls}">${esc(headline)}</div>
          <div class="sub-metric">출발 권장 ${esc(d.recommendedLeaveAt)} &nbsp;|&nbsp; 주 경로 예상 ${d.routeAEstimatedMin}분</div>
          <div class="one-line">${esc(d.summaryOneLine)}</div>
        </div>
      </div>

      ${d.apiStatus === "OUTAGE" ? `
        <div class="hud-panel" style="--accent: var(--hud-danger); display:flex; justify-content:space-between; align-items:center;">
          <span class="danger-text"><strong>[API 장애]</strong> 데이터 수집 지연 중 — 마지막 정상 스냅샷(${esc(d.updatedAtLabel)}) 유지</span>
          <button id="btn-dash-retry" class="action-btn danger">수동 재수집</button>
        </div>
      ` : ""}

      <div class="hud-panel" style="--accent: var(--hud-cyan);">
        <div class="mono-label cyan-text">경로 A / B 비교 (3초 판단)</div>
        <div class="compare-grid">
          <div class="route-cell ${d.recommendedRouteType === "PRIMARY_A" ? "recommended" : ""}">
            <div class="mono-label ${d.recommendedRouteType === "PRIMARY_A" ? "cyan-text" : "muted-text"}">
              주 경로(A) ${d.recommendedRouteType === "PRIMARY_A" ? "[추천]" : ""}
            </div>
            <div class="route-mins">${d.routeAEstimatedMin}분</div>
          </div>
          <div class="route-cell ${d.recommendedRouteType === "ALT_B" ? "recommended" : ""}">
            <div class="mono-label ${d.recommendedRouteType === "ALT_B" ? "cyan-text" : "muted-text"}">
              우회(B) ${d.recommendedRouteType === "ALT_B" ? "[추천]" : ""}
            </div>
            <div class="route-mins">${d.routeBEstimatedMin != null ? `${d.routeBEstimatedMin}분` : "미등록"}</div>
          </div>
        </div>
      </div>
    </div>
  `;

  const retryBtn = document.getElementById("btn-dash-retry");
  if (retryBtn) retryBtn.onclick = () => triggerLiveCollect();
}

function renderMapCanvas() {
  const canvas = document.getElementById("daegu-map-canvas");
  if (!canvas) return;
  const dpr = window.devicePixelRatio || 1;
  const rect = canvas.getBoundingClientRect();
  const w = Math.max(320, rect.width || 720);
  const h = 460;
  canvas.width = w * dpr;
  canvas.height = h * dpr;

  const ctx = canvas.getContext("2d");
  ctx.scale(dpr, dpr);
  ctx.fillStyle = "#080b0f";
  ctx.fillRect(0, 0, w, h);

  // 대구 HUD 좌표 격자 (위도 35.81~35.95, 경도 128.49~128.75)
  ctx.strokeStyle = "rgba(0, 194, 209, 0.10)";
  ctx.lineWidth = 1;
  for (let x = 0; x < w; x += 48) {
    ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke();
  }
  for (let y = 0; y < h; y += 48) {
    ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke();
  }

  const project = (lat, lng) => {
    const x = ((lng - 128.49) / (128.75 - 128.49)) * (w - 80) + 40;
    const y = h - (((lat - 35.81) / (35.95 - 35.81)) * (h - 80) + 40);
    return { x, y };
  };

  const d = state.dashboard;
  const routeA = d?.routeA ?? state.presets[0]?.routeA;
  const routeB = d?.routeB ?? state.presets[0]?.routeB;

  const drawRoute = (route, color, active) => {
    const pts = route?.waypoints ?? [];
    if (pts.length < 2) return;
    ctx.save();
    ctx.strokeStyle = color;
    ctx.lineWidth = active ? 5 : 2;
    ctx.setLineDash(active ? [] : [6, 6]);
    ctx.beginPath();
    pts.forEach((pt, idx) => {
      const p = project(pt.lat, pt.lng);
      if (idx === 0) ctx.moveTo(p.x, p.y);
      else ctx.lineTo(p.x, p.y);
    });
    ctx.stroke();

    pts.forEach((pt) => {
      const p = project(pt.lat, pt.lng);
      ctx.fillStyle = color;
      ctx.fillRect(p.x - 4, p.y - 4, 8, 8);
      if (pt.name) {
        ctx.font = "12px monospace";
        ctx.fillStyle = "#f2f5f8";
        ctx.fillText(pt.name, p.x + 8, p.y - 6);
      }
    });
    ctx.restore();
  };

  const meta = gradeMeta(d?.grade ?? "NORMAL");
  drawRoute(routeA, state.mapRoute === "PRIMARY_A" ? meta.colorVar : "#3a4352", state.mapRoute === "PRIMARY_A");
  drawRoute(routeB, state.mapRoute === "ALT_B" ? "#00c2d1" : "#2d5a63", state.mapRoute === "ALT_B");

  // 돌발 마커 렌더링
  const matchedSet = new Set(d?.matchedIncidentIds ?? []);
  for (const inc of d?.incidents ?? []) {
    if (inc.lat == null || inc.lng == null) continue;
    const p = project(inc.lat, inc.lng);
    const isHit = matchedSet.has(inc.incidentId);
    ctx.strokeStyle = isHit ? "#e10600" : "#8b95a5";
    ctx.lineWidth = 2;
    ctx.strokeRect(p.x - 10, p.y - 10, 20, 20);
    ctx.fillStyle = isHit ? "#e10600" : "#8b95a5";
    ctx.fillRect(p.x - 3, p.y - 3, 6, 6);
    ctx.font = "bold 12px sans-serif";
    ctx.fillText(inc.locationText || inc.title, p.x + 14, p.y + 4);
  }

  document.getElementById("map-legend").innerHTML = `
    <span>표시 중: <strong>${state.mapRoute === "PRIMARY_A" ? "주 경로(A)" : "우회(B)"}</strong> (${esc(d?.displayArea ?? "대구 기본 축")})</span>
    <span>사각 마커: 적색=내 경로 영향 돌발 / 회색=무관 지역 돌발</span>
  `;
}

function renderIncidents() {
  const root = document.getElementById("incidents-root");
  const d = state.dashboard;
  const activeIncidents = d?.incidents ?? [];
  const history = state.alerts ?? [];

  if (activeIncidents.length === 0 && history.length === 0) {
    root.innerHTML = `
      <div class="hud-panel incident-card" style="--accent: var(--hud-cyan);">
        <img src="/assets/card_normal_hud.png" alt="정상 상태" class="incident-card-bg" />
        <div class="incident-card-body">
          <div class="mono-label cyan-text">[OK] CLEAR</div>
          <p style="margin:8px 0 0;">내 경로 반경 300m 내 활성 돌발 및 최근 경보 이력이 없습니다.</p>
        </div>
      </div>
    `;
    return;
  }

  const incHtml = activeIncidents
    .map((inc) => {
      const isDanger = inc.isFullControl || inc.severity >= 4;
      const bg = isDanger ? "/assets/card_danger_eye.png" : "/assets/card_normal_hud.png";
      const accent = isDanger ? "var(--hud-danger)" : "var(--hud-amber)";
      const kakaoUrl =
        inc.lat != null && inc.lng != null
          ? `https://map.kakao.com/link/to/${encodeURIComponent(inc.locationText || "대구 돌발")},${inc.lat},${inc.lng}`
          : `https://map.kakao.com/link/search/${encodeURIComponent(inc.locationText || "대구 교통")}`;
      return `
        <div class="hud-panel incident-card" style="--accent: ${accent};">
          <img src="${bg}" alt="돌발 카드" class="incident-card-bg" />
          <div class="incident-card-body stack">
            <div class="mono-label ${isDanger ? "danger-text" : "amber-text"}">
              [${esc(inc.category)}] 등급 ${inc.severity} · ${esc(inc.locationText)}
            </div>
            <div>${esc(inc.title)}</div>
            <div class="btn-group">
              <a href="${kakaoUrl}" target="_blank" rel="noopener noreferrer" class="action-btn" style="text-decoration:none;">카카오맵 웹으로 길찾기</a>
            </div>
          </div>
        </div>
      `;
    })
    .join("");

  const histHtml = history.length
    ? `<div class="hud-panel" style="--accent: var(--hud-cyan);">
        <div class="mono-label cyan-text" style="margin-bottom:8px;">발송된 알림 이력 (${history.length}건)</div>
        ${history
          .slice(0, 12)
          .map((h) => `<div style="padding:6px 0;border-top:1px solid var(--border-metal);font-size:13px;">[${esc(h.alertType)}] ${esc(h.messageOneLine)}</div>`)
          .join("")}
      </div>`
    : "";

  root.innerHTML = incHtml + histHtml;
}

function renderSetup() {
  const root = document.getElementById("setup-root");
  const d = state.dashboard;
  const k = state.keyStatus;

  root.innerHTML = `
    <div class="hud-panel stack" style="--accent: var(--hud-cyan);">
      <div class="mono-label cyan-text">1. 출퇴근 프로필 (상세 주소 미저장)</div>
      <div class="btn-group">
        ${state.presets
          .map(
            (p) =>
              `<button class="action-btn preset-pick" data-id="${esc(p.id)}">${esc(p.label)} (${p.baselineDurationMin}분)</button>`
          )
          .join("")}
      </div>
      <div class="form-grid">
        <div class="field"><label>구간 요약</label><input id="inp-area" value="${esc(d?.displayArea ?? "수성구(범어) → 달서구(성서)")}" /></div>
        <div class="field"><label>평소 소요시간(분)</label><input id="inp-base" type="number" value="${esc(d?.baselineDurationMin ?? 40)}" /></div>
        <div class="field"><label>출발 시각(HH:MM)</label><input id="inp-dep" value="${esc(d?.departureTime ?? "07:40")}" /></div>
        <div class="field"><label>도착 희망(HH:MM)</label><input id="inp-arr" value="${esc(d?.targetArrivalTime ?? "08:25")}" /></div>
        <div class="field"><label>알림 기준 지연(+분)</label><input id="inp-thresh" type="number" value="${esc(d?.alertThresholdMin ?? 5)}" /></div>
        <div class="field"><label>조용한 시간 (위험만 통과)</label><input id="inp-quiet" type="checkbox" ${d?.quietModeEnabled ? "checked" : ""} style="width:20px;height:20px;" /></div>
      </div>
      <input type="hidden" id="inp-preset-id" value="suseong_dalseo" />
      <div class="btn-group">
        <button id="btn-save-profile" class="action-btn primary">프로필 저장 및 동기화</button>
        <button id="btn-delete-profile" class="action-btn danger">내 경로·이력 완전 삭제</button>
      </div>
    </div>

    <div class="hud-panel stack" style="--accent: var(--hud-amber);">
      <div class="mono-label amber-text">2. 공공데이터·ITS 실API 키 설정 (로컬 backend/.env 저장, 외부 전송 안 함)</div>
      <div class="mono-label muted-text">
        소통키: ${k.hasTrafficKey ? "설정됨" : "미설정"} | 돌발키: ${k.hasIncidentKey ? "설정됨" : "미설정"} | ITS키: ${k.hasItsKey ? "설정됨" : "미설정"}
      </div>
      <div class="form-grid">
        <div class="field"><label>대구 교통소통정보(신) 인증키</label><input id="inp-key-traffic" type="password" placeholder="변경 시에만 입력" /></div>
        <div class="field"><label>대구 돌발 교통정보(15126267) 인증키</label><input id="inp-key-incident" type="password" placeholder="변경 시에만 입력" /></div>
        <div class="field"><label>국가교통정보센터(ITS) 키 (선택)</label><input id="inp-key-its" type="password" placeholder="변경 시에만 입력" /></div>
      </div>
      <div class="btn-group">
        <button id="btn-save-keys" class="action-btn">로컬 .env에 키 저장</button>
      </div>
    </div>
  `;

  document.querySelectorAll(".preset-pick").forEach((btn) => {
    btn.onclick = () => {
      const p = state.presets.find((x) => x.id === btn.dataset.id);
      if (!p) return;
      document.getElementById("inp-preset-id").value = p.id;
      document.getElementById("inp-area").value = p.label;
      document.getElementById("inp-base").value = p.baselineDurationMin;
    };
  });

  document.getElementById("btn-save-profile").onclick = async () => {
    await apiJson("/profiles", {
      method: "POST",
      body: JSON.stringify({
        profileId: PROFILE_ID,
        presetId: document.getElementById("inp-preset-id").value,
        displayArea: document.getElementById("inp-area").value,
        baselineDurationMin: Number(document.getElementById("inp-base").value || 40),
        departureTime: document.getElementById("inp-dep").value || "07:40",
        targetArrivalTime: document.getElementById("inp-arr").value || "08:25",
        alertThresholdMin: Number(document.getElementById("inp-thresh").value || 5),
        quietModeEnabled: document.getElementById("inp-quiet").checked,
      }),
    });
    await refreshAll();
    showToast("[OK] 프로필 저장", "출퇴근 경로가 로컬 백엔드에 저장되었습니다.");
    switchView("dashboard");
  };

  document.getElementById("btn-delete-profile").onclick = async () => {
    await apiJson(`/profiles/${PROFILE_ID}`, { method: "DELETE" });
    state.dashboard = null;
    state.alerts = [];
    renderAll();
    showToast("[OK] 삭제 완료", "경로 및 알림 이력이 완전히 삭제되었습니다.");
  };

  document.getElementById("btn-save-keys").onclick = async () => {
    const body = {};
    const t = document.getElementById("inp-key-traffic").value;
    const i = document.getElementById("inp-key-incident").value;
    const s = document.getElementById("inp-key-its").value;
    if (t) body.daeguTrafficKey = t;
    if (i) body.daeguIncidentKey = i;
    if (s) body.itsKey = s;
    state.keyStatus = await apiJson("/config/keys", { method: "POST", body: JSON.stringify(body) });
    renderSetup();
    showToast("[OK] API 키 저장", "backend/.env에 안전하게 저장되었습니다.");
  };
}

function renderAll() {
  renderDashboard();
  renderIncidents();
  renderSetup();
  if (state.view === "map") renderMapCanvas();
}

async function saveDefaultPreset() {
  await apiJson("/profiles", {
    method: "POST",
    body: JSON.stringify({
      profileId: PROFILE_ID,
      presetId: "suseong_dalseo",
      displayArea: "수성구(범어) → 달서구(성서)",
      departureTime: "07:40",
      targetArrivalTime: "08:25",
      baselineDurationMin: 40,
    }),
  });
  await refreshAll();
  showToast("[OK] 기본 축 등록", "수성구 → 달서구 (07:40) 경로가 등록되었습니다.");
}

async function refreshAll() {
  try {
    state.dashboard = await apiJson(`/dashboard/${PROFILE_ID}`);
    const alertRes = await apiJson(`/alerts/${PROFILE_ID}`);
    state.alerts = alertRes.alerts ?? [];
  } catch {
    state.dashboard = null;
    state.alerts = [];
  }
  state.keyStatus = await apiJson("/config/status");
  renderAll();
}

async function drainDesktopNotifications() {
  try {
    const res = await apiJson("/notifications/poll");
    for (const n of res.notifications ?? []) {
      triggerDesktopNotification(n);
    }
  } catch {
    // 폴링 일시 오류는 다음 주기에 복구
  }
}

async function injectScenario(kind) {
  if (!state.dashboard) await saveDefaultPreset();
  const baseTime = new Date().toISOString();
  const payloads = {
    caution: {
      status: "OK",
      fetchedAt: baseTime,
      links: [{ linkId: "DG_A1", roadName: "달구벌대로 범어", speedKmh: 21, travelTimeSec: 2820 }],
      incidents: [{ incidentId: "sim_1", category: "CONSTRUCTION", severity: 3, locationText: "달구벌대로 범어네거리", lat: 35.859, lng: 128.626, affectedLinkIds: ["DG_A1"], isFullControl: false }],
    },
    warning: {
      status: "OK",
      fetchedAt: baseTime,
      links: [{ linkId: "DG_A1", roadName: "신천대로 상동교", speedKmh: 15, travelTimeSec: 3240 }],
      incidents: [{ incidentId: "sim_1", category: "ACCIDENT", severity: 4, locationText: "신천대로 상동교 방면", lat: 35.839, lng: 128.606, affectedLinkIds: ["DG_A1"], isFullControl: false }],
    },
    danger: {
      status: "OK",
      fetchedAt: baseTime,
      links: [
        { linkId: "DG_A1", roadName: "성서IC 진입로", speedKmh: 6, travelTimeSec: 3960 },
        { linkId: "DG_B1", roadName: "앞산순환로", speedKmh: 45, travelTimeSec: 2400 },
      ],
      incidents: [{ incidentId: "sim_1", category: "CONTROL", severity: 5, locationText: "성서IC 진입로", lat: 35.8515, lng: 128.512, affectedLinkIds: ["DG_A1"], isFullControl: true }],
    },
    resolved: {
      status: "OK",
      fetchedAt: baseTime,
      links: [{ linkId: "DG_A1", roadName: "달구벌대로", speedKmh: 45, travelTimeSec: 2400 }],
      incidents: [],
    },
    outage: {
      status: "OUTAGE",
      fetchedAt: baseTime,
      lastHealthyAt: new Date(Date.now() - 12 * 60000).toISOString(),
      links: [],
      incidents: [],
    },
    recover: {
      status: "OK",
      fetchedAt: baseTime,
      links: [{ linkId: "DG_A1", roadName: "달구벌대로", speedKmh: 45, travelTimeSec: 2400 }],
      incidents: [],
    },
  };

  await apiJson("/dev/snapshot", { method: "POST", body: JSON.stringify(payloads[kind]) });
  await refreshAll();
  await drainDesktopNotifications();
}

async function triggerLiveCollect() {
  try {
    await apiJson("/collect/live", { method: "POST" });
    await refreshAll();
    await drainDesktopNotifications();
    showToast("[OK] 실데이터 수집 완료", "공공데이터포털 응답이 대시보드에 반영되었습니다.");
  } catch (err) {
    showToast("[!] 실수집 실패", `${err.message} — [프로필·API 설정]에서 키를 확인하세요.`, "WARNING");
  }
}

async function boot() {
  document.querySelectorAll(".nav-btn").forEach((btn) => {
    btn.onclick = () => switchView(btn.dataset.view);
  });
  document.querySelectorAll(".sim-btn").forEach((btn) => {
    btn.onclick = () => injectScenario(btn.dataset.sim);
  });
  document.getElementById("btn-live-collect").onclick = () => triggerLiveCollect();
  document.getElementById("btn-refresh-alerts").onclick = () => refreshAll();
  document.getElementById("btn-map-a").onclick = () => {
    state.mapRoute = "PRIMARY_A";
    document.getElementById("btn-map-a").classList.add("active");
    document.getElementById("btn-map-b").classList.remove("active");
    renderMapCanvas();
  };
  document.getElementById("btn-map-b").onclick = () => {
    state.mapRoute = "ALT_B";
    document.getElementById("btn-map-b").classList.add("active");
    document.getElementById("btn-map-a").classList.remove("active");
    renderMapCanvas();
  };
  document.getElementById("chk-driving-mode").onchange = (e) => {
    state.drivingMode = e.target.checked;
    renderDashboard();
  };

  if ("Notification" in window && Notification.permission === "default") {
    Notification.requestPermission().catch(() => {});
  }

  const presetRes = await apiJson("/presets");
  state.presets = presetRes.presets ?? [];
  await refreshAll();

  setTimeout(() => {
    const splash = document.getElementById("splash-screen");
    splash.classList.add("fade-out");
    setTimeout(() => splash.remove(), 260);
  }, 1100);

  setInterval(drainDesktopNotifications, 4000);
}

boot();
