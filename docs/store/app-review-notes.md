# App Review notes: background audio

Scribe Goblin records tabletop game sessions after the user starts a recording. Audio recording continues while the app is in the background so a long session can be captured; the user can pause or stop from the app or the platform recording controls. Microphone use is disclosed in the system permission prompt. Reviewers can test recording with a simulator/device microphone and stop the session in the Recording screen. The app does not record until the user explicitly starts a session.

The one-time unlock is `scribe_goblin_unlock`. StoreKit Test configuration is in `app/ios/Runner/Products.storekit`.
