import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:KeyStream/main.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('bluetooth_hid');
  final calls = <MethodCall>[];
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  setUp(() {
    calls.clear();
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'initialize':
          return 'Waiting for PC to connect…';
        case 'getPairedDevices':
          return [
            {'name': 'My PC', 'address': 'AA:BB', 'type': 'computer'},
            {'name': 'My Tablet', 'address': 'CC:DD', 'type': 'other'},
          ];
        case 'repairDevice':
          return 'Pairing...';
        default:
          return 'Connecting...';
      }
    });
  });

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  Future<void> openSheet(WidgetTester tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const MaterialApp(home: HidKeyboardPage()));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('Connect to PC'));
    await tester.pumpAndSettle();
  }

  Future<void> sendStatus(WidgetTester tester, String status) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall('onStatusChanged', status)),
      (_) {},
    );
    await tester.pumpAndSettle();
  }

  testWidgets('tapping a device connects to it', (tester) async {
    await openSheet(tester);
    expect(find.byIcon(Icons.computer), findsOneWidget);
    expect(find.byIcon(Icons.devices_other), findsOneWidget);
    await tester.tap(find.text('My PC'));
    await tester.pumpAndSettle();
    final call = calls.singleWhere((c) => c.method == 'connectToDevice');
    expect(call.arguments, {'address': 'AA:BB'});
  });

  testWidgets('re-pair asks first and can be cancelled', (tester) async {
    await openSheet(tester);
    await tester.tap(find.widgetWithText(TextButton, 'Re-pair').first);
    await tester.pumpAndSettle();
    expect(find.text('Re-pair with My PC?'), findsOneWidget);
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'repairDevice'), isEmpty);
  });

  testWidgets('confirmed re-pair reaches native and follows its status', (tester) async {
    await openSheet(tester);
    await tester.tap(find.widgetWithText(TextButton, 'Re-pair').first);
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(TextButton, 'Re-pair'));
    await tester.pumpAndSettle();
    final call = calls.singleWhere((c) => c.method == 'repairDevice');
    expect(call.arguments, {'address': 'AA:BB'});
    expect(find.text('Pairing...'), findsOneWidget);

    await sendStatus(tester, 'Paired & Ready');
    expect(find.text('Paired & Ready'), findsOneWidget);
  });
}
