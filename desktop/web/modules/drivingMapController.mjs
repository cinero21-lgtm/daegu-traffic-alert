function latLngToWorld(lat, lng, zoom) {
  const siny = Math.min(Math.max(Math.sin((lat * Math.PI) / 180), -0.9999), 0.9999);
  const scale = 256 * (1 << zoom);
  return {
    wx: ((lng + 180) / 360) * scale,
    wy: (0.5 - Math.log((1 + siny) / (1 - siny)) / (4 * Math.PI)) * scale,
  };
}

/**
 * 진행 방향 회전 + 발광 점멸 효과를 가진 내 위치 포인터 HTML/SVG 컴포넌트 생성기.
 * @param {"ARROW"|"CAR"} style
 * @param {number} headingDeg
 */
export function buildPointerSvgHtml(style = "ARROW", headingDeg = 0) {
  const deg = Math.round(headingDeg || 0);
  const glyph =
    style === "CAR"
      ? `
        <g class="beacon-arrow" transform="rotate(${deg} 28 28)">
          <rect x="19" y="13" width="18" height="30" rx="5" fill="#00f5ff" stroke="#ffffff" stroke-width="2" />
          <rect x="21" y="18" width="14" height="8" rx="2" fill="#0a1622" />
          <polygon points="28,7 33,13 23,13" fill="#ffe66d" />
          <circle cx="22" cy="14" r="1.8" fill="#ffffff" />
          <circle cx="34" cy="14" r="1.8" fill="#ffffff" />
        </g>
      `
      : `
        <g class="beacon-arrow" transform="rotate(${deg} 28 28)">
          <polygon points="28,7 40,39 28,32 16,39" fill="#00f5ff" stroke="#ffffff" stroke-width="2.5" stroke-linejoin="round" />
        </g>
      `;

  return `
    <svg width="56" height="56" viewBox="0 0 56 56" aria-label="내 실시간 이동 포인터">
      <circle class="beacon-halo" cx="28" cy="28" r="15" />
      ${glyph}
    </svg>
  `;
}

/**
 * 실시간 Google Maps + TrafficLayer 운행 지도 및 인터랙티브 OSM 타일 폴백 렌더러.
 * - "NAVI" (내비 모드: zoom 17, 자동 추적, tilt 45/heading) <-> "MAP" (지도 모드: 2D 북쪽 고정 zoom 13)
 * - 사용자 드래그 감지 시 onUserDrag() 호출 -> "내 위치로 복귀" 활성화
 * - 발광 점멸(Glow+Pulse) 진행 방향 회전 화살표 / 자동차 포인터 지원
 * - cleanup() 시 모든 리스너와 애니메이션 프레임을 누수 없이 정리
 */
export function createDrivingMapController({
  gmapElementId = "gmap-live-stage",
  canvasElementId = "daegu-map-canvas",
  legendElementId = "map-legend",
  onUserDrag = () => {},
  onModeChange = () => {},
} = {}) {
  const FALLBACK_BEOMEO = { lat: 35.8589, lng: 128.6306 };

  let googleKey = "";
  let gmap = null;
  let trafficLayer = null;
  let userMarker = null;
  let routePolyline = null;
  let altPolyline = null;
  let incidentMarkers = [];
  let gmapListeners = [];
  let scriptPromise = null;

  let animId = null;
  const osmTiles = new Map();
  let viewCenter = { ...FALLBACK_BEOMEO };
  let userPos = { ...FALLBACK_BEOMEO, speedKmh: null, headingDeg: 0, isFallback: true };
  let routeA = null;
  let routeB = null;
  let incidents = [];
  let matchedIds = new Set();
  let gradeColor = "#00c2d1";
  let showRouteType = "PRIMARY_A";

  let viewMode = "NAVI"; // "NAVI" | "MAP"
  let pointerStyle = "ARROW"; // "ARROW" | "CAR"
  let zoom = 16;

  let canvasListenersAttached = false;
  let dragging = false;
  let lastPointer = null;

  function loadGoogleMapsSdk(key, timeoutMs = 1200) {
    if (window.google?.maps) return Promise.resolve(true);
    if (scriptPromise) return scriptPromise;
    scriptPromise = new Promise((resolve) => {
      let done = false;
      const finish = (ok) => {
        if (done) return;
        done = true;
        resolve(ok);
      };
      const timer = setTimeout(() => {
        console.warn(`[MAP] Google Maps SDK ${timeoutMs}ms 내 미응답 -> 인터랙티브 OSM 지도 폴백 즉시 활성화`);
        finish(false);
      }, timeoutMs);

      window.__daeguDriveMapReady = () => {
        clearTimeout(timer);
        finish(true);
      };
      const s = document.createElement("script");
      s.src = `https://maps.googleapis.com/maps/api/js?key=${encodeURIComponent(key)}&language=ko&libraries=marker&callback=__daeguDriveMapReady`;
      s.async = true;
      s.onerror = () => {
        clearTimeout(timer);
        scriptPromise = null;
        finish(false);
      };
      document.head.appendChild(s);
    });
    return scriptPromise;
  }

  function createGlowBeaconNode() {
    const wrap = document.createElement("div");
    wrap.className = "gmap-pulse-beacon";
    wrap.innerHTML = buildPointerSvgHtml(pointerStyle, userPos.headingDeg || 0);
    return wrap;
  }

  function refreshMarkerDom() {
    if (!userMarker) return;
    const node = userMarker.content || userMarker.node;
    if (node) {
      node.innerHTML = buildPointerSvgHtml(pointerStyle, userPos.headingDeg || 0);
    }
  }

  function applyViewModeToEngine(mode) {
    if (mode === "NAVI") {
      zoom = 17;
      viewCenter = { lat: userPos.lat, lng: userPos.lng };
      if (gmap) {
        gmap.setZoom(17);
        gmap.panTo({ lat: userPos.lat, lng: userPos.lng });
        try {
          gmap.setTilt(45);
          gmap.setHeading(Math.round(userPos.headingDeg || 0));
        } catch {}
      }
    } else {
      zoom = 13;
      const midLat = 35.882;
      const midLng = 128.606;
      viewCenter = { lat: midLat, lng: midLng };
      if (gmap) {
        try {
          gmap.setTilt(0);
          gmap.setHeading(0);
        } catch {}
        gmap.setZoom(13);
        gmap.panTo({ lat: userPos.lat, lng: userPos.lng });
      }
    }
  }

  function setViewMode(mode) {
    const next = mode === "MAP" ? "MAP" : "NAVI";
    viewMode = next;
    applyViewModeToEngine(next);
    onModeChange(next);
    return next;
  }

  function setPointerStyle(style) {
    pointerStyle = style === "CAR" ? "CAR" : "ARROW";
    refreshMarkerDom();
    return pointerStyle;
  }

  function adjustZoom(delta) {
    zoom = Math.max(11, Math.min(18, zoom + delta));
    if (gmap) {
      const z = gmap.getZoom?.() ?? 15;
      gmap.setZoom(Math.max(10, Math.min(20, z + delta)));
    }
    return zoom;
  }

  async function init({ googleMapsKey = "", initialCenter = FALLBACK_BEOMEO, mode = "NAVI" } = {}) {
    cleanup();
    googleKey = googleMapsKey || "";
    viewMode = mode === "MAP" ? "MAP" : "NAVI";
    zoom = viewMode === "NAVI" ? 17 : 13;
    viewCenter = { lat: initialCenter.lat, lng: initialCenter.lng };
    userPos = { ...userPos, lat: initialCenter.lat, lng: initialCenter.lng };

    const stage = document.getElementById(gmapElementId);
    const canvas = document.getElementById(canvasElementId);
    if (!stage || !canvas) return { engine: "NONE" };

    if (googleKey) {
      const ok = await loadGoogleMapsSdk(googleKey, 1200);
      if (ok && window.google?.maps) {
        stage.classList.remove("hidden");
        canvas.classList.add("hidden");
        gmap = new google.maps.Map(stage, {
          center: { lat: viewCenter.lat, lng: viewCenter.lng },
          zoom,
          tilt: viewMode === "NAVI" ? 45 : 0,
          heading: viewMode === "NAVI" ? Math.round(userPos.headingDeg || 0) : 0,
          disableDefaultUI: false,
          zoomControl: true,
          rotateControl: true,
          fullscreenControl: false,
          streetViewControl: false,
          mapTypeControl: false,
          gestureHandling: "greedy",
        });
        trafficLayer = new google.maps.TrafficLayer();
        trafficLayer.setMap(gmap);

        const dragListener = gmap.addListener("dragstart", () => onUserDrag());
        gmapListeners.push(dragListener);

        if (google.maps.marker?.AdvancedMarkerElement) {
          userMarker = new google.maps.marker.AdvancedMarkerElement({
            map: gmap,
            position: { lat: userPos.lat, lng: userPos.lng },
            content: createGlowBeaconNode(),
            title: "내 실시간 위치",
          });
        } else {
          class GlowOverlay extends google.maps.OverlayView {
            constructor(pos) { super(); this.pos = pos; this.node = null; }
            onAdd() {
              this.node = createGlowBeaconNode();
              this.node.style.position = "absolute";
              this.node.style.transform = "translate(-28px, -28px)";
              this.getPanes().overlayMouseTarget.appendChild(this.node);
            }
            draw() {
              if (!this.node) return;
              const p = this.getProjection()?.fromLatLngToDivPixel(new google.maps.LatLng(this.pos.lat, this.pos.lng));
              if (p) { this.node.style.left = `${p.x}px`; this.node.style.top = `${p.y}px`; }
            }
            setPosition(next) { this.pos = next; this.draw(); }
            onRemove() { this.node?.remove(); this.node = null; }
          }
          userMarker = new GlowOverlay({ lat: userPos.lat, lng: userPos.lng });
          userMarker.setMap(gmap);
        }
        syncGoogleGraphics();
        return { engine: "GOOGLE_MAPS_JS" };
      }
    }

    stage.classList.add("hidden");
    canvas.classList.remove("hidden");
    attachCanvasControls(canvas);
    startCanvasLoop();
    return { engine: "OSM_CANVAS_FALLBACK" };
  }

  function attachCanvasControls(canvas) {
    if (canvasListenersAttached) return;
    canvasListenersAttached = true;

    canvas.onpointerdown = (e) => {
      dragging = true;
      lastPointer = { x: e.clientX, y: e.clientY };
      canvas.style.cursor = "grabbing";
    };
    canvas.onpointermove = (e) => {
      if (!dragging || !lastPointer) return;
      const dx = e.clientX - lastPointer.x;
      const dy = e.clientY - lastPointer.y;
      lastPointer = { x: e.clientX, y: e.clientY };
      if (Math.abs(dx) + Math.abs(dy) < 2) return;
      onUserDrag();
      const cw = latLngToWorld(viewCenter.lat, viewCenter.lng, zoom);
      const scale = 256 * (1 << zoom);
      const nextWx = cw.wx - dx;
      const nextWy = cw.wy - dy;
      const nextLng = (nextWx / scale) * 360 - 180;
      const n = Math.PI - (2 * Math.PI * nextWy) / scale;
      const nextLat = (180 / Math.PI) * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n)));
      viewCenter = { lat: nextLat, lng: nextLng };
    };
    const endDrag = () => {
      dragging = false;
      lastPointer = null;
      canvas.style.cursor = "grab";
    };
    canvas.onpointerup = endDrag;
    canvas.onpointercancel = endDrag;
    canvas.onwheel = (e) => {
      e.preventDefault();
      adjustZoom(e.deltaY < 0 ? 1 : -1);
    };
  }

  function getOsmTile(z, x, y) {
    const key = `${z}/${x}/${y}`;
    const cached = osmTiles.get(key);
    if (cached) return cached;
    const img = new Image();
    img.crossOrigin = "anonymous";
    const rec = { img, loaded: false };
    img.onload = () => { rec.loaded = true; };
    img.src = `https://tile.openstreetmap.org/${z}/${x}/${y}.png`;
    osmTiles.set(key, rec);
    return rec;
  }

  function syncGoogleGraphics() {
    if (!gmap || !window.google?.maps) return;
    if (routePolyline) routePolyline.setMap(null);
    if (altPolyline) altPolyline.setMap(null);

    const ptsA = (routeA?.waypoints ?? []).map((p) => ({ lat: p.lat, lng: p.lng }));
    if (ptsA.length >= 2) {
      routePolyline = new google.maps.Polyline({
        path: ptsA,
        strokeColor: showRouteType === "PRIMARY_A" ? gradeColor : "#4d596b",
        strokeWeight: showRouteType === "PRIMARY_A" ? 6 : 3,
        map: gmap,
      });
    }
    const ptsB = (routeB?.waypoints ?? []).map((p) => ({ lat: p.lat, lng: p.lng }));
    if (ptsB.length >= 2) {
      altPolyline = new google.maps.Polyline({
        path: ptsB,
        strokeColor: showRouteType === "ALT_B" ? "#00c2d1" : "#2d5a63",
        strokeWeight: showRouteType === "ALT_B" ? 6 : 3,
        map: gmap,
      });
    }

    incidentMarkers.forEach((m) => m.setMap(null));
    incidentMarkers = incidents
      .filter((inc) => inc.lat != null && inc.lng != null)
      .slice(0, 15)
      .map(
        (inc) =>
          new google.maps.Marker({
            position: { lat: inc.lat, lng: inc.lng },
            title: `${inc.locationText || inc.title}`,
            map: gmap,
          })
      );
  }

  function drawCanvasPointer(ctx, me) {
    const pulse = (Math.sin(Date.now() / 220) + 1) / 2;
    const haloR = 20 + pulse * 24;
    const grad = ctx.createRadialGradient(me.x, me.y, 4, me.x, me.y, haloR);
    grad.addColorStop(0, "rgba(0, 245, 255, 0.98)");
    grad.addColorStop(0.5, `rgba(0, 225, 255, ${(0.45 + pulse * 0.42).toFixed(2)})`);
    grad.addColorStop(1, "rgba(0, 194, 209, 0)");
    ctx.fillStyle = grad;
    ctx.beginPath();
    ctx.arc(me.x, me.y, haloR, 0, Math.PI * 2);
    ctx.fill();

    const headingRad = ((userPos.headingDeg || 0) * Math.PI) / 180;
    ctx.save();
    ctx.translate(me.x, me.y);
    ctx.rotate(headingRad);

    if (pointerStyle === "CAR") {
      ctx.fillStyle = "#00f5ff";
      ctx.strokeStyle = "#ffffff";
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.roundRect(-9, -15, 18, 30, 5);
      ctx.fill();
      ctx.stroke();
      ctx.fillStyle = "#0a1622";
      ctx.fillRect(-7, -9, 14, 8);
      ctx.fillStyle = "#ffe66d";
      ctx.beginPath();
      ctx.moveTo(0, -21);
      ctx.lineTo(5, -15);
      ctx.lineTo(-5, -15);
      ctx.closePath();
      ctx.fill();
    } else {
      ctx.beginPath();
      ctx.moveTo(0, -17);
      ctx.lineTo(13, 13);
      ctx.lineTo(0, 7);
      ctx.lineTo(-13, 13);
      ctx.closePath();
      ctx.fillStyle = "#00f5ff";
      ctx.fill();
      ctx.strokeStyle = "#ffffff";
      ctx.lineWidth = 2.5;
      ctx.stroke();
    }
    ctx.restore();
  }

  function drawCanvasFrame() {
    const canvas = document.getElementById(canvasElementId);
    if (!canvas) return;
    const dpr = window.devicePixelRatio || 1;
    const rect = canvas.getBoundingClientRect();
    const w = Math.max(320, rect.width || 720);
    const h = Math.max(380, rect.height || 480);
    if (canvas.width !== w * dpr || canvas.height !== h * dpr) {
      canvas.width = w * dpr;
      canvas.height = h * dpr;
    }

    const ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.fillStyle = "#080b0f";
    ctx.fillRect(0, 0, w, h);

    const cw = latLngToWorld(viewCenter.lat, viewCenter.lng, zoom);
    const topLeftX = cw.wx - w / 2;
    const topLeftY = cw.wy - h / 2;
    const minTx = Math.floor(topLeftX / 256);
    const maxTx = Math.floor((topLeftX + w) / 256);
    const minTy = Math.floor(topLeftY / 256);
    const maxTy = Math.floor((topLeftY + h) / 256);

    ctx.save();
    ctx.filter = "brightness(0.84) contrast(1.12) saturate(0.92)";
    for (let tx = minTx; tx <= maxTx; tx++) {
      for (let ty = minTy; ty <= maxTy; ty++) {
        const t = getOsmTile(zoom, tx, ty);
        if (t.loaded) {
          ctx.drawImage(t.img, tx * 256 - topLeftX, ty * 256 - topLeftY, 256, 256);
        }
      }
    }
    ctx.restore();

    const project = (lat, lng) => {
      const p = latLngToWorld(lat, lng, zoom);
      return { x: p.wx - topLeftX, y: p.wy - topLeftY };
    };

    const drawLine = (route, color, active) => {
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

    drawLine(routeB, showRouteType === "ALT_B" ? "#00c2d1" : "#2d5a63", showRouteType === "ALT_B");
    drawLine(routeA, showRouteType === "PRIMARY_A" ? gradeColor : "#3a4352", showRouteType === "PRIMARY_A");

    for (const inc of incidents) {
      if (inc.lat == null || inc.lng == null) continue;
      const p = project(inc.lat, inc.lng);
      const isHit = matchedIds.has(inc.incidentId);
      const boxColor = inc.category === "ACCIDENT" || isHit ? "#e10600" : "#ff9800";
      ctx.strokeStyle = boxColor;
      ctx.lineWidth = 2;
      ctx.strokeRect(p.x - 10, p.y - 10, 20, 20);
      ctx.fillStyle = boxColor;
      ctx.fillRect(p.x - 4, p.y - 4, 8, 8);
      ctx.font = "bold 12px sans-serif";
      ctx.fillText(inc.locationText || inc.title, p.x + 14, p.y + 4);
    }

    const me = project(userPos.lat, userPos.lng);
    drawCanvasPointer(ctx, me);

    ctx.font = "bold 12px sans-serif";
    ctx.fillStyle = "#00f5ff";
    const spdStr = userPos.speedKmh != null ? ` (${userPos.speedKmh}km/h)` : "";
    ctx.fillText(`내 위치${spdStr}`, me.x + 20, me.y - 12);

    const legend = document.getElementById(legendElementId);
    if (legend) {
      const modeTxt = viewMode === "NAVI" ? "내비 모드 (Z17·자동추적)" : "지도 모드 (Z13·2D북쪽)";
      const ptrTxt = pointerStyle === "CAR" ? "자동차" : "화살표";
      legend.innerHTML = `
        <span>${modeTxt} · 포인터: <strong>${ptrTxt}</strong> · 경로: <strong>${routeA?.displayArea || "수성구(범어동) ⇄ 북구"}</strong></span>
        <span>드래그=자유이동 / 휠·버튼=확대축소 / 우측상단=실시간 알람 카드</span>
      `;
    }
  }

  function startCanvasLoop() {
    if (animId !== null) return;
    const tick = () => {
      drawCanvasFrame();
      animId = requestAnimationFrame(tick);
    };
    animId = requestAnimationFrame(tick);
  }

  function updateUserPosition(pos, shouldFollow = true) {
    if (!pos) return;
    userPos = pos;
    if (shouldFollow) {
      viewCenter = { lat: pos.lat, lng: pos.lng };
      if (gmap) {
        gmap.panTo({ lat: pos.lat, lng: pos.lng });
        if (viewMode === "NAVI") {
          try { gmap.setHeading(Math.round(pos.headingDeg || 0)); } catch {}
        }
      }
    }
    if (userMarker) {
      if (typeof userMarker.setPosition === "function") {
        userMarker.setPosition({ lat: pos.lat, lng: pos.lng });
      } else {
        userMarker.position = { lat: pos.lat, lng: pos.lng };
      }
      const arrowEl = (userMarker.content || userMarker.node)?.querySelector?.(".beacon-arrow");
      if (arrowEl) {
        arrowEl.setAttribute("transform", `rotate(${Math.round(pos.headingDeg || 0)} 28 28)`);
      }
    }
  }

  function focusLocation(lat, lng) {
    if (!Number.isFinite(lat) || !Number.isFinite(lng)) return;
    viewCenter = { lat, lng };
    if (gmap) {
      gmap.panTo({ lat, lng });
      gmap.setZoom(16);
    }
  }

  function updateScene({ nextRouteA, nextRouteB, nextIncidents, nextMatchedIds, nextGradeColor, nextRouteType } = {}) {
    if (nextRouteA !== undefined) routeA = nextRouteA;
    if (nextRouteB !== undefined) routeB = nextRouteB;
    if (nextIncidents !== undefined) incidents = nextIncidents;
    if (nextMatchedIds !== undefined) matchedIds = nextMatchedIds;
    if (nextGradeColor !== undefined) gradeColor = nextGradeColor;
    if (nextRouteType !== undefined) showRouteType = nextRouteType;
    if (gmap) syncGoogleGraphics();
  }

  function cleanup() {
    if (animId !== null) {
      cancelAnimationFrame(animId);
      animId = null;
    }
    if (window.google?.maps?.event) {
      for (const l of gmapListeners) window.google.maps.event.removeListener(l);
      if (gmap) window.google.maps.event.clearInstanceListeners(gmap);
    }
    gmapListeners = [];
    if (userMarker) {
      if (typeof userMarker.setMap === "function") userMarker.setMap(null);
      else userMarker.map = null;
      userMarker = null;
    }
    routePolyline?.setMap?.(null); routePolyline = null;
    altPolyline?.setMap?.(null); altPolyline = null;
    trafficLayer?.setMap?.(null); trafficLayer = null;
    incidentMarkers.forEach((m) => m.setMap?.(null));
    incidentMarkers = [];
    gmap = null;

    const canvas = document.getElementById(canvasElementId);
    if (canvas && canvasListenersAttached) {
      canvas.onpointerdown = null;
      canvas.onpointermove = null;
      canvas.onpointerup = null;
      canvas.onpointercancel = null;
      canvas.onwheel = null;
      canvasListenersAttached = false;
    }
  }

  return {
    init,
    updateUserPosition,
    focusLocation,
    updateScene,
    setViewMode,
    setPointerStyle,
    adjustZoom,
    getState: () => ({ viewMode, pointerStyle, zoom, viewCenter, hasGoogleMap: Boolean(gmap) }),
    cleanup,
  };
}
