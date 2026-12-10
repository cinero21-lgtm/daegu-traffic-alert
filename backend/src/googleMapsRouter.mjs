import { formatMinToHm, parseHmToMin } from "./engine.mjs";

const DAEGU_CENTER = "35.8714,128.6014";

/**
 * Google Encoded Polyline Algorithm Format 문자열을 [{ lat, lng }] 배열로 디코딩한다.
 */
export function decodeGooglePolyline(encoded, maxPoints = 48) {
  if (!encoded || typeof encoded !== "string") return [];
  const points = [];
  let index = 0;
  let lat = 0;
  let lng = 0;

  while (index < encoded.length) {
    let shift = 0;
    let result = 0;
    let b;
    do {
      b = encoded.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && index < encoded.length);
    const dLat = result & 1 ? ~(result >> 1) : result >> 1;
    lat += dLat;

    shift = 0;
    result = 0;
    do {
      if (index >= encoded.length) break;
      b = encoded.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && index < encoded.length);
    const dLng = result & 1 ? ~(result >> 1) : result >> 1;
    lng += dLng;

    points.push({ lat: Number((lat / 1e5).toFixed(5)), lng: Number((lng / 1e5).toFixed(5)) });
  }

  if (points.length <= maxPoints) return points;
  const step = (points.length - 1) / (maxPoints - 1);
  const sampled = [];
  for (let i = 0; i < maxPoints; i += 1) {
    sampled.push(points[Math.round(i * step)]);
  }
  return sampled;
}

function stripHtml(html) {
  return String(html ?? "").replace(/<[^>]+>/g, " ").replace(/\s+/g, " ").trim();
}

/**
 * Google Places Text Search API로 대구권 목적지 좌표·명칭·주소를 검색한다.
 */
export async function searchGooglePlace(queryText, apiKey, fetchFn = fetch) {
  const q = String(queryText ?? "").trim();
  const scopedQuery = q.includes("대구") ? q : `대구 ${q}`;
  const url =
    `https://maps.googleapis.com/maps/api/place/textsearch/json` +
    `?query=${encodeURIComponent(scopedQuery)}` +
    `&location=${DAEGU_CENTER}&radius=30000&language=ko&region=kr&key=${encodeURIComponent(apiKey)}`;

  const res = await fetchFn(url);
  if (!res.ok) throw new Error(`GOOGLE_PLACES_HTTP_${res.status}`);
  const data = await res.json();
  if (data.status !== "OK" || !Array.isArray(data.results) || data.results.length === 0) {
    throw new Error(`GOOGLE_PLACES_${data.status || "ZERO_RESULTS"}`);
  }

  const top = data.results[0];
  return {
    id: `gplace_${top.place_id || q.replace(/\s+/g, "_")}`,
    placeId: top.place_id ?? null,
    label: top.name || q,
    address: top.formatted_address || "",
    lat: top.geometry?.location?.lat,
    lng: top.geometry?.location?.lng,
    matchType: "GOOGLE_MAPS_PLACES",
  };
}

/**
 * Google Maps Directions API(departure_time=now, traffic_model=best_guess)로
 * 현재 실시간 교통정체를 반영한 최단시간 자가용 경로와 대안 경로를 조회한다.
 */
export async function queryGoogleDirectionsRoute({
  originText,
  destinationText,
  originCoords = null,
  departureTime = null,
  apiKey,
  fetchFn = fetch,
}) {
  if (!apiKey) {
    return { ok: false, error: "MISSING_GOOGLE_MAPS_API_KEY" };
  }

  const destPlace = await searchGooglePlace(destinationText, apiKey, fetchFn);
  let originPlace;
  if (originCoords?.lat != null && originCoords?.lng != null) {
    originPlace = {
      id: originCoords.id || "origin_custom",
      label: originText || originCoords.label || "출발지",
      lat: originCoords.lat,
      lng: originCoords.lng,
      matchType: "ORIGIN_COORDS",
    };
  } else {
    originPlace = await searchGooglePlace(originText || "수성구 범어동", apiKey, fetchFn);
  }

  const dirUrl =
    `https://maps.googleapis.com/maps/api/directions/json` +
    `?origin=${originPlace.lat},${originPlace.lng}` +
    `&destination=${destPlace.lat},${destPlace.lng}` +
    `&mode=driving&departure_time=now&traffic_model=best_guess&alternatives=true&language=ko` +
    `&key=${encodeURIComponent(apiKey)}`;

  const res = await fetchFn(dirUrl);
  if (!res.ok) throw new Error(`GOOGLE_DIRECTIONS_HTTP_${res.status}`);
  const data = await res.json();
  if (data.status !== "OK" || !Array.isArray(data.routes) || data.routes.length === 0) {
    throw new Error(`GOOGLE_DIRECTIONS_${data.status || "NOT_FOUND"}`);
  }

  const parsedRoutes = data.routes.map((route, idx) => {
    const leg = route.legs?.[0] ?? {};
    const normalSec = leg.duration?.value ?? 1800;
    const trafficSec = leg.duration_in_traffic?.value ?? normalSec;
    const normalMin = Math.max(1, Math.round(normalSec / 60));
    const trafficMin = Math.max(1, Math.round(trafficSec / 60));
    const deltaMin = Math.max(0, trafficMin - normalMin);
    const distanceKm = Number(((leg.distance?.value ?? 0) / 1000).toFixed(1));
    const waypoints = decodeGooglePolyline(route.overview_polyline?.points, 40);
    if (waypoints.length > 0) {
      waypoints[0].name = originPlace.label;
      waypoints[waypoints.length - 1].name = destPlace.label;
    }

    const roadSequence = (leg.steps ?? [])
      .map((s) => stripHtml(s.html_instructions))
      .filter(Boolean)
      .slice(0, 8);

    const causeTag =
      deltaMin >= 10 ? "TRAFFIC_SURGE" : deltaMin >= 5 ? "CONGESTION" : "CLEAR";

    return {
      routeId: `gmaps_${destPlace.id}_${idx === 0 ? "a" : "b"}`,
      summary: route.summary || `${originPlace.label} → ${destPlace.label}`,
      displayArea: `${originPlace.label} → ${destPlace.label} (${route.summary || "Google 최단"})`,
      estimatedMin: trafficMin,
      normalMin,
      deltaMin,
      causeTag,
      distanceKm,
      roadSequence: route.summary ? [route.summary, ...roadSequence] : roadSequence,
      waypoints,
      linkIds: [],
      incidentsOnPath: [],
    };
  });

  // 실시간 정체 반영 최단시간 순 정렬
  parsedRoutes.sort((a, b) => a.estimatedMin - b.estimatedMin);
  const fastest = parsedRoutes[0];
  const alternative = parsedRoutes[1] ?? null;

  const now = new Date();
  const kstHm = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Seoul",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(now);
  const depHm = departureTime || kstHm;
  const depMin = parseHmToMin(depHm);

  return {
    ok: true,
    engine: "GOOGLE_MAPS_LIVE_TRAFFIC",
    origin: originPlace,
    destination: destPlace,
    departureTime: depHm,
    etaHm: formatMinToHm(depMin + fastest.estimatedMin),
    fastest,
    alternative,
    savedMinutesVsAlt: alternative ? Math.max(0, alternative.estimatedMin - fastest.estimatedMin) : 0,
  };
}
