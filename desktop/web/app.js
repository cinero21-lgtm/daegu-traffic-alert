const state = {
  direction: "AM", // AM: 수성구(범어동) -> 북구, PM: 북구 -> 수성구(범어동), CAL: 캘린더 자동 경로, NAV: 목적지 내비
  navMode: "IMMEDIATE", // IMMEDIATE: 시간 설정 없이 바로 운행, SCHEDULED: 예약 출발
  activeProfileId: "p_am_beomeo_buk",
  view: "dashboard",
  mapRoute: "PRIMARY_A",
  drivingMode: false,
  selectedDays: [1, 2, 3, 4, 5, 6, 7],
  userLocation: null, // { lat, lng, speedKmh, accuracy, updatedAt }
  geoWatchId: null,
  drivingPollTimer: null,
  mapAnimId: null,
  dismissedAlertIds: new Set(),
  osmTiles: new Map(),
  googleMapsKey: "",
  googleMapsLoaded: false,
  googleMapObj: null,
  googleUserMarker: null,
  googleRoutePoly: null,
  googleIncidentMarkers: [],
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
  if (viewName === "map") {
    renderMapCanvas();
    ensureMapBeaconAnimation();
  } else if (state.mapAnimId != null) {
    cancelAnimationFrame(state.mapAnimId);
    state.mapAnimId = null;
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
            <span class="mono-label cyan-text optic-tag">OPTIC // STANDBY MODE</span>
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

function renderLiveDriveHud() {
  const titleEl = document.getElementById("live-drive-title");
  const gpsEl = document.getElementById("live-gps-badge");
  const stripEl = document.getElementById("live-alert-strip");
  const stopBtn = document.getElementById("btn-stop-drive");
  const gpsBtn = document.getElementById("btn-gps-toggle");
  if (!titleEl || !gpsEl || !stripEl) return;

  const d = state.dashboard;
  const isDriving = Boolean(d?.activeNavigation || d?.watchMode === "IMMEDIATE");
  if (stopBtn) stopBtn.classList.toggle("hidden", !isDriving);
  if (gpsBtn) gpsBtn.textContent = state.geoWatchId != null ? "📍 내 위치 추적 중 (끄기)" : "📍 내 위치 추적 시작";

  if (d) {
    const modeTag = isDriving ? "[바로 운행 중]" : d.departureTime ? `[예약 ${d.departureTime}]` : "[대기]";
    titleEl.textContent = `${modeTag} ${d.displayArea} · 예상 ${d.routeAEstimatedMin}분${d.deltaMin > 0 ? ` (+${d.deltaMin}분 지연)` : ""}`;
  } else {
    titleEl.textContent = "실시간 주행 대기 중 — 대시보드에서 목적지를 선택해 바로 운행을 시작하세요.";
  }

  if (state.userLocation) {
    const u = state.userLocation;
    const spd = u.speedKmh != null ? ` · ${u.speedKmh}km/h` : "";
    gpsEl.textContent = `내 위치 수신 중 (${u.lat.toFixed(4)}, ${u.lng.toFixed(4)}${spd})`;
    gpsEl.className = "mono-label cyan-text";
  } else {
    gpsEl.textContent = state.geoWatchId != null ? "GPS 위치 탐색 중..." : "GPS 꺼짐";
    gpsEl.className = "mono-label muted-text";
  }

  const latestAlert = state.latestDriveAlert || (state.alerts?.[0] ? {
    title: state.alerts[0].grade,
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

function renderMapFloatingAlerts() {
  const host = document.getElementById("map-floating-alerts");
  if (!host) return;
  const d = state.dashboard;
  const cards = [];

  if (state.latestDriveAlert && !state.dismissedAlertIds.has("latest_drive")) {
    cards.push({
      id: "latest_drive",
      grade: state.latestDriveAlert.grade || "CAUTION",
      tag: `실시간 경보 ${state.latestDriveAlert.time || ""}`.trim(),
      title: state.latestDriveAlert.title || "교통 경보",
      body: state.latestDriveAlert.message,
    });
  }

  const matchedSet = new Set(d?.matchedIncidentIds ?? []);
  const incidents = (d?.incidents ?? []).filter((inc) => inc.lat != null && inc.lng != null);
  const prioritized = [
    ...incidents.filter((inc) => matchedSet.has(inc.incidentId)),
    ...incidents.filter((inc) => !matchedSet.has(inc.incidentId)),
  ].slice(0, 3);

  for (const inc of prioritized) {
    const cid = `inc_${inc.incidentId || inc.title}`;
    if (state.dismissedAlertIds.has(cid)) continue;
    const isHit = matchedSet.has(inc.incidentId);
    cards.push({
      id: cid,
      grade: inc.isFullControl ? "DANGER" : isHit ? "WARNING" : "CAUTION",
      tag: isHit ? "내 경로 돌발 이벤트" : "대구 도로 이벤트",
      title: inc.locationText || inc.category || "도로 이벤트",
      body: inc.title || `${inc.category || "돌발"} 발생`,
    });
  }

  if (cards.length === 0 && d?.summaryOneLine && d.grade !== "NORMAL" && !state.dismissedAlertIds.has("summary_warn")) {
    cards.push({
      id: "summary_warn",
      grade: d.grade,
      tag: `소통 ${gradeMeta(d.grade).label}`,
      title: d.displayArea,
      body: d.summaryOneLine,
    });
  }

  host.innerHTML = cards
    .slice(0, 3)
    .map((c) => {
      const cls = c.grade === "DANGER" ? "danger" : c.grade === "WARNING" ? "warning" : c.grade === "CAUTION" ? "caution" : "";
      const meta = gradeMeta(c.grade);
      return `
        <div class="map-alert-card ${cls}">
          <div class="map-alert-head">
            <span class="mono-label ${meta.cls}">${meta.symbol} ${esc(c.tag)}</span>
            <button class="map-alert-close" data-alert-id="${esc(c.id)}">닫기</button>
          </div>
          <div style="font-weight:700;font-size:13px;">${esc(c.title)}</div>
          <div style="font-size:12.5px;color:#d6dee9;margin-top:2px;line-height:1.4;">${esc(c.body)}</div>
        </div>
      `;
    })
    .join("");

  host.querySelectorAll(".map-alert-close").forEach((btn) => {
    btn.onclick = () => {
      state.dismissedAlertIds.add(btn.dataset.alertId);
      renderMapFloatingAlerts();
    };
  });
}

function getOsmTile(z, x, y) {
  const key = `${z}/${x}/${y}`;
  const existing = state.osmTiles.get(key);
  if (existing) return existing;
  const img = new Image();
  img.crossOrigin = "anonymous";
  const record = { img, loaded: false };
  img.onload = () => {
    record.loaded = true;
    if (state.view === "map") renderMapCanvas();
  };
  img.onerror = () => {
    record.loaded = false;
  };
  img.src = `https://tile.openstreetmap.org/${z}/${x}/${y}.png`;
  state.osmTiles.set(key, record);
  return record;
}

function latLngToWorld(lat, lng, zoom) {
  const siny = Math.min(Math.max(Math.sin((lat * Math.PI) / 180), -0.9999), 0.9999);
  const scale = 256 * (1 << zoom);
  return {
    wx: ((lng + 180) / 360) * scale,
    wy: (0.5 - Math.log((1 + siny) / (1 - siny)) / (4 * Math.PI)) * scale,
  };
}

function renderGoogleMapsIfAvailable(routeA, incidents, loc) {
  const stage = document.getElementById("gmap-live-stage");
  const canvas = document.getElementById("daegu-map-canvas");
  if (!stage || !canvas) return false;
  if (!state.googleMapsKey) {
    stage.classList.add("hidden");
    canvas.classList.remove("hidden");
    return false;
  }

  stage.classList.remove("hidden");
  canvas.classList.add("hidden");

  if (!window.google?.maps) {
    if (!state.googleMapsLoaded) {
      state.googleMapsLoaded = true;
      window.__daeguInitGmap = () => renderGoogleMapsIfAvailable(routeA, incidents, loc);
      const s = document.createElement("script");
      s.src = `https://maps.googleapis.com/maps/api/js?key=${encodeURIComponent(state.googleMapsKey)}&language=ko&callback=__daeguInitGmap`;
      s.async = true;
      document.head.appendChild(s);
    }
    return true;
  }

  const centerPt = loc || routeA?.waypoints?.[0] || { lat: 35.8714, lng: 128.6014 };
  if (!state.googleMapObj) {
    state.googleMapObj = new google.maps.Map(stage, {
      center: { lat: centerPt.lat, lng: centerPt.lng },
      zoom: 13,
      mapTypeControl: false,
      streetViewControl: false,
    });
    const trafficLayer = new google.maps.TrafficLayer();
    trafficLayer.setMap(state.googleMapObj);
  } else {
    state.googleMapObj.panTo({ lat: centerPt.lat, lng: centerPt.lng });
  }

  if (state.googleRoutePoly) state.googleRoutePoly.setMap(null);
  const path = (routeA?.waypoints ?? []).map((p) => ({ lat: p.lat, lng: p.lng }));
  if (path.length >= 2) {
    state.googleRoutePoly = new google.maps.Polyline({
      path,
      strokeColor: "#00c2d1",
      strokeWeight: 5,
      map: state.googleMapObj,
    });
  }

  state.googleIncidentMarkers.forEach((m) => m.setMap(null));
  state.googleIncidentMarkers = (incidents ?? [])
    .filter((inc) => inc.lat != null && inc.lng != null)
    .slice(0, 12)
    .map((inc) => new google.maps.Marker({
      position: { lat: inc.lat, lng: inc.lng },
      title: inc.locationText || inc.title,
      map: state.googleMapObj,
    }));

  if (!state.googleUserMarker) {
    state.googleUserMarker = new google.maps.Marker({
      position: { lat: centerPt.lat, lng: centerPt.lng },
      map: state.googleMapObj,
      icon: {
        path: google.maps.SymbolPath.CIRCLE,
        scale: 10,
        fillColor: "#00f0ff",
        fillOpacity: 1,
        strokeColor: "#ffffff",
        strokeWeight: 3,
      },
      title: "내 실시간 위치",
    });
  } else {
    state.googleUserMarker.setPosition({ lat: centerPt.lat, lng: centerPt.lng });
  }
  return true;
}

function ensureMapBeaconAnimation() {
  if (state.mapAnimId != null || state.view !== "map") return;
  const tick = () => {
    if (state.view !== "map") {
      state.mapAnimId = null;
      return;
    }
    if (!state.googleMapsKey) {
      renderMapCanvas();
    }
    state.mapAnimId = requestAnimationFrame(tick);
  };
  state.mapAnimId = requestAnimationFrame(tick);
}

function renderMapCanvas() {
  renderLiveDriveHud();
  renderMapFloatingAlerts();

  const d = state.dashboard;
  const preset = currentPreset();
  const useNavPolyline = state.direction === "NAV" && state.navResult?.fastest?.waypoints?.length >= 2;
  const routeA = useNavPolyline ? state.navResult.fastest : (d?.routeA ?? preset.routeA);
  const routeB = useNavPolyline ? (state.navResult.alternative ?? null) : (d?.routeB ?? preset.routeB);
  const loc = state.userLocation || routeA?.waypoints?.[0] || { lat: 35.859, lng: 128.626, simulated: true };

  if (renderGoogleMapsIfAvailable(routeA, d?.incidents ?? [], loc)) {
    return;
  }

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

  // OpenStreetMap 도로 지도 타일 렌더링 (실시간 중심 추적)
  const zoom = 13;
  const centerWorld = latLngToWorld(loc.lat, loc.lng, zoom);
  const topLeftX = centerWorld.wx - w / 2;
  const topLeftY = centerWorld.wy - h / 2;
  const minTx = Math.floor(topLeftX / 256);
  const maxTx = Math.floor((topLeftX + w) / 256);
  const minTy = Math.floor(topLeftY / 256);
  const maxTy = Math.floor((topLeftY + h) / 256);

  ctx.save();
  ctx.filter = "brightness(0.76) contrast(1.12) saturate(0.85)";
  for (let tx = minTx; tx <= maxTx; tx++) {
    for (let ty = minTy; ty <= maxTy; ty++) {
      const tile = getOsmTile(zoom, tx, ty);
      if (tile.loaded) {
        ctx.drawImage(tile.img, tx * 256 - topLeftX, ty * 256 - topLeftY, 256, 256);
      }
    }
  }
  ctx.restore();

  const project = (lat, lng) => {
    const pt = latLngToWorld(lat, lng, zoom);
    return { x: pt.wx - topLeftX, y: pt.wy - topLeftY };
  };

  const drawRoute = (route, color, active) => {
    const pts = route?.waypoints ?? [];
    if (pts.length < 2) return;
    ctx.save();
    ctx.strokeStyle = color;
    ctx.lineWidth = active ? 6 : 3;
    ctx.setLineDash(active ? [] : [8, 6]);
    ctx.beginPath();
    pts.forEach((pt, idx) => {
      const p = project(pt.lat, pt.lng);
      if (idx === 0) ctx.moveTo(p.x, p.y);
      else ctx.lineTo(p.x, p.y);
    });
    ctx.stroke();

    pts.forEach((pt, idx) => {
      if (pts.length > 10 && idx !== 0 && idx !== pts.length - 1 && !pt.name) return;
      const p = project(pt.lat, pt.lng);
      ctx.fillStyle = color;
      ctx.fillRect(p.x - 4, p.y - 4, 8, 8);
      if (pt.name) {
        ctx.font = "bold 12px sans-serif";
        ctx.fillStyle = "#ffffff";
        ctx.fillText(pt.name, p.x + 8, p.y - 6);
      }
    });
    ctx.restore();
  };

  const meta = gradeMeta(d?.grade ?? "NORMAL");
  drawRoute(routeB, state.mapRoute === "ALT_B" ? "#00c2d1" : "#2d5a63", state.mapRoute === "ALT_B");
  drawRoute(routeA, state.mapRoute === "PRIMARY_A" ? meta.colorVar : "#3a4352", state.mapRoute === "PRIMARY_A");

  const matchedSet = new Set(d?.matchedIncidentIds ?? []);
  for (const inc of d?.incidents ?? []) {
    if (inc.lat == null || inc.lng == null) continue;
    const p = project(inc.lat, inc.lng);
    const isHit = matchedSet.has(inc.incidentId);
    ctx.strokeStyle = isHit ? "#e10600" : "#ff9800";
    ctx.lineWidth = 2;
    ctx.strokeRect(p.x - 10, p.y - 10, 20, 20);
    ctx.fillStyle = isHit ? "#e10600" : "#ff9800";
    ctx.fillRect(p.x - 4, p.y - 4, 8, 8);
    ctx.font = "bold 12px sans-serif";
    ctx.fillText(inc.locationText || inc.title, p.x + 14, p.y + 4);
  }

  // 밝게 빛나는 점멸 내 위치 표시 (smooth pulse halo)
  const me = project(loc.lat, loc.lng);
  const pulse = (Math.sin(Date.now() / 280) + 1) / 2; // 0..1
  const outerR = 14 + pulse * 18;
  ctx.save();
  const grad = ctx.createRadialGradient(me.x, me.y, 4, me.x, me.y, outerR + 10);
  grad.addColorStop(0, "rgba(0, 245, 255, 0.95)");
  grad.addColorStop(0.5, `rgba(0, 220, 255, ${(0.45 + pulse * 0.35).toFixed(2)})`);
  grad.addColorStop(1, "rgba(0, 194, 209, 0)");
  ctx.fillStyle = grad;
  ctx.beginPath();
  ctx.arc(me.x, me.y, outerR + 10, 0, Math.PI * 2);
  ctx.fill();

  ctx.fillStyle = "#ffffff";
  ctx.beginPath();
  ctx.arc(me.x, me.y, 8, 0, Math.PI * 2);
  ctx.fill();
  ctx.strokeStyle = "#00f0ff";
  ctx.lineWidth = 3;
  ctx.stroke();

  ctx.font = "bold 13px sans-serif";
  ctx.fillStyle = "#00f5ff";
  const spdLabel = state.userLocation?.speedKmh != null ? ` (${state.userLocation.speedKmh}km/h)` : "";
  ctx.fillText(`${state.userLocation ? "내 위치" : "출발 위치"}${spdLabel}`, me.x + 16, me.y - 10);
  ctx.restore();

  document.getElementById("map-legend").innerHTML = `
    <span>운행 경로: <strong>${esc(routeA?.displayArea || (state.mapRoute === "PRIMARY_A" ? "주 경로(A)" : "우회(B)"))}</strong></span>
    <span>점멸 발광 원: 내 위치 · 적색 사각: 도로 돌발 이벤트 · 우측 상단 카드: 실시간 알람</span>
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
        현재 키 상태 → 소통키: <strong class="${k.hasTrafficKey ? "cyan-text" : "danger-text"}">${k.hasTrafficKey ? "연결됨" : "미설정"}</strong> |
        돌발키: <strong class="${k.hasIncidentKey ? "cyan-text" : "danger-text"}">${k.hasIncidentKey ? "연결됨" : "미설정"}</strong> |
        ITS키: <strong class="${k.hasItsKey ? "cyan-text" : "muted-text"}">${k.hasItsKey ? "연결됨" : "미설정"}</strong> |
        구글지도: <strong class="${k.hasGoogleMapsKey ? "cyan-text" : "amber-text"}">${k.hasGoogleMapsKey ? "연결됨" : "미설정(ITS폴백)"}</strong> |
        카카오모빌리티: <strong class="${k.hasKakaoRestKey ? "cyan-text" : "muted-text"}">${k.hasKakaoRestKey ? "연결됨" : "미설정"}</strong>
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

  document.getElementById("btn-nav-register").onclick = async () => {
    const reg = await apiJson("/route/register", {
      method: "POST",
      body: JSON.stringify({ ...r, watchMode: "IMMEDIATE" }),
    });
    state.direction = "NAV";
    state.activeProfileId = reg.profileId;
    startLocationWatch(false);
    await refreshAll();
    await drainDesktopNotifications();
    switchView("map");
    showToast("[OK] 실시간 운행 시작", `${r.origin.label} → ${r.destination.label} (${f.estimatedMin}분) 지도·위치·알림 동시 감시 중`);
  };
}

function startLocationWatch(silent = false) {
  if (!navigator.geolocation) {
    if (!silent) showToast("[!] 위치 센서 없음", "이 환경에서는 GPS 위치 센서를 사용할 수 없습니다.", "WARNING");
    return;
  }
  if (state.geoWatchId != null) return;
  state.geoWatchId = navigator.geolocation.watchPosition(
    (pos) => {
      const sp = pos.coords.speed;
      state.userLocation = {
        lat: pos.coords.latitude,
        lng: pos.coords.longitude,
        accuracy: Math.round(pos.coords.accuracy || 0),
        speedKmh: sp != null && sp >= 0 ? Math.round(sp * 3.6) : null,
        updatedAt: new Date().toISOString(),
      };
      const orig = document.getElementById("nav-origin");
      if (orig && (orig.value === "범어동" || orig.value === "내 위치" || orig.dataset.autoGps === "1")) {
        orig.value = `${state.userLocation.lat.toFixed(4)},${state.userLocation.lng.toFixed(4)}`;
        orig.dataset.autoGps = "1";
      }
      renderLiveDriveHud();
      if (state.view === "map") renderMapCanvas();
    },
    (err) => {
      if (!silent) showToast("[!] 위치 권한 확인", err.message || "위치 권한을 허용하면 지도에 내 위치가 표시됩니다.", "WARNING");
    },
    { enableHighAccuracy: true, maximumAge: 5000, timeout: 10000 }
  );
  renderLiveDriveHud();
}

function stopLocationWatch() {
  if (state.geoWatchId != null && navigator.geolocation) {
    navigator.geolocation.clearWatch(state.geoWatchId);
  }
  state.geoWatchId = null;
  renderLiveDriveHud();
}

function stopDrivingPoll() {
  if (state.drivingPollTimer) {
    clearInterval(state.drivingPollTimer);
    state.drivingPollTimer = null;
  }
}

function startDrivingPoll() {
  stopDrivingPoll();
  state.drivingPollTimer = setInterval(async () => {
    try {
      await apiJson("/collect/live", { method: "POST" });
    } catch {}
    await refreshAll();
    await drainDesktopNotifications();
  }, 30_000);
}

async function startImmediateDrive(destOverride = null) {
  const originInput = document.getElementById("nav-origin");
  const destInput = document.getElementById("nav-dest");
  const startBtn = document.getElementById("btn-nav-start");
  if (destOverride && destInput) destInput.value = destOverride;
  const originText = originInput?.value.trim() || "범어동";
  const destinationText = destInput?.value.trim() || "북구";

  if (startBtn) {
    startBtn.disabled = true;
    startBtn.textContent = "도로·이벤트 로딩 중...";
  }
  try {
    state.dismissedAlertIds.clear();
    const mapsCfg = await apiJson("/config/maps-client").catch(() => ({ googleMapsApiKey: "" }));
    state.googleMapsKey = mapsCfg.googleMapsApiKey || "";

    const started = await apiJson("/navigation/start", {
      method: "POST",
      body: JSON.stringify({
        originText,
        destinationText,
        originLat: state.userLocation?.lat ?? null,
        originLng: state.userLocation?.lng ?? null,
        watchMode: "IMMEDIATE",
      }),
    });
    state.navResult = started.search;
    state.dashboard = started.dashboard;
    state.direction = "NAV";
    state.activeProfileId = started.profileId;
    startLocationWatch(true);
    startDrivingPoll();
    await refreshAll();
    await drainDesktopNotifications();
    switchView("map");
    showToast("[OK] 운행 모드 전환 완료", `${started.search.destination.label} · 예상 ${started.search.fastest.estimatedMin}분 (지도·위치·우측 상단 이벤트 알람 활성)`);
  } catch (err) {
    showToast("[!] 바로 운행 실패", err.message, "WARNING");
  } finally {
    if (startBtn) {
      startBtn.disabled = false;
      startBtn.textContent = state.navMode === "SCHEDULED" ? "경로 미리보기" : "바로 운행 시작";
    }
  }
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

async function stopImmediateDrive() {
  stopDrivingPoll();
  await apiJson("/navigation/stop", { method: "POST", body: JSON.stringify({ profileId: state.activeProfileId }) });
  stopLocationWatch();
  await refreshAll();
  showToast("[OK] 운행 감시 종료", "실시간 주행 알림이 종료되었습니다.");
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
  document.getElementById("btn-use-gps").onclick = () => startLocationWatch(false);
  document.getElementById("btn-gps-toggle").onclick = () => {
    if (state.geoWatchId != null) stopLocationWatch();
    else startLocationWatch(false);
  };
  document.getElementById("btn-stop-drive").onclick = () => stopImmediateDrive();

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

  if ("Notification" in window && Notification.permission === "default") {
    Notification.requestPermission().catch(() => {});
  }

  const presetRes = await apiJson("/presets");
  state.presets = presetRes.presets ?? [];
  // 앱 실행 시 당일 구글 캘린더 자동 동기화 시도 (미설정 시 조용히 기본 경로 유지)
  try { await apiJson("/calendar/sync", { method: "POST", body: "{}" }); } catch {}
  await refreshAll();

  setTimeout(() => {
    const splash = document.getElementById("splash-screen");
    splash.classList.add("fade-out");
    setTimeout(() => splash.remove(), 260);
  }, 1100);

  setInterval(drainDesktopNotifications, 4000);
  setInterval(() => {
    apiJson("/calendar/sync", { method: "POST", body: "{}" }).then(() => refreshAll()).catch(() => {});
  }, 15 * 60 * 1000);
}

boot();
