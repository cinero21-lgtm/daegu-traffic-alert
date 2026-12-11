import { createLocationTracker } from "/web/modules/locationTracker.mjs";
import { createRoadEventDetector } from "/web/modules/roadEventDetector.mjs";
import { createAlertCardStack } from "/web/modules/alertCardStack.mjs";
import { createDrivingMapController } from "/web/modules/drivingMapController.mjs";

const state = {
  direction: "AM", // AM: 수성구(범어동) -> 북구, PM: 북구 -> 수성구(범어동), CAL: 캘린더 자동 경로, NAV: 목적지 내비
  navMode: "IMMEDIATE", // IMMEDIATE: 시간 설정 없이 바로 운행, SCHEDULED: 예약 출발
  driveState: "IDLE", // IDLE | LOADING | DRIVING
  activeProfileId: "p_am_beomeo_buk",
  view: "dashboard",
  mapRoute: "PRIMARY_A",
  drivingMode: false,
  selectedDays: [1, 2, 3, 4, 5, 6, 7],
  userLocation: null,
  drivingPollTimer: null,
  simStepIndex: 0,
  googleMapsKey: "",
  latestDriveAlert: null,
  presets: [],
  dashboard: null,
  alerts: [],
  keyStatus: {
    hasTrafficKey: false,
    hasIncidentKey: false,
    hasItsKey: false,
    hasKakaoRestKey: false,
    hasGoogleMapsKey: false,
    hasFirebaseServiceAccount: false,
  },
  samsungStatus: {
    googleAccount: "cinero21@gmail.com",
    deviceLabel: "삼성 갤럭시 폰",
    hasFcmToken: false,
    hasServiceAccount: false,
    lastPushAt: null,
    lastPushStatus: null,
  },
  calendarStatus: { hasIcsUrl: false, hasLocalCache: false, eventCount: 0, autoRouteCount: 0 },
  calendarPlan: { date: "", eventCount: 0, events: [], autoRoutes: [] },
  navResult: null,
  lastDiagnostic: null,
};

function currentProfileId() {
  return state.activeProfileId;
}

function currentPreset() {
  return (
    state.presets.find((p) => p.direction === state.direction) ||
    state.presets[0] || {
      id: "beomeo_to_buk_am",
      direction: "AM",
      profileId: "p_am_beomeo_buk",
      label: "오전 출근 | 수성구(범어동) → 대구 북구",
      departureTime: "07:40",
      targetArrivalTime: "08:15",
      baselineDurationMin: 30,
    }
  );
}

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

function causeLabel(causeTag) {
  switch (causeTag) {
    case "CONSTRUCTION":
      return "경로상 도로 공사";
    case "ACCIDENT":
      return "경로상 사고 발생";
    case "CONTROL":
      return "도로 전면 통제";
    case "TRAFFIC_SURGE":
      return "차량 이동교통량 급증";
    case "CONGESTION":
      return "차량 도로 혼잡";
    case "WEATHER":
      return "기상 악화";
    default:
      return "소통 원활 (CLEAR)";
  }
}

async function apiJson(url, options = {}) {
  const timeoutMs = Number(options.timeoutMs ?? 4500);
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      headers: { "Content-Type": "application/json", ...(options.headers ?? {}) },
      ...options,
      signal: ctrl.signal,
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || `HTTP_${res.status}`);
    return data;
  } finally {
    clearTimeout(timer);
  }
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
  const whenLabel = notif.recommendedLeaveAt === "지금 출발" ? "실시간 주행" : `${notif.recommendedLeaveAt} 출발`;
  const title = `${meta.symbol} 대구 교통 ${meta.label} (${whenLabel})`;
  const body = notif.messageOneLine;
  state.latestDriveAlert = {
    title,
    message: body,
    grade: notif.grade,
    time: new Date().toTimeString().slice(0, 5),
  };
  renderLiveDriveHud();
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
  document.querySelector(".app-shell")?.classList.toggle(
    "driving-fullscreen",
    viewName === "map" && state.driveState === "DRIVING"
  );
  if (viewName === "map") {
    renderMapCanvas();
  }
}

function updateTelemetryBar() {
  const preset = currentPreset();
  const d = state.dashboard;
  const meta = gradeMeta(d?.grade ?? "NORMAL");

  document.getElementById("tel-sector").textContent = d?.displayArea ?? preset.label;
  const opticEl = document.getElementById("tel-optic");
  opticEl.textContent = d ? `${meta.symbol} ${meta.label}` : "[STANDBY]";
  opticEl.className = `mono-label ${meta.cls}`;

  const causeEl = document.getElementById("tel-cause");
  causeEl.textContent = d ? causeLabel(d.causeTag) : "AWAITING ROUTE";
  causeEl.className = `mono-label ${d && d.causeTag !== "CLEAR" ? meta.cls : "cyan-text"}`;

  const sb = document.getElementById("sidebar-status");
  sb.textContent = d ? `${meta.label} · ${d.updatedAtLabel}` : "STANDBY // NO ROUTE";
  sb.className = `mono-label ${meta.cls}`;

  const calList = document.getElementById("calendar-sidebar-routes");
  if (calList) {
    const autoRoutes = state.calendarPlan?.autoRoutes ?? [];
    if (autoRoutes.length === 0) {
      calList.innerHTML = `<div class="mono-label muted-text" style="margin-top:4px;">캘린더 오늘 일정 ${state.calendarPlan?.eventCount ?? 0}건 (이동 자동경로 ${autoRoutes.length}건)</div>`;
    } else {
      calList.innerHTML =
        `<div class="mono-label amber-text" style="margin-top:4px;">CALENDAR AUTO (${autoRoutes.length})</div>` +
        autoRoutes
          .map(
            (r) => `
          <button class="cal-route-btn ${state.activeProfileId === r.profileId ? "active" : ""}" data-cal-id="${esc(r.profileId)}">
            <span>${esc(r.departureTime)} 출발 · ${esc(r.eventSummary)}</span>
            <small>${esc(r.displayArea)}</small>
          </button>`
          )
          .join("");
      calList.querySelectorAll(".cal-route-btn").forEach((btn) => {
        btn.onclick = () => selectCalendarProfile(btn.dataset.calId);
      });
    }
  }
}

function renderDashboard() {
  const root = document.getElementById("dashboard-root");
  const d = state.dashboard;
  const preset = currentPreset();

  if (!d) {
    root.innerHTML = `
      <div class="stack">
        <div class="hud-panel t800-hero-stage status-normal" style="--accent: var(--hud-cyan);">
          <div class="hero-telemetry">
            <div class="mono-label cyan-text">[STANDBY] T-800 OPTICAL ROUTE SCANNER</div>
            <h2 style="margin:0;font-size:28px;">주 이용 경로를 활성화하세요</h2>
            <p class="muted-text" style="margin:0;line-height:1.55;">
              집·회사 상세 주소 저장 없이, <strong>오전 수성구(범어동) → 대구 북구</strong> 및 <strong>오후 대구 북구 → 수성구(범어동)</strong> 경로상 정체·차량 교통량 급증·도로 공사를 자동 감시합니다.
            </p>
            <div class="btn-group">
              <button id="btn-quick-both" class="action-btn primary">오전·오후 주 경로 한 번에 활성화</button>
              <button id="btn-open-api-guide" class="action-btn">API 연결 안내 보기</button>
            </div>
          </div>
          <div class="t800-optic-frame">
            <img src="/assets/card_normal_hud.png" alt="T-800 대기 광학 HUD" />
            <div class="optic-reticle"></div>
            <svg class="t800-reticle-svg" viewBox="0 0 320 180" preserveAspectRatio="none" aria-hidden="true">
              <circle cx="205" cy="72" r="24" fill="none" stroke="rgba(255,34,34,0.62)" stroke-width="1.2" stroke-dasharray="4 3" />
              <circle class="t800-iris-dot" cx="205" cy="72" r="3.5" fill="#ff2222" />
              <line x1="170" y1="72" x2="195" y2="72" stroke="rgba(255,34,34,0.65)" stroke-width="1" />
              <line x1="215" y1="72" x2="240" y2="72" stroke="rgba(255,34,34,0.65)" stroke-width="1" />
              <text x="12" y="20" fill="#ff4d47" font-family="monospace" font-size="10">CYBERDYNE MODEL 101 // STANDBY</text>
            </svg>
            <span class="mono-label danger-text optic-tag">OPTIC // TARGET STANDBY</span>
          </div>
        </div>
      </div>
    `;
    document.getElementById("btn-quick-both").onclick = () => registerDefaultPair();
    document.getElementById("btn-open-api-guide").onclick = () => switchView("setup");
    return;
  }

  const meta = gradeMeta(d.grade);
  const isNormal = d.grade === "NORMAL" && d.apiStatus !== "OUTAGE";
  const opticImg =
    d.apiStatus === "OUTAGE"
      ? "/assets/state_error_pistons.png"
      : d.grade === "DANGER" || d.grade === "WARNING"
        ? "/assets/card_danger_eye.png"
        : "/assets/bg_dashboard_t800.png";
  const opticTag =
    d.apiStatus === "OUTAGE"
      ? "POWER LOSS // API OFFLINE"
      : d.grade === "DANGER" || d.grade === "WARNING"
        ? `TARGET LOCK // ${causeLabel(d.causeTag)}`
        : "OPTIC // NORMAL SCAN";

  const headline = d.deltaMin > 0 ? `${d.deltaMin}분 일찍 출발` : "정시 출발";
  const freshCls =
    d.freshnessMin >= 10 || d.apiStatus === "OUTAGE"
      ? "danger-text"
      : d.freshnessMin >= 5
        ? "amber-text"
        : "cyan-text";

  const maxMin = Math.max(d.routeAEstimatedMin || 30, d.routeBEstimatedMin || 30, 30);
  const pctA = Math.min(100, Math.round(((d.routeAEstimatedMin || 30) / maxMin) * 100));
  const pctB = d.routeBEstimatedMin ? Math.min(100, Math.round((d.routeBEstimatedMin / maxMin) * 100)) : 0;

  const segmentsHtml = (d.congestedSegments ?? []).length
    ? `<div class="hud-panel" style="--accent: ${meta.colorVar};">
        <div class="mono-label ${meta.cls}">정체·혼잡 감지 구간 (${d.congestedSegments.length}개 링크)</div>
        <div class="seg-list">
          ${d.congestedSegments
            .map(
              (s) => `
              <div class="seg-chip">
                <span>${esc(s.roadName)}</span>
                <span class="mono-label ${s.congestionLevel === "CONGESTED" ? "danger-text" : "amber-text"}">
                  ${s.speedKmh != null ? `${s.speedKmh} km/h` : s.congestionLevel}
                </span>
              </div>`
            )
            .join("")}
        </div>
      </div>`
    : "";

  root.innerHTML = `
    <div class="stack">
      <div class="hud-panel t800-hero-stage ${isNormal ? "status-normal" : ""}" style="--accent: ${meta.colorVar};">
        <div class="hero-telemetry">
          <div class="hero-top">
            <span class="mono-label ${meta.cls}">${meta.symbol} ${meta.label} · ${esc(d.displayArea)}</span>
            <span class="mono-label ${freshCls}">${d.freshnessMin}분 전 갱신 (${esc(d.updatedAtLabel)})</span>
          </div>
          <div class="big-metric ${state.drivingMode ? "driving" : ""} ${meta.cls}">${esc(headline)}</div>
          <div class="sub-metric">출발 권장 ${esc(d.recommendedLeaveAt)} &nbsp;|&nbsp; 예상 ${d.routeAEstimatedMin}분 (평소 ${d.baselineDurationMin ?? preset.baselineDurationMin}분)</div>
          <div class="cause-pills">
            <span class="cause-pill ${meta.cls}">원인: ${esc(causeLabel(d.causeTag))}</span>
            ${d.avgSpeedKmh != null ? `<span class="cause-pill cyan-text">평균 소통속도 ${d.avgSpeedKmh} km/h</span>` : ""}
            <span class="cause-pill">돌발 ${(d.incidents ?? []).length}건</span>
          </div>
          <div class="one-line">${esc(d.summaryOneLine)}</div>
        </div>
        <div class="t800-optic-frame">
          <img src="${opticImg}" alt="T-800 광학 센서 상태" />
          <div class="optic-reticle"></div>
          <svg class="t800-reticle-svg" viewBox="0 0 320 180" preserveAspectRatio="none" aria-hidden="true">
            <circle cx="205" cy="72" r="26" fill="none" stroke="rgba(255,34,34,0.72)" stroke-width="1.3" stroke-dasharray="5 3" />
            <circle class="t800-iris-dot" cx="205" cy="72" r="3.8" fill="#ff2222" />
            <line x1="166" y1="72" x2="193" y2="72" stroke="rgba(255,34,34,0.72)" stroke-width="1.1" />
            <line x1="217" y1="72" x2="244" y2="72" stroke="rgba(255,34,34,0.72)" stroke-width="1.1" />
            <line x1="205" y1="38" x2="205" y2="60" stroke="rgba(255,34,34,0.6)" stroke-width="1" />
            <text x="12" y="20" fill="#ff4d47" font-family="monospace" font-size="10">CPU 6502 // OPTIC SCAN 085</text>
          </svg>
          <span class="mono-label ${meta.cls} optic-tag">${esc(opticTag)}</span>
        </div>
      </div>

      ${d.apiStatus === "OUTAGE" ? `
        <div class="hud-panel" style="--accent: var(--hud-danger); display:flex; justify-content:space-between; align-items:center;">
          <span class="danger-text"><strong>[API 장애]</strong> 공공데이터 서버 응답 지연 중 — 마지막 정상 스냅샷(${esc(d.updatedAtLabel)}) 유지</span>
          <button id="btn-dash-retry" class="action-btn danger">수동 재수집</button>
        </div>
      ` : ""}

      <div class="hud-panel" style="--accent: var(--hud-cyan);">
        <div class="mono-label cyan-text">경로 A / B 유압 비교 게이지 (3초 판단)</div>
        <div class="compare-grid">
          <div class="route-cell ${d.recommendedRouteType === "PRIMARY_A" ? "recommended" : ""}">
            <div class="mono-label ${d.recommendedRouteType === "PRIMARY_A" ? "cyan-text" : "muted-text"}">
              주 경로(A) ${esc(d.routeA?.displayArea ?? "신천대로 축")} ${d.recommendedRouteType === "PRIMARY_A" ? "[추천]" : ""}
            </div>
            <div class="route-mins">${d.routeAEstimatedMin}분</div>
            <div class="hyd-bar-track"><div class="hyd-bar-fill" style="width:${pctA}%;background:${meta.colorVar};"></div></div>
          </div>
          <div class="route-cell ${d.recommendedRouteType === "ALT_B" ? "recommended" : ""}">
            <div class="mono-label ${d.recommendedRouteType === "ALT_B" ? "cyan-text" : "muted-text"}">
              우회(B) ${esc(d.routeB?.displayArea ?? "동대구로·복현 축")} ${d.recommendedRouteType === "ALT_B" ? "[추천]" : ""}
            </div>
            <div class="route-mins">${d.routeBEstimatedMin != null ? `${d.routeBEstimatedMin}분` : "미등록"}</div>
            <div class="hyd-bar-track"><div class="hyd-bar-fill" style="width:${pctB}%;background:var(--hud-cyan);"></div></div>
          </div>
        </div>
      </div>

      ${segmentsHtml}
    </div>
  `;

  const retryBtn = document.getElementById("btn-dash-retry");
  if (retryBtn) retryBtn.onclick = () => triggerLiveCollect();
}

const roadEventDetector = createRoadEventDetector();

const alertCardStack = createAlertCardStack({
  onFocusEvent: (card) => {
    if (card?.lat != null && card?.lng != null) {
      locationTracker.pauseFollow();
      drivingMap.focusLocation(card.lat, card.lng);
      showToast(`[포커스] ${card.roadName}`, card.summary, card.severity === "danger" ? "DANGER" : "WARNING");
    }
  },
});

const drivingMap = createDrivingMapController({
  onUserDrag: () => locationTracker.pauseFollow(),
});

const locationTracker = createLocationTracker({
  onUpdate: (pos, autoFollow) => {
    state.userLocation = pos;
    const orig = document.getElementById("nav-origin");
    if (!pos.isFallback && orig && (orig.value === "범어동" || orig.value === "내 위치" || orig.dataset.autoGps === "1")) {
      orig.value = `${pos.lat.toFixed(4)},${pos.lng.toFixed(4)}`;
      orig.dataset.autoGps = "1";
    }
    drivingMap.updateUserPosition(pos, autoFollow);
    renderLiveDriveHud();
  },
  onError: (err) => {
    showToast("[위치 폴백 안내]", err.message, "WARNING");
  },
  onFollowChange: (isFollowing) => {
    const recenterBtn = document.getElementById("btn-recenter-gps");
    if (recenterBtn) recenterBtn.classList.toggle("hidden", isFollowing);
  },
});

function renderLiveDriveHud() {
  const titleEl = document.getElementById("live-drive-title");
  const gpsEl = document.getElementById("live-gps-badge");
  const stripEl = document.getElementById("live-alert-strip");
  const stopBtn = document.getElementById("btn-stop-drive");
  const gpsBtn = document.getElementById("btn-gps-toggle");
  const recenterBtn = document.getElementById("btn-recenter-gps");
  if (!titleEl || !gpsEl || !stripEl) return;

  const d = state.dashboard;
  const isDriving = state.driveState === "DRIVING";
  if (stopBtn) stopBtn.classList.toggle("hidden", !isDriving);
  if (gpsBtn) gpsBtn.textContent = locationTracker.isWatching() ? "📍 추적 중" : "📍 내 위치 추적";
  if (recenterBtn) recenterBtn.classList.toggle("hidden", locationTracker.isAutoFollow() || !isDriving);

  if (d) {
    const modeTag = isDriving ? "[DRIVING]" : d.departureTime ? `[예약 ${d.departureTime}]` : `[${state.driveState}]`;
    titleEl.textContent = `${modeTag} ${d.displayArea} · 예상 ${d.routeAEstimatedMin}분${d.deltaMin > 0 ? ` (+${d.deltaMin}분 지연)` : ""}`;
  } else {
    titleEl.textContent = "IDLE — 대시보드에서 [바로 운행 시작]을 눌러 주행 모드로 전환하세요.";
  }

  const pos = state.userLocation;
  if (pos) {
    const spd = pos.speedKmh != null ? ` · ${pos.speedKmh}km/h` : "";
    const tag = pos.isSimulated ? "가상 GPS" : pos.isFallback ? "대구 기본좌표" : "내 위치 수신 중";
    gpsEl.textContent = `${tag} (${pos.lat.toFixed(4)}, ${pos.lng.toFixed(4)}${spd})`;
    gpsEl.className = "mono-label cyan-text";
  } else {
    gpsEl.textContent = "GPS 대기";
    gpsEl.className = "mono-label muted-text";
  }

  const latestAlert = state.latestDriveAlert || (state.alerts?.[0] ? {
    message: state.alerts[0].messageOneLine,
    grade: state.alerts[0].grade,
    time: (state.alerts[0].lastSentAt || "").slice(11, 16),
  } : null);

  if (latestAlert) {
    stripEl.textContent = `[실시간 알림 ${latestAlert.time || ""}] ${latestAlert.message}`;
    stripEl.className = `live-alert-strip ${latestAlert.grade === "DANGER" ? "danger" : latestAlert.grade === "WARNING" || latestAlert.grade === "CAUTION" ? "warn" : ""}`;
  } else if (d?.summaryOneLine) {
    stripEl.textContent = `[실시간 상태] ${d.summaryOneLine}`;
    stripEl.className = `live-alert-strip ${d.grade === "DANGER" ? "danger" : d.grade === "WARNING" || d.grade === "CAUTION" ? "warn" : ""}`;
  }
}

function renderMapCanvas() {
  renderLiveDriveHud();
  const d = state.dashboard;
  const preset = currentPreset();
  const useNavPolyline = state.direction === "NAV" && state.navResult?.fastest?.waypoints?.length >= 2;
  const routeA = useNavPolyline ? state.navResult.fastest : (d?.routeA ?? preset.routeA);
  const routeB = useNavPolyline ? (state.navResult.alternative ?? null) : (d?.routeB ?? preset.routeB);
  const meta = gradeMeta(d?.grade ?? "NORMAL");

  drivingMap.updateScene({
    nextRouteA: routeA,
    nextRouteB: routeB,
    nextIncidents: d?.incidents ?? [],
    nextMatchedIds: new Set(d?.matchedIncidentIds ?? []),
    nextGradeColor: meta.colorVar,
    nextRouteType: state.mapRoute,
  });
}

function renderIncidents() {
  const root = document.getElementById("incidents-root");
  const d = state.dashboard;
  const activeIncidents = d?.incidents ?? [];
  const history = state.alerts ?? [];

  if (activeIncidents.length === 0 && history.length === 0) {
    root.innerHTML = `
      <div class="hud-panel incident-card" style="--accent: var(--hud-cyan);">
        <div>
          <div class="mono-label cyan-text">[OK] CLEAR — NO ACTIVE INCIDENTS</div>
          <p style="margin:8px 0 0;">내 경로(범어동 ⇄ 북구) 반경 300m 내 도로 공사·사고·통제 및 최근 경보 이력이 없습니다.</p>
        </div>
        <img src="/assets/card_normal_hud.png" alt="정상 상태" class="incident-thumb" />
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
          <div class="stack">
            <div class="mono-label ${isDanger ? "danger-text" : "amber-text"}">
              [${esc(inc.category)}] 심각도 ${inc.severity} · ${esc(inc.locationText)}
            </div>
            <div style="font-size:16px;font-weight:700;">${esc(inc.title)}</div>
            <div class="btn-group">
              <a href="${kakaoUrl}" target="_blank" rel="noopener noreferrer" class="action-btn" style="text-decoration:none;">카카오맵 웹 길찾기 열기</a>
            </div>
          </div>
          <img src="${bg}" alt="T-800 돌발 상태" class="incident-thumb" />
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
  const preset = currentPreset();
  const k = state.keyStatus;
  const sam = state.samsungStatus;
  const cal = state.calendarStatus;
  const calPlan = state.calendarPlan;
  const diag = state.lastDiagnostic;

  root.innerHTML = `
    <div class="hud-panel stack" style="--accent: var(--hud-danger);">
      <div class="mono-label danger-text">MOBILE PUSH // 구글 계정(${esc(sam.googleAccount)}) 연동 삼성폰 알림 설정</div>
      <ol class="guide-steps">
        <li>
          Android APK(<code>app-debug.apk</code>)를 삼성폰에 설치하면 구글 계정 연동 FCM 토큰이 자동 등록됩니다. (또는 토큰을 아래에 직접 붙여넣기)
        </li>
        <li>
          서버 푸시 발송을 위해 Firebase 콘솔 → <code>[프로젝트 설정 > 서비스 계정 > 새 비공개 키 생성]</code>으로 받은 JSON 파일 경로를 입력하세요.
        </li>
      </ol>
      <div class="mono-label muted-text">
        삼성폰 토큰: <strong class="${sam.hasFcmToken ? "cyan-text" : "danger-text"}">${sam.hasFcmToken ? "등록됨" : "미등록"}</strong> |
        Firebase 서비스계정: <strong class="${sam.hasServiceAccount ? "cyan-text" : "danger-text"}">${sam.hasServiceAccount ? "연결됨" : "미설정"}</strong>
        ${sam.lastPushStatus ? ` | 최근 발송: ${esc(sam.lastPushStatus)}` : ""}
      </div>
      <div class="form-grid">
        <div class="field"><label>연동 구글 계정</label><input id="inp-sam-email" value="${esc(sam.googleAccount)}" /></div>
        <div class="field"><label>삼성폰 기기명</label><input id="inp-sam-label" value="${esc(sam.deviceLabel)}" /></div>
        <div class="field"><label>삼성폰 FCM 토큰 (앱 자동등록 또는 수동입력)</label><input id="inp-sam-token" type="password" placeholder="변경 시에만 입력" /></div>
        <div class="field"><label>Firebase 서비스 계정 JSON 절대경로</label><input id="inp-sa-path" placeholder="/Users/luna/.../firebase-service-account.json" /></div>
      </div>
      <div class="btn-group">
        <button id="btn-save-samsung" class="action-btn primary">삼성폰·Firebase 푸시 저장</button>
        <button id="btn-test-samsung" class="action-btn">삼성폰 테스트 알림 발송</button>
      </div>
    </div>

    <div class="hud-panel stack" style="--accent: var(--hud-cyan);">
      <div class="mono-label cyan-text">STEP 0. 구글 캘린더 연동 — 당일 운행 경로 자동 등록</div>
      <ol class="guide-steps">
        <li>
          <a href="https://calendar.google.com/calendar/r/settings" target="_blank" rel="noopener noreferrer">구글 캘린더 설정</a> → 좌측 내 캘린더 선택 → <strong>[캘린더 통합]</strong> 섹션으로 스크롤합니다.
        </li>
        <li>
          <strong>[이 캘린더의 비공개 주소(iCal 형식)]</strong> URL을 복사해 아래 입력칸에 붙여넣고 저장하세요. (로그인 토큰 만료 없이 당일 일정을 자동 수집합니다.)
        </li>
        <li>
          일정 제목이나 장소에 대구 구·동(예: <code>대구 북구 엑스코</code>, <code>범어동 → 성서공단</code>)을 적어두면 당일 출발 시각에 맞춰 경로가 자동 등록됩니다.
        </li>
      </ol>
      <div class="mono-label muted-text">
        연동 상태: <strong class="${cal.hasIcsUrl ? "cyan-text" : cal.hasLocalCache ? "amber-text" : "danger-text"}">
          ${cal.hasIcsUrl ? "iCal URL 연결됨" : cal.hasLocalCache ? "로컬 캘린더 캐시 연결됨" : "미연결"}
        </strong> | 오늘(${esc(calPlan.date || "-")}) 일정: ${calPlan.eventCount ?? 0}건 | 자동 등록 경로: ${calPlan.autoRoutes?.length ?? 0}건
      </div>
      <div class="field">
        <label>구글 캘린더 비공개 iCal(ICS) 주소</label>
        <input id="inp-cal-ics" type="password" placeholder="https://calendar.google.com/calendar/ical/.../basic.ics" />
      </div>
      <div class="btn-group">
        <button id="btn-save-cal" class="action-btn primary">iCal URL 저장 및 당일 동기화</button>
        <button id="btn-sync-cal-now" class="action-btn">지금 당일 일정 동기화</button>
        <button id="btn-cal-demo" class="action-btn">당일 대구 일정 샘플로 자동 등록 체험</button>
      </div>
      ${(calPlan.events ?? []).length ? `
        <div class="code-box">
          오늘 확인된 구글 캘린더 일정 (${calPlan.events.length}건):<br/>
          ${calPlan.events.map((e) => `• [${esc(e.startHm)}] ${esc(e.summary)} ${e.location ? `(${esc(e.location)})` : ""}`).join("<br/>")}
        </div>
      ` : ""}
    </div>

    <div class="hud-panel stack" style="--accent: var(--hud-amber);">
      <div class="mono-label amber-text">STEP 1. 공공데이터포털 API 무료 발급 및 연결 안내 (5분 소요)</div>
      <ol class="guide-steps">
        <li>
          <strong>공공데이터포털 로그인</strong> →
          <a href="https://www.data.go.kr" target="_blank" rel="noopener noreferrer">data.go.kr</a> 접속 후 회원가입/로그인(간편인증 가능).
        </li>
        <li>
          <strong>대구 교통소통정보(신) 활용신청</strong>: 포털 검색창에 <code>대구광역시 교통소통정보(신)</code> 검색 → <code>[활용신청]</code> 클릭(대부분 자동승인).
        </li>
        <li>
          <strong>대구 돌발 교통정보(신) 활용신청</strong>: 포털 검색창에 <code>대구광역시 돌발 교통정보 조회 서비스(신)</code> (ID: <code>15126267</code>) 검색 → <code>[활용신청]</code> 클릭.
        </li>
        <li>
          <strong>인증키 복사 주의</strong>: 마이페이지 → <code>[오픈API > 개발계정]</code>에서 <strong>일반 인증키(Decoding)</strong> 값을 아래 입력칸에 붙여넣으세요. (<code>%</code> 문자가 포함된 Encoding 키를 넣으면 이중 인코딩되어 오류가 날 수 있습니다.)
        </li>
        <li>
          <strong>(선택) 고속도로·외곽 보완 ITS 키</strong>: <a href="https://www.its.go.kr/opendata/opendataList" target="_blank" rel="noopener noreferrer">its.go.kr 오픈API</a>에서 인증키 발급 후 3번째 칸에 입력.
        </li>
      </ol>
      <div class="mono-label muted-text">
        기본 실시간 소스 → 대구시 교통포털(무인증): <strong class="cyan-text">자동 활성</strong> |
        소통키: <strong class="${k.hasTrafficKey ? "cyan-text" : "muted-text"}">${k.hasTrafficKey ? "연결됨" : "미설정"}</strong> |
        돌발키: <strong class="${k.hasIncidentKey ? "cyan-text" : "muted-text"}">${k.hasIncidentKey ? "연결됨" : "미설정"}</strong> |
        ITS키: <strong class="${k.hasItsKey ? "cyan-text" : "muted-text"}">${k.hasItsKey ? "연결됨" : "미설정"}</strong> |
        구글지도: <strong class="${k.hasGoogleMapsKey ? "cyan-text" : "amber-text"}">${k.hasGoogleMapsKey ? "연결됨" : "OSRM/포털폴백"}</strong>
      </div>
      <div class="form-grid">
        <div class="field"><label>① 대구 교통소통정보(신) Decoding 키</label><input id="inp-key-traffic" type="password" placeholder="여기에 붙여넣기" /></div>
        <div class="field"><label>② 대구 돌발 교통정보(15126267) Decoding 키</label><input id="inp-key-incident" type="password" placeholder="①과 같은 포털 계정이면 동일 키 입력" /></div>
        <div class="field"><label>③ 국가교통정보센터 ITS 키 (대구 9,004링크 실시간)</label><input id="inp-key-its" type="password" placeholder="ITS 인증키 입력" /></div>
        <div class="field"><label>④ Google Maps API 키 (Places+Directions 실시간 정체)</label><input id="inp-key-google-maps" type="password" placeholder="Google Cloud Places/Directions 키" /></div>
        <div class="field"><label>⑤ 카카오모빌리티 REST API 키 (선택)</label><input id="inp-key-kakao-rest" type="password" placeholder="선택 사항" /></div>
      </div>
      <div class="btn-group">
        <button id="btn-save-keys" class="action-btn primary">로컬 .env에 키 저장</button>
        <button id="btn-test-live" class="action-btn">저장된 키로 실연결 테스트</button>
      </div>
      ${diag ? `<pre class="code-box">${esc(JSON.stringify(diag, null, 2))}</pre>` : ""}
    </div>

    <div class="hud-panel stack" style="--accent: var(--hud-cyan);">
      <div class="mono-label cyan-text">STEP 2. 직관적 예약 출발 · 주 이용 경로 설정 (${state.direction === "AM" ? "오전 출근: 범어동 → 북구" : "오후 퇴근: 북구 → 범어동"})</div>
      <div class="form-grid">
        <div class="field"><label>구간 요약</label><input id="inp-area" value="${esc(d?.displayArea ?? preset.label)}" /></div>
        <div class="field"><label>평소 소요시간(분)</label><input id="inp-base" type="number" value="${esc(d?.baselineDurationMin ?? preset.baselineDurationMin)}" /></div>
        <div class="field"><label>예약 출발 시각 (시계 선택)</label><input id="inp-dep" type="time" value="${esc(d?.departureTime ?? preset.departureTime)}" /></div>
        <div class="field"><label>도착 희망 시각</label><input id="inp-arr" type="time" value="${esc(d?.targetArrivalTime ?? preset.targetArrivalTime)}" /></div>
        <div class="field"><label>알림 기준 지연(+분)</label><input id="inp-thresh" type="number" value="${esc(d?.alertThresholdMin ?? 5)}" /></div>
        <div class="field"><label>조용한 시간 (위험 등급만 알림)</label><input id="inp-quiet" type="checkbox" ${d?.quietModeEnabled ? "checked" : ""} style="width:20px;height:20px;" /></div>
      </div>
      <div class="btn-group">
        <button id="btn-save-profile" class="action-btn primary">예약 출발(${state.direction}) 저장</button>
        <button id="btn-save-pair" class="action-btn">오전·오후 왕복 한 번에 초기화</button>
        <button id="btn-delete-profile" class="action-btn danger">현재 프로필·이력 삭제</button>
      </div>
    </div>
  `;

  document.getElementById("btn-save-samsung").onclick = async () => {
    const email = document.getElementById("inp-sam-email").value.trim();
    const label = document.getElementById("inp-sam-label").value.trim();
    const token = document.getElementById("inp-sam-token").value.trim();
    const saPath = document.getElementById("inp-sa-path").value.trim();
    if (saPath) {
      await apiJson("/config/keys", {
        method: "POST",
        body: JSON.stringify({ firebaseServiceAccountPath: saPath }),
      });
    }
    const devBody = { googleAccount: email, deviceLabel: label };
    if (token) devBody.fcmToken = token;
    await apiJson("/devices/samsung/register", { method: "POST", body: JSON.stringify(devBody) });
    await refreshAll();
    showToast("[OK] 삼성폰 푸시 설정 저장", `${email} (${label}) 설정이 저장되었습니다.`);
  };

  document.getElementById("btn-test-samsung").onclick = async () => {
    try {
      const res = await apiJson("/devices/samsung/test-push", { method: "POST", body: "{}" });
      await refreshAll();
      showToast("[OK] 삼성폰 FCM 발송 성공", `메시지 ID: ${res.messageId || "OK"}`);
    } catch (err) {
      showToast("[!] 삼성폰 푸시 확인 필요", err.message, "WARNING");
    }
  };

  document.getElementById("btn-save-cal").onclick = async () => {
    const icsUrl = document.getElementById("inp-cal-ics").value.trim();
    await apiJson("/calendar/config", { method: "POST", body: JSON.stringify({ icsUrl }) });
    await syncCalendarNow();
  };

  document.getElementById("btn-sync-cal-now").onclick = () => syncCalendarNow();

  document.getElementById("btn-cal-demo").onclick = async () => {
    const today = state.calendarPlan?.date || new Date().toISOString().slice(0, 10);
    const res = await apiJson("/calendar/sync", {
      method: "POST",
      body: JSON.stringify({
        targetDate: today,
        events: [
          {
            id: "demo_exco_pm",
            summary: "대구 북구 엑스코 외부 미팅",
            location: "대구광역시 북구 산격동 엑스코",
            start: { dateTime: `${today}T15:00:00+09:00` },
          },
          {
            id: "demo_seongseo_am",
            summary: "범어동 -> 성서공단 현장 점검",
            start: { dateTime: `${today}T10:30:00+09:00` },
          },
        ],
      }),
    });
    await refreshAll();
    showToast("[OK] 당일 캘린더 자동 등록 완료", `오늘 이동 경로 ${res.autoRoutes?.length ?? 0}건이 좌측 사이드바에 등록되었습니다.`);
  };

  document.getElementById("btn-save-keys").onclick = async () => {
    const body = {};
    const t = document.getElementById("inp-key-traffic").value;
    const i = document.getElementById("inp-key-incident").value;
    const s = document.getElementById("inp-key-its").value;
    const gm = document.getElementById("inp-key-google-maps").value;
    const kr = document.getElementById("inp-key-kakao-rest").value;
    if (t) body.daeguTrafficKey = t;
    if (i) body.daeguIncidentKey = i;
    if (s) body.itsKey = s;
    if (gm) body.googleMapsKey = gm;
    if (kr) body.kakaoRestKey = kr;
    state.keyStatus = await apiJson("/config/keys", { method: "POST", body: JSON.stringify(body) });
    renderSetup();
    showToast("[OK] API 키 저장 완료", "로컬 Application Support/.env에 안전하게 저장되었습니다.");
  };

  document.getElementById("btn-test-live").onclick = async () => {
    try {
      const res = await fetch("/config/test-live", { method: "POST" });
      state.lastDiagnostic = await res.json();
      renderSetup();
      if (res.ok) {
        showToast("[OK] 실API 연결 성공", `링크 ${state.lastDiagnostic.linkCount}개, 돌발 ${state.lastDiagnostic.incidentCount}건 수신`);
      } else {
        showToast("[!] 실API 연결 점검 필요", "아래 진단 박스(sourceStatus)를 확인하세요.", "WARNING");
      }
    } catch (err) {
      showToast("[!] 진단 요청 실패", err.message, "DANGER");
    }
  };

  document.getElementById("btn-save-profile").onclick = async () => {
    await apiJson("/profiles", {
      method: "POST",
      body: JSON.stringify({
        profileId: currentProfileId(),
        presetId: preset.id,
        displayArea: document.getElementById("inp-area").value,
        baselineDurationMin: Number(document.getElementById("inp-base").value || preset.baselineDurationMin),
        departureTime: document.getElementById("inp-dep").value || preset.departureTime,
        targetArrivalTime: document.getElementById("inp-arr").value || preset.targetArrivalTime,
        alertThresholdMin: Number(document.getElementById("inp-thresh").value || 5),
        quietModeEnabled: document.getElementById("inp-quiet").checked,
      }),
    });
    await refreshAll();
    showToast("[OK] 경로 저장", `${state.direction === "AM" ? "오전 출근" : "오후 퇴근"} 경로가 저장되었습니다.`);
    switchView("dashboard");
  };

  document.getElementById("btn-save-pair").onclick = () => registerDefaultPair();
  document.getElementById("btn-delete-profile").onclick = async () => {
    await apiJson(`/profiles/${currentProfileId()}`, { method: "DELETE" });
    await refreshAll();
    showToast("[OK] 삭제 완료", "해당 방향 경로 및 알림 이력이 삭제되었습니다.");
  };
}

function renderNavResult() {
  const root = document.getElementById("nav-result-root");
  if (!root) return;
  const r = state.navResult;
  if (!r) {
    root.innerHTML = "";
    return;
  }
  const f = r.fastest;
  const alt = r.alternative;
  const googleDirUrl = `https://www.google.com/maps/dir/?api=1&origin=${encodeURIComponent(`${r.origin.lat},${r.origin.lng}`)}&destination=${encodeURIComponent(`${r.destination.lat},${r.destination.lng}`)}&travelmode=driving`;
  const kakaoUrl = `https://map.kakao.com/link/to/${encodeURIComponent(r.destination.label)},${r.destination.lat},${r.destination.lng}`;

  root.innerHTML = `
    <div class="nav-result-card">
      <div class="hero-top">
        <span class="mono-label cyan-text">[${esc(r.engine)}] ${esc(r.origin.label)} → ${esc(r.destination.label)}</span>
        <span class="mono-label cyan-text">도착 예상 ${esc(r.etaHm)} (약 ${f.estimatedMin}분 소요${f.deltaMin > 0 ? ` · 현재 정체 +${f.deltaMin}분` : ""}${r.savedMinutesVsAlt > 0 ? ` · 대안 대비 ${r.savedMinutesVsAlt}분 단축` : ""})</span>
      </div>
      <div class="road-seq">
        앱 내 최단 경로: ${esc((f.roadSequence ?? []).slice(0, 10).join(" → ") || f.displayArea)}
        ${f.avgSpeedKmh != null ? ` (평균 ${f.avgSpeedKmh}km/h)` : ""}
      </div>
      ${r.googleMapsStatus === "GOOGLE_MAPS_KEY_NOT_CONFIGURED" ? `<div class="mono-label amber-text">안내: Google Maps API 키 미설정 상태여서 실시간 9,004링크 ITS 그래프로 계산됨 (04. 설정에서 Google Maps 키 입력 시 구글 실시간 정체 직접 반영)</div>` : ""}
      ${alt ? `<div class="mono-label muted-text">대안 경로: ${(alt.roadSequence ?? []).slice(0, 6).join(" → ")} (${alt.estimatedMin}분)</div>` : ""}
      <div class="btn-group">
        <button id="btn-nav-register" class="action-btn primary">바로 운행 시작 (실시간 지도 + 내 위치 + 알림)</button>
        <a href="${googleDirUrl}" target="_blank" rel="noopener noreferrer" class="action-btn" style="text-decoration:none;">구글 지도로 보기</a>
        <a href="${kakaoUrl}" target="_blank" rel="noopener noreferrer" class="action-btn" style="text-decoration:none;">카카오맵 열기</a>
      </div>
    </div>
  `;

  document.getElementById("btn-nav-register").onclick = () => startImmediateDrive(r.destination.label);
}

function setLoadingStep(stepId, label) {
  const el = document.getElementById(stepId);
  if (el) el.textContent = label;
}

function stopDrivingPoll() {
  if (state.drivingPollTimer) {
    clearInterval(state.drivingPollTimer);
    state.drivingPollTimer = null;
  }
}

function raceWithin(promise, ms, fallbackValue, label) {
  return new Promise((resolve) => {
    let settled = false;
    const t = setTimeout(() => {
      if (settled) return;
      settled = true;
      console.warn(`[DRIVE-DIAG] ${label} ${ms}ms 타임아웃 -> 비동기 백그라운드 전환`);
      resolve({ timedOut: true, value: fallbackValue });
    }, ms);
    Promise.resolve(promise)
      .then((value) => {
        if (settled) return;
        settled = true;
        clearTimeout(t);
        resolve({ timedOut: false, value });
      })
      .catch((err) => {
        if (settled) return;
        settled = true;
        clearTimeout(t);
        console.warn(`[DRIVE-DIAG] ${label} 실패:`, err?.message || err);
        resolve({ timedOut: false, error: err, value: fallbackValue });
      });
  });
}

async function pollPublicRoadEvents() {
  try {
    const feed = await apiJson("/traffic/feed?refresh=1");
    const newCards = roadEventDetector.processFeed(feed, state.userLocation || { lat: 35.8589, lng: 128.6306 });
    alertCardStack.pushMany(newCards);
    await refreshAll();
    await drainDesktopNotifications();
  } catch (err) {
    console.warn("[DRIVE-DIAG] 도로 이벤트 폴링 지연:", err?.message || err);
    await refreshAll().catch(() => {});
  }
}

function startDrivingPoll() {
  stopDrivingPoll();
  state.drivingPollTimer = setInterval(pollPublicRoadEvents, 20_000);
}

async function startImmediateDrive(destOverride = null) {
  const startedAt = Date.now();
  const originInput = document.getElementById("nav-origin");
  const destInput = document.getElementById("nav-dest");
  const startBtn = document.getElementById("btn-nav-start");
  const overlay = document.getElementById("driving-loading-overlay");
  if (destOverride && destInput) destInput.value = destOverride;

  state.driveState = "LOADING";
  if (startBtn) {
    startBtn.disabled = true;
    startBtn.textContent = "운행 준비...";
  }
  overlay?.classList.remove("hidden");
  setLoadingStep("step-gps", "[진행] GPS 위치 확인 중 (최대 1초 후 범어동 기본좌표로 즉시 진입)...");
  setLoadingStep("step-map", "[진행] Google Maps / 주행 지도 준비 중...");
  setLoadingStep("step-api", "[진행] 공공데이터 API 연결 (비동기 백그라운드 수신)...");

  const BEOMEO_DEFAULT = { lat: 35.8589, lng: 128.6306, isFallback: true };
  let enteredDriving = false;

  try {
    roadEventDetector.reset();
    alertCardStack.destroy();

    const originText = originInput?.value.trim() || "범어동";
    const destinationText = destInput?.value.trim() || "북구";

    const gpsPromise = locationTracker.acquireInitialPosition(950);
    const mapsCfgPromise = apiJson("/config/maps-client").catch(() => ({ googleMapsApiKey: "" }));
    const navStartPromise = apiJson("/navigation/start", {
      method: "POST",
      body: JSON.stringify({
        originText,
        destinationText,
        originLat: state.userLocation?.lat ?? null,
        originLng: state.userLocation?.lng ?? null,
        watchMode: "IMMEDIATE",
      }),
    });

    // 최대 1.1초 내 반드시 맵 화면으로 진입시키는 non-blocking 레이스
    const [gpsRace, mapsRace, navRace] = await Promise.all([
      raceWithin(gpsPromise, 950, BEOMEO_DEFAULT, "initialGPS"),
      raceWithin(mapsCfgPromise, 850, { googleMapsApiKey: "" }, "mapsConfig"),
      raceWithin(navStartPromise, 950, null, "navigationStart"),
    ]);

    const initPos = gpsRace.value || BEOMEO_DEFAULT;
    const mapsCfg = mapsRace.value || { googleMapsApiKey: "" };
    state.googleMapsKey = mapsCfg.googleMapsApiKey || "";

    if (navRace.value?.search) {
      state.navResult = navRace.value.search;
      state.dashboard = navRace.value.dashboard;
      state.direction = "NAV";
      state.activeProfileId = navRace.value.profileId;
    }

    const mapRace = await raceWithin(
      drivingMap.init({
        googleMapsKey: state.googleMapsKey,
        initialCenter: initPos,
        mode: "NAVI",
      }),
      450,
      { engine: "OSM_CANVAS_FALLBACK" },
      "drivingMapInit"
    );
    const mapRes = mapRace.value || { engine: "OSM_CANVAS_FALLBACK" };
    setLoadingStep("step-map", `[완료] 지도 엔진 (${mapRes.engine}) 활성화`);

    // 1.5초 이내 즉시 운행 모드 전환 완료
    state.driveState = "DRIVING";
    enteredDriving = true;
    switchView("map");
    drivingMap.setViewMode("NAVI");
    document.getElementById("btn-view-navi")?.classList.add("active");
    document.getElementById("btn-view-map")?.classList.remove("active");
    renderMapCanvas();
    locationTracker.resumeFollow();
    locationTracker.startWatch();
    startDrivingPoll();

    console.info(`[DRIVE-DIAG] 바로 운행 모드 전환 완료 (${Date.now() - startedAt}ms, engine=${mapRes.engine})`);

    // 백그라운드에서 늦은 응답(/navigation/start, /traffic/feed) 마저 반영 (UI 블로킹 없음)
    navStartPromise
      .then(async (started) => {
        if (!started?.search || state.driveState !== "DRIVING") return;
        state.navResult = started.search;
        state.dashboard = started.dashboard;
        state.direction = "NAV";
        state.activeProfileId = started.profileId;
        renderMapCanvas();
        const feed = await apiJson("/traffic/feed?refresh=1").catch(() => ({
          links: [],
          incidents: started?.dashboard?.incidents ?? [],
        }));
        const curPos = locationTracker.getPosition() || initPos;
        const initialCards = roadEventDetector.processFeed(feed, curPos);
        alertCardStack.pushMany(initialCards);
        await drainDesktopNotifications().catch(() => {});
        console.info(`[DRIVE-DIAG] 백그라운드 경로·공공데이터 반영 완료 (links=${feed.linkCount ?? 0}, incidents=${feed.incidents?.length ?? 0})`);
      })
      .catch((bgErr) => {
        console.warn("[DRIVE-DIAG] 백그라운드 /navigation/start 실패 (지도 운행 계속):", bgErr?.message || bgErr);
      });

    showToast("[OK] 실시간 운행 모드 가동", `${destinationText} 방향 · GPS 수신 및 공공데이터 백그라운드 갱신 중`);
  } catch (err) {
    console.error("[DRIVE-DIAG] startImmediateDrive 예외:", err);
    if (!enteredDriving) {
      // 예외가 나도 절대 스캔 화면에 갇히지 않고 범어동 기준 지도로 강제 진입
      await drivingMap.init({ googleMapsKey: state.googleMapsKey || "", initialCenter: BEOMEO_DEFAULT, mode: "NAVI" }).catch(() => {});
      state.driveState = "DRIVING";
      switchView("map");
      renderMapCanvas();
      locationTracker.resumeFollow();
      locationTracker.startWatch();
      startDrivingPoll();
      showToast("[폴백 진입] 기본 좌표 운행 시작", err?.message || "초기화 지연 — 지도 모드로 즉시 전환됨", "WARNING");
    }
  } finally {
    overlay?.classList.add("hidden");
    if (startBtn) {
      startBtn.disabled = false;
      startBtn.textContent = state.navMode === "SCHEDULED" ? "경로 미리보기" : "바로 운행 시작";
    }
  }
}

async function stopImmediateDrive() {
  stopDrivingPoll();
  locationTracker.cleanup();
  alertCardStack.destroy();
  drivingMap.cleanup();
  roadEventDetector.reset();
  state.driveState = "IDLE";
  await apiJson("/navigation/stop", { method: "POST", body: JSON.stringify({ profileId: state.activeProfileId }) }).catch(() => {});
  await refreshAll();
  switchView("dashboard");
  showToast("[OK] 운행 종료", "위치 추적·폴링·지도 리스너가 모두 정리되었습니다.");
}

async function injectDevEvent(kind) {
  const pos = locationTracker.getPosition();
  const baseTime = new Date().toISOString();
  const payloads = {
    accident: {
      status: "OK",
      fetchedAt: baseTime,
      links: [{ linkId: "1500001900", roadName: "신천대로 수성교", speedKmh: 14, travelTimeSec: 1500, congestionLevel: "CONGESTED" }],
      incidents: [{
        incidentId: `dev_acc_${Date.now()}`,
        source: "its_event",
        category: "ACCIDENT",
        severity: 5,
        title: "[DEV 테스트] 2차로 추돌 사고 발생 — 차로 통제",
        locationText: "신천대로 수성교 북행",
        lat: Number((pos.lat + 0.004).toFixed(5)),
        lng: Number((pos.lng + 0.003).toFixed(5)),
        affectedLinkIds: ["1500001900"],
        isFullControl: false,
        startedAt: baseTime,
        isActive: true,
      }],
    },
    surge: {
      status: "OK",
      fetchedAt: baseTime,
      links: [{ linkId: "dev_surge_link", roadName: "달구벌대로 범어네거리", speedKmh: 11, travelTimeSec: 1700, congestionLevel: "CONGESTED", sourceUpdatedAt: baseTime }],
      incidents: [],
    },
    construction: {
      status: "OK",
      fetchedAt: baseTime,
      links: [],
      incidents: [{
        incidentId: `dev_const_${Date.now()}`,
        source: "daegu_incident",
        category: "CONSTRUCTION",
        severity: 3,
        title: "[DEV 테스트] 노면 포장 공사 1개 차로 부분 통제",
        locationText: "동대구로 복현오거리",
        lat: Number((pos.lat + 0.007).toFixed(5)),
        lng: Number((pos.lng - 0.004).toFixed(5)),
        affectedLinkIds: [],
        isFullControl: false,
        startedAt: baseTime,
        isActive: true,
      }],
    },
  };
  const body = payloads[kind];
  if (!body) return;
  await apiJson("/dev/snapshot", { method: "POST", body: JSON.stringify(body) }).catch(() => {});
  const cards = roadEventDetector.processFeed(body, pos, { initialImmediateLimit: 3 });
  alertCardStack.pushMany(cards);
  await refreshAll();
}

function simulateDevMove() {
  const pts = state.navResult?.fastest?.waypoints ?? state.dashboard?.routeA?.waypoints ?? [];
  const cur = locationTracker.getPosition();
  let nextLat = cur.lat + 0.008;
  let nextLng = cur.lng - 0.004;
  if (pts.length >= 2) {
    state.simStepIndex = (state.simStepIndex + 1) % pts.length;
    nextLat = pts[state.simStepIndex].lat;
    nextLng = pts[state.simStepIndex].lng;
  }
  locationTracker.resumeFollow();
  locationTracker.simulateMove(nextLat, nextLng, 48);
}

async function registerScheduledNav() {
  const originText = document.getElementById("nav-origin")?.value.trim() || "범어동";
  const destinationText = document.getElementById("nav-dest")?.value.trim() || "북구";
  const depHm = document.getElementById("sched-time-input")?.value || "08:00";
  try {
    const search = await apiJson("/route/search", {
      method: "POST",
      body: JSON.stringify({ originText, destinationText, departureTime: depHm }),
    });
    state.navResult = search;
    const reg = await apiJson("/route/register", {
      method: "POST",
      body: JSON.stringify({
        ...search,
        watchMode: "SCHEDULED",
        departureTime: depHm,
        activeDays: state.selectedDays,
      }),
    });
    state.direction = "NAV";
    state.activeProfileId = reg.profileId;
    await refreshAll();
    showToast("[OK] 예약 출발 등록 완료", `${depHm} 출발 (${originText} → ${search.destination.label}) · 출발 60/30/10분 전 및 돌발 알림`);
  } catch (err) {
    showToast("[!] 예약 출발 등록 실패", err.message, "WARNING");
  }
}

async function searchFastestRoute(destOverride = null) {
  return startImmediateDrive(destOverride);
}

function renderAll() {
  updateTelemetryBar();
  renderNavResult();
  renderDashboard();
  renderIncidents();
  renderSetup();
  if (state.view === "map") renderMapCanvas();
}

async function registerDefaultPair() {
  for (const p of state.presets) {
    await apiJson("/profiles", {
      method: "POST",
      body: JSON.stringify({
        profileId: p.profileId,
        presetId: p.id,
        displayArea: p.label,
        departureTime: p.departureTime,
        targetArrivalTime: p.targetArrivalTime,
        baselineDurationMin: p.baselineDurationMin,
      }),
    });
  }
  await refreshAll();
  showToast("[OK] 오전·오후 주 경로 활성화", "수성구(범어동) ⇄ 대구 북구 왕복 경로가 준비되었습니다.");
}

async function syncCalendarNow() {
  try {
    const res = await apiJson("/calendar/sync", { method: "POST", body: "{}" });
    await refreshAll();
    showToast("[OK] 캘린더 동기화", `오늘 일정 ${res.eventCount}건 중 이동 경로 ${res.autoRoutes?.length ?? 0}건 자동 등록`);
  } catch (err) {
    showToast("[!] 캘린더 동기화 필요", `${err.message} — 위 STEP 0에서 iCal URL을 저장하세요.`, "WARNING");
  }
}

async function refreshAll() {
  const id = currentProfileId();
  try {
    state.dashboard = await apiJson(`/dashboard/${id}`);
    const alertRes = await apiJson(`/alerts/${id}`);
    state.alerts = alertRes.alerts ?? [];
  } catch {
    state.dashboard = null;
    state.alerts = [];
  }
  state.keyStatus = await apiJson("/config/status");
  state.samsungStatus = await apiJson("/devices/samsung/status");
  state.calendarStatus = await apiJson("/calendar/status");
  state.calendarPlan = await apiJson("/calendar/routes");
  renderAll();
}

async function drainDesktopNotifications() {
  try {
    const res = await apiJson("/notifications/poll");
    for (const n of res.notifications ?? []) {
      triggerDesktopNotification(n);
    }
  } catch {
    // 다음 폴링 주기에 자동 재시도
  }
}

async function injectScenario(kind) {
  if (!state.dashboard) await registerDefaultPair();
  const baseTime = new Date().toISOString();
  const isPm = state.direction === "PM";
  const link1 = isPm ? "1540020800" : "1500001900";
  const link2 = isPm ? "1500024400" : "1500002000";
  const alt1 = isPm ? "1540039801" : "1510033800";
  const whereMain = isPm ? "신천대로 침산교 남행" : "신천대로 수성교 북행";

  const payloads = {
    congestion: {
      status: "OK",
      fetchedAt: baseTime,
      links: [
        { linkId: link1, roadName: whereMain, speedKmh: 21, travelTimeSec: 1200, congestionLevel: "SLOW" },
        { linkId: link2, roadName: "도청교 구간", speedKmh: 28, travelTimeSec: 1020, congestionLevel: "SLOW" },
      ],
      incidents: [],
    },
    surge: {
      status: "OK",
      fetchedAt: baseTime,
      links: [
        { linkId: link1, roadName: whereMain, speedKmh: 13, travelTimeSec: 1560, congestionLevel: "CONGESTED" },
        { linkId: link2, roadName: "도청교 구간", speedKmh: 15, travelTimeSec: 1140, congestionLevel: "CONGESTED" },
        { linkId: alt1, roadName: "동대구로·복현오거리", speedKmh: 42, travelTimeSec: 1800, congestionLevel: "SMOOTH" },
      ],
      incidents: [],
    },
    construction: {
      status: "OK",
      fetchedAt: baseTime,
      links: [
        { linkId: link1, roadName: whereMain, speedKmh: 16, travelTimeSec: 1440, congestionLevel: "CONGESTED" },
        { linkId: alt1, roadName: "동대구로·복현오거리", speedKmh: 42, travelTimeSec: 1800, congestionLevel: "SMOOTH" },
      ],
      incidents: [{
        incidentId: "sim_work_1",
        category: "CONSTRUCTION",
        severity: 4,
        locationText: `${whereMain} 1차로`,
        lat: isPm ? 35.8948 : 35.8624,
        lng: isPm ? 128.5912 : 128.6062,
        affectedLinkIds: [link1],
        isFullControl: false,
      }],
    },
    danger: {
      status: "OK",
      fetchedAt: baseTime,
      links: [
        { linkId: link1, roadName: whereMain, speedKmh: 6, travelTimeSec: 2100, congestionLevel: "CONGESTED" },
        { linkId: alt1, roadName: "동대구로·복현오거리", speedKmh: 42, travelTimeSec: 1800, congestionLevel: "SMOOTH" },
      ],
      incidents: [{
        incidentId: "sim_work_1",
        category: "CONTROL",
        severity: 5,
        locationText: whereMain,
        lat: isPm ? 35.8948 : 35.8624,
        lng: isPm ? 128.5912 : 128.6062,
        affectedLinkIds: [link1],
        isFullControl: true,
      }],
    },
    resolved: {
      status: "OK",
      fetchedAt: baseTime,
      links: [
        { linkId: link1, roadName: whereMain, speedKmh: 45, travelTimeSec: 900, congestionLevel: "SMOOTH" },
        { linkId: link2, roadName: "도청교 구간", speedKmh: 45, travelTimeSec: 900, congestionLevel: "SMOOTH" },
      ],
      incidents: [],
    },
    outage: state.dashboard?.apiStatus === "OUTAGE"
      ? {
          status: "OK",
          fetchedAt: baseTime,
          links: [{ linkId: link1, roadName: whereMain, speedKmh: 45, travelTimeSec: 900, congestionLevel: "SMOOTH" }],
          incidents: [],
        }
      : {
          status: "OUTAGE",
          fetchedAt: baseTime,
          lastHealthyAt: new Date(Date.now() - 12 * 60000).toISOString(),
          links: [],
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
    showToast("[!] 실수집 실패", `${err.message} — [04. API 연결·프로필 설정] 안내를 확인하세요.`, "WARNING");
  }
}

function setDirection(dir) {
  state.direction = dir;
  state.activeProfileId = dir === "PM" ? "p_pm_buk_beomeo" : "p_am_beomeo_buk";
  document.getElementById("btn-dir-am").classList.toggle("active", dir === "AM");
  document.getElementById("btn-dir-pm").classList.toggle("active", dir === "PM");
  refreshAll();
}

function selectCalendarProfile(profileId) {
  state.direction = "CAL";
  state.activeProfileId = profileId;
  document.getElementById("btn-dir-am").classList.remove("active");
  document.getElementById("btn-dir-pm").classList.remove("active");
  refreshAll();
  switchView("dashboard");
}

async function boot() {
  document.querySelectorAll(".nav-btn").forEach((btn) => {
    btn.onclick = () => switchView(btn.dataset.view);
  });
  document.querySelectorAll(".sim-btn").forEach((btn) => {
    btn.onclick = () => injectScenario(btn.dataset.sim);
  });
  document.getElementById("btn-dir-am").onclick = () => setDirection("AM");
  document.getElementById("btn-dir-pm").onclick = () => setDirection("PM");

  const tabImm = document.getElementById("tab-mode-immediate");
  const tabSched = document.getElementById("tab-mode-scheduled");
  const schedPanel = document.getElementById("scheduled-mini-panel");
  const navStartBtn = document.getElementById("btn-nav-start");
  const setNavMode = (mode) => {
    state.navMode = mode;
    tabImm?.classList.toggle("active", mode === "IMMEDIATE");
    tabSched?.classList.toggle("active", mode === "SCHEDULED");
    schedPanel?.classList.toggle("hidden", mode !== "SCHEDULED");
    if (navStartBtn) navStartBtn.textContent = mode === "SCHEDULED" ? "경로 미리보기" : "바로 운행 시작";
  };
  if (tabImm) tabImm.onclick = () => setNavMode("IMMEDIATE");
  if (tabSched) tabSched.onclick = () => setNavMode("SCHEDULED");

  document.querySelectorAll(".sched-offset-btn").forEach((btn) => {
    btn.onclick = () => {
      const mins = Number(btn.dataset.mins || 15);
      const target = new Date(Date.now() + mins * 60000);
      const hh = String(target.getHours()).padStart(2, "0");
      const mm = String(target.getMinutes()).padStart(2, "0");
      const el = document.getElementById("sched-time-input");
      if (el) el.value = `${hh}:${mm}`;
    };
  });
  document.querySelectorAll(".sched-fixed-btn").forEach((btn) => {
    btn.onclick = () => {
      const el = document.getElementById("sched-time-input");
      if (el) el.value = btn.dataset.hm;
    };
  });
  document.querySelectorAll(".day-chip").forEach((btn) => {
    btn.onclick = () => {
      const day = Number(btn.dataset.day);
      if (state.selectedDays.includes(day)) {
        if (state.selectedDays.length > 1) state.selectedDays = state.selectedDays.filter((d) => d !== day);
      } else {
        state.selectedDays = [...state.selectedDays, day].sort((a, b) => a - b);
      }
      btn.classList.toggle("active", state.selectedDays.includes(day));
    };
  });

  document.getElementById("btn-sched-register").onclick = () => registerScheduledNav();
  document.getElementById("btn-use-gps").onclick = () => locationTracker.acquireInitialPosition(1200);
  document.getElementById("btn-gps-toggle").onclick = () => {
    if (locationTracker.isWatching()) locationTracker.cleanup();
    else locationTracker.startWatch();
    renderLiveDriveHud();
  };
  document.getElementById("btn-view-navi").onclick = () => {
    drivingMap.setViewMode("NAVI");
    locationTracker.resumeFollow();
    document.getElementById("btn-view-navi").classList.add("active");
    document.getElementById("btn-view-map").classList.remove("active");
    renderLiveDriveHud();
  };
  document.getElementById("btn-view-map").onclick = () => {
    locationTracker.pauseFollow();
    drivingMap.setViewMode("MAP");
    document.getElementById("btn-view-map").classList.add("active");
    document.getElementById("btn-view-navi").classList.remove("active");
    renderLiveDriveHud();
  };
  document.getElementById("btn-pointer-style").onclick = () => {
    const cur = drivingMap.getState().pointerStyle;
    const next = drivingMap.setPointerStyle(cur === "ARROW" ? "CAR" : "ARROW");
    document.getElementById("btn-pointer-style").textContent = next === "CAR" ? "포인터: 자동차" : "포인터: 화살표";
  };
  document.getElementById("btn-map-zoom-in").onclick = () => drivingMap.adjustZoom(1);
  document.getElementById("btn-map-zoom-out").onclick = () => drivingMap.adjustZoom(-1);
  document.getElementById("btn-recenter-gps").onclick = () => {
    drivingMap.setViewMode("NAVI");
    document.getElementById("btn-view-navi")?.classList.add("active");
    document.getElementById("btn-view-map")?.classList.remove("active");
    locationTracker.resumeFollow();
  };
  document.getElementById("btn-dev-toggle").onclick = () => {
    document.getElementById("dev-test-panel")?.classList.toggle("hidden");
  };
  document.getElementById("btn-open-gmap-nav").onclick = () => {
    const r = state.navResult;
    const orig = state.userLocation || r?.origin || { lat: 35.859, lng: 128.626 };
    const dest = r?.destination || { lat: 35.908, lng: 128.583 };
    const url = `https://www.google.com/maps/dir/?api=1&origin=${encodeURIComponent(`${orig.lat},${orig.lng}`)}&destination=${encodeURIComponent(`${dest.lat},${dest.lng}`)}&travelmode=driving`;
    window.open(url, "_blank", "noopener,noreferrer");
  };
  document.getElementById("btn-sim-move").onclick = () => simulateDevMove();
  document.getElementById("btn-sim-acc").onclick = () => injectDevEvent("accident");
  document.getElementById("btn-sim-surge").onclick = () => injectDevEvent("surge");
  document.getElementById("btn-sim-const").onclick = () => injectDevEvent("construction");
  document.getElementById("btn-stop-drive").onclick = () => stopImmediateDrive();
  window.addEventListener("beforeunload", () => {
    stopDrivingPoll();
    locationTracker.cleanup();
    alertCardStack.destroy();
    drivingMap.cleanup();
  });

  document.getElementById("btn-nav-start").onclick = () => {
    if (state.navMode === "SCHEDULED") {
      apiJson("/route/search", {
        method: "POST",
        body: JSON.stringify({
          originText: document.getElementById("nav-origin")?.value.trim() || "범어동",
          destinationText: document.getElementById("nav-dest")?.value.trim() || "북구",
          departureTime: document.getElementById("sched-time-input")?.value || "08:00",
        }),
      }).then((r) => { state.navResult = r; renderNavResult(); }).catch((e) => showToast("[!] 탐색 실패", e.message, "WARNING"));
    } else {
      startImmediateDrive();
    }
  };
  document.getElementById("nav-dest").onkeydown = (e) => {
    if (e.key === "Enter") startImmediateDrive();
  };
  document.querySelectorAll(".quick-dest-chips .chip-btn").forEach((btn) => {
    btn.onclick = () => startImmediateDrive(btn.dataset.dest);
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

  setInterval(() => {
    const el = document.getElementById("tel-clock");
    if (el) el.textContent = new Date().toTimeString().slice(0, 8);
  }, 1000);

  // 스플래시는 백엔드 응답을 기다리지 않고 300ms 후 즉시 해제 (스캔 무한 대기 차단)
  setTimeout(() => {
    const splash = document.getElementById("splash-screen");
    if (splash) {
      splash.classList.add("fade-out");
      setTimeout(() => splash.remove(), 220);
    }
  }, 300);

  try {
    const presetRes = await apiJson("/presets", { timeoutMs: 3000 });
    state.presets = presetRes.presets ?? [];
    await refreshAll();
    // 캘린더 동기화 및 실데이터 1회 수집은 UI 렌더를 절대 막지 않고 백그라운드 실행
    apiJson("/calendar/sync", { method: "POST", body: "{}", timeoutMs: 5000 }).then(() => refreshAll()).catch(() => {});
    if (!state.dashboard || state.dashboard.apiStatus === "OUTAGE" || !(state.dashboard.congestedSegments?.length || state.dashboard.incidents?.length)) {
      apiJson("/collect/live", { method: "POST", body: "{}", timeoutMs: 6000 })
        .then(() => refreshAll())
        .catch(() => {});
    }
  } catch (err) {
    showToast("[!] 초기화 확인", err?.message || "서버 응답 지연", "WARNING");
  }

  setInterval(drainDesktopNotifications, 4000);
  setInterval(() => {
    apiJson("/calendar/sync", { method: "POST", body: "{}" }).then(() => refreshAll()).catch(() => {});
  }, 15 * 60 * 1000);
}

boot();
