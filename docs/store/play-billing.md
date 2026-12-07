# Google Play Billing notes

`in_app_purchase` uses Google Play Billing on Android. Configure a one-time in-app product with ID `scribe_goblin_unlock` and a $4.99 price in Play Console. Upload a signed build to an internal testing track, add license testers, and verify purchase/restore and interrupted purchase behavior. Never use a debug fake as a release entitlement source.
