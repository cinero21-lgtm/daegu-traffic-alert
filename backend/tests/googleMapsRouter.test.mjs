import test from "node:test";
import assert from "node:assert/strict";
import { decodeGooglePolyline, queryGoogleDirectionsRoute } from "../src/googleMapsRouter.mjs";
import { findFastestCarRoute } from "../src/router.mjs";

test("decodeGooglePolyline decodes standard encoded polyline into lat/lng waypoints", () => {
  // Google official example polyline "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
  const pts = decodeGooglePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@");
  assert.equal(pts.length, 3);
  assert.ok(Math.abs(pts[0].lat - 38.5) < 0.01);
  assert.ok(Math.abs(pts[0].lng - -120.2) < 0.01);
});

test("queryGoogleDirectionsRoute extracts traffic-aware duration, surge tag, and selects fastest route", async () => {
  const mockFetch = async (url) => {
    if (url.includes("/place/textsearch/json")) {
      return {
        ok: true,
        json: async () => ({
          status: "OK",
          results: [
            {
              place_id: "pl_exco",
              name: "엑스코(EXCO)",
              formatted_address: "대구광역시 북구 엑스코로 10",
              geometry: { location: { lat: 35.907, lng: 128.612 } },
            },
          ],
        }),
      };
    }
    return {
      ok: true,
      json: async () => ({
        status: "OK",
        routes: [
          {
            summary: "신천대로",
            overview_polyline: { points: "_p~iF~ps|U_ulLnnqC" },
            legs: [
              {
                distance: { value: 9200 },
                duration: { value: 1200 },           // 20m normal
                duration_in_traffic: { value: 2100 }, // 35m (+15m TRAFFIC_SURGE)
                steps: [{ html_instructions: "<b>신천대로</b> 북쪽 방면" }],
              },
            ],
          },
          {
            summary: "동대구로·복현로",
            overview_polyline: { points: "_p~iF~ps|U_ulLnnqC" },
            legs: [
              {
                distance: { value: 9800 },
                duration: { value: 1320 },           // 22m normal
                duration_in_traffic: { value: 1500 }, // 25m (+3m CLEAR) -> fastest!
                steps: [{ html_instructions: "<b>동대구로</b> 진입" }],
              },
            ],
          },
        ],
      }),
    };
  };

  const res = await findFastestCarRoute({
    originText: "범어동",
    destinationText: "엑스코",
    departureTime: "08:00",
    googleMapsApiKey: "DUMMY_GMAPS_KEY",
    fetchFn: mockFetch,
  });

  assert.equal(res.ok, true);
  assert.equal(res.engine, "GOOGLE_MAPS_LIVE_TRAFFIC");
  assert.equal(res.fastest.summary, "동대구로·복현로");
  assert.equal(res.fastest.estimatedMin, 25);
  assert.equal(res.etaHm, "08:25");
  assert.equal(res.savedMinutesVsAlt, 10);
  assert.equal(res.alternative.causeTag, "TRAFFIC_SURGE");
});
