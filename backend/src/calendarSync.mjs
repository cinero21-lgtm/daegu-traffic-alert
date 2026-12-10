import { formatMinToHm, parseHmToMin } from "./engine.mjs";
import { haversineMeters } from "./geo.mjs";

/**
 * 대구 주요 행정구·동·핵심 거점 좌표 사전 (상세 주소 없이 구/동/주요지점만 매칭)
 */
export const DAEGU_ZONES = Object.freeze([
  { id: "suseong_beomeo", label: "수성구(범어동)", lat: 35.8590, lng: 128.6260, keywords: ["범어", "수성구", "만촌", "수성구청", "범어네거리", "범어역"] },
  { id: "suseong_siji", label: "수성구(시지·고산)", lat: 35.8400, lng: 128.7080, keywords: ["시지", "신매", "고산", "사월", "대공원"] },
  { id: "buk_sangyeok", label: "대구 북구(산격·침산)", lat: 35.9080, lng: 128.5830, keywords: ["북구", "산격", "침산", "복현", "경대", "경북대", "엑스코", "유통단지", "북구청"] },
  { id: "buk_chilgok", label: "대구 북구(칠곡)", lat: 35.9320, lng: 128.5540, keywords: ["칠곡", "태전", "구암", "학정", "칠곡경대"] },
  { id: "dong_dongdaegu", label: "동구(동대구)", lat: 35.8778, lng: 128.6285, keywords: ["동대구", "신천역", "파티마", "동구", "아양"] },
  { id: "dong_innovation", label: "동구(혁신도시)", lat: 35.8780, lng: 128.7290, keywords: ["혁신도시", "신서", "각산", "반야월", "안심"] },
  { id: "jung_banwoldang", label: "중구(반월당)", lat: 35.8647, lng: 128.5933, keywords: ["중구", "반월당", "동성로", "중앙로", "대구역", "시청", "국채보상"] },
  { id: "dalseo_seongseo", label: "달서구(성서)", lat: 35.8515, lng: 128.5120, keywords: ["달서구", "성서", "이곡", "계명대", "용산", "성서공단"] },
  { id: "dalseo_sangin", label: "달서구(상인·월배)", lat: 35.8190, lng: 128.5380, keywords: ["상인", "월배", "진천", "대곡", "두류"] },
  { id: "seo_seodaegu", label: "서구(서대구)", lat: 35.8810, lng: 128.5450, keywords: ["서구", "서대구", "비산", "평리", "내당"] },
  { id: "nam_apsan", label: "남구(대명·앞산)", lat: 35.8390, lng: 128.5840, keywords: ["남구", "앞산", "대명", "봉덕", "영대병원"] },
  { id: "dalseong_tech", label: "달성군(테크노·다사)", lat: 35.7020, lng: 128.4580, keywords: ["달성군", "테크노폴리스", "현풍", "다사", "화원", "옥포"] },
]);

/** Asia/Seoul(KST) 기준 오늘 날짜 'YYYY-MM-DD'를 반환한다. */
export function getKstDateString(nowIso = new Date().toISOString()) {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Seoul",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(new Date(nowIso));
  const map = Object.fromEntries(parts.map((p) => [p.type, p.value]));
  return `${map.year}-${map.month}-${map.day}`;
}

function toKstDateAndHm(isoOrRaw) {
  if (!isoOrRaw) return null;
  const str = String(isoOrRaw).trim();
  if (/^\d{4}-\d{2}-\d{2}$/.test(str)) {
    return { date: str, hm: null, isAllDay: true };
  }
  const d = new Date(str);
  if (Number.isNaN(d.getTime())) return null;
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Seoul",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).formatToParts(d);
  const map = Object.fromEntries(parts.map((p) => [p.type, p.value]));
  const hour = map.hour === "24" ? "00" : map.hour;
  return {
    date: `${map.year}-${map.month}-${map.day}`,
    hm: `${hour}:${map.minute}`,
    isAllDay: false,
  };
}

function unescapeIcsText(val) {
  return String(val ?? "")
    .replace(/\\n/gi, " ")
    .replace(/\\,/g, ",")
    .replace(/\\;/g, ";")
    .replace(/\\\\/g, "\\")
    .trim();
}

function parseIcsDateValue(keyPart, valuePart) {
  const raw = String(valuePart ?? "").trim();
  if (/^\d{8}$/.test(raw)) {
    return { date: `${raw.slice(0, 4)}-${raw.slice(4, 6)}-${raw.slice(6, 8)}` };
  }
  const m = raw.match(/^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})(Z?)$/);
  if (!m) return null;
  const isoBase = `${m[1]}-${m[2]}-${m[3]}T${m[4]}:${m[5]}:${m[6]}`;
  if (m[7] === "Z") return { dateTime: `${isoBase}Z` };
  if (keyPart.includes("Asia/Seoul") || !keyPart.includes("TZID=")) {
    return { dateTime: `${isoBase}+09:00` };
  }
  return { dateTime: `${isoBase}+09:00` };
}

/**
 * RFC 5545 ICS 텍스트에서 당일(targetDate) 일정 목록을 정규화 추출한다.
 */
export function parseIcsEvents(icsText, targetDate = getKstDateString()) {
  if (!icsText || typeof icsText !== "string") return [];
  const unfolded = icsText.replace(/\r?\n[ \t]/g, "");
  const lines = unfolded.split(/\r?\n/);

  const events = [];
  let cur = null;

  for (const line of lines) {
    if (line === "BEGIN:VEVENT") {
      cur = { id: "", summary: "", location: "", description: "", start: null, end: null, status: "confirmed" };
      continue;
    }
    if (line === "END:VEVENT") {
      if (cur && cur.start && cur.status !== "CANCELLED") {
        const startInfo = toKstDateAndHm(cur.start.dateTime ?? cur.start.date);
        const endInfo = cur.end ? toKstDateAndHm(cur.end.dateTime ?? cur.end.date) : null;
        if (startInfo) {
          const isSingleDay = startInfo.date === targetDate;
          const spansToday =
            startInfo.isAllDay &&
            endInfo &&
            startInfo.date <= targetDate &&
            targetDate < endInfo.date;
          if (isSingleDay || spansToday) {
            events.push(cur);
          }
        }
      }
      cur = null;
      continue;
    }
    if (!cur) continue;

    const colonIdx = line.indexOf(":");
    if (colonIdx <= 0) continue;
    const keyPart = line.slice(0, colonIdx);
    const keyName = keyPart.split(";")[0].toUpperCase();
    const val = line.slice(colonIdx + 1);

    if (keyName === "UID") cur.id = val.trim();
    else if (keyName === "SUMMARY") cur.summary = unescapeIcsText(val);
    else if (keyName === "LOCATION") cur.location = unescapeIcsText(val);
    else if (keyName === "DESCRIPTION") cur.description = unescapeIcsText(val);
    else if (keyName === "STATUS") cur.status = val.trim().toUpperCase();
    else if (keyName === "DTSTART") cur.start = parseIcsDateValue(keyPart, val);
    else if (keyName === "DTEND") cur.end = parseIcsDateValue(keyPart, val);
  }

  return events;
}

/**
 * Google Calendar JSON 이벤트 배열을 당일(targetDate) 기준으로 필터링한다.
 */
export function filterTodayGcalEvents(events, targetDate = getKstDateString()) {
  if (!Array.isArray(events)) return [];
  return events.filter((ev) => {
    if (!ev || ev.status === "cancelled") return false;
    const startRaw = ev.start?.dateTime ?? ev.start?.date;
    const startInfo = toKstDateAndHm(startRaw);
    if (!startInfo) return false;
    if (startInfo.date === targetDate) return true;
    const endRaw = ev.end?.dateTime ?? ev.end?.date;
    const endInfo = toKstDateAndHm(endRaw);
    return Boolean(startInfo.isAllDay && endInfo && startInfo.date <= targetDate && targetDate < endInfo.date);
  });
}

const BROAD_DISTRICT_KEYWORDS = new Set(["수성구", "북구", "동구", "달서구", "중구", "서구", "남구", "달성군"]);

function findZoneInText(text) {
  if (!text) return null;
  let bestZone = null;
  let bestScore = -1;

  for (const zone of DAEGU_ZONES) {
    for (const kw of zone.keywords) {
      if (!text.includes(kw)) continue;
      const score = (BROAD_DISTRICT_KEYWORDS.has(kw) ? 10 : 100) + kw.length;
      if (score > bestScore) {
        bestScore = score;
        bestZone = zone;
      }
    }
  }
  return bestZone;
}

/**
 * 단일 캘린더 일정에서 대구 출발지·도착지·출발 권장 시각을 추출해 자동 운행 프로필을 생성한다.
 * 대구 지역 지명이나 '->'/'→' 경로 패턴이 없으면 null을 반환한다.
 */
export function extractCommuteFromEvent(ev, targetDate = getKstDateString()) {
  const summary = String(ev?.summary ?? "").trim();
  const location = String(ev?.location ?? "").trim();
  const description = String(ev?.description ?? "").trim();
  const startRaw = ev?.start?.dateTime ?? ev?.start?.date;
  const startInfo = toKstDateAndHm(startRaw);
  if (!startInfo) return null;

  let origin = null;
  let dest = null;

  // 1) "출발 -> 도착" 또는 "출발 → 도착" 명시 패턴 우선 인식
  const arrowMatch = `${summary} ${location} ${description}`.match(/([^\n,]+?)\s*(?:->|→|에서)\s*([^\n,]+)/);
  if (arrowMatch) {
    origin = findZoneInText(arrowMatch[1]);
    dest = findZoneInText(arrowMatch[2]);
  }

  // 2) 장소(location)나 제목(summary)에서 목적지 추출
  if (!dest) dest = findZoneInText(location) || findZoneInText(summary) || findZoneInText(description);
  if (!dest) return null;

  // 3) 출발지가 비어 있으면 시간대 기본 거점(오전=범어동, 오후=북구) 적용
  const arrivalHm = startInfo.hm ?? "09:00";
  const arrivalMin = parseHmToMin(arrivalHm);
  if (!origin) {
    const defaultOriginId = arrivalMin < 13 * 60 ? "suseong_beomeo" : "buk_sangyeok";
    origin = DAEGU_ZONES.find((z) => z.id === defaultOriginId) ?? DAEGU_ZONES[0];
    if (origin.id === dest.id) {
      const altId = origin.id === "suseong_beomeo" ? "buk_sangyeok" : "suseong_beomeo";
      origin = DAEGU_ZONES.find((z) => z.id === altId) ?? origin;
    }
  }

  const distKm = haversineMeters(origin.lat, origin.lng, dest.lat, dest.lng) / 1000;
  const baselineDurationMin = Math.max(15, Math.min(65, Math.round(distKm * 2.8 + 10)));
  const departureTime = formatMinToHm(arrivalMin - baselineDurationMin - 5);

  const midLat = Number(((origin.lat + dest.lat) / 2).toFixed(4));
  const midLng = Number(((origin.lng + dest.lng) / 2).toFixed(4));
  const safeId = String(ev.id || `${summary}_${arrivalHm}`).replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 32);

  return {
    profileId: `p_cal_${targetDate}_${safeId}`,
    source: "google_calendar",
    isAutoRegistered: true,
    calendarEventId: ev.id ?? safeId,
    eventSummary: summary || "캘린더 이동 일정",
    eventLocation: location || dest.label,
    eventStartHm: arrivalHm,
    isAllDay: startInfo.isAllDay,
    label: `[일정] ${summary || dest.label}`,
    displayArea: `${origin.label} → ${dest.label}`,
    departureTime,
    targetArrivalTime: arrivalHm,
    baselineDurationMin,
    alertThresholdMin: 5,
    bufferMin: 5,
    activeDays: [1, 2, 3, 4, 5, 6, 7],
    routeA: {
      routeId: `cal_${safeId}_a`,
      type: "PRIMARY_A",
      displayArea: `${origin.label} → ${dest.label} 직통`,
      waypoints: [
        { name: origin.label, lat: origin.lat, lng: origin.lng },
        { name: "중간 경로", lat: midLat, lng: midLng },
        { name: dest.label, lat: dest.lat, lng: dest.lng },
      ],
      linkIds: [`CAL_${origin.id}`, `CAL_${dest.id}`],
    },
    routeB: null,
  };
}

/**
 * 캘린더 이벤트 목록에서 당일 자동 운행 경로 목록과 일정 요약을 생성한다.
 */
export function buildDailyCalendarPlan(events, targetDate = getKstDateString()) {
  const todayEvents = filterTodayGcalEvents(events, targetDate);
  const autoRoutes = [];
  const simplifiedEvents = [];

  for (const ev of todayEvents) {
    const startInfo = toKstDateAndHm(ev.start?.dateTime ?? ev.start?.date);
    simplifiedEvents.push({
      id: ev.id ?? "",
      summary: ev.summary ?? "(제목 없음)",
      location: ev.location ?? "",
      startHm: startInfo?.hm ?? "종일",
      isAllDay: Boolean(startInfo?.isAllDay),
    });

    const extracted = extractCommuteFromEvent(ev, targetDate);
    if (extracted) autoRoutes.push(extracted);
  }

  return {
    date: targetDate,
    eventCount: simplifiedEvents.length,
    events: simplifiedEvents,
    autoRoutes,
  };
}
