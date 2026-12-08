# Scribe Goblin privacy

Scribe Goblin stores sessions on the device. It has no account, advertising, analytics, telemetry, or crash reporting.

## On-device data

- AAC session audio is stored in the app's private `sessions/<session id>/` directory in 10-minute segments.
- Session titles, timestamps, durations, transcripts, notes, and player notes are stored in a private SQLite database.
- Cloud endpoint settings and API keys are stored using the platform secure-storage APIs.
- Downloaded speech and notes models are stored in the app's private `models/` directory.
- Android backups are disabled with `allowBackup=false`. iOS recording files are marked excluded from device backup.

## Network use

The app downloads speech and notes models from their configured public model hosts when the user requests a download. The host receives the network request and normal connection metadata.

If the user selects cloud transcription or cloud notes and starts that operation, the app sends the relevant audio segment or transcript and participant names to the endpoint configured in Settings, with the user's API key in the authorization header. Requests go directly from the device to that endpoint; Scribe Goblin operates no server and does not receive them. The user is responsible for choosing an endpoint and checking its transport security. The endpoint operator controls its retention and privacy practices. Local engines do not send session content to a network service.

## Export, deletion, and wipe

Session and library exports are ZIP files containing session JSON, Markdown transcript and notes, player notes, and available audio segments. The system share sheet lets the user choose an app or destination; once shared, the recipient controls that copy.

Deleting a session removes its database rows and app-private session audio directory. It does not decrement the durable recorded-session count used for the two-session free taste. Wipe stops recording, waits for registered model-engine close hooks, deletes secure-storage entries (including that count), session and model directories, and the SQLite database plus its journal files. Wipe resets the free-taste count. A successful wipe removes the app-visible copies. It cannot guarantee forensic erasure of flash storage blocks. On iOS, Keychain entries are managed by iOS and may persist across uninstall; use the in-app wipe to delete the app's secure-storage entries. On Android, uninstall or Android's Clear storage removes app data under OS control.

## Permissions

| Permission | Purpose |
|---|---|
| Microphone | Record a game session. |
| Android microphone foreground service and wake lock | Continue an active recording with the screen off. |
| Notifications | Show Android's ongoing recording notification and its pause/resume/stop actions. |
| Network access | Download user-requested models or contact a user-configured cloud endpoint. |

## Contact

This is beta software. Report privacy questions through the channel used to receive the beta.
