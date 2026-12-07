# Scribe Goblin

Scribe Goblin is a local-first session recorder and note-taking app for D&D 5e/5.5. The product is moving to one Flutter codebase for Android and iOS; the existing Kotlin app remains buildable in `legacy-android/` while Flutter parity is developed. No telemetry or crash reporting is used.

## Development

Install Flutter stable and the Android SDK, then run the Flutter checks from `app/`:

```sh
cd app
flutter pub get
flutter analyze
flutter test
flutter build apk --debug
```

See [docs/dev-setup.md](docs/dev-setup.md) for toolchain setup. The legacy Android build is `cd legacy-android && ./gradlew assembleDebug`. The glossary source is in `shared/knowledge-pack/`; run `scripts/sync_knowledge_pack.sh` after updating its generated JSON.

The one-command Flutter check is `cd app && flutter analyze && flutter test`.

## License and privacy

The project is licensed under PolyForm Noncommercial 1.1.0; see [LICENSE](LICENSE). See [PRIVACY.md](PRIVACY.md) for storage, networking, export, and deletion details. No Wizards of the Coast branding is used; D&D references are nominative.
