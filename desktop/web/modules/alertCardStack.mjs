function escHtml(v) {
  return String(v ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function formatHm(isoOrRaw) {
  if (!isoOrRaw) return new Date().toTimeString().slice(0, 5);
  const s = String(isoOrRaw);
  const match = s.match(/T(\d{2}:\d{2})/) || s.match(/(\d{2}:\d{2})/);
  return match ? match[1] : s.slice(0, 16);
}

/**
 * 우측 상단 실시간 알림 카드 스택 컨트롤러.
 * - 동시 최대 3개 카드 제한 (초과 시 가장 오래된 카드 자동 제거)
 * - 8초 후 자동 닫힘 (마우스 호버 또는 터치 중 타이머 일시 정지)
 * - 우측 슬라이드 인 / 페이드 아웃 애니메이션 및 카드 클릭 시 지도 포커스
 */
export function createAlertCardStack({
  containerId = "map-floating-alerts",
  maxCards = 3,
  autoDismissMs = 8000,
  onFocusEvent = () => {},
  doc = typeof document !== "undefined" ? document : null,
} = {}) {
  const entries = []; // { card, timerId, remainingMs, startedAt, paused, exiting }

  function render() {
    if (!doc) return;
    const host = doc.getElementById(containerId);
    if (!host) return;
    host.innerHTML = entries
      .map((entry) => {
        const c = entry.card;
        const sevCls =
          c.severity === "danger"
            ? "sev-danger"
            : c.severity === "orange"
              ? "sev-orange"
              : "sev-caution";
        const exitCls = entry.exiting ? "card-exit" : "card-enter";
        const distLabel = c.distanceKm != null ? `${c.distanceKm}km` : "구간 내";
        const clickable = c.lat != null && c.lng != null ? "clickable" : "";
        return `
          <article class="map-alert-card ${sevCls} ${exitCls} ${clickable}" data-card-id="${escHtml(c.id)}">
            <div class="map-alert-head">
              <span class="sev-badge ${sevCls}">${escHtml(c.badge)}</span>
              <span class="mono-label muted-text">${escHtml(formatHm(c.occurredAt))} · ${escHtml(distLabel)}</span>
              <button type="button" class="map-alert-close" data-close-id="${escHtml(c.id)}" aria-label="알림 닫기">✕</button>
            </div>
            <div class="map-alert-road">${escHtml(c.roadName)}</div>
            <div class="map-alert-summary">${escHtml(c.summary)}</div>
          </article>
        `;
      })
      .join("");

    host.querySelectorAll(".map-alert-card").forEach((el) => {
      const id = el.dataset.cardId;
      el.onmouseenter = () => pauseCard(id);
      el.onmouseleave = () => resumeCard(id);
      el.ontouchstart = () => pauseCard(id);
      el.ontouchend = () => resumeCard(id);
      el.onclick = (e) => {
        if (e.target?.closest?.(".map-alert-close")) return;
        const found = entries.find((item) => item.card.id === id);
        if (found?.card && found.card.lat != null && found.card.lng != null) {
          onFocusEvent(found.card);
        }
      };
    });

    host.querySelectorAll(".map-alert-close").forEach((btn) => {
      btn.onclick = (e) => {
        e.stopPropagation();
        dismiss(btn.dataset.closeId);
      };
    });
  }

  function scheduleTimer(entry) {
    clearTimeout(entry.timerId);
    if (entry.paused || entry.exiting) return;
    entry.startedAt = Date.now();
    entry.timerId = setTimeout(() => dismiss(entry.card.id), Math.max(200, entry.remainingMs));
  }

  function pauseCard(id) {
    const entry = entries.find((e) => e.card.id === id);
    if (!entry || entry.paused || entry.exiting) return;
    clearTimeout(entry.timerId);
    entry.timerId = null;
    entry.remainingMs = Math.max(200, entry.remainingMs - (Date.now() - entry.startedAt));
    entry.paused = true;
  }

  function resumeCard(id) {
    const entry = entries.find((e) => e.card.id === id);
    if (!entry || !entry.paused || entry.exiting) return;
    entry.paused = false;
    scheduleTimer(entry);
  }

  function removeImmediate(id) {
    const idx = entries.findIndex((e) => e.card.id === id);
    if (idx === -1) return;
    clearTimeout(entries[idx].timerId);
    entries.splice(idx, 1);
    render();
  }

  function dismiss(id) {
    const entry = entries.find((e) => e.card.id === id);
    if (!entry || entry.exiting) return;
    clearTimeout(entry.timerId);
    entry.exiting = true;
    render();
    entry.timerId = setTimeout(() => removeImmediate(id), doc ? 240 : 10);
  }

  function push(card) {
    if (!card?.id) return;
    if (entries.some((e) => e.card.id === card.id && !e.exiting)) return;

    while (entries.length >= maxCards) {
      const oldest = entries.shift();
      if (oldest) clearTimeout(oldest.timerId);
    }

    const entry = {
      card,
      timerId: null,
      remainingMs: autoDismissMs,
      startedAt: Date.now(),
      paused: false,
      exiting: false,
    };
    entries.push(entry);
    scheduleTimer(entry);
    render();
  }

  function pushMany(cards) {
    for (const c of cards ?? []) push(c);
  }

  function destroy() {
    for (const entry of entries) clearTimeout(entry.timerId);
    entries.length = 0;
    if (doc) {
      const host = doc.getElementById(containerId);
      if (host) host.innerHTML = "";
    }
  }

  return {
    push,
    pushMany,
    dismiss,
    pauseCard,
    resumeCard,
    destroy,
    getCards: () => entries.map((e) => e.card),
  };
}
