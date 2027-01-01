package com.xl6.blackdiamond.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var prefs: LauncherPrefs
    private lateinit var voiceManager: VoiceManager
    private lateinit var audioManager: AudioManager
    private var locationManager: LocationManager? = null

    private lateinit var tvClock: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvStatusSub: TextView
    private lateinit var tvTrip: TextView
    private lateinit var tvMode: TextView
    private lateinit var tvLightsPill: TextView
    private lateinit var tvDoorBanner: TextView
    private lateinit var liveCarView: LiveCarCanvasView

    private lateinit var bootOverlay: View
    private lateinit var ivBootLogo: ImageView
    private lateinit var tvBootSubtitle: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var lastLocation: Location? = null
    private var tripMeters: Float = 0f
    private var currentSpeedKmh: Float = 0f
    private var activeDoorOpen: String? = null
    private var demoStateIndex: Int = 0
    private var gpsActive: Boolean = false

    // Listens for Maruti Suzuki CAN-bus door broadcasts on T100/Allwinner head units
    private val canDoorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val rawDoor = intent.getStringExtra("door")
                ?.trim()
                ?.uppercase(Locale.ROOT)
            val door = when {
                !rawDoor.isNullOrEmpty() && rawDoor !in setOf("NONE", "CLOSED", "OK", "OFF") -> rawDoor
                intent.getBooleanExtra("fl", false) -> "FL"
                intent.getBooleanExtra("fr", false) -> "FR"
                intent.getBooleanExtra("rl", false) -> "RL"
                intent.getBooleanExtra("rr", false) -> "RR"
                intent.getBooleanExtra("boot", false) -> "BOOT"
                else -> null
            }
            activeDoorOpen = door
            updateCarVisuals()
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            val now = Date()
            val timePattern = if (DateFormat.is24HourFormat(this@MainActivity)) "HH:mm" else "hh:mm"
            tvClock.text = SimpleDateFormat(timePattern, Locale.getDefault()).format(now)
            tvDate.text = SimpleDateFormat("EEE, dd MMM", Locale.getDefault()).format(now)
            updateCarVisuals()
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = LauncherPrefs(this)
        voiceManager = VoiceManager(this, prefs)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager

        bindViews()
        setupListeners()
        registerCanDoorReceiver()
        startGpsIfPermitted()
        updateCarVisuals()

        if (prefs.showBootSplash && prefs.pendingColdBoot) {
            prefs.pendingColdBoot = false
            playBootSequence()
        } else {
            bootOverlay.visibility = View.GONE
        }
    }

    private fun bindViews() {
        tvClock = findViewById(R.id.tvClock)
        tvDate = findViewById(R.id.tvDate)
        tvSpeed = findViewById(R.id.tvSpeed)
        tvStatusSub = findViewById(R.id.tvStatusSub)
        tvTrip = findViewById(R.id.tvTrip)
        tvMode = findViewById(R.id.tvMode)
        tvLightsPill = findViewById(R.id.tvLightsPill)
        tvDoorBanner = findViewById(R.id.tvDoorBanner)
        liveCarView = findViewById(R.id.liveCarView)
        bootOverlay = findViewById(R.id.bootSplashOverlay)
        ivBootLogo = findViewById(R.id.ivBootLogo)
        tvBootSubtitle = findViewById(R.id.tvBootSubtitle)
    }

    private fun setupListeners() {
        bootOverlay.setOnClickListener { hideBootSequence() }

        // Top bar pills
        tvLightsPill.setOnClickListener {
            prefs.autoNightLights = false
            prefs.manualLightsOn = !prefs.manualLightsOn
            updateCarVisuals()
        }
        findViewById<View>(R.id.btnHotspotTop).setOnClickListener {
            PackageResolver.openHotspotSettings(this)
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }

        // Tap car panel to cycle live preview states (Normal -> Night Lights -> Door Open -> Clear)
        liveCarView.setOnClickListener {
            demoStateIndex = (demoStateIndex + 1) % 4
            when (demoStateIndex) {
                0 -> { activeDoorOpen = null; prefs.autoNightLights = true; prefs.manualLightsOn = false }
                1 -> { activeDoorOpen = null; prefs.autoNightLights = false; prefs.manualLightsOn = true }
                2 -> { activeDoorOpen = "FR" }
                3 -> { activeDoorOpen = null; prefs.autoNightLights = true }
            }
            updateCarVisuals()
        }

        // Built-in Android Auto (no ZLINK!)
        findViewById<View>(R.id.tileAndroidAuto).setOnClickListener {
            startActivity(Intent(this, AndroidAutoActivity::class.java))
        }

        // Phone, Maps, Radio, Hotspot, Apps
        findViewById<View>(R.id.tilePhone).setOnClickListener {
            PackageResolver.launchSlot(this, prefs, LauncherPrefs.SLOT_CALL)
        }
        findViewById<View>(R.id.tileMaps).setOnClickListener {
            PackageResolver.launchSlot(this, prefs, LauncherPrefs.SLOT_NAV)
        }
        findViewById<View>(R.id.tileRadio).setOnClickListener {
            PackageResolver.launchSlot(this, prefs, LauncherPrefs.SLOT_RADIO)
        }
        findViewById<View>(R.id.tileHotspot).setOnClickListener {
            PackageResolver.openHotspotSettings(this)
        }
        findViewById<View>(R.id.tileApps).setOnClickListener {
            AppDrawerDialog(this, prefs).show()
        }

        // Music bar
        findViewById<View>(R.id.btnMediaPrev).setOnClickListener { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        findViewById<View>(R.id.btnMediaPlayPause).setOnClickListener { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        findViewById<View>(R.id.btnMediaNext).setOnClickListener { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
        findViewById<View>(R.id.cardMusic).setOnClickListener {
            PackageResolver.launchSlot(this, prefs, LauncherPrefs.SLOT_MUSIC)
        }
    }

    private fun isNightHour(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 18 || h < 6
    }

    private fun updateCarVisuals() {
        val lightsOn = if (prefs.autoNightLights) isNightHour() else prefs.manualLightsOn
        liveCarView.setTelemetry(currentSpeedKmh, lightsOn, activeDoorOpen)

        tvSpeed.text = currentSpeedKmh.toInt().toString()
        if (activeDoorOpen != null) {
            val doorName = when (activeDoorOpen) {
                "FL" -> "FRONT LEFT DOOR OPEN"
                "FR" -> "FRONT RIGHT DOOR OPEN"
                "RL" -> "REAR LEFT DOOR OPEN"
                "RR" -> "REAR RIGHT DOOR OPEN"
                else -> "BOOT / TAILGATE OPEN"
            }
            tvDoorBanner.text = doorName
            tvDoorBanner.visibility = View.VISIBLE
            tvStatusSub.text = if (currentSpeedKmh >= 3f) "MOVING • DOOR OPEN" else "PARKED"
            tvMode.text = "ALERT"
            tvLightsPill.text = "DOOR OPEN"
        } else {
            tvDoorBanner.visibility = View.GONE
            val gpsLabel = if (gpsActive) "GPS ACTIVE" else "GPS STANDBY"
            tvStatusSub.text = if (lightsOn) "DRIVING • LIGHTS ON" else gpsLabel
            tvMode.text = if (lightsOn) "NIGHT" else "CITY"
            tvLightsPill.text = if (lightsOn) "LIGHTS ON" else "LIGHTS AUTO"
        }
    }

    private fun playBootSequence() {
        handler.removeCallbacks(hideBootRunnable)
        bootOverlay.animate().cancel()
        ivBootLogo.animate().cancel()
        tvBootSubtitle.animate().cancel()

        bootOverlay.visibility = View.VISIBLE
        bootOverlay.alpha = 1f
        ivBootLogo.alpha = 0f
        ivBootLogo.scaleX = 0.94f
        ivBootLogo.scaleY = 0.94f
        tvBootSubtitle.alpha = 0f
        tvBootSubtitle.text = when (prefs.voiceMode) {
            "tts" -> prefs.customTtsText
            "file" -> "Welcome aboard Suzuki Airlines"
            else -> "Welcome aboard Suzuki Airlines"
        }

        ivBootLogo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(1100L)
            .start()

        tvBootSubtitle.animate()
            .alpha(1f)
            .setStartDelay(500L)
            .setDuration(700L)
            .start()

        // Start Suzuki Airlines deep male voice
        voiceManager.playWelcomeVoice()

        handler.postDelayed(hideBootRunnable, 8200L)
    }

    private val hideBootRunnable = Runnable { hideBootSequence() }

    private fun hideBootSequence() {
        handler.removeCallbacks(hideBootRunnable)
        voiceManager.stop()
        bootOverlay.animate().cancel()
        ivBootLogo.animate().cancel()
        tvBootSubtitle.animate().cancel()
        bootOverlay.animate()
            .alpha(0f)
            .setDuration(550L)
            .withEndAction {
                if (!isFinishing && !isDestroyed) {
                    bootOverlay.visibility = View.GONE
                }
            }
            .start()
    }

    private fun showSettingsDialog() {
        val voiceLabel = when (prefs.voiceMode) {
            "file" -> "Custom Audio File"
            "tts" -> "Custom Spoken Text"
            "mute" -> "Muted"
            else -> "Suzuki Airlines (Deep Male)"
        }
        val items = arrayOf(
            "Set XL6 as Default Home Launcher",
            "Replay Boot Logo & Voice Now",
            "Boot Voice: $voiceLabel (Change Voice)",
            "Pick Custom Voice Audio File (.mp3 / .wav)",
            "Type Custom Boot Greeting (Deep Male TTS)",
            "Reset Voice to Default Suzuki Airlines",
            "Auto Night Headlights: ${if (prefs.autoNightLights) "ON" else "MANUAL"}",
            "Open Hotspot Settings (Fix Auto-Off)"
        )
        AlertDialog.Builder(this)
            .setTitle("XL6 Black Diamond")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> runCatching {
                        startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure {
                        Toast.makeText(this, "Go to Settings → Apps → Default Apps → Home App", Toast.LENGTH_LONG).show()
                    }
                    1 -> playBootSequence()
                    2 -> {
                        if (prefs.voiceMode == "mute") {
                            prefs.voiceMode = prefs.lastActiveVoiceMode
                        } else {
                            prefs.lastActiveVoiceMode = prefs.voiceMode
                            prefs.voiceMode = "mute"
                        }
                        Toast.makeText(this, "Boot Voice: ${prefs.voiceMode}", Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            type = "audio/*"
                        }
                        runCatching {
                            @Suppress("DEPRECATION")
                            startActivityForResult(picker, REQ_PICK_VOICE)
                        }.onFailure {
                            Toast.makeText(this, "No audio file picker available on this unit.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    4 -> showCustomTtsDialog()
                    5 -> {
                        prefs.voiceMode = "default"
                        prefs.lastActiveVoiceMode = "default"
                        prefs.customVoiceUri = null
                        Toast.makeText(this, "Restored Suzuki Airlines deep male voice", Toast.LENGTH_SHORT).show()
                    }
                    6 -> {
                        prefs.autoNightLights = !prefs.autoNightLights
                        updateCarVisuals()
                    }
                    7 -> PackageResolver.openHotspotSettings(this)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCustomTtsDialog() {
        val et = EditText(this).apply {
            setText(prefs.customTtsText)
            hint = "Enter your custom boot welcome line..."
            setPadding(40, 30, 40, 30)
        }
        AlertDialog.Builder(this)
            .setTitle("Custom Boot Voice Text")
            .setView(et)
            .setPositiveButton("Save & Test") { _, _ ->
                prefs.customTtsText = et.text.toString().ifBlank { "Welcome aboard Suzuki Airlines." }
                prefs.voiceMode = "tts"
                prefs.lastActiveVoiceMode = "tts"
                playBootSequence()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_VOICE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            prefs.customVoiceUri = uri.toString()
            prefs.voiceMode = "file"
            prefs.lastActiveVoiceMode = "file"
            Toast.makeText(this, "Custom boot voice saved!", Toast.LENGTH_SHORT).show()
            playBootSequence()
        }
    }

    private fun registerCanDoorReceiver() {
        val filter = IntentFilter().apply {
            addAction("com.xl6.CAN_DOOR_STATUS")
            addAction("com.syu.canbus.door")
            addAction("com.tw.canbus.door")
            addAction("com.xyauto.canbus.door")
            addAction("com.ts.canbus.door")
        }
        ContextCompat.registerReceiver(this, canDoorReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun sendMediaKey(keyCode: Int) {
        runCatching {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsIfPermitted() {
        val ok = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!ok) {
            gpsActive = false
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1001)
            return
        }
        val lm = locationManager ?: return
        gpsActive = runCatching {
            lm.removeUpdates(this)
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0.5f, this)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startGpsIfPermitted()
            updateCarVisuals()
        }
    }

    override fun onLocationChanged(location: Location) {
        val prev = lastLocation
        if (prev != null && location.hasAccuracy() && location.accuracy < 35f) {
            val d = prev.distanceTo(location)
            if (d in 1.5f..500f) tripMeters += d
        }
        lastLocation = location
        currentSpeedKmh = if (location.hasSpeed() && location.speed > 0.5f) location.speed * 3.6f else 0f
        gpsActive = true
        tvTrip.text = String.format(Locale.getDefault(), "%.1f km", tripMeters / 1000f)
        updateCarVisuals()
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(clockRunnable)
        handler.post(clockRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(clockRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        bootOverlay.animate().cancel()
        ivBootLogo.animate().cancel()
        tvBootSubtitle.animate().cancel()
        voiceManager.stop()
        runCatching { unregisterReceiver(canDoorReceiver) }
        runCatching { locationManager?.removeUpdates(this) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (bootOverlay.visibility == View.VISIBLE) hideBootSequence()
    }

    companion object {
        private const val REQ_PICK_VOICE = 2002
    }
}
