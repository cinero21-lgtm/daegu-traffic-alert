/**
 * 경로 반경 300m 돌발 매칭용 경량 지리 유틸리티
 */

const EARTH_RADIUS_M = 6371000;

function toRad(deg) {
  return (deg * Math.PI) / 180;
}

/** 두 좌표 간 하버사인 거리(m)를 반환한다. */
export function haversineMeters(lat1, lng1, lat2, lng2) {
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
  return 2 * EARTH_RADIUS_M * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

/** 점 P에서 선분 AB까지의 최단 근사 거리(m)를 평면 투영 후 하버사인 계산한다. */
export function pointToSegmentMeters(latP, lngP, a, b) {
  if (!a || !b) return Infinity;
  const ax = a.lng;
  const ay = a.lat;
  const bx = b.lng;
  const by = b.lat;
  const dx = bx - ax;
  const dy = by - ay;
  if (dx === 0 && dy === 0) return haversineMeters(latP, lngP, ay, ax);

  const t = Math.max(0, Math.min(1, ((lngP - ax) * dx + (latP - ay) * dy) / (dx * dx + dy * dy)));
  return haversineMeters(latP, lngP, ay + t * dy, ax + t * dx);
}

/** 돌발이 경로의 linkIds에 포함되거나 waypoints 폴리라인 반경 radiusM 이내인지 판정한다. */
export function isIncidentOnRoute(incident, route, radiusM = 300) {
  if (!incident || !route) return false;
  const routeLinks = new Set(route.linkIds ?? []);
  for (const linkId of incident.affectedLinkIds ?? []) {
    if (routeLinks.has(linkId)) return true;
  }

  if (incident.lat == null || incident.lng == null) return false;
  const wps = route.waypoints ?? [];
  if (wps.length === 1) {
    return haversineMeters(incident.lat, incident.lng, wps[0].lat, wps[0].lng) <= radiusM;
  }
  for (let i = 0; i < wps.length - 1; i += 1) {
    if (pointToSegmentMeters(incident.lat, incident.lng, wps[i], wps[i + 1]) <= radiusM) {
      return true;
    }
  }
  return false;
}
