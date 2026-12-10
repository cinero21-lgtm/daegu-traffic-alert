/**
 * 2단계 데이터 실증용 CLI: 발급받은 API 키를 환경변수에 넣고 실행하면
 * 실제 대구 교통소통·돌발 API를 1회 호출해 정규화 결과 요약과 샘플을 저장한다.
 */
import fs from "node:fs";
import path from "node:path";
import { runLiveCollection } from "../src/collector.mjs";

async function main() {
  const snapshot = await runLiveCollection(process.env, null);
  const outDir = path.resolve(process.cwd(), "samples");
  fs.mkdirSync(outDir, { recursive: true });
  const outPath = path.join(outDir, "latest-live-snapshot.json");
  fs.writeFileSync(outPath, JSON.stringify(snapshot, null, 2), "utf-8");

  console.log(`STATUS=${snapshot.status} LINKS=${snapshot.links.length} INCIDENTS=${snapshot.incidents.length}`);
  for (const [name, st] of Object.entries(snapshot.sourceStatus)) {
    console.log(`SOURCE ${name}: ok=${st.ok} err=${st.error ?? "none"}`);
  }
  if (snapshot.status === "OUTAGE") {
    process.exitCode = 1;
  }
}

main();
