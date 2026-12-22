import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:KeyStream/main.dart';

void main() {
  const channel = MethodChannel('bluetooth_hid');
  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          calls.add(call);
          return call.method == 'initialize' ? 'Paired & Ready' : 'Typing...';
        });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pumpPage(WidgetTester tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const MaterialApp(home: HidKeyboardPage()));
    await tester.pumpAndSettle();
  }

  Future<void> toggle(WidgetTester tester, String label) async {
    final tile = find.widgetWithText(SwitchListTile, label);
    await tester.ensureVisible(tile);
    await tester.pumpAndSettle();
    await tester.tap(tile);
    await tester.pumpAndSettle();
  }

  testWidgets('code mode shows setup advice and sends safe settings', (tester) async {
    await pumpPage(tester);
    await toggle(tester, 'Letter jitter');
    await toggle(tester, 'Word pause');
    await toggle(tester, 'Code mode');

    expect(find.textContaining('auto-indent is replaced with your source'), findsOneWidget);
    expect(find.text('Letter jitter'), findsNothing);
    expect(find.text('Word pause'), findsOneWidget);
    expect(tester.widget<TextField>(find.byType(TextField)).autocorrect, false);
    await toggle(tester, 'Fast indentation');
    await tester.enterText(find.byType(TextField), 'if (true) {\n    run();\n}');
    await tester.tap(find.text('START TYPING'));
    await tester.pumpAndSettle();

    final args = calls.singleWhere((call) => call.method == 'startTyping').arguments;
    expect(args['codeMode'], true);
    expect(args['fastIndentation'], false);
    expect(args['letterJitter'], false);
    expect(args['wordPause'], true);
    expect(args['useTabsForIndentation'], false);
    expect(args['text'], 'if (true) {\n    run();\n}');
    expect(tester.widget<SwitchListTile>(
      find.widgetWithText(SwitchListTile, 'Code mode'),
    ).onChanged, isNull);
  });

  testWidgets('text settings survive mode changes and pause frequency is selectable', (tester) async {
    await pumpPage(tester);
    await toggle(tester, 'Word pause');
    await tester.ensureVisible(find.byType(DropdownButton<int>));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(DropdownButton<int>));
    await tester.pumpAndSettle();
    await tester.tap(find.text('10% of word boundaries').last);
    await tester.pumpAndSettle();

    await toggle(tester, 'Code mode');
    await toggle(tester, 'Code mode');
    expect(tester.widget<SwitchListTile>(
      find.widgetWithText(SwitchListTile, 'Word pause'),
    ).value, true);
    await tester.enterText(find.byType(TextField), 'one two');
    await tester.tap(find.text('START TYPING'));
    await tester.pumpAndSettle();
    final args = calls.singleWhere((call) => call.method == 'startTyping').arguments;
    expect(args['codeMode'], false);
    expect(args['wordPause'], true);
    expect(args['wordPauseChance'], 10);
  });

  testWidgets('settings scroll on short screens without hiding start and stop', (tester) async {
    await pumpPage(tester);
    await toggle(tester, 'Code mode');
    tester.view.physicalSize = const Size(390, 500);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.widgetWithText(SwitchListTile, 'Fast indentation'));
    await tester.pumpAndSettle();
    expect(find.text('START TYPING').hitTestable(), findsOneWidget);
    expect(find.text('STOP').hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('code mode allows enabling word pauses and tab indentation', (tester) async {
    await pumpPage(tester);
    await toggle(tester, 'Code mode');
    await toggle(tester, 'Word pause');
    await toggle(tester, 'Use tabs for indentation');
    final tabWidth = find.byKey(const ValueKey('tab-width'));
    await tester.ensureVisible(tabWidth);
    await tester.pumpAndSettle();
    await tester.tap(tabWidth);
    await tester.pumpAndSettle();
    await tester.tap(find.text('8 columns').last);
    await tester.pumpAndSettle();

    final frequency = find.byKey(const ValueKey('word-pause-frequency'));
    await tester.ensureVisible(frequency);
    await tester.pumpAndSettle();
    await tester.tap(frequency);
    await tester.pumpAndSettle();
    await tester.tap(find.text('50% of word boundaries').last);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), '        val name = value');
    await tester.tap(find.text('START TYPING'));
    await tester.pumpAndSettle();

    final args = calls.singleWhere((call) => call.method == 'startTyping').arguments;
    expect(args['codeMode'], true);
    expect(args['wordPause'], true);
    expect(args['wordPauseChance'], 50);
    expect(args['useTabsForIndentation'], true);
    expect(args['tabWidth'], 8);
    expect(args['text'], '        val name = value');
    expect(tester.widget<SwitchListTile>(
      find.widgetWithText(SwitchListTile, 'Use tabs for indentation'),
    ).onChanged, isNull);
    expect(tester.widget<DropdownButton<int>>(tabWidth).onChanged, isNull);
    expect(tester.widget<DropdownButton<int>>(frequency).onChanged, isNull);
  });
}
