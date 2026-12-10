/**
 * 대구 대표 출퇴근 축 프리셋 (Android DaeguRoutePresets.kt와 동일 좌표·링크 구조)
 */
export const DAEGU_PRESETS = Object.freeze([
  {
    id: "suseong_dalseo",
    label: "수성구(범어) → 달서구(성서)",
    baselineDurationMin: 40,
    routeA: {
      routeId: "preset_suseong_a",
      type: "PRIMARY_A",
      displayArea: "달구벌대로 직통",
      waypoints: [
        { name: "범어네거리", lat: 35.8590, lng: 128.6260 },
        { name: "반월당네거리", lat: 35.8647, lng: 128.5933 },
        { name: "두류네거리", lat: 35.8565, lng: 128.5540 },
        { name: "성서IC", lat: 35.8515, lng: 128.5120 },
      ],
      linkIds: ["DG_A1", "DG_A2", "DG_A3"],
    },
    routeB: {
      routeId: "preset_suseong_b",
      type: "ALT_B",
      displayArea: "상동교·앞산순환로 우회",
      waypoints: [
        { name: "범어네거리", lat: 35.8590, lng: 128.6260 },
        { name: "상동교", lat: 35.8390, lng: 128.6060 },
        { name: "앞산순환로", lat: 35.8340, lng: 128.5670 },
        { name: "성서IC", lat: 35.8515, lng: 128.5120 },
      ],
      linkIds: ["DG_B1", "DG_B2", "DG_B3"],
    },
  },
  {
    id: "buk_dong",
    label: "북구(칠곡) → 동구(혁신도시)",
    baselineDurationMin: 45,
    routeA: {
      routeId: "preset_buk_a",
      type: "PRIMARY_A",
      displayArea: "칠곡·복현·방촌 축",
      waypoints: [
        { name: "칠곡 태전", lat: 35.9320, lng: 128.5540 },
        { name: "복현오거리", lat: 35.9010, lng: 128.6080 },
        { name: "방촌역", lat: 35.8790, lng: 128.6650 },
        { name: "혁신도시", lat: 35.8780, lng: 128.7290 },
      ],
      linkIds: ["DG_C1", "DG_C2", "DG_C3"],
    },
    routeB: {
      routeId: "preset_buk_b",
      type: "ALT_B",
      displayArea: "동명·팔공 외곽 우회",
      waypoints: [
        { name: "칠곡 태전", lat: 35.9320, lng: 128.5540 },
        { name: "동명·파군재", lat: 35.9150, lng: 128.6360 },
        { name: "혁신도시", lat: 35.8780, lng: 128.7290 },
      ],
      linkIds: ["DG_D1", "DG_D2"],
    },
  },
]);
