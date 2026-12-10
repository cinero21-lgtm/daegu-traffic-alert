/**
 * 대구 대표 출퇴근 축 프리셋 (주 이용 경로: 오전 수성구 범어동 → 대구 북구 / 오후 북구 → 수성구 범어동)
 */
export const DAEGU_PRESETS = Object.freeze([
  {
    id: "beomeo_to_buk_am",
    direction: "AM",
    profileId: "p_am_beomeo_buk",
    label: "오전 출근 | 수성구(범어동) → 대구 북구",
    departureTime: "07:40",
    targetArrivalTime: "08:15",
    baselineDurationMin: 30,
    routeA: {
      routeId: "preset_beomeo_buk_a",
      type: "PRIMARY_A",
      useSpeedProbe: true,
      displayArea: "신천대로 북행 축 (범어→수성교→침산교→북구)",
      waypoints: [
        { name: "범어동(범어네거리)", lat: 35.8590, lng: 128.6260 },
        { name: "수성교(신천대로)", lat: 35.8624, lng: 128.6062 },
        { name: "도청교·경대교", lat: 35.8878, lng: 128.6036 },
        { name: "침산교", lat: 35.8948, lng: 128.5912 },
        { name: "북구(산격·칠곡방면)", lat: 35.9080, lng: 128.5830 },
      ],
      linkIds: ["1500001900", "1500002000", "1500003900", "1500004000", "1500024300", "1540020700"],
    },
    routeB: {
      routeId: "preset_beomeo_buk_b",
      type: "ALT_B",
      useSpeedProbe: true,
      displayArea: "동대구로·복현오거리 우회 (범어→동대구→아양교→북구)",
      waypoints: [
        { name: "범어동(범어네거리)", lat: 35.8590, lng: 128.6260 },
        { name: "동대구역네거리", lat: 35.8778, lng: 128.6285 },
        { name: "아양교·큰고개", lat: 35.8902, lng: 128.6280 },
        { name: "복현오거리", lat: 35.9010, lng: 128.6080 },
        { name: "북구(산격·칠곡방면)", lat: 35.9080, lng: 128.5830 },
      ],
      linkIds: ["1510033800", "1510033900", "1510007302", "1540039702", "1540039703"],
    },
  },
  {
    id: "buk_to_beomeo_pm",
    direction: "PM",
    profileId: "p_pm_buk_beomeo",
    label: "오후 퇴근 | 대구 북구 → 수성구(범어동)",
    departureTime: "18:10",
    targetArrivalTime: "18:45",
    baselineDurationMin: 30,
    routeA: {
      routeId: "preset_buk_beomeo_a",
      type: "PRIMARY_A",
      useSpeedProbe: true,
      displayArea: "신천대로 남행 축 (북구→침산교→수성교→범어동)",
      waypoints: [
        { name: "북구(산격·침산)", lat: 35.9080, lng: 128.5830 },
        { name: "침산교", lat: 35.8948, lng: 128.5912 },
        { name: "도청교·신천동로", lat: 35.8878, lng: 128.6036 },
        { name: "수성교", lat: 35.8624, lng: 128.6062 },
        { name: "수성구(범어동)", lat: 35.8590, lng: 128.6260 },
      ],
      linkIds: ["1540020800", "1500024400", "1500004900", "1500005000", "1500044500", "1500044600"],
    },
    routeB: {
      routeId: "preset_buk_beomeo_b",
      type: "ALT_B",
      useSpeedProbe: true,
      displayArea: "복현오거리·동대구로 우회 (북구→복현→동대구→범어동)",
      waypoints: [
        { name: "북구(산격·침산)", lat: 35.9080, lng: 128.5830 },
        { name: "복현오거리", lat: 35.9010, lng: 128.6080 },
        { name: "아양교·큰고개", lat: 35.8902, lng: 128.6280 },
        { name: "동대구역네거리", lat: 35.8778, lng: 128.6285 },
        { name: "수성구(범어동)", lat: 35.8590, lng: 128.6260 },
      ],
      linkIds: ["1540039801", "1540039803", "1510007402", "1510034601", "1510034701"],
    },
  },
]);
