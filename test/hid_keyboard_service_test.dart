import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:KeyStream/hid_keyboard_service.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('bluetooth_hid');
  final calls = <MethodCall>[];
  late HidKeyboardService service;

  setUp(() {
    calls.clear();
    service = HidKeyboardService();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          calls.add(call);
          return 'Typing...';
        });
  });

  tearDown(() {
    service.dispose();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('text defaults retain text mode and infrequent optional pauses', () async {
    expect(await service.startTyping('one two'), 'Typing...');
    expect(calls.single.method, 'startTyping');
    expect(calls.single.arguments, {
      'text': 'one two',
      'delayMs': 25,
      'letterJitter': false,
      'wordPause': false,
      'codeMode': false,
      'fastIndentation': true,
      'wordPauseChance': 25,
      'useTabsForIndentation': false,
      'tabWidth': 4,
    });
  });

  test('code mode suppresses jitter but forwards pauses and tab options', () async {
    const source = '\tif (true) {\r\n    run();  \r\n}\n';
    await service.startTyping(
      source,
      codeMode: true,
      letterJitter: true,
      wordPause: true,
      fastIndentation: false,
      delayMs: 100,
      useTabsForIndentation: true,
      tabWidth: 8,
    );
    expect(calls.single.arguments, {
      'text': source,
      'delayMs': 100,
      'letterJitter': false,
      'wordPause': true,
      'codeMode': true,
      'fastIndentation': false,
      'wordPauseChance': 25,
      'useTabsForIndentation': true,
      'tabWidth': 8,
    });
  });

  test('text mode forwards humanization settings and clamps pause chance', () async {
    await service.startTyping(
      'one two',
      letterJitter: true,
      wordPause: true,
      wordPauseChance: 150,
    );
    expect(calls.single.arguments['letterJitter'], true);
    expect(calls.single.arguments['wordPause'], true);
    expect(calls.single.arguments['wordPauseChance'], 100);
    calls.clear();
    await service.startTyping('one two', wordPauseChance: -1);
    expect(calls.single.arguments['wordPauseChance'], 0);
  });

  test('tab conversion is code-only and tab width is clamped', () async {
    await service.startTyping('    value', useTabsForIndentation: true, tabWidth: 0);
    expect(calls.single.arguments['useTabsForIndentation'], false);
    expect(calls.single.arguments['tabWidth'], 1);
    calls.clear();
    await service.startTyping('    value', codeMode: true, tabWidth: 99);
    expect(calls.single.arguments['tabWidth'], 16);
  });
}
