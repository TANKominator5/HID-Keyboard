package com.example.hid_keyboard

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors

// ─────────────────────────────────────────────────────────────────────────────
// HidForegroundService
//
// A minimal foreground service that keeps the process alive so the Bluetooth
// HID profile proxy is not torn down when the user switches away from the app.
// ─────────────────────────────────────────────────────────────────────────────
class HidForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "hid_keyboard_fg"
        const val NOTIFICATION_ID = 1
    }

    override fun onCreate() {
        super.onCreate()
        val chan = NotificationChannel(
            CHANNEL_ID, "HID Keyboard", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Keeps Bluetooth HID alive" }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(chan)

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("HID Keyboard")
            .setContentText("Bluetooth keyboard active")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// BluetoothHidService
//
// Registers the Android device as a Bluetooth HID keyboard using the public
// BluetoothHidDevice API (no root needed, available since Android 9 / API 28).
// ─────────────────────────────────────────────────────────────────────────────

typealias StatusCallback = (String) -> Unit

@SuppressLint("MissingPermission")
class BluetoothHidService(
    private val context: Context,
    private val statusCallback: StatusCallback
) {
    companion object {
        private const val TAG = "BluetoothHidService"

        private const val PREFS = "hid_keyboard"
        private const val PREF_LAST_HOST = "last_host"
        private const val RETRY_DELAY_MS = 2000L

        // An idle link sleeps and can take a few hundred ms to wake up. Android queues
        // only 20 reports meanwhile and silently drops the rest (sendReport still
        // returns true), so wake the link first and pace the first real reports.
        private const val WAKE_REPORTS = 10
        private const val WAKE_INTERVAL_MS = 50L
        private const val PACED_REPORTS = 40
        private const val PACED_INTERVAL_MS = 15L
        // After pairing, the host still has to read our services and install its
        // keyboard driver. It usually connects by itself; we only step in later.
        private const val AFTER_BOND_DELAY_MS = 4000L

        const val STATUS_BLUETOOTH_OFF = "Error: Bluetooth not enabled"
        const val STATUS_READY = "Paired & Ready"
        const val STATUS_TYPING = "Typing..."
        const val STATUS_PAUSED = "Paused"
        const val STATUS_WAITING = "Waiting for PC to connect…"
        const val STATUS_PAIRING = "Pairing... accept on both the phone and the PC"
        const val STATUS_REFUSED =
            "Error: PC did not accept the keyboard. Open Connect to PC and re-pair it."

        // ── HID Report Descriptor ────────────────────────────────────────────
        // Standard boot-protocol keyboard descriptor.
        // This exact byte sequence is required so that the PC/BIOS recognises
        // the device as a generic HID keyboard without any special driver.
        //
        // Breakdown:
        //   Usage Page (Generic Desktop)  – 0x05 0x01
        //   Usage (Keyboard)              – 0x09 0x06
        //   Collection (Application)      – 0xA1 0x01
        //     -- Input: modifier byte (8 bits = 8 modifier keys) --
        //     Usage Page (Key Codes)       – 0x05 0x07
        //     Usage Minimum (224)          – 0x19 0xE0  (Left Ctrl)
        //     Usage Maximum (231)          – 0x29 0xE7  (Right GUI)
        //     Logical Minimum (0)          – 0x15 0x00
        //     Logical Maximum (1)          – 0x25 0x01
        //     Report Size (1)              – 0x75 0x01
        //     Report Count (8)             – 0x95 0x08
        //     Input (Data, Variable, Abs)  – 0x81 0x02
        //     -- Input: reserved byte --
        //     Report Size (8)              – 0x75 0x08
        //     Report Count (1)             – 0x95 0x01
        //     Input (Constant)             – 0x81 0x01
        //     -- Output: LEDs (5 bits) + 3 padding bits --
        //     Usage Page (LEDs)            – 0x05 0x08
        //     Usage Minimum (Num Lock)     – 0x19 0x01
        //     Usage Maximum (Kana)         – 0x29 0x05
        //     Report Size (1)              – 0x75 0x01
        //     Report Count (5)             – 0x95 0x05
        //     Output (Data, Variable, Abs) – 0x91 0x02
        //     Report Size (3)              – 0x75 0x03
        //     Report Count (1)             – 0x95 0x01
        //     Output (Constant)            – 0x91 0x01
        //     -- Input: 6 key codes (6 simultaneous keys max) --
        //     Usage Page (Key Codes)       – 0x05 0x07
        //     Usage Minimum (0)            – 0x19 0x00
        //     Usage Maximum (101)          – 0x29 0x65
        //     Report Size (8)              – 0x75 0x08
        //     Report Count (6)             – 0x95 0x06
        //     Input (Data, Array, Abs)     – 0x81 0x00
        //   End Collection                 – 0xC0
        val HID_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
            0x05.toByte(), 0x01, // Usage Page (Generic Desktop)
            0x09.toByte(), 0x06, // Usage (Keyboard)
            0xA1.toByte(), 0x01, // Collection (Application)
            // Modifier byte
            0x05.toByte(), 0x07, //   Usage Page (Key Codes)
            0x19.toByte(), 0xE0.toByte(), //   Usage Minimum (224 = Left Ctrl)
            0x29.toByte(), 0xE7.toByte(), //   Usage Maximum (231 = Right GUI)
            0x15.toByte(), 0x00, //   Logical Minimum (0)
            0x25.toByte(), 0x01, //   Logical Maximum (1)
            0x75.toByte(), 0x01, //   Report Size (1 bit)
            0x95.toByte(), 0x08, //   Report Count (8)
            0x81.toByte(), 0x02, //   Input (Data, Variable, Absolute)
            // Reserved byte
            0x75.toByte(), 0x08, //   Report Size (8 bits)
            0x95.toByte(), 0x01, //   Report Count (1)
            0x81.toByte(), 0x01, //   Input (Constant)
            // LED output report
            0x05.toByte(), 0x08, //   Usage Page (LEDs)
            0x19.toByte(), 0x01, //   Usage Minimum (Num Lock)
            0x29.toByte(), 0x05, //   Usage Maximum (Kana)
            0x75.toByte(), 0x01, //   Report Size (1)
            0x95.toByte(), 0x05, //   Report Count (5)
            0x91.toByte(), 0x02, //   Output (Data, Variable, Absolute)
            0x75.toByte(), 0x03, //   Report Size (3) – padding
            0x95.toByte(), 0x01, //   Report Count (1)
            0x91.toByte(), 0x01, //   Output (Constant)
            // Key array (6 simultaneous key codes)
            0x05.toByte(), 0x07, //   Usage Page (Key Codes)
            0x19.toByte(), 0x00, //   Usage Minimum (0)
            0x29.toByte(), 0x65, //   Usage Maximum (101)
            0x75.toByte(), 0x08, //   Report Size (8 bits)
            0x95.toByte(), 0x06, //   Report Count (6)
            0x81.toByte(), 0x00, //   Input (Data, Array, Absolute)
            0xC0.toByte()        // End Collection
        )

        // HID report ID. We use 0 (no report ID prefix) which matches boot protocol.
        const val REPORT_ID: Byte = 0x00

        // ── Keymap: Char → Pair(scanCode, modifier) ──────────────────────────
        // modifier 0x00 = no modifier
        // modifier 0x02 = Left Shift
        // Scan codes follow the USB HID Usage Table (Keyboard/Keypad page, 0x07).
        val KEY_MAP: Map<Char, Pair<Byte, Byte>> = buildMap {
            // a-z (scan codes 0x04-0x1D, no modifier)
            for (i in 0..25) {
                put('a' + i, Pair((0x04 + i).toByte(), 0x00.toByte()))
            }
            // A-Z (same scan codes, Left Shift modifier = 0x02)
            for (i in 0..25) {
                put('A' + i, Pair((0x04 + i).toByte(), 0x02.toByte()))
            }
            // 1-9 (scan codes 0x1E-0x26, no modifier)
            for (i in 1..9) {
                put('0' + i, Pair((0x1D + i).toByte(), 0x00.toByte()))
            }
            // 0 (scan code 0x27)
            put('0', Pair(0x27.toByte(), 0x00.toByte()))

            // ── Special characters (US QWERTY) ────────────────────────────
            put(' ',  Pair(0x2C.toByte(), 0x00.toByte())) // Space
            put('\n', Pair(0x28.toByte(), 0x00.toByte())) // Enter
            put('\t', Pair(0x2B.toByte(), 0x00.toByte())) // Tab
            put('-',  Pair(0x2D.toByte(), 0x00.toByte())) // Minus / Hyphen
            put('=',  Pair(0x2E.toByte(), 0x00.toByte())) // Equals
            put('[',  Pair(0x2F.toByte(), 0x00.toByte())) // Left bracket
            put(']',  Pair(0x30.toByte(), 0x00.toByte())) // Right bracket
            put('\\', Pair(0x31.toByte(), 0x00.toByte())) // Backslash
            put(';',  Pair(0x33.toByte(), 0x00.toByte())) // Semicolon
            put('\'', Pair(0x34.toByte(), 0x00.toByte())) // Apostrophe
            put('`',  Pair(0x35.toByte(), 0x00.toByte())) // Grave accent
            put(',',  Pair(0x36.toByte(), 0x00.toByte())) // Comma
            put('.',  Pair(0x37.toByte(), 0x00.toByte())) // Period
            put('/',  Pair(0x38.toByte(), 0x00.toByte())) // Slash

            // Shifted punctuation (US QWERTY layout)
            put('!',  Pair(0x1E.toByte(), 0x02.toByte())) // Shift+1
            put('@',  Pair(0x1F.toByte(), 0x02.toByte())) // Shift+2
            put('#',  Pair(0x20.toByte(), 0x02.toByte())) // Shift+3
            put('$',  Pair(0x21.toByte(), 0x02.toByte())) // Shift+4
            put('%',  Pair(0x22.toByte(), 0x02.toByte())) // Shift+5
            put('^',  Pair(0x23.toByte(), 0x02.toByte())) // Shift+6
            put('&',  Pair(0x24.toByte(), 0x02.toByte())) // Shift+7
            put('*',  Pair(0x25.toByte(), 0x02.toByte())) // Shift+8
            put('(',  Pair(0x26.toByte(), 0x02.toByte())) // Shift+9
            put(')',  Pair(0x27.toByte(), 0x02.toByte())) // Shift+0
            put('_',  Pair(0x2D.toByte(), 0x02.toByte())) // Shift+-
            put('+',  Pair(0x2E.toByte(), 0x02.toByte())) // Shift+=
            put('{',  Pair(0x2F.toByte(), 0x02.toByte())) // Shift+[
            put('}',  Pair(0x30.toByte(), 0x02.toByte())) // Shift+]
            put('|',  Pair(0x31.toByte(), 0x02.toByte())) // Shift+backslash
            put(':',  Pair(0x33.toByte(), 0x02.toByte())) // Shift+;
            put('"',  Pair(0x34.toByte(), 0x02.toByte())) // Shift+'
            put('~',  Pair(0x35.toByte(), 0x02.toByte())) // Shift+`
            put('<',  Pair(0x36.toByte(), 0x02.toByte())) // Shift+,
            put('>',  Pair(0x37.toByte(), 0x02.toByte())) // Shift+.
            put('?',  Pair(0x38.toByte(), 0x02.toByte())) // Shift+/
        }

        // Code-mode editing keys (Windows/Linux shortcuts): Pair(scanCode, modifier).
        val CONTROL_KEY_MAP: Map<ControlKey, Pair<Byte, Byte>> = mapOf(
            ControlKey.ESCAPE to Pair(0x29.toByte(), 0x00.toByte()),               // Esc
            ControlKey.SELECT_TO_LINE_START to Pair(0x4A.toByte(), 0x02.toByte()), // Shift+Home
            ControlKey.SPACE to Pair(0x2C.toByte(), 0x00.toByte()),                // Space
            ControlKey.BACKSPACE to Pair(0x2A.toByte(), 0x00.toByte())             // Backspace
        )
    }

    // ── State ─────────────────────────────────────────────────────────────────

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    // Connection state is only written on the main thread; the typing thread reads it.
    @Volatile private var hidDevice: BluetoothHidDevice? = null
    @Volatile private var connectedDevice: BluetoothDevice? = null
    private var isRegistered = false
    private var proxyRequested = false
    private var receiverRegistered = false

    // Address that the user explicitly chose before the HID app was registered.
    private var pendingConnectAddress: String? = null

    // Outgoing connection attempt in progress (null when idle).
    private var connectTarget: BluetoothDevice? = null
    private var attemptsLeft = 0
    private var quietConnect = false

    // Host being forgotten and paired again, see [repairDevice].
    private var repairAddress: String? = null

    // Flag to signal the typing loop to stop.
    @Volatile private var typingCancelled = false
    @Volatile private var typingPaused = false

    // True from startTyping until its final status is posted (main thread only).
    private var isTyping = false

    // Single-thread executor used for the typing loop so we don't block the main thread.
    private val typingExecutor = Executors.newSingleThreadExecutor()

    // Handler used to post status callbacks back to the main thread.
    private val mainHandler = Handler(Looper.getMainLooper())

    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    // ── BroadcastReceiver: adapter on/off and bond-state changes ──────────────
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> onAdapterStateChanged(
                    intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                )
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                        ?: return
                    onBondStateChanged(
                        device,
                        intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE),
                        intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE)
                    )
                }
            }
        }
    }

    private fun onAdapterStateChanged(state: Int) {
        Log.d(TAG, "Adapter state changed: $state")
        when (state) {
            // Without this the app would stay unregistered when it was opened with
            // Bluetooth off, and a PC paired in that state never sees a keyboard.
            BluetoothAdapter.STATE_ON -> requestHidProxy()
            BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                releaseHidProxy()
                postStatus(STATUS_BLUETOOTH_OFF)
            }
        }
    }

    private fun onBondStateChanged(device: BluetoothDevice, state: Int, previous: Int) {
        Log.d(TAG, "Bond state changed: ${device.address} $previous → $state")
        val repairing = repairAddress == device.address
        when (state) {
            BluetoothDevice.BOND_BONDED -> {
                if (repairing) repairAddress = null
                if (!canBeHost(device)) return
                postStatus("Device bonded – connecting...")
                startConnect(device, attempts = 3, initialDelayMs = AFTER_BOND_DELAY_MS)
            }
            BluetoothDevice.BOND_BONDING -> {
                // Connecting to a PC that forgot this phone also lands here: Android
                // starts a new pairing by itself and waits 30 s for both sides.
                if (repairing || connectTarget?.address == device.address) postStatus(STATUS_PAIRING)
            }
            BluetoothDevice.BOND_NONE -> {
                val connecting = connectTarget?.address == device.address
                if (connecting) cancelConnect()
                if (!repairing && !connecting) return
                if (repairing && previous == BluetoothDevice.BOND_BONDED) {
                    postStatus(STATUS_PAIRING)
                    mainHandler.postDelayed({
                        if (repairAddress == device.address && !device.createBond()) pairingFailed()
                    }, 1000)
                } else {
                    pairingFailed()
                }
            }
        }
    }

    private fun pairingFailed() {
        repairAddress = null
        postStatus("Error: Pairing failed. On the PC, add this phone in Bluetooth settings.")
    }

    // ── HID Callback ──────────────────────────────────────────────────────────
    // BluetoothHidDevice.Callback receives profile events (connected, disconnected, etc.)
    private val hidCallback = object : BluetoothHidDevice.Callback() {

        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            Log.d(TAG, "onAppStatusChanged: registered=$registered")
            isRegistered = registered
            if (registered) {
                postStatus(STATUS_WAITING)
                // Connect to the host the user picked, or quietly try the last one.
                val chosen = pendingConnectAddress
                pendingConnectAddress = null
                val address = chosen ?: prefs.getString(PREF_LAST_HOST, null) ?: return
                val target = findBonded(address) ?: return
                startConnect(target, attempts = 2, initialDelayMs = 500, quiet = chosen == null)
            } else {
                connectedDevice = null
                cancelConnect()
                postStatus("Not registered")
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            Log.d(TAG, "onConnectionStateChanged: state=$state device=${device.address}")
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    cancelConnect()
                    connectedDevice = device
                    prefs.edit().putString(PREF_LAST_HOST, device.address).apply()
                    postStatus(STATUS_READY)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (connectedDevice?.address == device.address) connectedDevice = null
                    if (connectTarget?.address == device.address) {
                        onConnectAttemptFailed()
                    } else {
                        postStatus("Disconnected")
                    }
                }
                BluetoothProfile.STATE_CONNECTING -> postStatus("Connecting...")
                BluetoothProfile.STATE_DISCONNECTING -> postStatus("Disconnecting...")
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            // Respond with an empty report. Required by the protocol.
            hidDevice?.replyReport(device, type, id, ByteArray(8))
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS.toByte())
        }

        override fun onInterruptData(device: BluetoothDevice, reportId: Byte, data: ByteArray) {}
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Starts the foreground service to keep the process alive, then registers the
     * HID app. If Bluetooth is off, registration happens as soon as it is turned on.
     */
    fun register() {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            postStatus("Error: Bluetooth not available")
            return
        }

        if (!receiverRegistered) {
            context.registerReceiver(bluetoothReceiver, IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            })
            receiverRegistered = true
        }

        // Must start while the app is visible, so do it even if Bluetooth is still off.
        try {
            context.startForegroundService(Intent(context, HidForegroundService::class.java))
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not start foreground service", e)
        }

        if (adapter.isEnabled) requestHidProxy() else postStatus(STATUS_BLUETOOTH_OFF)
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            Log.d(TAG, "HID profile proxy connected")
            val hid = proxy as BluetoothHidDevice
            hidDevice = hid

            val sdp = BluetoothHidDeviceAppSdpSettings(
                "HID Keyboard", "Flutter HID Keyboard", "Android",
                BluetoothHidDevice.SUBCLASS1_KEYBOARD,
                HID_REPORT_DESCRIPTOR
            )
            val qos = BluetoothHidDeviceAppQosSettings(
                BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                800, 9, 0, 10000, Integer.MAX_VALUE
            )
            // Callbacks must arrive in order, so use the main thread and not a thread pool.
            if (!hid.registerApp(sdp, null, qos, context.mainExecutor, hidCallback)) {
                postStatus("Error: Could not register keyboard. Close other Bluetooth keyboard apps.")
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            Log.d(TAG, "HID profile proxy disconnected")
            hidDevice = null
            isRegistered = false
            connectedDevice = null
            cancelConnect()
            postStatus("Disconnected")
        }
    }

    private fun requestHidProxy() {
        if (proxyRequested) return
        proxyRequested = bluetoothAdapter
            ?.getProfileProxy(context, proxyListener, BluetoothProfile.HID_DEVICE) == true
        if (!proxyRequested) postStatus("Error: This phone does not support Bluetooth keyboard mode")
    }

    private fun releaseHidProxy() {
        cancelConnect()
        hidDevice?.let { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        hidDevice = null
        connectedDevice = null
        isRegistered = false
        proxyRequested = false
    }

    fun unregister() {
        typingCancelled = true
        if (receiverRegistered) {
            context.unregisterReceiver(bluetoothReceiver)
            receiverRegistered = false
        }
        hidDevice?.unregisterApp()
        releaseHidProxy()
        context.stopService(Intent(context, HidForegroundService::class.java))
    }

    /**
     * Returns a list of already-bonded (paired) Bluetooth devices as
     * List<Map<String,String>> with keys "name", "address" and "type" ("computer"
     * or "other"), computers first. Audio devices and other accessories that can
     * never use a keyboard are left out.
     */
    fun getPairedDevices(): List<Map<String, String>> {
        val adapter = bluetoothAdapter ?: return emptyList()
        return adapter.bondedDevices.orEmpty()
            .filter(::canBeHost)
            .sortedByDescending(::isComputer)
            .map { d ->
                mapOf(
                    "name" to (d.name ?: "Unknown"),
                    "address" to d.address,
                    "type" to if (isComputer(d)) "computer" else "other"
                )
            }
    }

    fun hasPairedComputer(): Boolean =
        bluetoothAdapter?.bondedDevices.orEmpty().any(::isComputer)

    private fun isComputer(device: BluetoothDevice) =
        device.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER

    /** False for device types that are known not to accept a keyboard (earbuds, mice, ...). */
    private fun canBeHost(device: BluetoothDevice) = when (device.bluetoothClass?.majorDeviceClass) {
        BluetoothClass.Device.Major.AUDIO_VIDEO,
        BluetoothClass.Device.Major.PERIPHERAL,
        BluetoothClass.Device.Major.WEARABLE,
        BluetoothClass.Device.Major.HEALTH,
        BluetoothClass.Device.Major.IMAGING,
        BluetoothClass.Device.Major.TOY -> false
        else -> true
    }

    private fun findBonded(address: String): BluetoothDevice? =
        bluetoothAdapter?.bondedDevices?.firstOrNull { it.address == address }

    /**
     * Tells the HID device to connect to the already-bonded device with
     * the given Bluetooth MAC address.  The host (PC) must already be
     * paired with this Android phone via the normal Bluetooth settings.
     */
    fun connectToDevice(address: String) {
        val adapter = bluetoothAdapter ?: run {
            postStatus("Error: Bluetooth not available"); return
        }
        if (!adapter.isEnabled) {
            postStatus(STATUS_BLUETOOTH_OFF); return
        }
        val target = findBonded(address)
        if (target == null) {
            postStatus("Error: Device not bonded – pair via Android Settings first")
            return
        }
        if (!isRegistered) {
            pendingConnectAddress = address
            postStatus("Registering HID...")
            register()
            return
        }
        if (connectedDevice?.address == address) {
            postStatus(currentStatus())
            return
        }
        // The phone can only be plugged into one host at a time.
        val previous = connectedDevice
        if (previous != null) hidDevice?.disconnect(previous)
        startConnect(target, attempts = 2, initialDelayMs = if (previous != null) 1500 else 0)
    }

    /**
     * Forgets the pairing with [address] and pairs again while the keyboard is
     * registered. Needed when only one side still remembers the pairing, or when
     * the PC was paired while KeyStream was closed and so never saw a keyboard.
     */
    fun repairDevice(address: String) {
        val target = findBonded(address)
        if (target == null) {
            postStatus("Error: Device not bonded – pair via Android Settings first")
            return
        }
        if (!isRegistered) {
            postStatus("Error: Keyboard not ready yet. Try again in a moment.")
            return
        }
        cancelConnect()
        repairAddress = address
        postStatus("Pairing... removing the old pairing")
        // There is no public API to forget a device.
        val removed = try {
            target.javaClass.getMethod("removeBond").invoke(target) == true
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "removeBond failed", e)
            false
        }
        if (!removed) {
            repairAddress = null
            postStatus("Error: Unpair the PC in Android Bluetooth settings, then pair again")
        }
    }

    // ── Outgoing connection with retries (main thread only) ───────────────────

    private val connectRunnable = Runnable {
        val target = connectTarget ?: return@Runnable
        val hid = hidDevice
        if (hid == null || !isRegistered) {
            cancelConnect()
            postStatus("Error: HID profile not ready")
            return@Runnable
        }
        attemptsLeft--
        postStatus("Connecting...")
        Log.d(TAG, "hid.connect(${target.address}), attempts left after this: $attemptsLeft")
        // The result comes back via onConnectionStateChanged.
        if (!hid.connect(target)) onConnectAttemptFailed()
    }

    /** With [quiet], running out of attempts is not reported as an error. */
    private fun startConnect(
        device: BluetoothDevice, attempts: Int, initialDelayMs: Long = 0, quiet: Boolean = false
    ) {
        cancelConnect()
        connectTarget = device
        attemptsLeft = attempts
        quietConnect = quiet
        mainHandler.postDelayed(connectRunnable, initialDelayMs)
    }

    private fun cancelConnect() {
        mainHandler.removeCallbacks(connectRunnable)
        connectTarget = null
    }

    private fun onConnectAttemptFailed() {
        Log.d(TAG, "Connection attempt failed, attempts left: $attemptsLeft")
        mainHandler.removeCallbacks(connectRunnable)
        if (attemptsLeft > 0) {
            mainHandler.postDelayed(connectRunnable, RETRY_DELAY_MS)
        } else {
            connectTarget = null
            postStatus(if (quietConnect) STATUS_WAITING else STATUS_REFUSED)
        }
    }

    // ────────────────────────────────────────────────────────────────────
    // IMPORTANT FIX:
    //   stopTyping() must NOT change the Bluetooth connection state.
    //   It only cancels the typing loop.  After cancellation, we check
    //   whether the HID connection is still alive and report the correct
    //   status back ("Paired & Ready" if still connected, otherwise
    //   "Disconnected").
    // ────────────────────────────────────────────────────────────────────

    /**
     * Types [text] character by character over Bluetooth HID.
     * Preserves source whitespace. In Code mode, editor auto-indent after Enter
     * is replaced with the source indentation (see [TypingEngine]).
     * Each character produces a key-down report followed by a key-up report.
     * Runs on a background thread so the UI stays responsive.
     */
    fun startTyping(text: String, options: TypingOptions = TypingOptions()) {
        if (isTyping) return
        val device = connectedDevice ?: run { postStatus("Error: No device connected"); return }
        val hid = hidDevice ?: run { postStatus("Error: HID not ready"); return }

        typingCancelled = false
        typingPaused = false
        isTyping = true
        postStatus(STATUS_TYPING)

        typingExecutor.submit {
            var pacedLeft = 0
            var lastSentAt = 0L
            fun wakeLink() {
                repeat(WAKE_REPORTS) {
                    if (typingCancelled) return
                    hid.sendReport(device, REPORT_ID.toInt(), ByteArray(8))
                    Thread.sleep(WAKE_INTERVAL_MS)
                }
                pacedLeft = PACED_REPORTS
            }
            fun send(report: ByteArray, error: String) {
                if (pacedLeft > 0) {
                    pacedLeft--
                    val wait = lastSentAt + PACED_INTERVAL_MS - SystemClock.elapsedRealtime()
                    if (wait > 0) Thread.sleep(wait)
                }
                check(hid.sendReport(device, REPORT_ID.toInt(), report)) { error }
                lastSentAt = SystemClock.elapsedRealtime()
            }
            fun sendKey(scanCode: Byte, modifier: Byte) = send(
                byteArrayOf(modifier, 0x00, scanCode, 0x00, 0x00, 0x00, 0x00, 0x00),
                "Could not send key"
            )
            var error: String? = null
            try {
                wakeLink()
                TypingEngine(
                    keyDown = { ch ->
                        val pair = KEY_MAP[ch]
                        if (pair == null) {
                            false
                        } else {
                            sendKey(pair.first, pair.second)
                            true
                        }
                    },
                    controlKeyDown = { key ->
                        val (scanCode, modifier) = CONTROL_KEY_MAP.getValue(key)
                        sendKey(scanCode, modifier)
                    },
                    keyUp = { send(ByteArray(8), "Could not release key") },
                    isCancelled = { typingCancelled || connectedDevice != device },
                    isPaused = { typingPaused },
                    onResume = ::wakeLink // The link falls asleep during a pause.
                ).type(text, options)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                Log.e(TAG, "Typing error", e)
                error = "Error: ${e.message}"
            }

            // Completed, stopped or failed. Clear isTyping together with the final
            // status, so a late pause can never leave the app showing "Paused".
            mainHandler.post {
                isTyping = false
                typingPaused = false
                // A lost connection matters more than the send error it caused.
                statusCallback(when {
                    connectedDevice != null -> error ?: STATUS_READY
                    bluetoothAdapter?.isEnabled != true -> STATUS_BLUETOOTH_OFF
                    else -> "Disconnected"
                })
            }
        }
    }

    /** Pauses after the current character, with every key released. */
    fun pauseTyping() {
        if (!isTyping || typingPaused || typingCancelled) return
        typingPaused = true
        postStatus(STATUS_PAUSED)
    }

    /** Continues with the next character, wherever the PC's cursor is now. */
    fun resumeTyping() {
        if (!isTyping || !typingPaused) return
        typingPaused = false
        postStatus(STATUS_TYPING)
    }

    /**
     * Signals the typing background thread to stop after the current character.
     */
    fun stopTyping() {
        // ONLY cancel the typing loop. Do NOT touch the Bluetooth connection.
        typingCancelled = true
        // Don't post a new status here; the typing thread's finally-block
        // will post "Paired & Ready" once it exits cleanly.
    }

    /**
     * Returns the current status as a plain string (useful for initial query).
     */
    fun currentStatus(): String {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) return STATUS_BLUETOOTH_OFF
        if (!isRegistered) return "Initialising..."
        if (connectedDevice == null) return STATUS_WAITING
        return if (!isTyping) STATUS_READY else if (typingPaused) STATUS_PAUSED else STATUS_TYPING
    }

    private fun postStatus(s: String) = mainHandler.post { statusCallback(s) }
}



