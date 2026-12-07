# Google Play Data safety draft

Draft for review before a Play listing. This build does not yet wire cloud requests or model downloads into the Flutter app. Recheck after transcription and model-download integrations are complete.

| Play question | Draft response | Notes |
|---|---|---|
| Does the app collect or share data? | No, for this build. | Reassess when user-configured cloud requests or model downloads are connected. |
| Data collected by developer | None | No account, analytics, telemetry, ads, or crash reporting. |
| Data shared by developer | None | The app does not operate a service that receives session data. User-configured providers receive requests directly. |
| Data processed temporarily | None by a cloud provider in this build. | Later cloud mode may send audio, transcripts, and participant names to a configured provider. |
| Data encrypted in transit | Depends on the endpoint selected by the user. | HTTPS should be used for internet endpoints; local HTTP endpoints are supported. |
| Data deletion | In-app wipe and per-session delete are available. | Exported copies and provider-retained copies must be deleted with the recipient/provider. |
| Account creation | Not supported | No account is needed. |

This is a draft, not a submitted or verified Play declaration.
