package com.xl6.blackdiamond.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * In-Built Android Auto Receiver Console (USB AOA2 + Wireless Direct Port 5277).
 * Zero dependency on ZLINK or third-party CarPlay/AA bridge apps.
 */
class AndroidAutoActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvStateBadge: TextView
    private lateinit var tvIpAddress: TextView
    private lateinit var tvUsbInfo: TextView
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView
    private lateinit var btnWirelessDirect: TextView
    private lateinit var tvProjectionStatus: TextView
    private lateinit var projectionContainer: View
    private lateinit var connectCard: View
    private lateinit var usbManager: UsbManager

    @Volatile private var listening = false
    @Volatile private var connected = false
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    private var usbReceiverRegistered = false
    private val logLines = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val device = extractUsbDevice(intent)
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (device != null && granted) {
                appendLog("USB permission granted for ${device.productName ?: device.deviceName}")
                performAoaHandshakeAsync(device)
            } else {
                updateStatus("USB permission denied. Allow USB access and retry.")
                appendLog("USB permission denied")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LandscapeLockHelper.lockActivity(this)
        setContentView(R.layout.activity_android_auto)

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        bindViews()
        registerUsbPermissionReceiver()
        setupListeners()
        refreshHardwareStatus()
        appendLog("Receiver initialized (AOA2 + TCP :5277)")

        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            extractUsbDevice(intent)?.let { requestOrRunAoa(it) }
        } else if (intent?.getBooleanExtra(EXTRA_AUTO_START_WIRELESS, false) == true) {
            startWirelessServer()
        }
    }

    private fun bindViews() {
        tvStatus = findViewById(R.id.tvAaStatus)
        tvStateBadge = findViewById(R.id.tvAaStateBadge)
        tvIpAddress = findViewById(R.id.tvAaIpAddress)
        tvUsbInfo = findViewById(R.id.tvAaUsbInfo)
        tvLog = findViewById(R.id.tvAaLog)
        scrollLog = findViewById(R.id.scrollAaLog)
        btnWirelessDirect = findViewById(R.id.btnWirelessDirect)
        tvProjectionStatus = findViewById(R.id.tvProjectionStatus)
        projectionContainer = findViewById(R.id.aaProjectionContainer)
        connectCard = findViewById(R.id.aaConnectCard)
    }

    private fun setupListeners() {
        findViewById<View>(R.id.btnAaBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnProjectionHome).setOnClickListener { finish() }
        findViewById<View>(R.id.btnDisconnectSession).setOnClickListener { disconnectSession() }
        findViewById<View>(R.id.btnUsbDirect).setOnClickListener { startUsbAoaScan() }
        btnWirelessDirect.setOnClickListener {
            if (listening) stopWirelessServer() else startWirelessServer()
        }
        findViewById<View>(R.id.btnRetryWireless).setOnClickListener {
            retryWirelessServer()
        }
        findViewById<View>(R.id.btnAaHotspot).setOnClickListener {
            appendLog("Opening Hotspot settings...")
            PackageResolver.openHotspotSettings(this)
        }
        findViewById<View>(R.id.btnClearLog).setOnClickListener {
            logLines.clear()
            tvLog.text = ""
        }
    }

    override fun onResume() {
        super.onResume()
        LandscapeLockHelper.lockActivity(this)
        refreshHardwareStatus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        refreshHardwareStatus()
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            extractUsbDevice(intent)?.let { requestOrRunAoa(it) }
        } else if (intent.getBooleanExtra(EXTRA_AUTO_START_WIRELESS, false) && !listening && !connected) {
            startWirelessServer()
        }
    }

    private fun refreshHardwareStatus() {
        val ip = detectLocalIpv4()
        tvIpAddress.text = if (ip != null) "$ip:5277" else "No Wi-Fi / Hotspot"

        val devices = usbManager.deviceList.values
        tvUsbInfo.text = if (devices.isEmpty()) {
            "No USB phone"
        } else {
            val first = devices.first()
            first.productName?.takeIf { it.isNotBlank() } ?: "USB Device (${devices.size})"
        }
    }

    private fun detectLocalIpv4(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var fallback: String? = null
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = ni.inetAddresses.toList()
                for (addr in addrs) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val name = ni.name.lowercase(Locale.ROOT)
                        if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan")) {
                            return@runCatching addr.hostAddress
                        }
                        if (fallback == null) fallback = addr.hostAddress
                    }
                }
            }
            fallback
        }.getOrNull()
    }

    private fun registerUsbPermissionReceiver() {
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        ContextCompat.registerReceiver(
            this,
            usbPermissionReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        usbReceiverRegistered = true
    }

    @Suppress("DEPRECATION")
    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    private fun startUsbAoaScan() {
        refreshHardwareStatus()
        val devices = usbManager.deviceList.values
        if (devices.isEmpty()) {
            updateStatus("No phone detected on USB. Plug into the data USB port.")
            appendLog("USB scan: 0 devices found")
            return
        }
        val target: UsbDevice = devices.first()
        appendLog("USB scan: found ${target.productName ?: target.deviceName}")
        requestOrRunAoa(target)
    }

    private fun requestOrRunAoa(target: UsbDevice) {
        if (!usbManager.hasPermission(target)) {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val permIntent = PendingIntent.getBroadcast(
                this,
                0,
                Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                flags
            )
            updateStatus("Requesting USB permission for ${target.productName ?: target.deviceName}...")
            appendLog("Requesting USB permission...")
            runCatching {
                usbManager.requestPermission(target, permIntent)
            }.onFailure {
                updateStatus("Failed to request USB permission: ${it.localizedMessage}")
                appendLog("USB permission error: ${it.localizedMessage}")
            }
            return
        }
        performAoaHandshakeAsync(target)
    }

    private fun performAoaHandshakeAsync(target: UsbDevice) {
        updateStatus("Sending AOA2 handshake to ${target.productName ?: target.deviceName}...")
        appendLog("Starting AOA2 handshake...")
        thread(name = "xl6-aoa-handshake") {
            val ok = tryAoaHandshake(target)
            if (ok) {
                updateBadge("● USB READY", R.color.accent_emerald)
                updateStatus("AOA2 handshake sent! Confirm Android Auto on your phone.")
                appendLog("AOA2 START_ACCESSORY sent OK")
            } else {
                updateStatus("Device rejected AOA2. Unlock phone & enable MTP/File Transfer.")
                appendLog("AOA2 handshake failed")
            }
        }
    }

    private fun tryAoaHandshake(device: UsbDevice): Boolean {
        if (!usbManager.hasPermission(device)) return false
        val conn = usbManager.openDevice(device) ?: return false
        return try {
            val buf = ByteArray(2)
            val proto = conn.controlTransfer(
                UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_VENDOR,
                51, 0, 0, buf, 2, 1000
            )
            if (proto < 0) return false
            val version = (buf[0].toInt() and 0xFF) or ((buf[1].toInt() and 0xFF) shl 8)
            if (version < 1) return false

            sendAoaString(conn, 0, "Android")
            sendAoaString(conn, 1, "Android Auto")
            sendAoaString(conn, 2, "XL6 Black Diamond Head Unit")
            sendAoaString(conn, 3, "2.0")
            sendAoaString(conn, 4, "https://android.com/auto")
            sendAoaString(conn, 5, "XL6-T100-001")
            conn.controlTransfer(
                UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR,
                53, 0, 0, null, 0, 1000
            ) >= 0
        } finally {
            conn.close()
        }
    }

    private fun sendAoaString(conn: UsbDeviceConnection, index: Int, value: String) {
        val bytes = (value + "\u0000").toByteArray(Charsets.UTF_8)
        conn.controlTransfer(
            UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR,
            52, 0, index, bytes, bytes.size, 1000
        )
    }

    private fun startWirelessServer() {
        if (listening) return
        closeSockets()
        refreshHardwareStatus()
        listening = true
        connected = false
        val ip = detectLocalIpv4()
        val endpoint = if (ip != null) "$ip:5277" else "0.0.0.0:5277"

        btnWirelessDirect.text = "Stop Wireless Listener"
        btnWirelessDirect.setBackgroundResource(R.drawable.bg_tile_default)
        btnWirelessDirect.setTextColor(ContextCompat.getColor(this, R.color.accent_red))
        updateBadge("● LISTENING :5277", R.color.accent_cyan)
        updateStatus("Listening on $endpoint — Start Head Unit Server on your phone.")
        appendLog("TCP listener started on $endpoint")

        thread(name = "xl6-aa-wireless") {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(5277))
                serverSocket = ss
                val client: Socket = ss.accept()
                clientSocket = client
                listening = false
                connected = true
                val peer = client.inetAddress?.hostAddress ?: "phone"
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        appendLog("Connected to $peer:5277")
                        updateBadge("● CONNECTED", R.color.accent_emerald)
                        tvStatus.text = "Connected to $peer:5277"
                        tvProjectionStatus.text = "Connected to $peer:5277 — awaiting AAP video stream"
                        connectCard.visibility = View.GONE
                        projectionContainer.visibility = View.VISIBLE
                    }
                }
            } catch (t: Throwable) {
                val wasListening = listening
                listening = false
                if (wasListening) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            resetWirelessButton()
                            updateBadge("● READY", R.color.accent_emerald)
                            updateStatus("Wireless listener stopped: ${t.localizedMessage ?: "error"}")
                            appendLog("Listener stopped: ${t.localizedMessage ?: "error"}")
                        }
                    }
                }
            } finally {
                runCatching { serverSocket?.close() }
                serverSocket = null
            }
        }
    }

    private fun retryWirelessServer() {
        appendLog("Retrying TCP :5277 listener...")
        listening = false
        connected = false
        closeSockets()
        startWirelessServer()
    }

    private fun stopWirelessServer() {
        listening = false
        closeSockets()
        resetWirelessButton()
        updateBadge("● READY", R.color.accent_emerald)
        updateStatus("Wireless listener stopped.")
        appendLog("TCP listener stopped by user")
    }

    private fun disconnectSession() {
        listening = false
        connected = false
        closeSockets()
        projectionContainer.visibility = View.GONE
        connectCard.visibility = View.VISIBLE
        resetWirelessButton()
        updateBadge("● READY", R.color.accent_emerald)
        updateStatus("Disconnected. Ready for USB or Wireless :5277.")
        appendLog("Session disconnected")
    }

    private fun resetWirelessButton() {
        btnWirelessDirect.text = "Start Wireless (:5277)"
        btnWirelessDirect.setBackgroundResource(R.drawable.bg_tile_call)
        btnWirelessDirect.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
    }

    private fun updateBadge(text: String, colorRes: Int) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                tvStateBadge.text = text
                tvStateBadge.setTextColor(ContextCompat.getColor(this, colorRes))
            }
        }
    }

    private fun updateStatus(message: String) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                tvStatus.text = message
            }
        }
    }

    private fun appendLog(entry: String) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                val stamp = timeFmt.format(Date())
                logLines.addLast("[$stamp] $entry")
                while (logLines.size > 40) logLines.removeFirst()
                tvLog.text = logLines.joinToString("\n")
                scrollLog.post { scrollLog.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun closeSockets() {
        runCatching { clientSocket?.close() }
        clientSocket = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    override fun onDestroy() {
        super.onDestroy()
        listening = false
        connected = false
        closeSockets()
        if (usbReceiverRegistered) {
            runCatching { unregisterReceiver(usbPermissionReceiver) }
            usbReceiverRegistered = false
        }
    }

    companion object {
        const val EXTRA_AUTO_START_WIRELESS = "extra_auto_start_wireless"
        private const val ACTION_USB_PERMISSION = "com.xl6.blackdiamond.launcher.USB_PERMISSION"
    }
}
