# App Store privacy labels draft

Draft for review before App Store Connect submission. This build does not yet wire cloud requests or model downloads into the Flutter app. Recheck after those integrations are included.

| Label item | Draft response | Notes |
|---|---|---|
| Data used to track you | No | No advertising or tracking SDKs are included. |
| Data linked to you | None by the developer | No account or developer-operated backend. |
| Data not linked to you | None by the developer | Model downloads expose the network request to the download host. |
| User content | Stored on device by default | Audio, transcripts, notes, and participant names stay local in local mode. |
| User-configured cloud processing | Not present in this build | If enabled later, review whether user content is shared with a third-party provider and update the label and in-app notice. |
| Data deletion | In-app wipe and per-session delete | iOS Keychain may retain entries after uninstall; in-app wipe deletes secure-storage entries. |

This is a draft, not an App Store Connect declaration. Confirm Apple's current label definitions and SDK behavior before submission.
