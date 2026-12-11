import test from "node:test";
import assert from "node:assert/strict";
import { createRoadEventDetector, haversineKm } from "../../desktop/web/modules/roadEventDetector.mjs";
import { createAlertCardStack } from "../../desktop/web/modules/alertCardStack.mjs";
import fs from "node:fs";
import path from "node:path";
import { createLocationTracker, DEFAULT_DAEGU_CENTER } from "../../desktop/web/modules/locationTracker.mjs";
import { buildPointerSvgHtml, createDrivingMapController } from "../../desktop/web/modules/drivingMapController.mjs";

test("roadEventDetector detects new incidents, speed-drop sudden congestion, and enforces 15m cooldown", () => {
  let fakeNow = 1_700_000_000_000;
  const detector = createRoadEventDetector({
    cooldownMs: 15 * 60 * 1000,
    nowFn: () => fakeNow,
  });

  const userPos = { lat: 35.859, lng: 128.626 };
  const initialFeed = {
    fetchedAt: "2026-12-11T08:00:00Z",
    links: [{ linkId: "L1", roadName: "신천대로 수성교", speedKmh: 44, congestionLevel: "SMOOTH" }],
    incidents: [
      {
        incidentId: "its_acc_1",
        category: "ACCIDENT",
        title: "2차로 추돌 사고",
        locationText: "범어네거리",
        lat: 35.869,
        lng: 128.626,
        isActive: true,
      },
    ],
  };

  const firstEvents = detector.processFeed(initialFeed, userPos);
  assert.equal(firstEvents.length, 1);
  assert.equal(firstEvents[0].badge, "사고");
  assert.equal(firstEvents[0].severity, "danger");
  assert.equal(firstEvents[0].distanceKm, haversineKm(35.859, 128.626, 35.869, 128.626));

  // 동일 이벤트 + 급격한 속도 저하(44 -> 12km/h) + 신규 공사
  fakeNow += 60_000;
  const secondFeed = {
    fetchedAt: "2026-12-11T08:01:00Z",
    links: [{ linkId: "L1", roadName: "신천대로 수성교", speedKmh: 12, congestionLevel: "CONGESTED" }],
    incidents: [
      initialFeed.incidents[0],
      {
        incidentId: "its_const_2",
        category: "CONSTRUCTION",
        title: "도로 포장 공사",
        locationText: "침산교",
        lat: 35.8948,
        lng: 128.5912,
        isActive: true,
      },
    ],
  };

  const secondEvents = detector.processFeed(secondFeed, userPos);
  assert.equal(secondEvents.length, 2);
  assert.equal(secondEvents[0].badge, "공사·통제");
  assert.equal(secondEvents[0].severity, "caution");
  assert.equal(secondEvents[1].badge, "급정체");
  assert.equal(secondEvents[1].severity, "orange");

  // 쿨다운 내 동일 링크 급정체 재감지 시 억제 확인
  fakeNow += 120_000;
  const thirdEvents = detector.processFeed(secondFeed, userPos);
  assert.equal(thirdEvents.length, 0);
});

test("alertCardStack keeps max 3 cards, auto-dismisses, and cleans up timers", async () => {
  const stack = createAlertCardStack({ doc: null, maxCards: 3, autoDismissMs: 80 });
  stack.push({ id: "c1", badge: "사고", severity: "danger", roadName: "R1", summary: "S1" });
  stack.push({ id: "c2", badge: "급정체", severity: "orange", roadName: "R2", summary: "S2" });
  stack.push({ id: "c3", badge: "공사·통제", severity: "caution", roadName: "R3", summary: "S3" });
  stack.push({ id: "c4", badge: "사고", severity: "danger", roadName: "R4", summary: "S4" });

  assert.deepEqual(
    stack.getCards().map((c) => c.id),
    ["c2", "c3", "c4"]
  );

  stack.pauseCard("c2");
  await new Promise((r) => setTimeout(r, 120));
  assert.equal(stack.getCards().some((c) => c.id === "c2"), true, "paused card stays visible");

  stack.destroy();
  assert.equal(stack.getCards().length, 0);
});

test("locationTracker falls back to Daegu center and clears watchPosition on cleanup", async () => {
  let clearedId = null;
  const tracker = createLocationTracker({
    geo: {
      getCurrentPosition: (_ok, err) => err({ code: 1, message: "PERMISSION_DENIED" }),
      watchPosition: () => 42,
      clearWatch: (id) => { clearedId = id; },
    },
  });

  const pos = await tracker.acquireInitialPosition(200);
  assert.equal(pos.lat, DEFAULT_DAEGU_CENTER.lat);
  assert.equal(pos.lng, DEFAULT_DAEGU_CENTER.lng);
  assert.equal(pos.isFallback, true);

  tracker.startWatch();
  assert.equal(tracker.isWatching(), true);
  tracker.pauseFollow();
  assert.equal(tracker.isAutoFollow(), false);
  tracker.resumeFollow();
  assert.equal(tracker.isAutoFollow(), true);

  tracker.cleanup();
  assert.equal(clearedId, 42);
  assert.equal(tracker.isWatching(), false);
  assert.equal(DEFAULT_DAEGU_CENTER.lat, 35.8589);
  assert.equal(DEFAULT_DAEGU_CENTER.lng, 128.6306);

  const arrowSvg = buildPointerSvgHtml("ARROW", 90);
  const carSvg = buildPointerSvgHtml("CAR", 180);
  assert.match(arrowSvg, /rotate\(90 28 28\)/);
  assert.match(carSvg, /rotate\(180 28 28\)/);
});

test("locationTracker resolves within 1.5s even when geolocation hangs", async () => {
  const tracker = createLocationTracker({
    geo: {
      getCurrentPosition: () => {
        // 의도적 무응답(무한 대기 시뮬레이션)
      },
    },
  });
  const t0 = Date.now();
  const pos = await tracker.acquireInitialPosition(250);
  const elapsed = Date.now() - t0;
  assert.equal(pos.isFallback, true);
  assert.equal(pos.lat, 35.8589);
  assert.equal(pos.lng, 128.6306);
  assert.ok(elapsed < 1000, `Expected fast fallback (<1000ms), got ${elapsed}ms`);
});

test("drivingMapController supports NAVI/MAP view modes, zoom, CAR/ARROW toggle, and CSS overlay pass-through", () => {
  const ctrl = createDrivingMapController();
  assert.equal(ctrl.getState().viewMode, "NAVI");
  ctrl.setViewMode("MAP");
  assert.equal(ctrl.getState().viewMode, "MAP");
  assert.equal(ctrl.getState().zoom, 13);

  ctrl.setViewMode("NAVI");
  assert.equal(ctrl.getState().viewMode, "NAVI");
  assert.equal(ctrl.getState().zoom, 17);

  assert.equal(ctrl.adjustZoom(-1), 16);
  assert.equal(ctrl.setPointerStyle("CAR"), "CAR");
  assert.equal(ctrl.setPointerStyle("ARROW"), "ARROW");

  const css = fs.readFileSync(path.resolve("desktop/web/styles.css"), "utf8");
  assert.match(css, /\.map-floating-alerts\s*\{[^}]*pointer-events:\s*none;/s);
  assert.match(css, /\.map-alert-card\s*\{[^}]*pointer-events:\s*auto;/s);
});
