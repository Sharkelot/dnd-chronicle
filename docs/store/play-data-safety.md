# Google Play Data safety draft

Draft for review before a Play listing. Confirm the Play Console definitions and SDK behavior before submission.

| Play question | Draft response | Notes |
|---|---|---|
| Does the app collect or share data? | No data is collected by the developer; user-initiated sharing depends on the selected endpoint. | Model hosts receive download requests; configured cloud providers receive content submitted for the requested operation. |
| Data collected by developer | None | No account, analytics, telemetry, ads, or crash reporting. |
| Data shared by developer | None | The app does not operate a service that receives session data. User-configured providers receive requests directly. |
| Data processed temporarily | User initiated | Cloud transcription sends audio segments; cloud notes sends transcripts and participant names to the configured endpoint. The endpoint operator controls retention. |
| Data encrypted in transit | Depends on the endpoint selected by the user. | HTTPS encrypts requests in transit. User-configured HTTP endpoints do not. |
| Data deletion | In-app wipe and per-session delete are available. | Exported copies and provider-retained copies must be deleted with the recipient/provider. |
| Account creation | Not supported | No account is needed. |

This is a draft, not a submitted or verified Play declaration.
