import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { JsonStateStore } from "../src/stateStore.mjs";
import { isProfileActiveWindow, runEvaluationCycle, toKstClock } from "../src/worker.mjs";

test("toKstClock converts UTC ISO into Asia/Seoul weekday and HH:mm", () => {
  // 2026-12-09 22:10 UTC == 2026-12-10 07:10 KST (Thursday = 4)
  const kst = toKstClock("2026-12-09T22:10:00Z");
  assert.equal(kst.dayOfWeek, 4);
  assert.equal(kst.hm, "07:10");
});

test("runEvaluationCycle filters inactive windows and dispatches high-priority FCM data payload", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-worker-"));
  try {
    const store = new JsonStateStore(path.join(dir, "state.json"));
    await store.upsertRoute({
      routeId: "r_a",
      type: "PRIMARY_A",
      displayArea: "수성구 달구벌대로",
      waypoints: [{ lat: 35.858, lng: 128.63 }, { lat: 35.855, lng: 128.53 }],
      linkIds: ["L1"],
    });
    await store.upsertProfile({
      profileId: "p_active",
      deviceToken: "fcm_tok_123",
      activeDays: [4],
      departureTime: "07:40",
      targetArrivalTime: "08:25",
      baselineDurationMin: 40,
      alertThresholdMin: 5,
      bufferMin: 5,
      routeAId: "r_a",
    });
    await store.upsertProfile({
      profileId: "p_afternoon",
      deviceToken: "fcm_tok_456",
      activeDays: [4],
      departureTime: "18:10",
      baselineDurationMin: 40,
      routeAId: "r_a",
    });

    const sentMessages = [];
    const snapshot = {
      status: "OK",
      fetchedAt: "2026-12-09T22:10:00Z", // 07:10 KST (출발 30분 전)
      links: [{ linkId: "L1", roadName: "달구벌대로", speedKmh: 16, travelTimeSec: 3000 }],
      incidents: [],
    };

    assert.equal(isProfileActiveWindow({ activeDays: [4], departureTime: "07:40" }, { dayOfWeek: 4, hm: "07:10" }), true);
    assert.equal(isProfileActiveWindow({ activeDays: [4], departureTime: "18:10" }, { dayOfWeek: 4, hm: "07:10" }), false);

    const report = await runEvaluationCycle({
      store,
      snapshot,
      nowIso: "2026-12-09T22:10:00Z",
      sendFcmFn: async (msg) => {
        sentMessages.push(msg);
        return { messageId: "msg_1" };
      },
    });

    assert.equal(report.processedProfiles, 1);
    assert.equal(report.skippedWindowCount, 1);
    assert.equal(report.dispatchedCount, 1);
    assert.equal(sentMessages[0].android.priority, "high");
    assert.equal(sentMessages[0].data.channelId, "traffic_warning");
    assert.equal(sentMessages[0].data.alertType, "BRIEFING_30");
    assert.equal(sentMessages[0].data.recommendedLeaveAt, "07:30");

    assert.equal(
      isProfileActiveWindow({ watchMode: "IMMEDIATE", departureTime: null, activeDays: [1] }, { dayOfWeek: 4, hm: "23:50" }),
      true
    );
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
