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
  - Concrete (m3-compose): dynamic color is available on Android 12+
    (`Build.VERSION.SDK_INT >= Build.VERSION_CODES.S`). Use
    `dynamicDarkColorScheme(LocalContext.current)` / `dynamicLightColorScheme(...)`
    when available, else fall back to a custom `darkColorScheme(...)` /
    `lightColorScheme(...)`. Pick the scheme with `isSystemInDarkTheme()`.
  - Concrete: the no-arg `MaterialTheme { }` uses the default **light** scheme and
    does **not** follow the system dark setting; dark-theme support requires passing
    an explicit `colorScheme`. Audit: does the app read `isSystemInDarkTheme()` /
    `dynamic*ColorScheme` at all?
- Typography: M3 type scale (display/headline/title/body/label), `sp` units only,
  readable at 200% font scale.
- Spacing on a 4/8dp grid; meaningful motion; honor "reduce motion".
- Adaptive layout: window size classes — compact → NavigationBar + single pane;
  medium/expanded → NavigationRail and/or list-detail panes. Must work in
  landscape and on foldables without breakage.
  - Concrete breakpoints (window-classes, width): **compact** `width < 600dp`;
    **medium** `600dp ≤ width < 840dp`; **expanded** `840dp ≤ width < 1200dp`;
    **large** `1200dp ≤ width < 1600dp`; **extra-large** `width ≥ 1600dp`.
    Height classes: compact `< 480dp`, medium `480–<900dp`, expanded `≥ 900dp`.
    Most apps only need the width class.
  - Concrete API: `currentWindowAdaptiveInfo().windowSizeClass` (a
    `WindowSizeClass`); query with `isWidthAtLeastBreakpoint(...)` /
    `isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)`.
  - Concrete (compose-adaptive): the Compose Material 3 **Adaptive** library
    provides `NavigationSuiteScaffold` (auto-switches NavigationBar ↔
    NavigationRail by window size class/posture), `ListDetailPaneScaffold`
    (list-detail; side-by-side panes on expanded, single pane on compact/medium)
    and `SupportingPaneScaffold`. Audit: does the app use any window-size-class
    logic or these scaffolds, or is it single-pane everywhere?

## 2. Accessibility (hard requirements)

- Text contrast ≥ 4.5:1 (≥ 3:1 for large text); UI component contrast ≥ 3:1.
  - Concrete (accessibility): text **smaller than 18sp**, or **bold and smaller
    than 14sp**, needs foreground/background contrast **≥ 4.5:1**; **all other
    text** needs **≥ 3:1**. Verify with a color-contrast checker or the
    Accessibility Scanner.
- Touch targets ≥ 48dp.
  - Concrete (accessibility): the interactive area ("touch target") must be at
    least **48dp × 48dp**; larger is better. In Compose use
    `Modifier.size(size = 48.dp)` or `Modifier.sizeIn(minWidth = 48.dp,
    minHeight = 48.dp)`. (Precise-input pointers may use smaller targets.)
- Every interactive element: unique `contentDescription` + correct `Role`
  semantics; decorative icons hidden; TalkBack reading order sane.
  - Concrete (accessibility): give each interactive element a `contentDescription`
    that states the **purpose/result**, not the visual detail ("Submit", not
    "Submit button"); use the `Role` semantics property (`Role.Button`,
    `Role.Switch`) so screen readers announce the type. `Text` composables need
    **no** `contentDescription` (TalkBack reads the text). Each description must
    be **unique** — repeated labels make TalkBack focus ambiguous; list items in a
    `LazyColumn` should each carry content unique to that row. For purely
    decorative icons that are part of another element, pass `contentDescription =
    null` (or use `Modifier.hideFromAccessibility()`) to avoid redundant labeling.
- Never convey information by color alone; support dynamic font scale; test with
  accessibility checks in the e2e suite where feasible.

## 3. Android architecture & functional correctness (priority)

- Single-activity Compose app; Navigation Compose; ViewModels exposing StateFlow
  (unidirectional data flow); repository layer over Room/DataStore; no business
  logic in composables.
  - Concrete (architecture): recommended app architecture uses at least a **UI
    layer** (displays data) and a **data layer** (business logic, exposes data),
    optionally a **domain layer**. Modern architecture = adaptive + layered,
    **unidirectional data flow (UDF)** in all layers, **state holders** (ViewModel)
    in the UI layer, coroutines/flows, DI. Single source of truth (SSOT): state
    flows down, events flow up. Offline-first: the DB is the source of truth.
    Audit: are screens thin over ViewModels/StateFlow, or do composables call
    DAOs/services directly?
- Recording: foreground service (type `microphone`), ongoing notification with
  actions, partial wake lock only while recording, START_STICKY, audio-focus
  handling, segment durability (crash loses ≤ current segment).
  - Concrete — **microphone** foreground service (fgs-types): manifest declares
    `android:foregroundServiceType="microphone"` and the
    `FOREGROUND_SERVICE_MICROPHONE` permission; `startForeground()` is passed
    `FOREGROUND_SERVICE_TYPE_MICROPHONE`. Runtime prerequisite: the **RECORD_AUDIO**
    runtime permission must be granted. RECORD_AUDIO is **while-in-use**: you
    cannot start a microphone FGS from the background or from a BOOT_COMPLETED
    receiver. Passing an FGS type not declared in the manifest throws
    `IllegalArgumentException` (fgs-launch).
  - Concrete — **dataSync** foreground service (fgs-types), used for
    transcription/notes: manifest `android:foregroundServiceType="dataSync"` +
    `FOREGROUND_SERVICE_DATA_SYNC` permission; constant
    `FOREGROUND_SERVICE_TYPE_DATA_SYNC`; **no** runtime prerequisites.
  - Concrete — **dataSync/mediaProcessing timeout** (fgs-timeout): the system
    allows `dataSync` and `mediaProcessing` FGS to run **6 hours total in a
    24-hour period**, after which it calls `Service.onTimeout(int, int)`
    (introduced in **Android 15 / API 35**); the service is then no longer a
    foreground service. Timeouts are tracked **separately** per type. Mitigation:
    implement `onTimeout`, and don't exceed 6h/24h unless the user interacts with
    the app (which resets the timer). Audit: can a long notes run exceed this, and
    is `onTimeout` handled + state saved?
  - Concrete — notification (fgs-launch): the FGS status-bar notification must be
    **PRIORITY_LOW or higher**; a lower priority makes the system add a warning to
    the drawer. Start the service with `context.startForegroundService(intent)`,
    then have the service call `ServiceCompat.startForeground(id, notification,
    type)`; the id **cannot be 0**.
- Every screen: loading, empty, and error states designed — not blank crashes.
- Permissions: runtime mic permission with clear rationale UX; denied-state flow.
  - Concrete (accessibility/fgs): request `RECORD_AUDIO` (and `POST_NOTIFICATIONS`
    on API 33+) at runtime with a rationale; handle the denied state (the mic FGS
    cannot run without RECORD_AUDIO — see fgs-types).
- Lifecycle: recording/transcription/notes survive rotation; resume after process
  death; downloads resumable.
- Data control (selling point): app-private storage, export/delete/wipe complete,
  Keystore-backed encrypted settings, no telemetry, backup disabled documented.

## 4. E2E test standards

- Instrumented Compose UI tests: `createAndroidComposeRule<MainActivity>()`,
  semantics-based assertions (no sleeps; use idle/polling with timeouts).
  - Concrete (compose-testing): add `androidTestImplementation
   ("androidx.compose.ui:ui-test-junit4:<compose_bom>")` and `debugImplementation
    ("androidx.compose.ui:ui-test-manifest:<compose_bom>")` (the manifest artifact
    is needed for `createComposeRule()`, **not** for
    `createAndroidComposeRule<YourActivity>()`). Use
    `createAndroidComposeRule<MainActivity>()` when the test needs the activity.
  - Concrete finders/matchers (ct-apis): `onNodeWithText("…")`,
    `onNodeWithContentDescription("…")`, `onNode(hasTestTag("…"))`,
    `onNode(<SemanticsMatcher>)`, `onAllNodes(…)`; combine with
    `hasText`, `hasClickAction`, `hasParent`, `hasAnySibling/Ancestor/Descendant`.
    Every finder accepts a **`useUnmergedTree`** parameter (default `false`); set
    it `true` to search the unmerged semantics tree (e.g.
    `onNodeWithText("World", useUnmergedTree = true)`). Tag nodes with
    `Modifier.testTag("…")` and select with `hasTestTag("…")`/`onNodeWithTag`.
  - Concrete assertions/actions (ct-apis): `assertExists()`, `assertIsDisplayed()`,
    `assertTextEquals(…)`, `assertCountEquals(n)`, `assert(matcher)`; actions
    `performClick()`, `performTextInput(…)`.
  - Concrete synchronization (ct-sync): **no `Thread.sleep`**. Use
    `composeTestRule.waitUntil(timeoutMs) { condition }` and the helpers
    `waitUntilAtLeastOneExists(matcher, timeoutMs)`, `waitUntilDoesNotExist(…)`,
    `waitUntilExactlyOneExists(…)`, `waitUntilNodeCount(matcher, count,
    timeoutMs)`; for virtual time `mainClock.advanceTimeUntil(timeoutMs) { … }`;
    `waitForIdle()` waits only for idling resources; register extra idling
    resources with `registerIdlingResource(…)`/`unregisterIdlingResource(…)`.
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

## Sources fetched (2026-12-06)

Fetched with `curl -sL` + HTML-strip. `m3.material.io` is JS-rendered and returns
no readable content over plain HTTP, so the Android developer equivalents were used
instead (noted below). Status per URL:

Original reference list:

| URL | Status |
|---|---|
| https://m3.material.io/foundations/layout/layout-overview/adaptive-design | FAILED (empty — JS-rendered) |
| https://developer.android.com/develop/adaptive-apps/guides/get-started-with-adaptive-apps | OK |
| https://developer.android.com/develop/adaptive-apps/guides/use-window-size-classes | OK |
| https://developer.android.com/guide/topics/ui/accessibility/apps | OK |
| https://developer.android.com/topic/architecture | OK |
| https://developer.android.com/develop/ui/compose/testing | OK |
| https://developer.android.com/develop/ui/compose/testing/common-patterns | OK |
| https://developer.android.com/develop/ui/compose/testing-cheatsheet | OK |
| https://developer.android.com/training/testing/espresso | OK |
| https://developer.android.com/develop/ui/views-components/notifications/prominent-notification | FAILED (HTTP 404) |

Fallback / supplementary pages fetched to fill the gaps (m3.material.io empty;
prominent-notification 404; Compose testing sub-pages carry the concrete APIs):

| URL | Status | Used for |
|---|---|---|
| https://developer.android.com/develop/ui/compose/designsystems/material3 | OK | dynamic color, dark theme, M3 components |
| https://developer.android.com/develop/ui/compose/layouts/adaptive | OK | NavigationSuiteScaffold / ListDetailPaneScaffold |
| https://developer.android.com/develop/background-work/services/foreground-services | OK | FGS overview |
| https://developer.android.com/develop/background-work/services/fgs/service-types | OK | microphone / dataSync type + permission + constants |
| https://developer.android.com/develop/background-work/services/fgs/declare | OK | manifest declaration |
| https://developer.android.com/develop/background-work/services/fgs/launch | OK | startForeground, notification PRIORITY_LOW, type-mismatch exception |
| https://developer.android.com/develop/background-work/services/fgs/timeout | OK | dataSync/mediaProcessing 6h/24h timeout, onTimeout() |
| https://developer.android.com/develop/ui/compose/testing/apis | OK | finders, matchers, useUnmergedTree, assertions |
| https://developer.android.com/develop/ui/compose/testing/semantics | OK | semantics tree, Modifier.semantics |
| https://developer.android.com/develop/ui/compose/testing/synchronization | OK | waitUntil*, mainClock, idling resources |
| https://developer.android.com/develop/ui/compose/testing/debug | OK | (debug helpers; not cited in criteria) |
| https://m3.material.io/foundations/designing/structure | FAILED (empty — JS-rendered) | — |
