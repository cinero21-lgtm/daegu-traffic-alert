/**
 * Android SDK/Gradle 데몬이 차단된 환경에서 매니페스트 권한 정책, T-800 토큰,
 * Kotlin 소스 구조 및 도메인 상수 정합성을 정적 검증한다.
 */
import fs from "node:fs";
import path from "node:path";
import assert from "node:assert/strict";

const root = path.resolve(process.cwd(), "android");

// 1. AndroidManifest 정책 검증 (주석 제거 후 백그라운드 위치 권한 전면 금지, 포그라운드 주행 위치 허용)
const manifestRaw = fs.readFileSync(path.join(root, "app/src/main/AndroidManifest.xml"), "utf-8");
const manifest = manifestRaw.replace(/<!--[\s\S]*?-->/g, "");
assert.equal(manifest.includes("ACCESS_BACKGROUND_LOCATION"), false, "Forbidden background location permission found");
assert.equal(manifest.includes("ACCESS_FINE_LOCATION"), true, "Foreground ACCESS_FINE_LOCATION missing");
assert.equal(manifest.includes("POST_NOTIFICATIONS"), true, "POST_NOTIFICATIONS missing");
assert.equal(manifest.includes("com.kakao.vectormap.APP_KEY"), true, "Kakao Map key meta-data missing");
assert.equal(manifest.includes(".fcm.TrafficFcmService"), true, "TrafficFcmService missing");
assert.equal(manifest.includes(".widget.TrafficWidgetReceiver"), true, "TrafficWidgetReceiver missing");

// 2. T-800 디자인 토큰 검증 (아이보리/둥근 카드 금지)
const theme = fs.readFileSync(
  path.join(root, "app/src/main/java/com/daegu/trafficalert/ui/theme/T800Theme.kt"),
  "utf-8"
);
assert.equal(theme.includes("0xFF0B0E13"), true, "T800 BgPrimary missing");
assert.equal(theme.includes("0xFF00C2D1"), true, "T800 HudCyan missing");
assert.equal(theme.includes("0xFFE10600"), true, "T800 HudDanger missing");
assert.equal(theme.includes("RoundedCornerShape"), false, "Forbidden RoundedCornerShape found in T800Theme");

// 3. 도메인 상수 일치 검증 (백엔드 constants.mjs와 동일 기준)
const domain = fs.readFileSync(
  path.join(root, "core-domain/src/main/kotlin/com/daegu/trafficalert/domain/TrafficModels.kt"),
  "utf-8"
);
assert.equal(domain.includes("deltaMin >= 20"), true, "DANGER threshold 20 missing");
assert.equal(domain.includes("deltaMin >= 10"), true, "WARNING threshold 10 missing");
assert.equal(domain.includes("deltaMin >= 5"), true, "CAUTION threshold 5 missing");

// 4. 모든 Kotlin 파일 괄호 균형 및 package 헤더 검증
function walkKt(dir) {
  const out = [];
  for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) out.push(...walkKt(full));
    else if (ent.name.endsWith(".kt")) out.push(full);
  }
  return out;
}

const ktFiles = walkKt(root);
assert.ok(ktFiles.length >= 4, `Expected >=4 Kotlin files, got ${ktFiles.length}`);
for (const file of ktFiles) {
  const src = fs.readFileSync(file, "utf-8");
  assert.match(src, /^package\s+com\.daegu\.trafficalert/, `Missing package in ${file}`);
  let braces = 0;
  for (const ch of src) {
    if (ch === "{") braces += 1;
    else if (ch === "}") braces -= 1;
    assert.ok(braces >= 0, `Unmatched closing brace in ${file}`);
  }
  assert.equal(braces, 0, `Unclosed brace in ${file}`);
}

// 5. 필수 T-800 이미지 리소스 실존 여부 검증
const resDrawables = new Set(
  fs.readdirSync(path.join(root, "app/src/main/res/drawable-nodpi"))
    .map((f) => f.replace(/\.(png|webp|jpg)$/i, ""))
);
for (const reqDrawable of [
  "bg_splash_t800",
  "bg_dashboard_t800",
  "card_danger_eye",
  "card_normal_hud",
  "state_error_pistons",
  "widget_skull_mini",
]) {
  assert.equal(resDrawables.has(reqDrawable), true, `Missing drawable asset: ${reqDrawable}`);
}
assert.equal(
  fs.existsSync(path.join(root, "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png")),
  true,
  "Missing mipmap-xxxhdpi/ic_launcher.png"
);
assert.equal(
  fs.existsSync(path.join(root, "app/src/main/res/values/strings.xml")),
  true,
  "Missing values/strings.xml"
);
assert.equal(
  fs.existsSync(path.join(root, "app/src/main/res/xml/network_security_config.xml")),
  true,
  "Missing xml/network_security_config.xml"
);
assert.equal(
  fs.existsSync(path.join(root, "app/proguard-rules.pro")),
  true,
  "Missing proguard-rules.pro"
);

for (const file of ktFiles) {
  const src = fs.readFileSync(file, "utf-8");
  assert.equal(src.includes("TODO"), false, `Unresolved TODO found in ${file}`);
}

console.log(`ANDROID_SPEC_OK files=${ktFiles.length} drawables=${resDrawables.size}`);
