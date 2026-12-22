import 'package:flutter/services.dart';

/// Service class that bridges Flutter UI with the native Kotlin Bluetooth HID implementation.
/// All communication goes through the 'bluetooth_hid' MethodChannel.
class HidKeyboardService {
  static const MethodChannel _channel = MethodChannel('bluetooth_hid');

  // Callback invoked whenever the native side sends a status update.
  Function(String status)? onStatusChanged;

  HidKeyboardService() {
    // Listen to method calls coming FROM native (status updates pushed by Kotlin).
    _channel.setMethodCallHandler(_handleMethodCall);
  }

  /// Handles incoming calls from the native side.
  Future<void> _handleMethodCall(MethodCall call) async {
    if (call.method == 'onStatusChanged') {
      final status = call.arguments as String? ?? 'Unknown';
      onStatusChanged?.call(status);
    }
  }

  /// Initialises the Bluetooth HID profile and starts advertising as a keyboard.
  /// Returns the initial status string.
  Future<String> initialize() async {
    try {
      final result = await _channel.invokeMethod<String>('initialize');
      return result ?? 'Initialising...';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    } on MissingPluginException catch (_) {
      return 'Error: App needs full rebuild';
    }
  }

  /// Returns the list of already-bonded (paired) Bluetooth devices.
  /// Each entry has keys "name", "address" and "type" ("computer" or "other").
  Future<List<Map<String, String>>> getPairedDevices() async {
    try {
      final raw = await _channel.invokeMethod<List>('getPairedDevices');
      if (raw == null) return [];
      return raw
          .map((e) => Map<String, String>.from(e as Map))
          .toList();
    } on PlatformException catch (_) {
      return [];
    } on MissingPluginException catch (_) {
      return [];
    }
  }

  Future<String> connectToDevice(String address) async {
    try {
      final result = await _channel.invokeMethod<String>(
        'connectToDevice',
        {'address': address},
      );
      return result ?? 'Connecting...';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    } on MissingPluginException catch (_) {
      return 'Error: App needs full rebuild';
    }
  }

  /// Forgets the pairing with [address] and pairs again while the keyboard is
  /// registered. The user has to accept the pairing on both devices.
  Future<String> repairDevice(String address) async {
    try {
      final result = await _channel.invokeMethod<String>(
        'repairDevice',
        {'address': address},
      );
      return result ?? 'Pairing...';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    } on MissingPluginException catch (_) {
      return 'Error: App needs full rebuild';
    }
  }

  Future<String> makeDiscoverable() async {
    try {
      final result = await _channel.invokeMethod<String>('makeDiscoverable');
      return result ?? 'Discoverable';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    } on MissingPluginException catch (_) {
      return 'Error: App needs full rebuild';
    }
  }

  /// Preserves source whitespace unless tab conversion is explicitly enabled.
  /// Code mode suppresses letter jitter but allows optional word pauses.
  /// Auto-indent and other editor-generated text must be disabled on the host.
  Future<String> startTyping(
    String text, {
    int delayMs = 25,
    bool letterJitter = false,
    bool wordPause = false,
    bool codeMode = false,
    bool fastIndentation = true,
    int wordPauseChance = 25,
    bool useTabsForIndentation = false,
    int tabWidth = 4,
  }) async {
    try {
      final result = await _channel.invokeMethod<String>(
        'startTyping',
        {
          'text': text,
          'delayMs': delayMs,
          'letterJitter': !codeMode && letterJitter,
          'wordPause': wordPause,
          'codeMode': codeMode,
          'fastIndentation': fastIndentation,
          'wordPauseChance': wordPauseChance.clamp(0, 100),
          'useTabsForIndentation': codeMode && useTabsForIndentation,
          'tabWidth': tabWidth.clamp(1, 16),
        },
      );
      return result ?? 'Typing...';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    }
  }

  /// Pauses after the current character. The native side reports 'Paused'
  /// through [onStatusChanged], or nothing if typing has already finished.
  Future<void> pauseTyping() => _channel.invokeMethod<void>('pauseTyping');

  /// Continues a paused typing sequence with the next character.
  Future<void> resumeTyping() => _channel.invokeMethod<void>('resumeTyping');

  /// Immediately stops the current typing sequence.
  Future<String> stopTyping() async {
    try {
      final result = await _channel.invokeMethod<String>('stopTyping');
      return result ?? 'Stopped';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    }
  }

  /// Returns the current connection / pairing status from the native side.
  Future<String> getStatus() async {
    try {
      final result = await _channel.invokeMethod<String>('getStatus');
      return result ?? 'Unknown';
    } on PlatformException catch (e) {
      return 'Error: ${e.message}';
    }
  }

  void dispose() {
    _channel.setMethodCallHandler(null);
  }
}


