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
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var prefs: LauncherPrefs
    private lateinit var voiceManager: VoiceManager
    private lateinit var audioManager: AudioManager
    private var locationManager: LocationManager? = null

    private lateinit var topBar: View
    private lateinit var tvSpeed: TextView
    private lateinit var tvStatusSub: TextView
    private lateinit var tvTrip: TextView
    private lateinit var tvDoorBanner: TextView
    private lateinit var liveCarView: LiveCarCanvasView
    private lateinit var drivingVideoView: TextureView

    private lateinit var bootOverlay: View
    private lateinit var ivBootLogo: ImageView
    private lateinit var tvBootSubtitle: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var lastLocation: Location? = null
    private var tripMeters: Float = 0f
    private var currentSpeedKmh: Float = 0f
    private var canSpeedKmh: Float? = null
    private var activeDoorOpen: String? = null
    private var gpsActive: Boolean = false
    private var currentLocationText: String? = null
    private var lastGeocodedLocation: Location? = null
    private var lastGeocodeAttemptMs: Long = 0L
    @Volatile
    private var isGeocoding: Boolean = false
    private var lastAppliedBrightness: Float = -2f

    private var drivingPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var videoPrepared: Boolean = false
    private var videoPreparing: Boolean = false
    private var videoWantPlay: Boolean = false
    private var videoFrameReady: Boolean = false
    private var videoWidth: Int = 1280
    private var videoHeight: Int = 720
    private var videoRetryCount: Int = 0
    private val retryVideoRunnable = Runnable {
        if (videoWantPlay && !isFinishing && !isDestroyed && drivingPlayer == null && drivingVideoView.isAvailable) {
            drivingVideoView.surfaceTexture?.let { prepareDrivingVideo(it) }
        }
    }
    private val hideVideoRunnable = Runnable {
        if (!videoWantPlay && !isFinishing && !isDestroyed) {
            val player = drivingPlayer
            if (player != null && videoPrepared && player.isPlaying) {
                runCatching { player.pause() }
            }
            if (drivingVideoView.visibility != View.GONE) {
                drivingVideoView.visibility = View.GONE
            }
            videoFrameReady = false
        }
    }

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

    // Listens for real CAN-bus speed broadcasts on compatible head units
    private val canTelemetryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.hasExtra("speed")) {
                val s = intent.getIntExtra("speed", -1)
                canSpeedKmh = if (s >= 0) s.toFloat() else null
                updateCarVisuals()
            }
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateCarVisuals()
            handler.postDelayed(this, 15000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LandscapeLockHelper.lockActivity(this)
        setContentView(R.layout.activity_main)
        applyImmersiveFullscreen()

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
        topBar = findViewById(R.id.topBar)
        tvSpeed = findViewById(R.id.tvSpeed)
        tvStatusSub = findViewById(R.id.tvStatusSub)
        tvTrip = findViewById(R.id.tvTrip)
        tvDoorBanner = findViewById(R.id.tvDoorBanner)
        liveCarView = findViewById(R.id.liveCarView)
        drivingVideoView = findViewById(R.id.drivingVideoView)
        bootOverlay = findViewById(R.id.bootSplashOverlay)
        ivBootLogo = findViewById(R.id.ivBootLogo)
        tvBootSubtitle = findViewById(R.id.tvBootSubtitle)
        setupDrivingVideo()
    }

    private fun setupListeners() {
        bootOverlay.setOnClickListener { hideBootSequence() }

        // SET auto-hides once XL6 is set as Default Home Launcher; long-press XL6 badge still opens Settings
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }
        findViewById<View>(R.id.tvXl6Badge).setOnLongClickListener {
            showSettingsDialog()
            true
        }

        // Open Android Auto directly (wireless receiver auto-starts; Hotspot button is inside)
        findViewById<View>(R.id.tileAndroidAuto).setOnClickListener {
            val aaIntent = Intent(this, AndroidAutoActivity::class.java).apply {
                putExtra(AndroidAutoActivity.EXTRA_AUTO_START_WIRELESS, true)
            }
            startActivity(aaIntent)
        }

        // Tap TRIP pill to confirm resetting trip distance
        findViewById<View>(R.id.btnTripPill).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset Trip")
                .setMessage("Clear current trip distance (${tvTrip.text})?")
                .setPositiveButton("Reset") { _, _ ->
                    tripMeters = 0f
                    tvTrip.text = "0.0 km"
                    Toast.makeText(this, "Trip reset to 0.0 km", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun isNightHour(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 18 || h < 6
    }

    private fun updateCarVisuals() {
        val displayedSpeed = canSpeedKmh ?: currentSpeedKmh
        val lightsOn = if (prefs.autoNightLights) isNightHour() else prefs.manualLightsOn
        applyNightBrightness(lightsOn && prefs.autoNightLights)
        liveCarView.setTelemetry(displayedSpeed, lightsOn, activeDoorOpen)
        val shouldPlayVideo = displayedSpeed >= 3f && activeDoorOpen == null
        updateDrivingVideoState(shouldPlayVideo)

        tvSpeed.text = displayedSpeed.toInt().toString()

        if (activeDoorOpen != null) {
            val doorName = when (activeDoorOpen) {
                "FL" -> "FRONT LEFT DOOR OPEN"
                "FR" -> "FRONT RIGHT DOOR OPEN"
                "RL" -> "REAR LEFT DOOR OPEN"
                "RR" -> "REAR RIGHT DOOR OPEN"
                else -> "BOOT / TAILGATE OPEN"
            }
            tvDoorBanner.text = doorName
            if (tvDoorBanner.visibility != View.VISIBLE) {
                tvDoorBanner.alpha = 0f
                tvDoorBanner.visibility = View.VISIBLE
                tvDoorBanner.animate().alpha(1f).setDuration(220L).start()
            }
            tvStatusSub.text = if (displayedSpeed >= 3f) "MOVING • DOOR OPEN" else "PARKED"
        } else {
            if (tvDoorBanner.visibility == View.VISIBLE) {
                tvDoorBanner.animate().alpha(0f).setDuration(180L).withEndAction {
                    if (activeDoorOpen == null && !isFinishing && !isDestroyed) {
                        tvDoorBanner.visibility = View.GONE
                    }
                }.start()
            }
            val gpsLabel = when {
                !currentLocationText.isNullOrBlank() -> "GPS: $currentLocationText"
                canSpeedKmh != null -> "CAN LIVE"
                gpsActive -> "GPS: Locating..."
                else -> "GPS: Waiting..."
            }
            tvStatusSub.text = if (lightsOn && currentLocationText.isNullOrBlank()) "$gpsLabel • LIGHTS" else gpsLabel
        }
    }

    private fun applyNightBrightness(dimForNight: Boolean) {
        val target = if (dimForNight) 0.38f else -1f
        if (lastAppliedBrightness == target) return
        lastAppliedBrightness = target
        val lp = window.attributes
        lp.screenBrightness = target
        window.attributes = lp
    }

    private fun isDefaultHomeLauncher(): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == packageName
    }

    private fun updateSettingsVisibility() {
        topBar.visibility = if (isDefaultHomeLauncher()) View.GONE else View.VISIBLE
    }

    private fun setupDrivingVideo() {
        drivingVideoView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            if (w > 0 && h > 0 && (w != (oldRight - oldLeft) || h != (oldBottom - oldTop))) {
                updateVideoCropTransform(w, h)
            }
        }
        drivingVideoView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                updateVideoCropTransform(width, height)
                prepareDrivingVideo(surface)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                updateVideoCropTransform(width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                releaseDrivingVideo()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                if (!videoFrameReady && videoWantPlay) {
                    videoFrameReady = true
                    liveCarView.setVideoOverlayActive(true)
                }
            }
        }
    }

    private fun prepareDrivingVideo(surfaceTexture: SurfaceTexture) {
        if (drivingPlayer != null || videoPreparing) return
        videoPreparing = true
        videoPrepared = false
        videoFrameReady = false
        val surface = Surface(surfaceTexture)
        videoSurface = surface
        runCatching {
            val mp = MediaPlayer()
            val uri = Uri.parse("android.resource://$packageName/${R.raw.xl6_driving_video}")
            mp.setDataSource(this, uri)
            mp.setSurface(surface)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoWidth = w
                    videoHeight = h
                    updateVideoCropTransform(drivingVideoView.width, drivingVideoView.height)
                }
            }
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && videoWantPlay) {
                    videoFrameReady = true
                    liveCarView.setVideoOverlayActive(true)
                }
                false
            }
            mp.setOnPreparedListener { player ->
                videoPreparing = false
                videoPrepared = true
                videoRetryCount = 0
                if (isFinishing || isDestroyed) {
                    releaseDrivingVideo()
                    return@setOnPreparedListener
                }
                updateVideoCropTransform(drivingVideoView.width, drivingVideoView.height)
                if (videoWantPlay) {
                    runCatching { player.start() }
                }
            }
            mp.setOnCompletionListener { player ->
                if (videoWantPlay && !isFinishing && !isDestroyed) {
                    runCatching {
                        player.seekTo(0)
                        player.start()
                    }
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                releaseDrivingVideo()
                liveCarView.setVideoOverlayActive(false)
                if (videoWantPlay && videoRetryCount < 3) {
                    videoRetryCount++
                    handler.removeCallbacks(retryVideoRunnable)
                    handler.postDelayed(retryVideoRunnable, 1500L)
                } else {
                    drivingVideoView.visibility = View.GONE
                }
                true
            }
            drivingPlayer = mp
            mp.prepareAsync()
        }.onFailure {
            releaseDrivingVideo()
        }
    }

    private fun updateDrivingVideoState(shouldPlay: Boolean) {
        videoWantPlay = shouldPlay
        drivingVideoView.keepScreenOn = shouldPlay
        if (shouldPlay) {
            handler.removeCallbacks(hideVideoRunnable)
            if (drivingVideoView.visibility != View.VISIBLE) {
                drivingVideoView.visibility = View.VISIBLE
            }
            val player = drivingPlayer
            if (player != null && videoPrepared) {
                if (!player.isPlaying) {
                    runCatching { player.start() }
                }
                if (videoFrameReady) {
                    liveCarView.setVideoOverlayActive(true)
                }
            } else if (player == null && drivingVideoView.isAvailable) {
                drivingVideoView.surfaceTexture?.let { prepareDrivingVideo(it) }
            }
        } else {
            handler.removeCallbacks(retryVideoRunnable)
            videoRetryCount = 0
            liveCarView.setVideoOverlayActive(false)
            // Keep video rendering briefly while LiveCarCanvasView smoothly crossfades back in
            handler.removeCallbacks(hideVideoRunnable)
            handler.postDelayed(hideVideoRunnable, 340L)
        }
    }

    private fun updateVideoCropTransform(viewW: Int, viewH: Int) {
        if (viewW <= 0 || viewH <= 0 || videoWidth <= 0 || videoHeight <= 0) return
        val scaleX: Float
        val scaleY: Float
        val viewRatio = viewW.toFloat() / viewH.toFloat()
        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewRatio / videoRatio
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        drivingVideoView.setTransform(matrix)
    }

    private fun releaseDrivingVideo() {
        videoPreparing = false
        videoPrepared = false
        videoFrameReady = false
        liveCarView.setVideoOverlayActive(false)
        runCatching { drivingPlayer?.stop() }
        runCatching { drivingPlayer?.release() }
        drivingPlayer = null
        runCatching { videoSurface?.release() }
        videoSurface = null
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
        val lockStatus = when {
            !prefs.lockSystemLandscape -> "OFF"
            LandscapeLockHelper.canWriteSystemSettings(this) -> "ON"
            else -> "TAP TO ENABLE"
        }
        val items = arrayOf(
            "Set XL6 as Default Home Launcher",
            "Replay Boot Logo & Voice Now",
            "Boot Voice: $voiceLabel (Mute / Unmute)",
            "Pick Custom Voice Audio File (.mp3 / .wav)",
            "Type Custom Boot Greeting (Deep Male TTS)",
            "Reset Voice to Default Suzuki Airlines",
            "Auto Night Headlights: ${if (prefs.autoNightLights) "ON" else "MANUAL"}",
            "Landscape Lock (All Apps): $lockStatus",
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
                    7 -> {
                        if (!LandscapeLockHelper.canWriteSystemSettings(this)) {
                            prefs.lockSystemLandscape = true
                            Toast.makeText(
                                this,
                                "Allow 'Modify system settings' so XL6 can keep landscape locked for all apps.",
                                Toast.LENGTH_LONG
                            ).show()
                            LandscapeLockHelper.openWriteSettingsScreen(this)
                        } else {
                            prefs.lockSystemLandscape = !prefs.lockSystemLandscape
                            if (prefs.lockSystemLandscape) {
                                LandscapeLockHelper.applySystemLandscapeLock(this)
                                Toast.makeText(this, "Landscape lock enabled for all apps.", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(this, "System landscape lock turned off.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    8 -> PackageResolver.openHotspotSettings(this)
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
        val doorFilter = IntentFilter().apply {
            addAction("com.xl6.CAN_DOOR_STATUS")
            addAction("com.syu.canbus.door")
            addAction("com.tw.canbus.door")
            addAction("com.xyauto.canbus.door")
            addAction("com.ts.canbus.door")
        }
        ContextCompat.registerReceiver(this, canDoorReceiver, doorFilter, ContextCompat.RECEIVER_EXPORTED)

        val telemetryFilter = IntentFilter().apply {
            addAction("com.xl6.CAN_TELEMETRY")
            addAction("com.xl6.CAN_RPM")
            addAction("com.syu.canbus.info")
            addAction("com.tw.canbus.info")
            addAction("com.xyauto.canbus.info")
            addAction("com.ts.canbus.info")
        }
        ContextCompat.registerReceiver(this, canTelemetryReceiver, telemetryFilter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun sendMediaKey(keyCode: Int) {
        runCatching {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsIfPermitted() {
        val fineOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineOk && !coarseOk) {
            gpsActive = false
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1001)
            return
        }
        val lm = locationManager ?: return
        gpsActive = runCatching {
            lm.removeUpdates(this)
            var enabledAny = false
            if (fineOk && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0.5f, this)
                enabledAny = true
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 25f, this)
                enabledAny = true
            }
            // Seed immediately with the most recent cached real location so the place name shows right away
            val lastGps = if (fineOk) lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null
            val lastNet = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            val bestLast = when {
                lastGps != null && lastNet != null -> if (lastGps.time >= lastNet.time) lastGps else lastNet
                else -> lastGps ?: lastNet
            }
            if (bestLast != null) {
                lastLocation = bestLast
                maybeReverseGeocode(bestLast)
            }
            enabledAny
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
        val isGpsFix = location.provider == LocationManager.GPS_PROVIDER
        if (isGpsFix) {
            val prev = lastLocation
            if (prev != null && prev.provider == LocationManager.GPS_PROVIDER && location.hasAccuracy() && location.accuracy < 35f) {
                val d = prev.distanceTo(location)
                if (d in 1.5f..500f) tripMeters += d
            }
            lastLocation = location
            currentSpeedKmh = if (location.hasSpeed() && location.speed > 0.5f) location.speed * 3.6f else 0f
            tvTrip.text = String.format(Locale.getDefault(), "%.1f km", tripMeters / 1000f)
        } else if (lastLocation == null || lastLocation?.provider != LocationManager.GPS_PROVIDER) {
            lastLocation = location
        }
        gpsActive = true
        maybeReverseGeocode(location)
        updateCarVisuals()
    }

    private fun maybeReverseGeocode(location: Location) {
        val now = System.currentTimeMillis()
        val lastGeo = lastGeocodedLocation
        val movedEnough = lastGeo == null || lastGeo.distanceTo(location) >= 150f
        val retryDue = (currentLocationText == null || isCoordFallback(currentLocationText)) && (now - lastGeocodeAttemptMs >= 30_000L)
        if (isGeocoding || (!movedEnough && !retryDue)) return

        // Show real coordinates immediately until a place name resolves (or if offline)
        if (currentLocationText.isNullOrBlank()) {
            currentLocationText = formatCoords(location)
        }

        if (!Geocoder.isPresent()) {
            currentLocationText = formatCoords(location)
            lastGeocodedLocation = Location(location)
            lastGeocodeAttemptMs = now
            return
        }

        isGeocoding = true
        lastGeocodeAttemptMs = now
        val targetLoc = Location(location)
        val geocoder = Geocoder(this, Locale.getDefault())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                geocoder.getFromLocation(targetLoc.latitude, targetLoc.longitude, 1) { addresses ->
                    handleGeocodedAddresses(addresses, targetLoc)
                }
            }.onFailure {
                isGeocoding = false
            }
        } else {
            Thread {
                val addresses = runCatching {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(targetLoc.latitude, targetLoc.longitude, 1)
                }.getOrNull()
                handleGeocodedAddresses(addresses, targetLoc)
            }.start()
        }
    }

    private fun handleGeocodedAddresses(addresses: List<Address>?, location: Location) {
        val formatted = addresses?.firstOrNull()?.let { formatAddressLabel(it) } ?: formatCoords(location)
        handler.post {
            isGeocoding = false
            if (isFinishing || isDestroyed) return@post
            currentLocationText = formatted
            lastGeocodedLocation = location
            updateCarVisuals()
        }
    }

    private fun formatAddressLabel(addr: Address): String? {
        val area = addr.subLocality?.takeIf { it.isNotBlank() }
            ?: addr.thoroughfare?.takeIf { it.isNotBlank() }
            ?: addr.featureName?.takeIf { it.isNotBlank() && it.any { ch -> ch.isLetter() } }
        val city = addr.locality?.takeIf { it.isNotBlank() }
            ?: addr.subAdminArea?.takeIf { it.isNotBlank() }
            ?: addr.adminArea?.takeIf { it.isNotBlank() }
        return when {
            area != null && city != null && !area.equals(city, ignoreCase = true) -> "$area, $city"
            area != null -> area
            city != null -> city
            else -> null
        }
    }

    private fun formatCoords(location: Location): String =
        String.format(Locale.US, "%.4f, %.4f", location.latitude, location.longitude)

    private fun isCoordFallback(text: String?): Boolean =
        text != null && text.matches(Regex("""^-?\d+\.\d+,\s*-?\d+\.\d+$"""))

    override fun onResume() {
        super.onResume()
        LandscapeLockHelper.lockActivity(this)
        LandscapeLockHelper.applyIfEnabled(this, prefs)
        applyImmersiveFullscreen()
        updateSettingsVisibility()
        handler.removeCallbacks(clockRunnable)
        handler.post(clockRunnable)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveFullscreen()
    }

    private fun applyImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(clockRunnable)
        val player = drivingPlayer
        if (player != null && videoPrepared && player.isPlaying) {
            runCatching { player.pause() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        releaseDrivingVideo()
        bootOverlay.animate().cancel()
        ivBootLogo.animate().cancel()
        tvBootSubtitle.animate().cancel()
        voiceManager.stop()
        runCatching { unregisterReceiver(canDoorReceiver) }
        runCatching { unregisterReceiver(canTelemetryReceiver) }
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
