import test from "node:test";
import assert from "node:assert/strict";
import { findFastestCarRoute, resolveDaeguPlace } from "../src/router.mjs";

test("findFastestCarRoute avoids full-control congested highway and selects faster bypass", async () => {
  const links = [
    // 경로 1 (범어네거리 1500000100 -> N_MID_A -> 엑스코 1540020901): 전면 통제 또는 극심한 정체
    { linkId: "L_A1", startNodeId: "1500000100", endNodeId: "N_MID_A", roadName: "신천대로", speedKmh: 6, travelTimeSec: 1800 },
    { linkId: "L_A2", startNodeId: "N_MID_A", endNodeId: "1540020901", roadName: "유통단지로", speedKmh: 10, travelTimeSec: 1200 },
    // 경로 2 (범어네거리 1500000100 -> N_MID_B -> 엑스코 1540020901): 소통 원활 최단시간 (총 15분)
    { linkId: "L_B1", startNodeId: "1500000100", endNodeId: "N_MID_B", roadName: "동대구로", speedKmh: 45, travelTimeSec: 480 },
    { linkId: "L_B2", startNodeId: "N_MID_B", endNodeId: "1540020901", roadName: "복현로", speedKmh: 40, travelTimeSec: 420 },
  ];

  const incidents = [
    {
      incidentId: "inc_block_a",
      category: "CONTROL",
      severity: 5,
      locationText: "신천대로 전면 통제",
      affectedLinkIds: ["L_A1"],
      isFullControl: true,
    },
  ];

  const res = await findFastestCarRoute({
    originText: "범어동",
    destinationText: "엑스코",
    departureTime: "08:00",
    links,
    incidents,
  });

  assert.equal(res.ok, true);
  assert.equal(res.engine, "ITS_LIVE_GRAPH_DIJKSTRA");
  assert.deepEqual(res.fastest.roadSequence, ["동대구로", "복현로"]);
  assert.equal(res.fastest.estimatedMin, 15);
  assert.equal(res.etaHm, "08:15");
});

test("resolveDaeguPlace falls back to live roadName matching for arbitrary Daegu roads", () => {
  const place = resolveDaeguPlace("태전로", [
    { linkId: "X1", startNodeId: "N1", endNodeId: "N2", roadName: "태전로" },
  ]);
  assert.ok(place);
  assert.equal(place.matchType, "LIVE_ROAD_NAME");
  assert.deepEqual(place.nodeIds, ["N1", "N2"]);
});

test("findFastestCarRoute supports GPS coordinates origin and corridor fallback when live graph is empty", async () => {
  const res = await findFastestCarRoute({
    originText: "35.8601,128.6245",
    destinationText: "엑스코",
    links: [],
  });
  assert.equal(res.ok, true);
  assert.equal(res.engine, "DAEGU_CORRIDOR_FALLBACK");
  assert.equal(res.origin.label, "내 현재 위치");
  assert.ok(res.fastest.waypoints.length >= 2);
});
