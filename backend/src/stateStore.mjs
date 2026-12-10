import fs from "node:fs";
import path from "node:path";

/**
 * Firestore 컬렉션 구조(snapshots, profiles, routes, routeStates, alertLogs)와
 * 동일한 비동기 인터페이스를 제공하는 로컬 파일 영속 상태 저장소.
 * 실운영 Cloud Functions에서는 동일 메서드를 Firestore SDK 어댑터로 교체한다.
 */
export class JsonStateStore {
  constructor(filePath) {
    this.filePath = filePath;
    this.data = this._load();
  }

  _empty() {
    return {
      latestSnapshot: null,
      lastHealthySnapshot: null,
      consecutiveApiFailures: 0,
      profiles: {},
      routes: {},
      routeStates: {},
      alertLogs: {},
      alertHistory: [],
      pendingNotifications: [],
      calendarPlan: null,
      samsungDevice: {
        googleAccount: "cinero21@gmail.com",
        deviceLabel: "삼성 갤럭시 폰",
        fcmToken: "",
        lastPushAt: null,
        lastPushStatus: null,
      },
    };
  }

  _load() {
    try {
      if (!fs.existsSync(this.filePath)) return this._empty();
      const raw = fs.readFileSync(this.filePath, "utf-8");
      const parsed = JSON.parse(raw);
      return { ...this._empty(), ...parsed };
    } catch {
      return this._empty();
    }
  }

  _flush() {
    fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
    const tmp = `${this.filePath}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), "utf-8");
    fs.renameSync(tmp, this.filePath);
  }

  async getLatestSnapshot() {
    return this.data.latestSnapshot;
  }

  async getLastHealthySnapshot() {
    return this.data.lastHealthySnapshot;
  }

  async saveSnapshot(snapshot) {
    this.data.latestSnapshot = snapshot;
    if (snapshot.status === "OK") {
      this.data.lastHealthySnapshot = snapshot;
      this.data.consecutiveApiFailures = 0;
    } else if (snapshot.status === "OUTAGE") {
      this.data.consecutiveApiFailures += 1;
    }
    this._flush();
  }

  async upsertProfile(profile) {
    this.data.profiles[profile.profileId] = profile;
    this._flush();
  }

  async deleteProfile(profileId) {
    delete this.data.profiles[profileId];
    delete this.data.routeStates[profileId];
    for (const key of Object.keys(this.data.alertLogs)) {
      if (key.startsWith(`${profileId}_`)) delete this.data.alertLogs[key];
    }
    this.data.alertHistory = (this.data.alertHistory ?? []).filter((a) => a.profileId !== profileId);
    this.data.pendingNotifications = (this.data.pendingNotifications ?? []).filter((n) => n.profileId !== profileId);
    this._flush();
  }

  async upsertRoute(route) {
    this.data.routes[route.routeId] = route;
    this._flush();
  }

  async listProfiles() {
    return Object.values(this.data.profiles);
  }

  async getRoute(routeId) {
    return routeId ? this.data.routes[routeId] ?? null : null;
  }

  async getRouteState(profileId) {
    return this.data.routeStates[profileId] ?? null;
  }

  async saveRouteState(profileId, state) {
    this.data.routeStates[profileId] = state;
    this._flush();
  }

  async getAlertLogsMap(profileId) {
    const map = new Map();
    for (const [k, v] of Object.entries(this.data.alertLogs)) {
      if (k.startsWith(`${profileId}_`)) map.set(k, v);
    }
    return map;
  }

  async appendAlertLogs(entries) {
    if (!entries?.length) return;
    if (!Array.isArray(this.data.alertHistory)) this.data.alertHistory = [];
    for (const entry of entries) {
      this.data.alertLogs[entry.alertKey] = entry;
      this.data.alertHistory.unshift(entry);
    }
    this.data.alertHistory = this.data.alertHistory.slice(0, 100);
    this._flush();
  }

  async listAlertHistory(profileId = null) {
    const list = this.data.alertHistory ?? [];
    return profileId ? list.filter((a) => a.profileId === profileId) : list;
  }

  async enqueueNotification(payload) {
    if (!Array.isArray(this.data.pendingNotifications)) this.data.pendingNotifications = [];
    this.data.pendingNotifications.push(payload);
    this.data.pendingNotifications = this.data.pendingNotifications.slice(-20);
    this._flush();
  }

  async drainNotifications() {
    const items = this.data.pendingNotifications ?? [];
    if (items.length > 0) {
      this.data.pendingNotifications = [];
      this._flush();
    }
    return items;
  }

  async getCalendarPlan() {
    return this.data.calendarPlan ?? null;
  }

  async saveCalendarPlan(plan) {
    this.data.calendarPlan = plan;
    this._flush();
  }

  async purgeStaleCalendarProfiles(activeDate) {
    const keepPrefix = `p_cal_${activeDate}_`;
    let changed = false;
    for (const id of Object.keys(this.data.profiles)) {
      if (id.startsWith("p_cal_") && !id.startsWith(keepPrefix)) {
        delete this.data.profiles[id];
        delete this.data.routeStates[id];
        changed = true;
      }
    }
    if (changed) this._flush();
  }

  async getSamsungDevice() {
    return (
      this.data.samsungDevice ?? {
        googleAccount: "cinero21@gmail.com",
        deviceLabel: "삼성 갤럭시 폰",
        fcmToken: "",
        lastPushAt: null,
        lastPushStatus: null,
      }
    );
  }

  async saveSamsungDevice(device) {
    const prev = await this.getSamsungDevice();
    this.data.samsungDevice = { ...prev, ...device };
    this._flush();
    return this.data.samsungDevice;
  }
}
