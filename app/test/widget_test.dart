import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('Material 3 app exposes a labelled, large action target', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData(useMaterial3: true),
        home: Scaffold(
          body: FilledButton(
            onPressed: () {},
            child: const Text('Create session'),
          ),
        ),
      ),
    );
    final button = tester.getSize(find.byType(FilledButton));
    expect(find.text('Create session'), findsOneWidget);
    expect(button.height, greaterThanOrEqualTo(48));
  });
}
