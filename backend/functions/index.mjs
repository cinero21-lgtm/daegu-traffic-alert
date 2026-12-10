/**
 * Firebase Cloud Functions v2 배포용 진입점 (의존성: firebase-admin, firebase-functions)
 * 실제 배포 시 `backend/package.json`에 firebase-admin / firebase-functions를 추가해 사용한다.
 */
import { runLiveCollection } from "../src/collector.mjs";
import { runEvaluationCycle } from "../src/worker.mjs";

/**
 * Firestore 기반 상태 저장소 어댑터 (Cloud Functions 런타임용)
 */
export function createFirestoreStore(db) {
  const metaDoc = db.collection("system").doc("traffic_meta");
  return {
    async getLastHealthySnapshot() {
      const snap = await metaDoc.get();
      return snap.exists ? snap.data().lastHealthySnapshot ?? null : null;
    },
    async saveSnapshot(snapshot) {
      const update = { latestSnapshot: snapshot, updatedAt: snapshot.fetchedAt };
      if (snapshot.status === "OK") update.lastHealthySnapshot = snapshot;
      await metaDoc.set(update, { merge: true });
    },
    async listProfiles() {
      const q = await db.collection("commute_profiles").get();
      return q.docs.map((d) => ({ profileId: d.id, ...d.data() }));
    },
    async getRoute(routeId) {
      if (!routeId) return null;
      const d = await db.collection("routes").doc(routeId).get();
      return d.exists ? { routeId: d.id, ...d.data() } : null;
    },
    async getRouteState(profileId) {
      const d = await db.collection("user_route_states").doc(profileId).get();
      return d.exists ? d.data() : null;
    },
    async saveRouteState(profileId, state) {
      await db.collection("user_route_states").doc(profileId).set(state);
    },
    async getAlertLogsMap(profileId) {
      const q = await db.collection("alert_logs").where("profileId", "==", profileId).get();
      const map = new Map();
      for (const doc of q.docs) map.set(doc.id, doc.data());
      return map;
    },
    async appendAlertLogs(entries) {
      if (!entries?.length) return;
      const batch = db.batch();
      for (const entry of entries) {
        const ref = db.collection("alert_logs").doc(entry.alertKey);
        batch.set(ref, entry, { merge: true });
      }
      await batch.commit();
    },
  };
}

/**
 * 2분 주기 스케줄 수집·판정·FCM 발송 핸들러 본체
 */
export async function scheduledTrafficTick({ db, messaging, env = process.env }) {
  const store = createFirestoreStore(db);
  const prevHealthy = await store.getLastHealthySnapshot();
  const snapshot = await runLiveCollection(env, prevHealthy);
  return runEvaluationCycle({
    store,
    snapshot,
    sendFcmFn: async (msg) => ({ messageId: await messaging.send(msg) }),
  });
}
