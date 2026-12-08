import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter/services.dart';
import 'package:permission_handler/permission_handler.dart';

import 'core/services.dart';
import 'data/database.dart';
import 'models/model_manager.dart';
import 'notes/engine.dart';
import 'notes/glossary.dart';
import 'transcribe/configured_transcriber.dart';
import 'screens/library_screen.dart';
import 'screens/recording_screen.dart';
import 'screens/settings_screen.dart';
import 'settings/settings_store.dart';
import 'recording/recorder_controller.dart';
import 'data_control/data_services.dart';
import 'store/store.dart';

final databaseProvider = Provider((ref) => AppDatabase());
final settingsRevisionProvider = NotifierProvider<SettingsRevision, int>(
  SettingsRevision.new,
);

class SettingsRevision extends Notifier<int> {
  @override
  int build() => 0;

  void refresh() => state++;
}

final microphonePermissionProvider = Provider<MicrophonePermission>(
  (ref) => PlatformMicrophonePermission(),
);

class PlatformMicrophonePermission implements MicrophonePermission {
  @override
  Future<bool> request() async =>
      await Permission.microphone.request().isGranted;
}

final recorderProvider = Provider<RecorderController>((ref) {
  final controller = NativeRecorderController(
    ref.watch(databaseProvider),
    ref.watch(entitlementStoreProvider).reconcileRecordedSessions,
  );
  ref.onDispose(() => unawaited(controller.dispose()));
  return controller;
});
final modelManagerProvider = Provider<ModelManager>(
  (ref) => AppModelManager(),
);
final _glossaryProvider = FutureProvider<DndGlossary>(
  (ref) async => DndGlossary.fromJson(
    await rootBundle.loadString('assets/knowledge/dnd-glossary-v1.json'),
  ),
);
final transcriberProvider = Provider<Transcriber>(
  (ref) => ConfiguredTranscriber(
    ref.watch(modelManagerProvider),
    ref.watch(_glossaryProvider.future),
  ),
);
final notesEngineProvider = Provider<NotesEngine>(
  (ref) => ConfiguredNotesEngine(ref.watch(modelManagerProvider)),
);
final exportServiceProvider = Provider<ExportService>(
  (ref) => AppExportService(ref.watch(databaseProvider)),
);
final wipeServiceProvider = Provider<WipeService>(
  (ref) =>
      AppWipeService(ref.watch(databaseProvider), const FlutterSecureStorage()),
);
final settingsProvider = Provider(
  (ref) => SettingsStore(const FlutterSecureStorage()),
);
final purchaseGatewayProvider = Provider<PurchaseGateway>((ref) {
  final gateway = PlayStorePurchaseGateway();
  ref.onDispose(() => unawaited(gateway.dispose()));
  return gateway;
});
final entitlementStoreProvider = Provider((ref) {
  final store = EntitlementStore(const FlutterSecureStorage(), ref.watch(purchaseGatewayProvider));
  ref.onDispose(() => unawaited(store.dispose()));
  return store;
});

void main() => runApp(const ProviderScope(child: ScribeGoblinApp()));

class ScribeGoblinApp extends StatelessWidget {
  const ScribeGoblinApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Scribe Goblin',
    theme: ThemeData(
      colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xff4e6650)),
      useMaterial3: true,
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(minimumSize: const Size(48, 48)),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(minimumSize: const Size(48, 48)),
      ),
      iconButtonTheme: const IconButtonThemeData(
        style: ButtonStyle(
          minimumSize: WidgetStatePropertyAll(Size(48, 48)),
          tapTargetSize: MaterialTapTargetSize.padded,
        ),
      ),
    ),
    home: const HomeShell(),
  );
}

class HomeShell extends ConsumerStatefulWidget {
  const HomeShell({super.key});
  @override
  ConsumerState<HomeShell> createState() => _HomeShellState();
}

class _HomeShellState extends ConsumerState<HomeShell> {
  int tab = 0;
  @override
  Widget build(BuildContext context) {
    final pages = [
      const LibraryScreen(),
      const RecordingScreen(),
      const SettingsScreen(),
    ];
    return Scaffold(
      body: SafeArea(
        child: IndexedStack(index: tab, children: pages),
      ),
      bottomNavigationBar: NavigationBar(
        selectedIndex: tab,
        onDestinationSelected: (index) => setState(() => tab = index),
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.library_books_outlined),
            selectedIcon: Icon(Icons.library_books),
            label: 'Library',
          ),
          NavigationDestination(
            icon: Icon(Icons.mic_none),
            selectedIcon: Icon(Icons.mic),
            label: 'Record',
          ),
          NavigationDestination(
            icon: Icon(Icons.settings_outlined),
            selectedIcon: Icon(Icons.settings),
            label: 'Settings',
          ),
        ],
      ),
    );
  }
}
