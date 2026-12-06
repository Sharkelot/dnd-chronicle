# Design & Testing Standards (review checklist)

Authoritative references pulled 2026-12-06. The design/functional audit and the
e2e suite are judged against these. Fetch and read the sources before auditing —
they are the contract, not this summary.

## References

- Material Design 3 — layout & adaptive design: https://m3.material.io/foundations/layout/layout-overview/adaptive-design
- Android adaptive apps: https://developer.android.com/develop/adaptive-apps/guides/get-started-with-adaptive-apps
- Window size classes: https://developer.android.com/develop/adaptive-apps/guides/use-window-size-classes
- Accessibility: https://developer.android.com/guide/topics/ui/accessibility/apps
- App architecture: https://developer.android.com/topic/architecture
- Compose testing: https://developer.android.com/develop/ui/compose/testing
- Compose testing common patterns: https://developer.android.com/develop/ui/compose/testing/common-patterns
- Compose testing cheatsheet: https://developer.android.com/develop/ui/compose/testing-cheatsheet
- Instrumented tests / Espresso: https://developer.android.com/training/testing/espresso
- Foreground services: https://developer.android.com/develop/ui/views-components/notifications/prominent-notification

## 1. Material Design 3 (look & feel)

- Use M3 components: TopAppBar, NavigationBar/NavigationRail, Cards, Lists,
  Buttons, FAB, dialogs, snackbars. No ad-hoc chrome when an M3 component fits.
- Color: M3 tonal palettes + dynamic color (Material You) on Android 12+, with a
  fixed branded fallback; full dark theme; contrast-safe pairs.
- Typography: M3 type scale (display/headline/title/body/label), `sp` units only,
  readable at 200% font scale.
- Spacing on a 4/8dp grid; meaningful motion; honor "reduce motion".
- Adaptive layout: window size classes — compact → NavigationBar + single pane;
  medium/expanded → NavigationRail and/or list-detail panes. Must work in
  landscape and on foldables without breakage.

## 2. Accessibility (hard requirements)

- Text contrast ≥ 4.5:1 (≥ 3:1 for large text); UI component contrast ≥ 3:1.
- Touch targets ≥ 48dp.
- Every interactive element: unique `contentDescription` + correct `Role`
  semantics; decorative icons hidden; TalkBack reading order sane.
- Never convey information by color alone; support dynamic font scale; test with
  accessibility checks in the e2e suite where feasible.

## 3. Android architecture & functional correctness (priority)

- Single-activity Compose app; Navigation Compose; ViewModels exposing StateFlow
  (unidirectional data flow); repository layer over Room/DataStore; no business
  logic in composables.
- Recording: foreground service (type `microphone`), ongoing notification with
  actions, partial wake lock only while recording, START_STICKY, audio-focus
  handling, segment durability (crash loses ≤ current segment).
- Every screen: loading, empty, and error states designed — not blank crashes.
- Permissions: runtime mic permission with clear rationale UX; denied-state flow.
- Lifecycle: recording/transcription/notes survive rotation; resume after process
  death; downloads resumable.
- Data control (selling point): app-private storage, export/delete/wipe complete,
  Keystore-backed encrypted settings, no telemetry, backup disabled documented.

## 4. E2E test standards

- Instrumented Compose UI tests: `createAndroidComposeRule<MainActivity>()`,
  semantics-based assertions (no sleeps; use idle/polling with timeouts).
- Deterministic doubles at external boundaries:
  - `Transcriber` test double with canned output;
  - notes pipeline via CLOUD mode pointed at a mock OpenAI-compatible server on
    the host (emulator reaches host at 10.0.2.2) returning fixed JSON;
  - real-Vosk instrumented test (espeak clips) stays as the native-path check;
    MediaPipe local notes cannot run on x86_64 — document, don't fake.
- Each test independent: fresh DB state, cleanup in @After.
- Artifacts per run: JUnit XML, screenshots at key steps, machine-readable run
  manifest (test, verdict, duration, artifact paths).
- Runner: one script boots the headless emulator (AVD `chronicle34`, API 34
  x86_64, KVM), installs app+test APKs, runs `connectedAndroidTest`, collects
  artifacts to `build/e2e-artifacts/<timestamp>/`. Re-runnable, no manual steps.

## 5. Evaluation standards (Gemma 4 judge)

- Judge models (local, free, eval-approved — DO NOT restart or reconfigure these
  services; they are shared with Mem0):
  - text judge: `gemma-4-e4b-it` at http://127.0.0.1:18080 (32K ctx)
  - vision judge: `gemma-4-e4b-it-vision` at http://127.0.0.1:18082 (16K ctx, multimodal)
- Harness: fixed rubric (functional coverage, UX/design quality signals,
  accessibility signals, failure analysis), temperature 0, model+params+prompt
  version recorded in output.
- Give the judge FULL context within the window: rubric + app description +
  per-test evidence + screenshots (downscaled/chunked to fit). The judge must
  cite evidence (test names, artifact paths) in its verdicts.
- Output: machine-readable JSON (per-test verdicts, rubric scores, overall
  score, rationale) + markdown summary. Deterministic enough to diff between runs.
