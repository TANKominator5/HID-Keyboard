import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:KeyStream/main.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('bluetooth_hid');
  final calls = <String>[];
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  setUp(() {
    calls.clear();
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'initialize':
          return 'Paired & Ready';
        case 'startTyping':
          return 'Typing...';
        default:
          return null;
      }
    });
  });

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  Future<void> sendStatus(WidgetTester tester, String status) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('onStatusChanged', status)),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  bool enabled(WidgetTester tester, String label) => tester
      .widget<ButtonStyleButton>(find.ancestor(
        of: find.text(label),
        matching: find.bySubtype<ButtonStyleButton>(),
      ))
      .enabled;

  Future<void> startTyping(WidgetTester tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const MaterialApp(home: HidKeyboardPage()));
    await tester.pumpAndSettle();
    expect(enabled(tester, 'PAUSE'), false);
    await tester.enterText(find.byType(TextField), 'some text');
    await tester.tap(find.text('START TYPING'));
    await tester.pumpAndSettle();
    calls.clear();
  }

  testWidgets('pause and resume follow the native status', (tester) async {
    await startTyping(tester);
    await tester.tap(find.text('PAUSE'));
    await tester.pumpAndSettle();
    expect(calls, ['pauseTyping']);

    await sendStatus(tester, 'Paused');
    expect(find.text('PAUSE'), findsNothing);
    expect(enabled(tester, 'START TYPING'), false);
    expect(enabled(tester, 'STOP'), true);
    expect(find.text('Connect to PC'), findsNothing);

    await tester.tap(find.text('RESUME'));
    await sendStatus(tester, 'Typing...');
    expect(calls, ['pauseTyping', 'resumeTyping']);
    expect(enabled(tester, 'PAUSE'), true);

    await sendStatus(tester, 'Paired & Ready');
    expect(enabled(tester, 'PAUSE'), false);
    expect(enabled(tester, 'START TYPING'), true);
  });

  testWidgets('stop works while paused', (tester) async {
    await startTyping(tester);
    await sendStatus(tester, 'Paused');
    await tester.tap(find.text('STOP'));
    await sendStatus(tester, 'Paired & Ready');
    expect(calls, ['stopTyping']);
    expect(find.text('RESUME'), findsNothing);
    expect(enabled(tester, 'START TYPING'), true);
  });

  testWidgets('losing the connection while paused offers to reconnect', (tester) async {
    await startTyping(tester);
    await sendStatus(tester, 'Paused');
    await sendStatus(tester, 'Disconnected');
    expect(find.text('Reconnect to PC'), findsOneWidget);
    expect(enabled(tester, 'PAUSE'), false);
    expect(enabled(tester, 'STOP'), false);
  });
}
