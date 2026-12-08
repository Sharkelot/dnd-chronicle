# App Store privacy labels draft

Draft for review before App Store Connect submission. The app supports user-requested model downloads and user-configured cloud transcription and notes; confirm Apple's current label definitions before submission.

| Label item | Draft response | Notes |
|---|---|---|
| Data used to track you | No | No advertising or tracking SDKs are included. |
| Data linked to you | None by the developer | No account or developer-operated backend. |
| Data not linked to you | No data collected by the developer | Model hosts receive download requests. A cloud endpoint selected by the user receives the content sent for the requested operation; Scribe Goblin operates no backend. |
| User content | Stored on device by default | Audio, transcripts, notes, and participant names stay local in local mode. |
| User-configured cloud processing | User initiated | The selected endpoint receives submitted audio segments or transcripts and participant names, plus the API key in the authorization header. The endpoint operator sets retention. |
| Data deletion | In-app wipe and per-session delete | iOS Keychain may retain entries after uninstall; in-app wipe deletes secure-storage entries. |

This is a draft, not an App Store Connect declaration. Confirm Apple's current label definitions and SDK behavior before submission.
