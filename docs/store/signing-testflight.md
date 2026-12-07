# Signing and TestFlight checklist

- Choose the final bundle identifier and register it in the Apple Developer account.
- Configure signing team and distribution certificate in Xcode; keep signing material out of source control.
- Verify microphone usage text and the background audio capability against the shipped recorder behavior.
- Test the non-consumable unlock and restore flow with StoreKit Test, then configure the matching App Store Connect product and price.
- Archive a release build, validate it in App Store Connect, and invite internal TestFlight testers before external review.
- For Google Play, create the matching one-time in-app product `scribe_goblin_unlock`, enable Play Billing, and verify purchase, pending, cancel, and restore behavior with license testers/internal testing.
- Submit only after the privacy disclosures and listing copy match the actual shipped behavior.

This repository does not contain signing credentials or submit builds.
