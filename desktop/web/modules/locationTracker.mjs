export const DEFAULT_DAEGU_CENTER = Object.freeze({
  lat: 35.8714,
  lng: 128.6014,
});

/**
 * 실시간 GPS 위치 추적 및 지도 자동 추적(Auto-Follow) 상태 관리자.
 * - enableHighAccuracy: true로 navigator.geolocation.watchPosition 구독
 * - 권한 거부/타임아웃 시 대구 중심(35.8714, 128.6014) 안전 폴백
 * - cleanup() 호출 시 watchPosition 핸들을 완전히 해제
 */
export function createLocationTracker({
  geo = typeof navigator !== "undefined" ? navigator.geolocation : null,
  onUpdate = () => {},
  onError = () => {},
  onFollowChange = () => {},
} = {}) {
  let watchId = null;
  let autoFollow = true;
  let current = {
    lat: DEFAULT_DAEGU_CENTER.lat,
    lng: DEFAULT_DAEGU_CENTER.lng,
    speedKmh: null,
    headingDeg: 0,
    accuracy: null,
    isFallback: true,
    isSimulated: false,
    updatedAt: null,
  };

  function computeBearing(lat1, lng1, lat2, lng2) {
    if (Math.abs(lat2 - lat1) + Math.abs(lng2 - lng1) < 0.00003) return current.headingDeg || 0;
    const toRad = (d) => (d * Math.PI) / 180;
    const y = Math.sin(toRad(lng2 - lng1)) * Math.cos(toRad(lat2));
    const x =
      Math.cos(toRad(lat1)) * Math.sin(toRad(lat2)) -
      Math.sin(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.cos(toRad(lng2 - lng1));
    return ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
  }

  function emitPosition(pos, { isFallback = false, isSimulated = false } = {}) {
    const heading =
      pos.headingDeg != null && Number.isFinite(pos.headingDeg)
        ? pos.headingDeg
        : computeBearing(current.lat, current.lng, pos.lat, pos.lng);
    current = {
      lat: pos.lat,
      lng: pos.lng,
      speedKmh: pos.speedKmh ?? null,
      headingDeg: heading,
      accuracy: pos.accuracy ?? null,
      isFallback,
      isSimulated,
      updatedAt: new Date().toISOString(),
    };
    onUpdate(current, autoFollow);
    return current;
  }

  function acquireInitialPosition(timeoutMs = 5500) {
    if (!geo || typeof geo.getCurrentPosition !== "function") {
      onError({ code: "NO_GEOLOCATION", message: "위치 센서를 사용할 수 없어 대구 중심 좌표로 시작합니다." });
      return Promise.resolve(emitPosition(DEFAULT_DAEGU_CENTER, { isFallback: true }));
    }
    return new Promise((resolve) => {
      let settled = false;
      const timer = setTimeout(() => {
        if (settled) return;
        settled = true;
        onError({ code: "TIMEOUT", message: "초기 GPS 응답 지연 — 대구 중심 좌표로 먼저 시작합니다." });
        resolve(emitPosition(DEFAULT_DAEGU_CENTER, { isFallback: true }));
      }, timeoutMs);

      geo.getCurrentPosition(
        (pos) => {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          const sp = pos.coords.speed;
          const hd = pos.coords.heading;
          resolve(
            emitPosition({
              lat: pos.coords.latitude,
              lng: pos.coords.longitude,
              accuracy: Math.round(pos.coords.accuracy || 0),
              speedKmh: sp != null && sp >= 0 ? Math.round(sp * 3.6) : null,
              headingDeg: hd != null && Number.isFinite(hd) && hd >= 0 ? hd : null,
            })
          );
        },
        (err) => {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          onError({
            code: err?.code ?? "PERMISSION_DENIED",
            message: err?.message || "위치 권한 거부/오류 — 대구 중심 좌표로 운행을 시작합니다.",
          });
          resolve(emitPosition(DEFAULT_DAEGU_CENTER, { isFallback: true }));
        },
        { enableHighAccuracy: true, maximumAge: 4000, timeout: timeoutMs }
      );
    });
  }

  function startWatch() {
    if (!geo || typeof geo.watchPosition !== "function") return false;
    if (watchId !== null) return true;
    watchId = geo.watchPosition(
      (pos) => {
        const sp = pos.coords.speed;
        const hd = pos.coords.heading;
        emitPosition({
          lat: pos.coords.latitude,
          lng: pos.coords.longitude,
          accuracy: Math.round(pos.coords.accuracy || 0),
          speedKmh: sp != null && sp >= 0 ? Math.round(sp * 3.6) : null,
          headingDeg: hd != null && Number.isFinite(hd) && hd >= 0 ? hd : null,
        });
      },
      (err) => {
        onError({
          code: err?.code ?? "WATCH_ERROR",
          message: err?.message || "GPS 수신 일시 중단",
        });
      },
      { enableHighAccuracy: true, maximumAge: 3000, timeout: 10000 }
    );
    return true;
  }

  function pauseFollow() {
    if (!autoFollow) return;
    autoFollow = false;
    onFollowChange(false);
  }

  function resumeFollow() {
    autoFollow = true;
    onFollowChange(true);
    onUpdate(current, true);
  }

  function simulateMove(lat, lng, speedKmh = 42) {
    return emitPosition({ lat, lng, speedKmh, accuracy: 8 }, { isFallback: false, isSimulated: true });
  }

  function cleanup() {
    if (watchId !== null && geo && typeof geo.clearWatch === "function") {
      geo.clearWatch(watchId);
    }
    watchId = null;
    autoFollow = true;
  }

  return {
    acquireInitialPosition,
    startWatch,
    pauseFollow,
    resumeFollow,
    simulateMove,
    cleanup,
    getPosition: () => current,
    isAutoFollow: () => autoFollow,
    isWatching: () => watchId !== null,
  };
}
