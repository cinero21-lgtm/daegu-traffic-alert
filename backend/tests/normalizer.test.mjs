import test from "node:test";
import assert from "node:assert/strict";
import {
  extractItems,
  normalizeTrafficLinks,
  normalizeIncidents,
  normalizeDaeguPortalDelayLinks,
  collectWithFallback,
} from "../src/normalizer.mjs";

test("extractItems handles single object, array, and null safely", () => {
  assert.deepEqual(extractItems(null), []);
  assert.deepEqual(
    extractItems({ response: { body: { items: { item: { linkId: "L1" } } } } }),
    [{ linkId: "L1" }]
  );
  assert.equal(
    extractItems({ response: { body: { items: { item: [{ linkId: "L1" }, { linkId: "L2" }] } } } }).length,
    2
  );
});

test("normalizeTrafficLinks guards zero/missing speed and computes travelTimeSec", () => {
  const payload = {
    response: {
      body: {
        items: {
          item: [
            { linkId: "156001", roadName: "달구벌대로", speed: 18, distance: 900, status: "03" },
            { linkId: "156002", roadName: "신천대로", speed: 0, distance: 1000 },
          ],
        },
      },
    },
  };

  const links = normalizeTrafficLinks(payload, { fetchedAt: "2026-12-10T07:30:00Z" });
  assert.equal(links.length, 2);
  assert.equal(links[0].travelTimeSec, 180);
  assert.equal(links[0].congestionLevel, "CONGESTED");
  assert.equal(links[1].speedKmh, null);
  assert.equal(links[1].travelTimeSec, null);
});

test("normalizeIncidents maps category, control flag, coordinates, and linkIds", () => {
  const payload = {
    response: {
      body: {
        items: {
          item: {
            inciId: "9901",
            inciTitle: "성서IC 진입로 전면 통제",
            inciType: "2",
            inciGrade: "5",
            inciPlace: "성서IC",
            coordY: "35.851",
            coordX: "128.512",
            stdLinkId: "156001, 156002",
          },
        },
      },
    },
  };

  const incidents = normalizeIncidents(payload);
  assert.equal(incidents.length, 1);
  assert.equal(incidents[0].severity, 5);
  assert.equal(incidents[0].isFullControl, true);
  assert.deepEqual(incidents[0].affectedLinkIds, ["156001", "156002"]);
});

test("collectWithFallback preserves last healthy data and marks DEGRADED on partial failure", async () => {
  const prev = {
    lastHealthyAt: "2026-12-10T07:25:00Z",
    links: [{ linkId: "156001", roadName: "달구벌대로", travelTimeSec: 180 }],
    incidents: [{ incidentId: "daegu_incident_1", source: "daegu_incident", title: "기존 사고" }],
    sourceStatus: { daegu_incident: { updatedAt: "2026-12-10T07:25:00Z" } },
  };

  const res = await collectWithFallback(
    {
      daegu_linkspeed: async () => ({
        links: [{ linkId: "156002", roadName: "신천대로", travelTimeSec: 120 }],
        incidents: [],
      }),
      daegu_incident: async () => {
        throw new Error("HTTP_503");
      },
    },
    prev,
    "2026-12-10T07:30:00Z"
  );

  assert.equal(res.status, "DEGRADED");
  assert.equal(res.links.length, 2);
  assert.equal(res.incidents.length, 1);
  assert.equal(res.sourceStatus.daegu_incident.ok, false);
});

test("normalizeIncidents maps ITS eventType cor/acc codes and roadName", () => {
  const itsPayload = {
    response: {
      header: { resultCode: "0", resultMsg: "NORMAL SERVICE" },
      body: {
        items: [
          {
            eventId: "its_99",
            eventType: "cor",
            roadName: "경부선 북대구IC 부근",
            message: "갓길 포장 작업",
            coordY: "35.910",
            coordX: "128.590",
          },
        ],
      },
    },
  };
  const incidents = normalizeIncidents(itsPayload, { source: "its_event" });
  assert.equal(incidents.length, 1);
  assert.equal(incidents[0].category, "CONSTRUCTION");
  assert.equal(incidents[0].locationText, "경부선 북대구IC 부근");
});

test("normalizeDaeguPortalDelayLinks and normalizeIncidents handle car.daegu.go.kr schema", () => {
  const delayPayload = {
    result: [
      { sectionNm: "경대교교차로-동침산네거리", sectionInfoCd: "03", sectionInfo: "정체", dist: 0.4, linkPasngHr: 2 },
    ],
  };
  const links = normalizeDaeguPortalDelayLinks(delayPayload, { fetchedAt: "2026-12-11T13:00:00Z" });
  assert.equal(links.length, 1);
  assert.equal(links[0].speedKmh, 12);
  assert.equal(links[0].congestionLevel, "CONGESTED");

  const outbreakPayload = {
    result: [
      {
        incidentid: "L93177183276",
        incidenttitle: "<사고> 달구벌대로 반월당네거리 2차로 교통사고",
        incidentinfo: "주의운전",
        incidentcodeInfoKo: "사고",
        location: "대구광역시 중구 달구벌대로 지하 2100",
        coordx: 128.5937531,
        coordy: 35.8656899,
        startdateFull: "2026-12-11 22:02:00",
      },
    ],
  };
  const incs = normalizeIncidents(outbreakPayload, { source: "daegu_portal_outbreak" });
  assert.equal(incs.length, 1);
  assert.equal(incs[0].category, "ACCIDENT");
  assert.equal(incs[0].lat, 35.8656899);
  assert.equal(incs[0].lng, 128.5937531);
});
