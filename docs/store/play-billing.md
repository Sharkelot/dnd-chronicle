# Google Play Billing notes

`in_app_purchase` uses Google Play Billing on Android. Configure a one-time in-app product with ID `scribe_goblin_unlock` and a $4.99 price in Play Console. Upload a signed build to an internal testing track, add license testers, and verify purchase/restore and interrupted purchase behavior. Never use a debug fake as a release entitlement source.

The app verifies Play purchase JSON with its RSASSA-PKCS1-v1_5 signature. The Play Console license public key is not available yet; supply it at release build time as `--dart-define=PLAY_LICENSE_PUBLIC_KEY=<base64-or-PEM-key>`. Release builds fail closed while it is absent. TODO: obtain the Play Console license key and validate the signed purchase/restore flow before release. Immediate refund/revocation reconciliation needs a server-side Play Developer API lookup; this app has no backend.
