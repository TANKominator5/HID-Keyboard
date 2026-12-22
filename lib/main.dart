import 'package:flutter/material.dart';
import 'hid_keyboard_service.dart';

// Global notifier so theme can be toggled from anywhere
final ValueNotifier<ThemeMode> themeNotifier = ValueNotifier(ThemeMode.light);

void main() {
  runApp(const HidKeyboardApp());
}

class HidKeyboardApp extends StatelessWidget {
  const HidKeyboardApp({super.key});

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<ThemeMode>(
      valueListenable: themeNotifier,
      builder: (context, mode, _) {
        // ── AMOLED-optimized pure black dark theme ────────────────────
        final amoledDark = ThemeData(
          brightness: Brightness.dark,
          scaffoldBackgroundColor: Colors.black,
          colorSchemeSeed: Colors.deepPurple,
          useMaterial3: true,
          canvasColor: Colors.black,
          cardColor: Colors.black,
          appBarTheme: const AppBarTheme(
            backgroundColor: Colors.black,
            surfaceTintColor: Colors.transparent,
            foregroundColor: Colors.white,
            elevation: 0,
          ),
          cardTheme: const CardThemeData(
            color: Color(0xFF111111),
            surfaceTintColor: Colors.transparent,
            elevation: 0,
          ),
          dialogTheme: const DialogThemeData(
            backgroundColor: Colors.black,
          ),
          bottomSheetTheme: const BottomSheetThemeData(
            backgroundColor: Colors.black,
            surfaceTintColor: Colors.transparent,
          ),
          navigationBarTheme: const NavigationBarThemeData(
            backgroundColor: Colors.black,
            surfaceTintColor: Colors.transparent,
          ),
          switchTheme: SwitchThemeData(
            thumbColor: WidgetStateProperty.resolveWith((states) =>
                states.contains(WidgetState.selected) ? Colors.deepPurple : Colors.grey),
            trackColor: WidgetStateProperty.resolveWith((states) =>
                states.contains(WidgetState.selected) ? Colors.deepPurple.withValues(alpha: 0.4) : Colors.grey.shade800),
          ),
          sliderTheme: SliderThemeData(
            activeTrackColor: Colors.deepPurple,
            thumbColor: Colors.deepPurple,
            inactiveTrackColor: Colors.grey.shade800,
            overlayColor: Colors.deepPurple.withValues(alpha: 0.2),
            valueIndicatorColor: Colors.deepPurple,
          ),
          inputDecorationTheme: InputDecorationTheme(
            filled: true,
            fillColor: Colors.black,
            border: OutlineInputBorder(
              borderSide: BorderSide(color: Colors.deepPurple.shade300),
            ),
            enabledBorder: OutlineInputBorder(
              borderSide: BorderSide(color: Colors.deepPurple.shade300),
            ),
            focusedBorder: const OutlineInputBorder(
              borderSide: BorderSide(color: Colors.deepPurple, width: 2),
            ),
            labelStyle: TextStyle(color: Colors.deepPurple.shade200),
            counterStyle: const TextStyle(color: Colors.grey),
          ),
          textSelectionTheme: TextSelectionThemeData(
            cursorColor: Colors.deepPurple,
            selectionColor: Colors.deepPurple.withValues(alpha: 0.3),
            selectionHandleColor: Colors.deepPurple,
          ),
          elevatedButtonTheme: ElevatedButtonThemeData(
            style: ElevatedButton.styleFrom(
              surfaceTintColor: Colors.transparent,
            ),
          ),
          popupMenuTheme: const PopupMenuThemeData(
            color: Colors.black,
            surfaceTintColor: Colors.transparent,
          ),
        );

        // ── Light theme (kept simple) ─────────────────────────────────
        final lightTheme = ThemeData(
          brightness: Brightness.light,
          colorSchemeSeed: Colors.deepPurple,
          useMaterial3: true,
          sliderTheme: const SliderThemeData(
            activeTrackColor: Colors.deepPurple,
            thumbColor: Colors.deepPurple,
            valueIndicatorColor: Colors.deepPurple,
          ),
          switchTheme: SwitchThemeData(
            thumbColor: WidgetStateProperty.resolveWith((states) =>
                states.contains(WidgetState.selected) ? Colors.deepPurple : Colors.grey),
            trackColor: WidgetStateProperty.resolveWith((states) =>
                states.contains(WidgetState.selected) ? Colors.deepPurple.withValues(alpha: 0.4) : Colors.grey.shade300),
          ),
          inputDecorationTheme: InputDecorationTheme(
            border: OutlineInputBorder(
              borderSide: BorderSide(color: Colors.deepPurple.shade300),
            ),
            enabledBorder: OutlineInputBorder(
              borderSide: BorderSide(color: Colors.deepPurple.shade300),
            ),
            focusedBorder: const OutlineInputBorder(
              borderSide: BorderSide(color: Colors.deepPurple, width: 2),
            ),
          ),
        );

        return MaterialApp(
          title: 'HID Keyboard',
          theme: lightTheme,
          darkTheme: amoledDark,
          themeMode: mode,
          home: const HidKeyboardPage(),
          debugShowCheckedModeBanner: false,
        );
      },
    );
  }
}

class HidKeyboardPage extends StatefulWidget {
  const HidKeyboardPage({super.key});

  @override
  State<HidKeyboardPage> createState() => _HidKeyboardPageState();
}

class _HidKeyboardPageState extends State<HidKeyboardPage>
    with SingleTickerProviderStateMixin {
  final TextEditingController _textController = TextEditingController();
  final HidKeyboardService _service = HidKeyboardService();

  late final AnimationController _themeAnimController;

  String _status = 'Initialising...';
  bool _isTyping = false;
  double _delayMs = 25; // ms per key phase (5 = fastest, 200 = slowest)
  bool _letterJitter = false;  // adds random 5–50 ms extra delay per letter
  bool _wordPause = false;     // optional pauses at a subset of word boundaries
  bool _codeMode = false;
  bool _fastIndentation = true;
  int _wordPauseChance = 25;
  bool _useTabsForIndentation = false;
  int _tabWidth = 4;

  @override
  void initState() {
    super.initState();
    _themeAnimController = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 400),
    );
    _service.onStatusChanged = (String status) {
      // ...existing code...
      if (mounted) {
        setState(() {
          _status = status;
          if (status != 'Typing...' && status != 'Paused') _isTyping = false;
        });
      }
    };
    _initService();
  }

  Future<void> _initService() async {
    final status = await _service.initialize();
    if (mounted) setState(() => _status = status);
  }

  Future<void> _startTyping() async {
    final text = _textController.text;
    if (text.isEmpty) {
      setState(() => _status = 'Error: No text to type');
      return;
    }
    setState(() {
      _isTyping = true;
      _status = 'Typing...';
    });
    final result = await _service.startTyping(
      text,
      delayMs: _delayMs.round(),
      letterJitter: _letterJitter,
      wordPause: _wordPause,
      codeMode: _codeMode,
      fastIndentation: _fastIndentation,
      wordPauseChance: _wordPauseChance,
      useTabsForIndentation: _useTabsForIndentation,
      tabWidth: _tabWidth,
    );
    if (mounted) setState(() => _status = result);
  }

  Future<void> _stopTyping() async {
    await _service.stopTyping();
    // Don't manually set _isTyping or _status here.
    // The native side will fire onStatusChanged → "Paired & Ready"
    // once the typing thread exits cleanly.
  }

  /// Shows a bottom sheet listing all already-paired Bluetooth devices.
  /// Tapping one calls connectToDevice() on the native side.
  Future<void> _showConnectSheet() async {
    final devices = await _service.getPairedDevices();
    if (!mounted) return;

    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(16)),
      ),
      builder: (ctx) {
        return DraggableScrollableSheet(
          expand: false,
          initialChildSize: 0.6,
          maxChildSize: 0.9,
          builder: (_, scrollController) => Padding(
            padding: const EdgeInsets.all(16),
            child: ListView(
              controller: scrollController,
              children: [
                const Text(
                  'Connect to PC',
                  style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold),
                ),
                const SizedBox(height: 4),
                const Text(
                  'Step 1: Keep KeyStream open. On your PC open Bluetooth settings → "Add a device" and pair with this phone.\n'
                  'Step 2: The PC usually connects by itself. If not, tap it below.',
                  style: TextStyle(fontSize: 13, color: Colors.grey),
                ),
                const Divider(height: 24),

                // ── Make discoverable ─────────────────────────────────────
                OutlinedButton.icon(
                  onPressed: () async => await _service.makeDiscoverable(),
                  icon: const Icon(Icons.bluetooth_searching),
                  label: const Text('Make phone discoverable (120 s)'),
                ),
                const SizedBox(height: 12),

                if (devices.isEmpty)
                  const Padding(
                    padding: EdgeInsets.symmetric(vertical: 16),
                    child: Text(
                      'No paired devices found.\n'
                      'Pair with your PC in Android Bluetooth Settings first.',
                      textAlign: TextAlign.center,
                      style: TextStyle(color: Colors.grey),
                    ),
                  )
                else ...[
                  const Text('Bonded devices:', style: TextStyle(fontWeight: FontWeight.w600)),
                  const SizedBox(height: 4),
                  ...devices.map((d) {
                    final name = d['name'] ?? 'Unknown';
                    final address = d['address'] ?? '';
                    return Card(
                      child: ListTile(
                        leading: Icon(
                          d['type'] == 'computer' ? Icons.computer : Icons.devices_other,
                          color: Colors.blue,
                        ),
                        title: Text(name, style: const TextStyle(fontWeight: FontWeight.w600)),
                        subtitle: Text(address),
                        trailing: TextButton(
                          onPressed: () async {
                            Navigator.pop(ctx);
                            await _confirmRepair(name, address);
                          },
                          child: const Text('Re-pair'),
                        ),
                        onTap: () async {
                          Navigator.pop(ctx);
                          setState(() => _status = 'Connecting...');
                          final result = await _service.connectToDevice(address);
                          if (mounted) setState(() => _status = result);
                        },
                      ),
                    );
                  }),
                ],

                const SizedBox(height: 16),
                const Text(
                  '⚠️  The PC only sees a keyboard if KeyStream is open while you pair. '
                  'If it was paired without KeyStream, or refuses to connect, remove this '
                  'phone in the PC’s Bluetooth settings and tap Re-pair.',
                  style: TextStyle(fontSize: 12, color: Colors.orange),
                ),
                const SizedBox(height: 16),
              ],
            ),
          ),
        );
      },
    );
  }

  Future<void> _confirmRepair(String name, String address) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Re-pair with $name?'),
        content: const Text(
          '1. On the PC, open Bluetooth settings and remove this phone if it is listed.\n'
          '2. Leave that window open and tap Re-pair.\n'
          '3. Accept the pairing on both the phone and the PC.',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Cancel')),
          TextButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Re-pair')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _status = 'Pairing...');
    final result = await _service.repairDevice(address);
    if (mounted && result.startsWith('Error')) setState(() => _status = result);
  }

  @override
  void dispose() {
    _themeAnimController.dispose();
    _textController.dispose();
    _service.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final charCount = _textController.text.length;
    final isPaused = _isTyping && _status == 'Paused';
    final isPaired = _status == 'Paired & Ready' || _status == 'Typing...' || isPaused;
    final isDisconnected = _status == 'Disconnected';
    final isWaiting = _status.startsWith('Waiting') || _status.startsWith('Registering');
    final isConnecting = _status.startsWith('Connecting') ||
        _status.startsWith('Device bonded') ||
        _status.startsWith('Pairing');

    return Scaffold(
      appBar: AppBar(
        title: const Text('HID Keyboard'),
        actions: [
          IconButton(
            icon: const Icon(Icons.bluetooth),
            tooltip: 'Connect to PC',
            onPressed: _showConnectSheet,
          ),
          // ── Animated dark/light mode toggle ─────────────────────────
          IconButton(
            tooltip: 'Toggle dark mode',
            onPressed: () {
              final isDark = themeNotifier.value == ThemeMode.dark;
              if (isDark) {
                _themeAnimController.reverse();
                themeNotifier.value = ThemeMode.light;
              } else {
                _themeAnimController.forward();
                themeNotifier.value = ThemeMode.dark;
              }
            },
            icon: AnimatedBuilder(
              animation: _themeAnimController,
              builder: (context, child) {
                return Transform.rotate(
                  angle: _themeAnimController.value * 3.14159,
                  child: AnimatedSwitcher(
                    duration: const Duration(milliseconds: 350),
                    transitionBuilder: (child, anim) => ScaleTransition(
                      scale: anim,
                      child: child,
                    ),
                    child: themeNotifier.value == ThemeMode.dark
                        ? const Icon(Icons.dark_mode, key: ValueKey('dark'))
                        : const Icon(Icons.light_mode, key: ValueKey('light')),
                  ),
                );
              },
            ),
          ),
        ],
      ),
      body: Padding(
        padding: const EdgeInsets.all(16.0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // ── Large text input ──────────────────────────────────────────
            Expanded(
              flex: 2,
              child: TextField(
                controller: _textController,
                keyboardType: TextInputType.multiline,
                autocorrect: !_codeMode,
                enableSuggestions: !_codeMode,
                smartDashesType: _codeMode ? SmartDashesType.disabled : SmartDashesType.enabled,
                smartQuotesType: _codeMode ? SmartQuotesType.disabled : SmartQuotesType.enabled,
                style: _codeMode ? const TextStyle(fontFamily: 'monospace') : null,
                maxLines: null,
                expands: true,
                maxLength: 10000,
                textAlignVertical: TextAlignVertical.top,
                decoration: InputDecoration(
                  labelText: _codeMode ? 'Paste code here' : 'Paste text here',
                  alignLabelWithHint: true,
                  border: const OutlineInputBorder(),
                ),
                onChanged: (_) => setState(() {}),
              ),
            ),

            const SizedBox(height: 12),

            // ── Character count ───────────────────────────────────────────
            Text(
              'Characters: $charCount / 10 000',
              textAlign: TextAlign.right,
              style: const TextStyle(fontSize: 13, color: Colors.grey),
            ),

            const SizedBox(height: 8),

            // ── Status ────────────────────────────────────────────────────
            Container(
              padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 12),
              decoration: BoxDecoration(
                color: _statusColor(_status).withValues(alpha: 0.15),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: _statusColor(_status)),
              ),
              child: Text(
                _status,
                style: TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.bold,
                  color: _statusColor(_status),
                ),
                textAlign: TextAlign.center,
              ),
            ),

            const SizedBox(height: 12),

            // Settings scroll independently on small screens and with the keyboard open.
            Flexible(
              flex: 3,
              child: SingleChildScrollView(
                key: const ValueKey('typing-settings'),
                child: _buildTypingSettings(),
              ),
            ),

            // ── CONNECT TO PC button ──────────────────────────────────────
            if (!isPaired)
              SizedBox(
                height: 48,
                child: ElevatedButton.icon(
                  onPressed: _showConnectSheet,
                  icon: Icon(isConnecting || isWaiting
                      ? Icons.bluetooth_searching
                      : isDisconnected
                          ? Icons.bluetooth_disabled
                          : Icons.bluetooth_connected),
                  label: Text(isConnecting
                      ? 'Connecting... (tap to retry)'
                      : isWaiting
                          ? 'Waiting for PC… (tap to connect manually)'
                          : isDisconnected
                              ? 'Reconnect to PC'
                              : 'Connect to PC'),
                  style: ElevatedButton.styleFrom(
                    backgroundColor: isConnecting
                        ? Colors.orange
                        : isWaiting
                            ? Colors.teal
                            : isDisconnected
                                ? Colors.red
                                : Colors.blueGrey,
                    foregroundColor: Colors.white,
                    textStyle: const TextStyle(fontSize: 15),
                  ),
                ),
              ),

            if (!isPaired) const SizedBox(height: 10),

            // ── START TYPING button ───────────────────────────────────────
            SizedBox(
              height: 60,
              child: ElevatedButton(
                onPressed: (_isTyping || !isPaired) ? null : _startTyping,
                style: ElevatedButton.styleFrom(
                  backgroundColor: Colors.blue,
                  foregroundColor: Colors.white,
                  textStyle: const TextStyle(
                    fontSize: 20,
                    fontWeight: FontWeight.bold,
                  ),
                ),
                child: const Text('START TYPING'),
              ),
            ),

            const SizedBox(height: 10),

            // ── PAUSE / RESUME and STOP buttons ───────────────────────────
            SizedBox(
              height: 44,
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: !_isTyping
                          ? null
                          : isPaused
                              ? _service.resumeTyping
                              : _service.pauseTyping,
                      icon: Icon(isPaused ? Icons.play_arrow : Icons.pause),
                      label: Text(isPaused ? 'RESUME' : 'PAUSE'),
                      style: OutlinedButton.styleFrom(
                        foregroundColor: isPaused ? Colors.green : Colors.orange,
                        side: BorderSide(color: isPaused ? Colors.green : Colors.orange),
                        textStyle: const TextStyle(fontSize: 16),
                      ),
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: OutlinedButton(
                      onPressed: _isTyping ? _stopTyping : null,
                      style: OutlinedButton.styleFrom(
                        foregroundColor: Colors.red,
                        side: const BorderSide(color: Colors.red),
                        textStyle: const TextStyle(fontSize: 16),
                      ),
                      child: const Text('STOP'),
                    ),
                  ),
                ],
              ),
            ),

            const SizedBox(height: 16),
          ],
        ),
      ),
    );
  }

  Widget _buildTypingSettings() {
    const detailStyle = TextStyle(fontSize: 11, color: Colors.grey);
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        SwitchListTile(
          dense: true,
          contentPadding: EdgeInsets.zero,
          visualDensity: VisualDensity.compact,
          title: const Text('Code mode', style: TextStyle(fontSize: 13)),
          subtitle: const Text('For IDEs: fixes auto-indent; optional word pauses', style: detailStyle),
          value: _codeMode,
          onChanged: _isTyping ? null : (v) => setState(() => _codeMode = v),
        ),
        if (_codeMode) ...[
          const Text(
            'After each Enter, the IDE’s auto-indent is replaced with your source '
            'indentation, and Esc closes autocomplete first. Still disable '
            'auto-closing brackets/quotes and format-on-type. Start at the beginning '
            'of an empty line. Match the editor’s tab settings to your source. '
            'Not for Vim or Jupyter (Esc changes mode) — use normal mode there.',
            style: TextStyle(fontSize: 12),
          ),
          SwitchListTile(
            dense: true,
            contentPadding: EdgeInsets.zero,
            visualDensity: VisualDensity.compact,
            title: const Text('Fast indentation', style: TextStyle(fontSize: 13)),
            subtitle: const Text(
              'Leading spaces/tabs use up to 10 ms per key phase. '
              'Turn off if the target drops keystrokes.',
              style: detailStyle,
            ),
            value: _fastIndentation,
            onChanged: _isTyping ? null : (v) => setState(() => _fastIndentation = v),
          ),
          SwitchListTile(
            dense: true,
            contentPadding: EdgeInsets.zero,
            visualDensity: VisualDensity.compact,
            title: const Text('Use tabs for indentation', style: TextStyle(fontSize: 13)),
            subtitle: const Text(
              'Fewer keystrokes; leftover columns stay spaces. Changes whitespace: '
              'use only where tabs are allowed and the target tab width matches.',
              style: detailStyle,
            ),
            value: _useTabsForIndentation,
            onChanged: _isTyping ? null : (v) => setState(() => _useTabsForIndentation = v),
          ),
          if (_useTabsForIndentation)
            Row(
              children: [
                const Expanded(child: Text('Target tab width', style: TextStyle(fontSize: 13))),
                DropdownButton<int>(
                  key: const ValueKey('tab-width'),
                  value: _tabWidth,
                  items: const [2, 4, 8].map((width) => DropdownMenuItem(
                    value: width,
                    child: Text('$width columns'),
                  )).toList(),
                  onChanged: _isTyping ? null : (v) {
                    if (v != null) setState(() => _tabWidth = v);
                  },
                ),
              ],
            ),
        ],
        Row(
          children: [
            const Icon(Icons.speed, size: 20, color: Colors.grey),
            const SizedBox(width: 8),
            const Text('Speed', style: TextStyle(fontSize: 13)),
            Expanded(
              child: Slider(
                value: _delayMs,
                min: 5,
                max: 200,
                divisions: 39,
                label: '${_delayMs.round()} ms',
                onChanged: _isTyping ? null : (v) => setState(() => _delayMs = v),
              ),
            ),
            SizedBox(
              width: 55,
              child: Text('${_delayMs.round()} ms', style: detailStyle),
            ),
          ],
        ),
        if (!_codeMode)
          SwitchListTile(
            dense: true,
            contentPadding: EdgeInsets.zero,
            visualDensity: VisualDensity.compact,
            title: const Text('Letter jitter', style: TextStyle(fontSize: 13)),
            subtitle: const Text('+5–50 ms per letter; never whitespace', style: detailStyle),
            value: _letterJitter,
            onChanged: _isTyping ? null : (v) => setState(() => _letterJitter = v),
          ),
        SwitchListTile(
          dense: true,
          contentPadding: EdgeInsets.zero,
          visualDensity: VisualDensity.compact,
          title: const Text('Word pause', style: TextStyle(fontSize: 13)),
          subtitle: const Text(
            '+5–400 ms between words; never indentation or newlines',
            style: detailStyle,
          ),
          value: _wordPause,
          onChanged: _isTyping ? null : (v) => setState(() => _wordPause = v),
        ),
        if (_wordPause)
          Row(
            children: [
              const Expanded(child: Text('Pause frequency', style: TextStyle(fontSize: 13))),
              Expanded(
                flex: 2,
                child: DropdownButton<int>(
                  key: const ValueKey('word-pause-frequency'),
                  isExpanded: true,
                  value: _wordPauseChance,
                  items: const [10, 25, 50, 100].map((chance) => DropdownMenuItem(
                    value: chance,
                    child: Text('$chance% of word boundaries', overflow: TextOverflow.ellipsis),
                  )).toList(),
                  onChanged: _isTyping ? null : (v) {
                    if (v != null) setState(() => _wordPauseChance = v);
                  },
                ),
              ),
            ],
          ),
      ],
    );
  }

  Color _statusColor(String status) {
    if (status.startsWith('Error')) return Colors.red;
    if (status == 'Paired & Ready') return Colors.green;
    if (status == 'Typing...') return Colors.orange;
    if (status == 'Paused') return Colors.amber.shade800;
    if (status == 'Disconnected') return Colors.red;
    if (status.startsWith('Connecting') ||
        status.startsWith('Device bonded') ||
        status.startsWith('Pairing')) {
      return Colors.blue;
    }
    if (status.startsWith('Waiting') || status.startsWith('Registering')) return Colors.teal;
    return Colors.grey;
  }
}
