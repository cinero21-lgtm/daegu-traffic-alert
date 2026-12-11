import { DAEGU_ZONES } from "./calendarSync.mjs";
import { formatMinToHm, parseHmToMin } from "./engine.mjs";
import { isIncidentOnRoute } from "./geo.mjs";
import { queryGoogleDirectionsRoute } from "./googleMapsRouter.mjs";

/**
 * 대구 주요 목적지·교차로 앵커(실측 ITS nodeId + 좌표 + 도로명 힌트)
 */
export const DAEGU_DESTINATIONS = Object.freeze([
  {
    id: "suseong_beomeo",
    label: "수성구(범어동·범어네거리)",
    lat: 35.8590,
    lng: 128.6260,
    keywords: ["범어", "수성구", "범어네거리", "수성구청", "만촌", "범어역"],
    nodeIds: ["1500000100", "1550011700"],
    roadHints: ["달구벌대로", "범어"],
  },
  {
    id: "dong_dongdaegu",
    label: "동구(동대구역)",
    lat: 35.8778,
    lng: 128.6285,
    keywords: ["동대구역", "동대구", "신세계", "신암", "동구", "파티마"],
    nodeIds: ["1510011600", "1500005900", "1510016000"],
    roadHints: ["동대구로", "신암로"],
  },
  {
    id: "buk_exco",
    label: "북구(엑스코·유통단지)",
    lat: 35.9070,
    lng: 128.6120,
    keywords: ["엑스코", "exco", "유통단지", "검단", "산격동"],
    nodeIds: ["1540020901", "1540003500", "1540000700"],
    roadHints: ["유통단지로", "호국로", "엑스코로"],
  },
  {
    id: "buk_knu_bokhyeon",
    label: "북구(경북대·복현오거리)",
    lat: 35.8940,
    lng: 128.6100,
    keywords: ["경북대", "경대", "복현", "복현오거리", "대현"],
    nodeIds: ["1540011900", "1540000701", "1510012000"],
    roadHints: ["대학로", "복현로", "경대로"],
  },
  {
    id: "buk_sangyeok",
    label: "대구 북구(침산·산격·북구청)",
    lat: 35.9080,
    lng: 128.5830,
    keywords: ["북구", "침산", "산격", "북구청", "노원", "원대"],
    nodeIds: ["1500006900", "1540013700", "1540000200", "1540014300"],
    roadHints: ["침산로", "산격로", "노원로", "신천대로"],
  },
  {
    id: "buk_chilgok",
    label: "북구(칠곡·태전·구암)",
    lat: 35.9320,
    lng: 128.5540,
    keywords: ["칠곡", "태전", "구암", "학정", "칠곡경대", "칠곡운암"],
    nodeIds: ["1540001200", "1540025700", "1540022200"],
    roadHints: ["칠곡중앙대로", "구암로", "학정로"],
  },
  {
    id: "dalseo_seongseo",
    label: "달서구(성서·계명대·성서공단)",
    lat: 35.8515,
    lng: 128.5120,
    keywords: ["성서", "성서공단", "달서구", "계명대", "이곡", "용산", "성서ic"],
    nodeIds: ["1560008600", "1560010700", "1560021500", "1560001400"],
    roadHints: ["성서공단로", "성서로", "계대동문로"],
  },
  {
    id: "jung_banwoldang",
    label: "중구(반월당·동성로·시청)",
    lat: 35.8647,
    lng: 128.5933,
    keywords: ["반월당", "중구", "동성로", "중앙로", "대구역", "시청", "경대병원"],
    nodeIds: ["1500001800", "1500003800", "1500000100"],
    roadHints: ["중앙대로", "국채보상로", "달구벌대로"],
  },
  {
    id: "dong_innovation",
    label: "동구(혁신도시·안심)",
    lat: 35.8780,
    lng: 128.7290,
    keywords: ["혁신도시", "신서", "안심", "각산", "반야월", "첨복"],
    nodeIds: ["1510000100", "1510102800", "1510102600"],
    roadHints: ["안심로", "혁신대로", "이노밸리로"],
  },
  {
    id: "suseong_lake",
    label: "수성구(수성못·지산·범물)",
    lat: 35.8280,
    lng: 128.6180,
    keywords: ["수성못", "지산", "범물", "두산", "용학", "황금"],
    nodeIds: ["1550006500", "1550005300", "1550000400"],
    roadHints: ["수성못길", "용학로", "무학로"],
  },
  {
    id: "seo_seodaegu",
    label: "서구(서대구역·비산·내당)",
    lat: 35.8810,
    lng: 128.5450,
    keywords: ["서대구", "서대구역", "서구", "비산", "평리", "내당", "이현"],
    nodeIds: ["1520002100", "1520008500"],
    roadHints: ["와룡로", "가르뱅이로"],
  },
  {
    id: "nam_apsan",
    label: "남구(앞산·대명·영대병원)",
    lat: 35.8390,
    lng: 128.5840,
    keywords: ["앞산", "남구", "대명", "영대병원", "현충로", "봉덕", "상동교"],
    nodeIds: ["1530000600", "1530000200", "1530001200"],
    roadHints: ["앞산순환로", "대명로", "현충로"],
  },
]);

/** 텍스트(지명·구/동·도로명)를 대구 목적지 앵커 또는 실시간 도로명 노드로 해석한다. */
export function resolveDaeguPlace(queryText, links = []) {
  const q = String(queryText ?? "").trim();
  if (!q) return null;

  const coordMatch = q.match(/^(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)$/);
  if (coordMatch) {
    const lat = Number(coordMatch[1]);
    const lng = Number(coordMatch[2]);
    let nearest = DAEGU_DESTINATIONS[0];
    let minDist = Infinity;
    for (const d of DAEGU_DESTINATIONS) {
      const dist = (d.lat - lat) ** 2 + (d.lng - lng) ** 2;
      if (dist < minDist) {
        minDist = dist;
        nearest = d;
      }
    }
    return {
      id: "gps_origin",
      label: "내 현재 위치",
      lat,
      lng,
      nodeIds: nearest?.nodeIds ?? [],
      roadHints: nearest?.roadHints ?? [],
      matchType: "GPS_COORDS",
    };
  }

  const qLower = q.toLowerCase();

  // 정확한 실시간 도로명(예: "태전로", "신천대로") 우선 일치 확인
  const exactRoadLinks = (links ?? []).filter((l) => l.roadName && l.roadName.trim() === q);
  if (exactRoadLinks.length > 0 && !DAEGU_DESTINATIONS.some((d) => d.keywords.some((k) => k.toLowerCase() === qLower))) {
    const nodeIds = Array.from(
      new Set(exactRoadLinks.flatMap((l) => [l.startNodeId, l.endNodeId]).filter(Boolean))
    ).slice(0, 12);
    const zoneFallback = DAEGU_ZONES[0];
    return {
      id: `road_${q}`,
      label: `${q} 구간`,
      lat: zoneFallback.lat,
      lng: zoneFallback.lng,
      nodeIds,
      roadHints: [q],
      matchType: "LIVE_ROAD_NAME",
    };
  }

  let best = null;
  let bestScore = -1;
  for (const dest of DAEGU_DESTINATIONS) {
    for (const kw of dest.keywords) {
      if (qLower.includes(kw.toLowerCase())) {
        const score = kw.length + (kw.toLowerCase() === qLower ? 50 : 0);
        if (score > bestScore) {
          bestScore = score;
          best = dest;
        }
      }
    }
  }
  if (best) return { ...best, matchType: "PRESET_HUB" };

  // 사전 미등록 시 실시간 링크 roadName 부분 일치로 노드 탐색
  const matchedLinks = (links ?? []).filter((l) => l.roadName && l.roadName.includes(q));
  if (matchedLinks.length > 0) {
    const nodeIds = Array.from(
      new Set(matchedLinks.flatMap((l) => [l.startNodeId, l.endNodeId]).filter(Boolean))
    ).slice(0, 12);
    const zoneFallback = DAEGU_ZONES[0];
    return {
      id: `road_${q}`,
      label: `${q} 부근`,
      lat: zoneFallback.lat,
      lng: zoneFallback.lng,
      nodeIds,
      roadHints: [q],
      matchType: "LIVE_ROAD_NAME",
    };
  }
  return null;
}

class MinHeap {
  constructor() {
    this.items = [];
  }
  push(item) {
    this.items.push(item);
    let i = this.items.length - 1;
    while (i > 0) {
      const p = (i - 1) >> 1;
      if (this.items[p][0] <= this.items[i][0]) break;
      [this.items[p], this.items[i]] = [this.items[i], this.items[p]];
      i = p;
    }
  }
  pop() {
    const top = this.items[0];
    const last = this.items.pop();
    if (this.items.length > 0) {
      this.items[0] = last;
      let i = 0;
      const n = this.items.length;
      while (true) {
        let s = i;
        const l = 2 * i + 1;
        const r = 2 * i + 2;
        if (l < n && this.items[l][0] < this.items[s][0]) s = l;
        if (r < n && this.items[r][0] < this.items[s][0]) s = r;
        if (s === i) break;
        [this.items[i], this.items[s]] = [this.items[s], this.items[i]];
        i = s;
      }
    }
    return top;
  }
  get size() {
    return this.items.length;
  }
}

function buildTrafficGraph(links, incidents = [], penalizedLinkIds = new Set()) {
  const incidentByLink = new Map();
  for (const inc of incidents) {
    if (inc.isActive === false) continue;
    for (const lid of inc.affectedLinkIds ?? []) {
      const prev = incidentByLink.get(lid);
      if (!prev || (inc.severity ?? 0) > (prev.severity ?? 0)) {
        incidentByLink.set(lid, inc);
      }
    }
  }

  const adj = new Map();
  for (const link of links ?? []) {
    if (!link.startNodeId || !link.endNodeId || !link.travelTimeSec || link.travelTimeSec <= 0) {
      continue;
    }
    const inc = incidentByLink.get(link.linkId);
    if (inc?.isFullControl) continue; // 전면 통제 구간 자동 회피

    let weightSec = Number(link.travelTimeSec);
    if (inc) {
      weightSec += (inc.severity ?? 2) * 180; // 돌발/공사 구간 페널티 가산
    }
    if (penalizedLinkIds.has(link.linkId)) {
      weightSec *= 2.8; // 대안 경로 탐색용 회피 가중치
    }

    if (!adj.has(link.startNodeId)) adj.set(link.startNodeId, []);
    adj.get(link.startNodeId).push({
      to: link.endNodeId,
      weightSec,
      rawSec: Number(link.travelTimeSec),
      linkId: link.linkId,
      roadName: link.roadName,
      speedKmh: link.speedKmh,
      incident: inc ?? null,
    });
  }
  return adj;
}

function runMultiSourceDijkstra(adj, startNodes, targetSet) {
  const dist = new Map();
  const prev = new Map();
  const heap = new MinHeap();

  for (const s of startNodes) {
    if (!adj.has(s)) continue;
    dist.set(s, 0);
    heap.push([0, s]);
  }

  let reachedTarget = null;
  while (heap.size > 0) {
    const [d, u] = heap.pop();
    if (d > (dist.get(u) ?? Infinity)) continue;
    if (targetSet.has(u)) {
      reachedTarget = u;
      break;
    }
    for (const edge of adj.get(u) ?? []) {
      const nd = d + edge.weightSec;
      if (nd < (dist.get(edge.to) ?? Infinity)) {
        dist.set(edge.to, nd);
        prev.set(edge.to, { from: u, edge });
        heap.push([nd, edge.to]);
      }
    }
  }

  if (!reachedTarget) return null;

  const edges = [];
  let cur = reachedTarget;
  while (prev.has(cur)) {
    const step = prev.get(cur);
    edges.push(step.edge);
    cur = step.from;
  }
  edges.reverse();

  const totalWeightSec = dist.get(reachedTarget);
  const rawTravelSec = edges.reduce((acc, e) => acc + e.rawSec, 0);
  const roadSequence = [];
  for (const e of edges) {
    if (roadSequence[roadSequence.length - 1] !== e.roadName) {
      roadSequence.push(e.roadName);
    }
  }

  const speedVals = edges.map((e) => e.speedKmh).filter((s) => typeof s === "number");
  const avgSpeedKmh = speedVals.length
    ? Math.round(speedVals.reduce((a, b) => a + b, 0) / speedVals.length)
    : null;

  const incidentsOnPath = Array.from(
    new Map(edges.filter((e) => e.incident).map((e) => [e.incident.incidentId, e.incident])).values()
  );

  return {
    linkIds: edges.map((e) => e.linkId),
    roadSequence,
    estimatedMin: Math.max(1, Math.round(totalWeightSec / 60)),
    rawDurationMin: Math.max(1, Math.round(rawTravelSec / 60)),
    avgSpeedKmh,
    segmentCount: edges.length,
    incidentsOnPath,
  };
}

function collectAnchorNodes(place, links, role = "origin") {
  const activeGraphNodes = new Set();
  for (const link of links ?? []) {
    if (link.startNodeId) activeGraphNodes.add(link.startNodeId);
    if (link.endNodeId) activeGraphNodes.add(link.endNodeId);
  }
  const direct = (place.nodeIds ?? []).filter((id) => activeGraphNodes.has(id));
  if (direct.length > 0) return direct;

  const nodes = new Set();
  for (const hint of place.roadHints ?? []) {
    let added = 0;
    for (const link of links ?? []) {
      if (link.roadName && link.roadName.includes(hint)) {
        const picked = role === "origin" ? link.startNodeId : link.endNodeId;
        if (picked) {
          nodes.add(picked);
          added += 1;
        }
        if (added >= 6) break;
      }
    }
  }
  return Array.from(nodes);
}

/**
 * 실시간 교통흐름(ITS 9,004링크 또는 카카오모빌리티 길찾기)을 반영해
 * 목적지까지의 최단시간 자가용 경로와 대안 우회 경로를 탐색한다.
 */
export async function findFastestCarRoute({
  originText,
  destinationText,
  departureTime = null,
  links = [],
  incidents = [],
  googleMapsApiKey = null,
  kakaoRestKey = null,
  useLiveOsrm = false,
  fetchFn = fetch,
}) {
  const originResolved = resolveDaeguPlace(originText || "범어동", links);

  // 1순위: Google Maps Places + Directions (실시간 현재 교통정체 departure_time=now 반영)
  let googleFallbackReason = null;
  if (googleMapsApiKey) {
    try {
      const gResult = await queryGoogleDirectionsRoute({
        originText: originText || "수성구 범어동",
        destinationText,
        originCoords: originResolved ? { id: originResolved.id, label: originResolved.label, lat: originResolved.lat, lng: originResolved.lng } : null,
        departureTime,
        apiKey: googleMapsApiKey,
        fetchFn,
      });
      if (gResult.ok) return gResult;
    } catch (err) {
      googleFallbackReason = err?.message ?? "GOOGLE_MAPS_UNAVAILABLE";
    }
  } else {
    googleFallbackReason = "GOOGLE_MAPS_KEY_NOT_CONFIGURED";
  }

  const originPlace = originResolved;
  const destPlace = resolveDaeguPlace(destinationText, links);
  if (!destPlace) {
    return {
      ok: false,
      error: "DESTINATION_NOT_FOUND",
      message: `'${destinationText}'에 해당하는 대구 지역 또는 도로명을 찾지 못했습니다. (예: 엑스코, 동대구역, 성서공단, 칠곡, 수성못, 달구벌대로)`,
    };
  }
  if (!originPlace) {
    return { ok: false, error: "ORIGIN_NOT_FOUND", message: "출발지를 확인할 수 없습니다." };
  }

  const now = new Date();
  const kstHm = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Seoul",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(now);
  const depHm = departureTime || kstHm;
  const depMin = parseHmToMin(depHm);

  // 1순위: 카카오모빌리티 자동차 길찾기 REST API (키가 설정된 경우)
  if (kakaoRestKey) {
    try {
      const url = `https://apis-navi.kakaomobility.com/v1/directions?origin=${originPlace.lng},${originPlace.lat}&destination=${destPlace.lng},${destPlace.lat}&priority=RECOMMEND&summary=false`;
      const res = await fetchFn(url, {
        headers: { Authorization: `KakaoAK ${kakaoRestKey}` },
      });
      if (res.ok) {
        const data = await res.json();
        const route = data?.routes?.[0];
        if (route?.summary) {
          const durationMin = Math.max(1, Math.round((route.summary.duration ?? 0) / 60));
          const roadNames = Array.from(
            new Set((route.sections ?? []).flatMap((s) => (s.roads ?? []).map((r) => r.name)).filter(Boolean))
          ).slice(0, 12);
          return {
            ok: true,
            engine: "KAKAO_MOBILITY_LIVE",
            origin: originPlace,
            destination: destPlace,
            departureTime: depHm,
            etaHm: formatMinToHm(depMin + durationMin),
            fastest: {
              routeId: `nav_${originPlace.id}_${destPlace.id}_a`,
              displayArea: `${originPlace.label} → ${destPlace.label}`,
              estimatedMin: durationMin,
              distanceKm: Number(((route.summary.distance ?? 0) / 1000).toFixed(1)),
              roadSequence: roadNames,
              linkIds: [],
              waypoints: [
                { name: originPlace.label, lat: originPlace.lat, lng: originPlace.lng },
                { name: destPlace.label, lat: destPlace.lat, lng: destPlace.lng },
              ],
              incidentsOnPath: [],
            },
            alternative: null,
            savedMinutesVsAlt: 0,
          };
        }
      }
    } catch {
      // 카카오모빌리티 실패 시 내장 ITS 그래프 라우터로 즉시 폴백
    }
  }

  // 2순위: 내장 실시간 ITS 9,004링크 교통흐름 가중 Dijkstra 최단시간 탐색
  const startNodes = collectAnchorNodes(originPlace, links, "origin");
  const startSet = new Set(startNodes);
  const targetNodesRaw = collectAnchorNodes(destPlace, links, "dest");
  const targetSet = new Set(
    originPlace.id === destPlace.id ? targetNodesRaw : targetNodesRaw.filter((n) => !startSet.has(n))
  );

  const adjFastest = buildTrafficGraph(links, incidents);
  const fastest = runMultiSourceDijkstra(adjFastest, startNodes, targetSet);
  if (!fastest) {
    // 2.5순위: OSRM 실제 대구 도로망 경로 + 실시간 정체·돌발 보정 (Google/Kakao/ITS 키 없을 때도 실도로 경로 제공)
    if (useLiveOsrm) {
      try {
        const ctrl = new AbortController();
        const timer = setTimeout(() => ctrl.abort(), 2400);
        const osrmUrl =
          `https://router.project-osrm.org/route/v1/driving/` +
          `${originPlace.lng},${originPlace.lat};${destPlace.lng},${destPlace.lat}` +
          `?overview=full&geometries=geojson&alternatives=true&steps=true`;
        const oRes = await fetchFn(osrmUrl, { signal: ctrl.signal });
        clearTimeout(timer);
        if (oRes.ok) {
          const oData = await oRes.json();
          if (oData?.code === "Ok" && Array.isArray(oData.routes) && oData.routes.length > 0) {
            const sampleCoords = (coords, maxPts = 42) => {
              if (!Array.isArray(coords) || coords.length === 0) return [];
              if (coords.length <= maxPts) return coords.map(([lng, lat]) => ({ lat: Number(lat.toFixed(5)), lng: Number(lng.toFixed(5)) }));
              const out = [];
              const step = (coords.length - 1) / (maxPts - 1);
              for (let i = 0; i < maxPts; i += 1) {
                const [lng, lat] = coords[Math.round(i * step)];
                out.push({ lat: Number(lat.toFixed(5)), lng: Number(lng.toFixed(5)) });
              }
              return out;
            };
            const toWaypoints = (r, label) => {
              const wps = sampleCoords(r.geometry?.coordinates);
              if (wps.length > 0) {
                wps[0].name = originPlace.label;
                wps[wps.length - 1].name = destPlace.label;
              }
              return wps.length >= 2 ? wps : [
                { name: originPlace.label, lat: originPlace.lat, lng: originPlace.lng },
                { name: destPlace.label, lat: destPlace.lat, lng: destPlace.lng },
              ];
            };
            const extractRoads = (r) =>
              Array.from(
                new Set((r.legs ?? []).flatMap((leg) => (leg.steps ?? []).map((s) => s.name).filter(Boolean)))
              ).slice(0, 10);

            const routeA = oData.routes[0];
            const routeB = oData.routes[1] ?? null;
            const wpsA = toWaypoints(routeA);
            const roadsA = extractRoads(routeA);
            const baseMin = Math.max(5, Math.round((routeA.duration ?? 1200) / 60));
            const incOnPath = (incidents ?? []).filter((inc) => inc.lat != null && inc.lng != null && isIncidentOnRoute(inc, { waypoints: wpsA }, 1500));
            const delayLinks = (links ?? []).filter((l) => l.congestionLevel === "CONGESTED" || (l.speedKmh != null && l.speedKmh <= 22));
            const roadMatchedDelays = delayLinks.filter((l) =>
              roadsA.some((rn) => l.roadName?.includes(rn)) ||
              (destPlace.roadHints ?? []).some((h) => l.roadName?.includes(h))
            );
            const extraDelayMin =
              (incOnPath.some((i) => i.isFullControl) ? 18 : incOnPath.length * 4) +
              Math.min(12, roadMatchedDelays.length * 3);
            const estMin = baseMin + extraDelayMin;
            const distanceKm = Number(((routeA.distance ?? 0) / 1000).toFixed(1));
            const altMin = routeB ? Math.max(5, Math.round((routeB.duration ?? 1200) / 60)) : null;

            return {
              ok: true,
              engine: "OSRM_LIVE_DAEGU_TRAFFIC",
              googleMapsStatus: googleFallbackReason,
              origin: originPlace,
              destination: destPlace,
              departureTime: depHm,
              etaHm: formatMinToHm(depMin + estMin),
              fastest: {
                routeId: `nav_${originPlace.id}_${destPlace.id}_a`,
                displayArea: `${originPlace.label} → ${destPlace.label} (실도로 최단)`,
                estimatedMin: estMin,
                baselineMin: baseMin,
                deltaMin: extraDelayMin,
                distanceKm,
                avgSpeedKmh: Math.max(10, Math.round((distanceKm / Math.max(1, estMin)) * 60)),
                roadSequence: roadsA.length ? roadsA : Array.from(new Set([...(originPlace.roadHints ?? []), ...(destPlace.roadHints ?? [])])).slice(0, 8),
                linkIds: [],
                waypoints: wpsA,
                incidentsOnPath: incOnPath,
              },
              alternative: routeB
                ? {
                    routeId: `nav_${originPlace.id}_${destPlace.id}_b`,
                    displayArea: `${originPlace.label} → ${destPlace.label} (우회 대안)`,
                    estimatedMin: altMin,
                    baselineMin: altMin,
                    deltaMin: 0,
                    distanceKm: Number(((routeB.distance ?? 0) / 1000).toFixed(1)),
                    roadSequence: extractRoads(routeB),
                    linkIds: [],
                    waypoints: toWaypoints(routeB),
                    incidentsOnPath: [],
                  }
                : null,
              savedMinutesVsAlt: altMin != null ? Math.max(0, altMin - estMin) : 0,
            };
          }
        }
      } catch {
        // OSRM 실패 시 기본 축 폴백으로 즉시 내려감
      }
    }

    const toRad = (deg) => (deg * Math.PI) / 180;
    const dLat = toRad(destPlace.lat - originPlace.lat);
    const dLng = toRad(destPlace.lng - originPlace.lng);
    const a =
      Math.sin(dLat / 2) ** 2 +
      Math.cos(toRad(originPlace.lat)) * Math.cos(toRad(destPlace.lat)) * Math.sin(dLng / 2) ** 2;
    const distanceKm = Number((6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)) * 1.25).toFixed(1));
    const estimatedMin = Math.max(8, Math.round((distanceKm / 26) * 60));
    return {
      ok: true,
      engine: "DAEGU_CORRIDOR_FALLBACK",
      googleMapsStatus: googleFallbackReason,
      liveGraphStatus: links.length === 0 ? "ITS_UNAVAILABLE_FALLBACK" : "GRAPH_BRIDGE_FALLBACK",
      origin: originPlace,
      destination: destPlace,
      departureTime: depHm,
      etaHm: formatMinToHm(depMin + estimatedMin),
      fastest: {
        routeId: `nav_${originPlace.id}_${destPlace.id}_a`,
        displayArea: `${originPlace.label} → ${destPlace.label} (기본 축)`,
        estimatedMin,
        baselineMin: estimatedMin,
        deltaMin: 0,
        distanceKm,
        avgSpeedKmh: 26,
        roadSequence: Array.from(new Set([...(originPlace.roadHints ?? []), ...(destPlace.roadHints ?? [])])).slice(0, 8),
        linkIds: [],
        waypoints: [
          { name: originPlace.label, lat: originPlace.lat, lng: originPlace.lng },
          {
            name: destPlace.roadHints?.[0] || "대구 중심 축",
            lat: Number(((originPlace.lat + destPlace.lat) / 2).toFixed(4)),
            lng: Number(((originPlace.lng + destPlace.lng) / 2).toFixed(4)),
          },
          { name: destPlace.label, lat: destPlace.lat, lng: destPlace.lng },
        ],
        incidentsOnPath: [],
      },
      alternative: null,
      savedMinutesVsAlt: 0,
    };
  }

  // 핵심 중간 링크 일부를 우회 페널티로 묶어 2순위 대안 경로 계산
  const midStart = Math.floor(fastest.linkIds.length * 0.25);
  const midEnd = Math.max(midStart + 1, Math.floor(fastest.linkIds.length * 0.75));
  const avoidSet = new Set(fastest.linkIds.slice(midStart, midEnd));
  const adjAlt = buildTrafficGraph(links, incidents, avoidSet);
  const alternative = runMultiSourceDijkstra(adjAlt, startNodes, targetSet);

  const savedMin = alternative ? Math.max(0, alternative.estimatedMin - fastest.estimatedMin) : 0;

  return {
    ok: true,
    engine: "ITS_LIVE_GRAPH_DIJKSTRA",
    googleMapsStatus: googleFallbackReason,
    origin: originPlace,
    destination: destPlace,
    departureTime: depHm,
    etaHm: formatMinToHm(depMin + fastest.estimatedMin),
    fastest: {
      routeId: `nav_${originPlace.id}_${destPlace.id}_a`,
      displayArea: `${originPlace.label} → ${destPlace.label} (최단시간)`,
      ...fastest,
      waypoints: [
        { name: originPlace.label, lat: originPlace.lat, lng: originPlace.lng },
        {
          name: fastest.roadSequence[Math.floor(fastest.roadSequence.length / 2)] || "최단 경로",
          lat: Number(((originPlace.lat + destPlace.lat) / 2).toFixed(4)),
          lng: Number(((originPlace.lng + destPlace.lng) / 2).toFixed(4)),
        },
        { name: destPlace.label, lat: destPlace.lat, lng: destPlace.lng },
      ],
    },
    alternative: alternative
      ? {
          routeId: `nav_${originPlace.id}_${destPlace.id}_b`,
          displayArea: `${originPlace.label} → ${destPlace.label} (대안 우회)`,
          ...alternative,
          waypoints: [
            { name: originPlace.label, lat: originPlace.lat, lng: originPlace.lng },
            { name: destPlace.label, lat: destPlace.lat, lng: destPlace.lng },
          ],
        }
      : null,
    savedMinutesVsAlt: savedMin,
  };
}
