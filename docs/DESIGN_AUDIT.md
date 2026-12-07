# Scribe Goblin — Design & Functional Audit (Phase 1)

Date: 2026-12-06 · Auditor: qwen (worker) · Scope: `app/src/main` (~3.3K lines) audited against
`docs/DESIGN_AND_TESTING_STANDARDS.md` (criteria pulled from the fetched sources listed there).
**No app code was changed for this audit.** Every claim below is cited to `file:line`; items I could
not confirm from code alone are marked **needs verification**.

Method: read README.md, PRIVACY.md, the standards doc, then every file under `app/src/main`
(manifest, `ChronicleApp`, `MainActivity`, `data/`, `record/`, `transcribe/`, `notes/`, `models/`,
`settings/`, `export/`, `ui/`, `util/`, `res/`). Cross-checked with grep for the absence of
ViewModel / `rememberSaveable` / `configChanges` / testTag / dynamic-color / window-size-class APIs.

## Summary

| Severity | Count |
|---|---|
| critical | 0 |
| high | 1 |
| medium | 8 |
| low | 10 |
| **total** | **19** |

No critical or (other than F-02) high functional defects were found — for a beta the recording,
transcription-resume, model-download, encryption and backup-exclusion paths are solid (see
"Verified compliant"). The concentrated risks are: **state loss on activity recreation (F-02)**,
**long-run foreground-service limits with no cancel/timeout handling (F-01, F-09)**, and
**export/wipe durability + dead fallback code (F-03, F-04)**. Design-wise the app has **no dark
theme, no dynamic color, and no adaptive/window-size-class layout (D-01, D-02)**.

---

## 1. Functional correctness (priority 1)

Standard references: §3 of `docs/DESIGN_AND_TESTING_STANDARDS.md`; sources — foreground-service
types `https://developer.android.com/develop/background-work/services/fgs/service-types`,
timeouts `.../fgs/timeout`, launch `.../fgs/launch`, architecture `https://developer.android.com/topic/architecture`.

| ID | Sev | Standard ref | Where (file:line · screen) | What is wrong | Suggested fix |
|---|---|---|---|---|---|
| F-01 | medium | §3 FGS timeout (fgs/timeout) | `transcribe/TranscriptionService.kt:268-270` (onTimeout), `:255-261` (onDestroy), `:100-172` (run); `README.md:38` | Transcription+notes run in a **dataSync** FGS, which the system caps at **6h per 24h** then calls `Service.onTimeout()`. `onTimeout` only calls `stopSelf()` — no user notice, and the notes (GENERATING) phase is not checkpointed, so a long run (README: notes for a 4h session "can take a long time"; transcription "slower than real time") can be silently cut and must be restarted. | In `onTimeout`, persist state + post a notification explaining the cutoff; consider chunking the run or a WorkManager fallback; document the 6h limit. |
| F-02 | high | §3 lifecycle/state restoration + architecture (state holders) | `ui/SessionDetailScreen.kt:314` (NotesTab), `:421` (SegmentCard), `:369` (PlayerNoteCard), `:87` (participantsText); `ui/LibraryScreen.kt:58` (query); `AndroidManifest.xml:21-28` (no `configChanges`); no `rememberSaveable`/ViewModel anywhere (grep) | **All in-progress edits are held in `remember`, not `rememberSaveable`, and there is no ViewModel.** Any activity recreation — rotation, dark-mode/font-scale change, foldable unfold, multi-window resize — re-initializes the fields from the DB and **silently discards unsaved notes/transcript/player-note/participant/search edits**. This directly hits user content and the §3 "notes survive rotation" criterion. | Hoist editable text into a ViewModel (StateFlow) or use `rememberSaveable` keyed by entity id so unsaved edits survive recreation. |
| F-03 | medium | §3 data control (fgs/launch n/a; PRIVACY.md) | `ui/SettingsScreen.kt:162-166` (Wipe → `clearApplicationUserData()`); `models/ModelManager.kt:93-97` (`wipe`, unused); `settings/SettingsStore.kt:70-72` (`clear`, unused); `data/Daos.kt:61,94,115` (`deleteAll`, unused); `PRIVACY.md:44-45` | Wipe relies solely on `ActivityManager.clearApplicationUserData()`. The **boolean return is ignored** (no failure handling), the process is typically killed afterwards with no restart/confirmation UX, and the purpose-built in-app wipe helpers (`ModelManager.wipe`, `SettingsStore.clear`, DAO `deleteAll`) are **never called — dead code**, so there is no fallback if the system call fails. `PRIVACY.md:44-45` also claims wipe removes "the app's Keystore keys"; `clearApplicationUserData` clears the app data dir while Keystore keys live outside it — **needs verification**. | Check the return value and handle failure; or implement in-app wipe from the existing helpers; verify/adjust the Keystore claim in PRIVACY.md. |
| F-04 | medium | §3 lifecycle (cancellation) | `ui/SessionDetailScreen.kt:90-98` + `:70` (scope), `ui/SettingsScreen.kt:57-63` + `:46`; `export/Exporter.kt:53-66,124-133` | Export runs on `rememberCoroutineScope` (activity-scoped). Rotation or leaving the screen mid-export **cancels the write**, leaving a partial/corrupt zip at the user-chosen SAF location with no error surfaced and no resume. Single-session export includes audio (`Exporter.kt:124-133`), so it can be large/slow. | Run export on an application-scope/service (or `NonCancellable`), and surface failures via snackbar/dialog. |
| F-05 | low | §3 segment durability | `record/RecordingService.kt:254-278` (finalize → `dbScope.launch` insert at `:267`), `:175-179` (resume scans files); `transcribe/TranscriptionService.kt:112,131` (reads DB segments) | A finalized segment's **DB row is inserted asynchronously after `rec.stop()`**. If the process dies in that window, the m4a exists on disk with no DB row, so it is **never transcribed** (transcription iterates DB segments). Resume reuses the file's index but does not re-insert the orphan. **Needs verification** (narrow window). | Insert the segment row as part of finalize (or reconcile orphan `seg_*.m4a` files into the DB when a session is opened). |
| F-06 | low | §3 FGS launch (fgs/launch) | `record/RecordingService.kt:74-78` (`sendAction` → `startService`), `:433-438` (notification actions via `PendingIntent.getService`) | Notification Pause/Stop actions fire `startService`. Normally the FGS is alive so this is fine, but if the FGS was killed while the notification persisted, tapping an action calls `startService` from the background, which Android 8+ may reject. **Needs verification.** | Use `startForegroundService` (or `ServiceCompat.startForegroundService`) for the action PendingIntents and handle the not-running case. |
| F-07 | low | §3 error states | `notes/NotesPipeline.kt:23-34`, esp. `:30-32` (`check(... < ...)` "did not shrink"); covered by `test/.../NotesPipelineTest.kt` | The hierarchical reduce **throws** (→ whole run STATUS_ERROR) if the LLM's output is not strictly shorter than its input. A verbose local 1.5B model can trigger this and fail notes generation outright. | Cap reduce iterations / fall back to truncation instead of hard-failing, or retry with a stricter prompt. |
| F-08 | low | §3 error states | `notes/LocalLlmClient.kt:16-17` (`require(input ≤ 7000 bytes)`); `notes/NotesPipeline.kt:50` (`CHUNK_CHARS_LOCAL = 3000` **chars**), `:145` | Chunks are sized in **characters** but the local client caps **bytes** at 7000. A 3000-char chunk of multi-byte UTF-8 text can exceed 7000 bytes → `IllegalArgumentException` → run ERROR. English/ASCII is safe; non-ASCII **needs verification**. | Size chunks by UTF-8 bytes, or lower `CHUNK_CHARS_LOCAL` to a byte-safe value. |
| F-09 | medium | §3 (cancel) + FGS notification-with-actions (fgs/launch) | `transcribe/TranscriptionService.kt:83-98` (only `ACTION_RUN`), `:217-237` (notification has **no actions**); `ui/SessionDetailScreen.kt:143-145` (busy progress, no stop control) | There is **no way to cancel/stop an in-progress transcription or notes run.** `onStartCommand` handles only `ACTION_RUN`; the service notification exposes no Pause/Stop; the detail screen shows a progress bar but no stop button. An unwanted long run can only be stopped by killing the app. | Add a stop/cancel action (service `ACTION_STOP` + notification action + a cancel flag in `run()`); on cancel set status back to RECORDED/PAUSED and save partial transcripts. |
| F-10 | medium | §3 permissions (denied-state flow) | `ui/RecordScreen.kt:83-95` · Record; `ui/LibraryScreen.kt:87-91` · Library FAB | After the user denies the mic permission permanently ("don't ask again"), "Grant permission" re-launches a request the system silently ignores — there is no path to app settings. On the Library FAB a denial does nothing at all (no message). *(added by orchestrator review)* | Track denial; when `shouldShowRequestPermissionRationale` is false after a denial, show "Open app settings" (`ACTION_APPLICATION_DETAILS_SETTINGS`); on the FAB, show a snackbar explaining why. |
| F-11 | low | §3 recording "START_STICKY" | `record/RecordingService.kt:128-145` (all paths `START_NOT_STICKY`); `ChronicleApp.kt:32-45` | The standard asks for START_STICKY; the service is NOT_STICKY and a fresh process marks RECORDING→PAUSED. This is a **deliberate, correct deviation**: Android 14 forbids starting a `microphone` FGS from the background, so a sticky restart could not record anyway. *(added by orchestrator review)* | Keep; document the deviation in the standards doc and README ("after a crash, the session is paused; tap Resume"). |

---

## 2. Accessibility (priority 2)

Standard references: §2 of the standards doc; source `https://developer.android.com/guide/topics/ui/accessibility/apps`
(contrast ≥4.5:1 for text <18sp / bold <14sp, ≥3:1 otherwise; ≥48×48dp touch targets; purpose-based unique
`contentDescription`; `Role` semantics; `null`/`hideFromAccessibility` for decorative).

| ID | Sev | Standard ref | Where (file:line · screen) | What is wrong | Suggested fix |
|---|---|---|---|---|---|
| A-01 | low | §2 "describe each UI element" | `ui/LibraryScreen.kt:135-141` · Library search field | The search `OutlinedTextField` has only a **placeholder**, no `label`/`contentDescription`. Placeholders are not reliably announced by TalkBack as the field's purpose. | Add a `label` (or `.semantics { contentDescription = "Search sessions" }`). |
| A-02 | low | §2 Role semantics + unique descriptions | `ui/LibraryScreen.kt:164-166` · Library session row | The row is a `Card`/`Column` with a bare `.clickable` — not an M3 component with a role. TalkBack may not announce it as a button, and repeated rows rely solely on their text for uniqueness. | Use a clickable M3 surface / add `Role.Button` semantics and ensure each row's description is unique (it already shows title/date/status text). |
| A-03 | medium | §2 contrast + font scale (needs device test) | `ui/LibraryScreen.kt:182-190` (status color+text), `ui/ModelsScreen.kt:83-87`; e2e suite (none yet) | **Needs verification on device:** text/UI contrast ratios (status `error`/`primary` on `surface`) and layout at **200% font scale** are untested, and the e2e suite has **no accessibility checks**. M3 `IconButton`/FAB meet 48dp via `minimumInteractiveComponentSize`, but custom clickables (session row, search) and M3 `TextButton` (~40dp) should be checked against the 48dp criterion. | Run Accessibility Scanner + a 200%-font-scale pass; add semantics-based a11y assertions to the e2e suite. |

Checked clean: status is conveyed by **text + color** (not color-only) at `LibraryScreen.kt:182-190`;
icon buttons in `SessionDetailScreen.kt:294-307` and `LibraryScreen.kt:104-109` all carry
`contentDescription`; M3 type scale (`sp`) is used throughout.

---

## 3. Material 3 + adaptive (priority 3)

Standard references: §1 of the standards doc; sources — theming/dynamic color
`https://developer.android.com/develop/ui/compose/designsystems/material3`, adaptive
`https://developer.android.com/develop/ui/compose/layouts/adaptive`, window size classes
`https://developer.android.com/develop/adaptive-apps/guides/use-window-size-classes`
(compact `<600dp`, medium `600–<840dp`, expanded `840–<1200dp`).

| ID | Sev | Standard ref | Where (file:line · screen) | What is wrong | Suggested fix |
|---|---|---|---|---|---|
| D-01 | medium | §1 color (dynamic + dark theme) | `MainActivity.kt:21-22` (`MaterialTheme { }`, no `colorScheme`); no `isSystemInDarkTheme`/`dynamic*ColorScheme`/`darkColorScheme` anywhere (grep) | The app uses the **default light `MaterialTheme`**: **no dynamic color (Material You) on Android 12+ and no dark-theme support.** The no-arg `MaterialTheme` does not follow the system dark setting. | Build a `colorScheme` with `dynamicDark/LightColorScheme` on API 31+ and a light/dark fallback, selected via `isSystemInDarkTheme()`. |
| D-02 | medium | §1 adaptive layout + window size classes | `MainActivity.kt:24-42` (NavHost, no nav suite); no `currentWindowAdaptiveInfo`/`WindowSizeClass`/`NavigationRail`/`NavigationBar`/`NavigationSuiteScaffold` (grep); all screens single-pane | **No adaptive layout and no persistent navigation.** Navigation is only top-bar icon buttons + a FAB; there is no NavigationBar (compact) / NavigationRail (medium/expanded) and no window-size-class logic, so the app does not adapt on tablets/foldables/landscape. | Add `NavigationSuiteScaffold` (auto bar↔rail) or `currentWindowAdaptiveInfo().windowSizeClass` logic; consider `ListDetailPaneScaffold` for library→session on expanded. |
| D-03 | low | §3 loading/empty/error states | `ui/SessionDetailScreen.kt:100-104` | While the session is still loading (`sessionState == null`) the composable **returns early and draws nothing** — a blank frame instead of a loading state. | Show a `CircularProgressIndicator`/skeleton while `sessionState == null`. |
| D-04 | low | §1 M3 component hygiene | `ui/Ui.kt:36` | Shared top-bar composable is misspelled **`ChronitleTopBar`** (should be "Chronicle"). Cosmetic/maintainability. | Rename to `ChronicleTopBar`. |
| D-05 | low | §3 loading vs empty states | `ui/LibraryScreen.kt:57` (`initial = emptyList()`), `:142-152` | The library shows the **"No sessions yet" empty state before the DB flow's first emission**, so a cold start flashes the empty state instead of a loading state. | Distinguish "loading" (flow not yet emitted) from "empty" (emitted empty list). |

---

## Verified compliant (no finding)

- **FGS manifest/types correct:** `AndroidManifest.xml:9-10` declares `FOREGROUND_SERVICE_MICROPHONE` +
  `FOREGROUND_SERVICE_DATA_SYNC`; `:33,38` set `foregroundServiceType="microphone"` / `"dataSync"`;
  `RecordingService.kt:442` passes `FOREGROUND_SERVICE_TYPE_MICROPHONE`, `TranscriptionService.kt:241`
  passes `FOREGROUND_SERVICE_TYPE_DATA_SYNC`; RECORD_AUDIO is re-checked before start
  (`RecordingService.kt:123-129,158-164`); `startForeground` is called synchronously in `onStartCommand`
  (`:130`) with a PRIORITY_LOW ongoing notification with Pause/Stop actions (`:419-430`).
- **Transcription durability/resume:** each segment's transcript is saved immediately and resume selects
  only `transcript IS NULL` segments (`TranscriptionService.kt:112,122`; `Daos.kt:72-73`).
- **Process-death recovery:** a fresh process marks stuck RECORDING→PAUSED and TRANSCRIBING/GENERATING→RECORDED
  (`ChronicleApp.kt:32-45`).
- **Model downloads:** resumable via HTTP Range, SHA-256 pinned, zip-slip-safe unzip
  (`ModelManager.kt:99-157,160-185,199-204`).
- **Settings encryption:** EncryptedSharedPreferences with **no plaintext fallback** (`SettingsStore.kt:22-39`).
- **Backup disabled:** `allowBackup=false` + `fullBackupContent=false` + extraction rules exclude all domains
  (`AndroidManifest.xml:14-16`; `res/xml/data_extraction_rules.xml`).
- **Session delete completeness:** removes the audio folder and the DB row; segments/player_notes cascade
  (`SessionDetailScreen.kt:250-253`; `ChronicleApp.kt:67-70`; `Entities.kt:36,58` `onDelete=CASCADE`).

---

## Testability (seams the e2e suite will need)

- **No DI seam for the engines today.** `TranscriptionService.makeTranscriber/makeLlmClient`
  (`TranscriptionService.kt:174-210`) construct `VoskTranscriber`/`OpenAiTranscriber`/`LocalLlmClient`/
  `OpenAiChatClient` directly; `AppContainer` (`ChronicleApp.kt:50-71`) exposes `db`/`settings`/`http`/`models`
  but **no Transcriber/LlmClient**. To inject a canned-output `Transcriber` double, either (a) refactor to a
  factory on `AppContainer` (recommended), or (b) drive the **CLOUD** path against a mock server (below).
- **Cloud-mode mock seam works today:** `OpenAiTranscriber` (`:34`) and `OpenAiChatClient` (`:42`) build URLs
  from `settings.cloudBaseUrl`, so pointing it at `http://10.0.2.2:<port>/v1` routes `/audio/transcriptions`
  and `/chat/completions` to a host mock returning fixed JSON. Note `cloudConfigured()`
  (`SettingsStore.kt:67-68`) requires a **non-blank API key**, so the mock must accept any bearer token.
- **No `testTag` anywhere in `app/src/main`** (grep). E2E must rely on `onNodeWithText` /
  `onNodeWithContentDescription`. Add `Modifier.testTag` to at least: library FAB, session rows,
  Transcribe / Generate-notes buttons, the permission "Grant" button, model Download/Cancel buttons, and the
  wipe/rename/delete dialog confirm buttons.
- **Test rule/deps:** use `createAndroidComposeRule<MainActivity>()` (activity access). `app/build.gradle.kts`
  currently has only the Vosk on-device androidTest deps (`:72-73`); add
  `androidTestImplementation("androidx.compose.ui:ui-test-junit4")` and
  `debugImplementation("androidx.compose.ui:ui-test-manifest")` (compose-testing §4).
- **Existing tests:** JVM unit tests for chunking/reduce (`test/.../NotesPipelineTest.kt`,
  `NotesSplitterTest.kt`); real-Vosk native-path instrumented test (`androidTest/.../VoskOnDeviceTest.kt`).
  MediaPipe local notes cannot run on x86_64 — document, don't fake (standards §4).
- **Sync:** no `Thread.sleep` in tests; use `waitUntil(timeoutMs){}` / `waitUntilExactlyOneExists` /
  `mainClock` (standards §4, ct-sync). The app's DB flows emit asynchronously, so polling-with-timeout is
  required after navigation.

## Open questions / needs verification

1. **F-03:** runtime behavior of `clearApplicationUserData()` (does it kill the process / show a dialog?) and
   whether Keystore keys are actually removed (PRIVACY.md:44-45 claim).
2. **F-05:** width of the finalize→DB-insert window where a killed process orphans a segment file.
3. **F-06:** whether notification-action `getService` is rejected when the FGS is already dead.
4. **F-08:** whether any real (non-ASCII) transcript chunk exceeds the 7000-byte local-LLM cap.
5. **A-03:** actual contrast ratios and 200%-font-scale layout on a device.
6. **F-01:** whether a real 4h-session transcription+notes run approaches the 6h dataSync cap on target hardware.

---

## Fix log (Phase 2, 2026-12-06)

All fixes verified with `./gradlew testDebugUnitTest assembleDebug` after each group. One commit per group.

| ID | Status | Commit / reason |
|---|---|---|
| F-01 | fixed | `30708da` — timeout status recovery is conditional on TRANSCRIBING/GENERATING; completion removes the foreground notice before posting the explanation under notification 103 |
| F-02 | fixed | `1232090` — editable text (notes, transcripts, player notes, participants, search query) uses `rememberSaveable` keyed by entity id |
| F-03 | fixed | `88ae81a` — fallback closes Room, deletes the database/WAL/SHM, encrypted settings and master key, and app data directories; failures are listed honestly and the app restarts after acknowledgement; `PRIVACY.md` documents both paths |
| F-04 | fixed | `fb57a45` — exports run on `AppContainer.appScope` with application context; failure deletes the partial target via `DocumentsContract.deleteDocument` and shows a Snackbar; success shows a confirmation |
| F-05 | fixed | `56e122f` — reconciliation advances offsets using rows inserted in the same pass and skips/logs files with unreadable or zero duration; offset progression is JVM-tested |
| F-06 | deferred | needs device verification (background `startService` rejection when the FGS is already dead); not in Phase 2 scope |
| F-07 | fixed | `56e122f` — bounded reduce passes keep the final fitting facts and append all remaining facts verbatim under `Additional details (not condensed)` |
| F-08 | fixed | `56e122f` — chunk budgets include system prompt, participants and framing against the 7000-byte local cap; oversized bullets split at UTF-8 code-point boundaries and prompts are tested |
| F-09 | fixed | `30708da` — cancel state is set before launch; job completion always clears running/foreground state, including pre-dispatch cancellation; cancellation cannot overwrite DONE |
| F-10 | fixed | `d6db2e1` — Record screen offers "Open app settings" after permanent denial; Library FAB shows a Snackbar explaining mic access is needed |
| F-11 | kept | deliberate deviation (Android 14 background-mic-FGS restriction); documented in this audit and README — no code change |
| A-01 | fixed | `8342101` — search field has a "Search sessions" label |
| A-02 | fixed | `8342101` — session rows are clickable M3 `Card(onClick=...)` |
| A-03 | deferred | needs device verification (contrast ratios, 200% font scale, e2e a11y assertions); not in Phase 2 scope |
| D-01 | fixed | `23e064f` — `ui/Theme.kt`: dynamic color on API 31+, branded light/dark fallbacks, follows `isSystemInDarkTheme()` |
| D-02 | fixed | `19bf164` — `NavigationSuiteScaffold` (bar compact / rail medium+): Library / Models / Settings top-level; detail/record stay pushed; labels kept for UI tests |
| D-03 | fixed | `23e064f` — `CircularProgressIndicator` while the session loads |
| D-04 | fixed | `23e064f` — `ChronitleTopBar` renamed to `ChronicleTopBar` |
| D-05 | fixed | `23e064f` — library distinguishes loading (`initial = null`) from empty |
