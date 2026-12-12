# AGENTS.md — Codex / AI Agent Workspace Guide

## Repository Overview
- **Project:** Daegu Traffic Alert (T-800 HUD) — Android (Jetpack Compose + Kotlin) + macOS/Node backend.
- **Current Baseline:** Android `B29` (`android/build-number.txt` = `29`).
- **Always read `HANDOFF.md` first** for current architecture, live endpoints, and prioritized tasks.

## Non-Negotiable Engineering Rules
1. **In-App Live Traffic Map First:** Never bounce the user out to external Google Maps or broken `<iframe>` embeds as the primary map. The in-app 5-layer map (`DaeguMapScreen.kt`) uses Daegu Metropolitan City's official GeoServer WMS (`https://car.daegu.go.kr:8443/geoserver/atms3/wms`, layer `atms3:moct_link`, `EPSG:3857`) overlaid on OSM/CartoDB tiles with OSRM routes, pulsing color-coded pinpoints, and a live rotating GPS pointer.
2. **Zero Fabricated / Late-Night Phantom Alerts:** Never report synthetic congestion or average sparse delay-only lists (`getDelayTrafficInfo`) as whole-route speed. Exclude short signal-wait segments (`dist < 1.0km`) and late-night (`23:00–06:00`) noise from congestion triggers. Always stamp real incident alerts with verifiable official source + time range (`[대구교통센터 HH:mm~HH:mm]`).
3. **Build Numbering & Artifacts:** Single source of truth is `android/build-number.txt`. Use `bash scripts/release-android.sh` to increment the build number, run `:core-domain:test` + `:app:assembleDebug`, and output `dist/DTA-b{N}.apk`.
4. **Minimal Verification:** Run targeted checks (`gradle :core-domain:test :app:assembleDebug --no-daemon -q` for Android; `node --test backend/tests/*.test.mjs` for backend) before committing.
5. **Secrets Safety:** Never commit `.env`, `google-services.json`, API keys, or service-account JSON files.
