import test from "node:test";
import assert from "node:assert/strict";
import {
  buildDailyCalendarPlan,
  extractCommuteFromEvent,
  getKstDateString,
  parseIcsEvents,
} from "../src/calendarSync.mjs";

test("parseIcsEvents unfolds lines and extracts today's KST events", () => {
  const sampleIcs = [
    "BEGIN:VCALENDAR",
    "VERSION:2.0",
    "BEGIN:VEVENT",
    "UID:evt_1",
    "DTSTART;TZID=Asia/Seoul:20261211T103000",
    "DTEND;TZID=Asia/Seoul:20261211T113000",
    "SUMMARY:대구 북구 산격동",
    " LOCATION 미팅",
    "LOCATION:대구광역시 북구 산격동 엑스코",
    "END:VEVENT",
    "BEGIN:VEVENT",
    "UID:evt_other_day",
    "DTSTART;TZID=Asia/Seoul:20261212T090000",
    "SUMMARY:내일 일정",
    "END:VEVENT",
    "END:VCALENDAR",
  ].join("\r\n");

  const events = parseIcsEvents(sampleIcs, "2026-12-11");
  assert.equal(events.length, 1);
  assert.equal(events[0].summary, "대구 북구 산격동LOCATION 미팅");
  assert.equal(events[0].location, "대구광역시 북구 산격동 엑스코");
});

test("extractCommuteFromEvent builds automatic route from arrow or location", () => {
  const explicitArrow = extractCommuteFromEvent(
    {
      id: "e_arrow",
      summary: "범어동 -> 성서공단 현장 점검",
      start: { dateTime: "2026-12-11T14:00:00+09:00" },
    },
    "2026-12-11"
  );
  assert.ok(explicitArrow);
  assert.equal(explicitArrow.displayArea, "수성구(범어동) → 달서구(성서)");
  assert.equal(explicitArrow.targetArrivalTime, "14:00");
  assert.equal(explicitArrow.isAutoRegistered, true);

  const locationOnly = extractCommuteFromEvent(
    {
      id: "e_loc",
      summary: "동대구역 회의",
      location: "동대구역네거리",
      start: { dateTime: "2026-12-11T10:00:00+09:00" },
    },
    "2026-12-11"
  );
  assert.ok(locationOnly);
  assert.equal(locationOnly.displayArea, "수성구(범어동) → 동구(동대구)");
});

test("buildDailyCalendarPlan skips non-Daegu reminders and keeps Daegu trips", () => {
  const plan = buildDailyCalendarPlan(
    [
      {
        id: "1",
        summary: "소방교육 이수",
        start: { dateTime: "2026-12-11T13:00:00+09:00" },
      },
      {
        id: "2",
        summary: "오후 칠곡 거래처 방문",
        location: "대구 북구 칠곡 태전동",
        start: { dateTime: "2026-12-11T15:00:00+09:00" },
      },
    ],
    "2026-12-11"
  );
  assert.equal(plan.eventCount, 2);
  assert.equal(plan.autoRoutes.length, 1);
  assert.equal(plan.autoRoutes[0].displayArea, "대구 북구(산격·침산) → 대구 북구(칠곡)");
  assert.match(getKstDateString("2026-12-10T16:00:00Z"), /^\d{4}-\d{2}-\d{2}$/);
});
