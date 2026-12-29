package com.livetv.app.ui

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.BehindLiveWindowException
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import com.livetv.app.R
import com.livetv.app.data.Channel
import com.livetv.app.data.ChannelPrefs
import com.livetv.app.data.ChannelSession
import com.livetv.app.databinding.ActivityPlayerBinding
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var prefs: ChannelPrefs
    private lateinit var audioManager: AudioManager
    private lateinit var drawerAdapter: DrawerChannelAdapter

    private var player: ExoPlayer? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var playlist: List<Channel> = emptyList()
    private var currentIndex: Int = 0

    private var controlsVisible = true
    private var isLocked = false
    private var isLandscape = true
    private var retryCount = 0
    private val maxRetries = 3

    private var resizeModeIndex = 0
    private val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT to "Fit",
        AspectRatioFrameLayout.RESIZE_MODE_FILL to "Fill",
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom"
    )

    private val handler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { setControlsVisible(false) }
    private val hideHudRunnable = Runnable { binding.gestureHud.visibility = View.GONE }
    private var pendingRetryRunnable: Runnable? = null

    private var gestureStartY = 0f
    private var gestureStartX = 0f
    private var gestureMode = GESTURE_NONE
    private var initialVolume = 0
    private var initialBrightness = 0.5f

    private val sharedOkHttp = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = ChannelPrefs(this)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        playlist = ChannelSession.playlist
        currentIndex = ChannelSession.currentIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0))

        if (playlist.isEmpty()) {
            Toast.makeText(this, "No channel selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Open directly in smooth fullscreen landscape mode
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enterImmersiveMode()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setupDrawer()
        setupButtons()
        setupGestures()
        initPlayer()
        playChannelAt(currentIndex)
    }

    private fun initPlayer() {
        releasePlayer()

        trackSelector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setAllowVideoMixedMimeTypeAdaptiveness(true)
                    .setAllowAudioMixedMimeTypeAdaptiveness(true)
            )
        }

        // Tuned LoadControl for fast startup (~1.5s) and smooth uninterrupted live streaming
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                45_000, // maxBufferMs
                1_500,  // bufferForPlaybackMs (fast channel switching!)
                3_000   // bufferForPlaybackAfterRebufferMs (smooth recovery!)
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val renderersFactory = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)

        player = ExoPlayer.Builder(this, renderersFactory)
            .setTrackSelector(trackSelector!!)
            .setLoadControl(loadControl)
            .build().also { exo ->
                exo.addListener(playerListener)
                binding.playerView.player = exo
            }
    }

    private fun playChannelAt(index: Int) {
        if (playlist.isEmpty()) return
        cancelPendingRetry()
        retryCount = 0

        currentIndex = ((index % playlist.size) + playlist.size) % playlist.size
        ChannelSession.currentIndex = currentIndex
        val ch = playlist[currentIndex]
        prefs.setLastChannelId(ch.id)

        // Update UI metadata
        binding.tvPlayerTitle.text = ch.name
        updatePlayerMeta(ch, null)
        updateFavIcon(ch)
        drawerAdapter.updateCurrentIndex(currentIndex)
        binding.rvDrawerChannels.scrollToPosition(currentIndex)

        binding.errorOverlay.visibility = View.GONE
        binding.loadingOverlay.visibility = View.VISIBLE
        binding.tvLoadingStatus.text = getString(R.string.player_loading)

        val exo = player ?: run {
            initPlayer()
            player ?: return
        }

        // Build per-channel OkHttpDataSource with browser UA & optional Referer header
        val ua = ch.userAgent.ifBlank {
            "Mozilla/5.0 (Linux; Android 13; LiveTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        }
        val headers = HashMap<String, String>()
        if (ch.referrer.isNotBlank()) {
            headers["Referer"] = ch.referrer
        }
        val dataSourceFactory = OkHttpDataSource.Factory(sharedOkHttp)
            .setUserAgent(ua)
            .setDefaultRequestProperties(headers)

        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(ch.url))
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setMaxPlaybackSpeed(1.02f)
                    .setMinPlaybackSpeed(0.98f)
                    .build()
            )
            .build()

        exo.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
        exo.prepare()
        exo.playWhenReady = true

        scheduleAutoHide()
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (binding.errorOverlay.visibility != View.VISIBLE) {
                        binding.loadingOverlay.visibility = View.VISIBLE
                    }
                }
                Player.STATE_READY -> {
                    retryCount = 0
                    binding.loadingOverlay.visibility = View.GONE
                    binding.errorOverlay.visibility = View.GONE
                }
                Player.STATE_ENDED -> {
                    // For live TV, seek back to live edge if stream ends prematurely
                    scheduleRetry()
                }
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            binding.btnPlayPause.setImageResource(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            )
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.height > 0 && playlist.isNotEmpty()) {
                updatePlayerMeta(playlist[currentIndex], "${videoSize.height}p")
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Auto-recover silently if playlist window shifted behind live edge
            var cause: Throwable? = error.cause
            while (cause != null) {
                if (cause is BehindLiveWindowException) {
                    player?.seekToDefaultPosition()
                    player?.prepare()
                    return
                }
                cause = cause.cause
            }
            scheduleRetry()
        }
    }

    private fun scheduleRetry() {
        cancelPendingRetry()
        if (retryCount < maxRetries) {
            retryCount++
            binding.loadingOverlay.visibility = View.VISIBLE
            binding.errorOverlay.visibility = View.GONE
            binding.tvLoadingStatus.text = getString(R.string.player_retrying, retryCount, maxRetries)
            val delayMs = 1500L * retryCount
            val r = Runnable {
                if (playlist.isNotEmpty()) {
                    val ch = playlist[currentIndex]
                    player?.let {
                        it.seekToDefaultPosition()
                        it.prepare()
                        it.playWhenReady = true
                    } ?: playChannelAt(currentIndex)
                    binding.tvPlayerTitle.text = ch.name
                }
            }
            pendingRetryRunnable = r
            handler.postDelayed(r, delayMs)
        } else {
            binding.loadingOverlay.visibility = View.GONE
            binding.errorOverlay.visibility = View.VISIBLE
            setControlsVisible(true, autoHide = false)
        }
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { handler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun updatePlayerMeta(ch: Channel, detectedRes: String?) {
        val parts = mutableListOf("LIVE", ch.category)
        val res = detectedRes ?: ch.quality.takeIf { it.isNotBlank() }
        if (res != null) parts.add(res)
        binding.tvPlayerMeta.text = parts.joinToString(" • ")
    }

    private fun updateFavIcon(ch: Channel) {
        binding.btnPlayerFav.setImageResource(
            if (prefs.isFavorite(ch.id)) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        )
    }

    private fun setupDrawer() {
        binding.tvDrawerTitle.text = "Channels (${playlist.size})"
        drawerAdapter = DrawerChannelAdapter(playlist, currentIndex) { pickedIdx ->
            binding.channelDrawer.visibility = View.GONE
            playChannelAt(pickedIdx)
        }
        binding.rvDrawerChannels.layoutManager = LinearLayoutManager(this)
        binding.rvDrawerChannels.adapter = drawerAdapter

        binding.btnDrawerToggle.setOnClickListener {
            binding.channelDrawer.visibility =
                if (binding.channelDrawer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (binding.channelDrawer.visibility == View.VISIBLE) {
                binding.rvDrawerChannels.scrollToPosition(currentIndex)
                handler.removeCallbacks(hideControlsRunnable)
            }
        }
        binding.btnDrawerClose.setOnClickListener {
            binding.channelDrawer.visibility = View.GONE
            scheduleAutoHide()
        }
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnPlayPause.setOnClickListener {
            val exo = player ?: return@setOnClickListener
            if (exo.isPlaying) {
                exo.pause()
            } else {
                exo.seekToDefaultPosition()
                exo.play()
            }
            scheduleAutoHide()
        }

        binding.btnPrevChannel.setOnClickListener { playChannelAt(currentIndex - 1) }
        binding.btnNextChannel.setOnClickListener { playChannelAt(currentIndex + 1) }

        binding.btnPlayerFav.setOnClickListener {
            val ch = playlist[currentIndex]
            val added = prefs.toggleFavorite(ch.id)
            updateFavIcon(ch)
            Toast.makeText(
                this,
                if (added) "Added to Favorites" else "Removed from Favorites",
                Toast.LENGTH_SHORT
            ).show()
            scheduleAutoHide()
        }

        binding.btnQuality.setOnClickListener { showQualityDialog() }

        binding.btnAspect.setOnClickListener {
            resizeModeIndex = (resizeModeIndex + 1) % resizeModes.size
            val (mode, label) = resizeModes[resizeModeIndex]
            binding.playerView.resizeMode = mode
            showHud(R.drawable.ic_aspect, "Aspect: $label")
            scheduleAutoHide()
        }

        binding.btnLock.setOnClickListener {
            isLocked = true
            setControlsVisible(false)
            binding.btnUnlockOnly.visibility = View.VISIBLE
            showHud(R.drawable.ic_lock, "Controls Locked")
        }

        binding.btnUnlockOnly.setOnClickListener {
            isLocked = false
            binding.btnUnlockOnly.visibility = View.GONE
            setControlsVisible(true)
            showHud(R.drawable.ic_unlock, "Unlocked")
        }

        binding.btnFullscreen.setOnClickListener {
            isLandscape = !isLandscape
            requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            scheduleAutoHide()
        }

        binding.btnPip.setOnClickListener { enterPipMode() }

        binding.btnRetry.setOnClickListener { playChannelAt(currentIndex) }
        binding.btnErrorNext.setOnClickListener { playChannelAt(currentIndex + 1) }
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val selector = trackSelector ?: return

        val options = mutableListOf<String>("Auto (Recommended)")
        val overrides = mutableListOf<TrackSelectionOverride?>(null)

        val tracks: Tracks = exo.currentTracks
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO && group.isSupported) {
                for (i in 0 until group.length) {
                    if (group.isTrackSupported(i)) {
                        val format = group.getTrackFormat(i)
                        val label = buildString {
                            if (format.height > 0) append("${format.height}p") else append("Stream ${i + 1}")
                            if (format.bitrate > 0) append(" (${format.bitrate / 1000} kbps)")
                        }
                        if (!options.contains(label)) {
                            options.add(label)
                            overrides.add(TrackSelectionOverride(group.mediaTrackGroup, i))
                        }
                    }
                }
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Video Quality")
            .setItems(options.toTypedArray()) { _, which ->
                val override = overrides[which]
                val paramsBuilder = selector.buildUponParameters()
                paramsBuilder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                if (override != null) {
                    paramsBuilder.addOverride(override)
                }
                selector.setParameters(paramsBuilder)
                showHud(R.drawable.ic_tune, options[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupGestures() {
        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (binding.channelDrawer.visibility == View.VISIBLE) {
                    binding.channelDrawer.visibility = View.GONE
                    return true
                }
                if (isLocked) {
                    binding.btnUnlockOnly.visibility =
                        if (binding.btnUnlockOnly.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    return true
                }
                setControlsVisible(!controlsVisible)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked) return true
                val exo = player ?: return true
                if (exo.isPlaying) exo.pause() else exo.play()
                setControlsVisible(true)
                return true
            }
        })

        binding.gestureLayer.setOnTouchListener { v, event ->
            tapDetector.onTouchEvent(event)
            if (isLocked) return@setOnTouchListener true

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gestureStartX = event.x
                    gestureStartY = event.y
                    gestureMode = GESTURE_NONE
                    initialVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val lp = window.attributes
                    initialBrightness = if (lp.screenBrightness in 0f..1f) lp.screenBrightness else 0.5f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = gestureStartY - event.y
                    val dx = event.x - gestureStartX
                    if (gestureMode == GESTURE_NONE && abs(dy) > 24 && abs(dy) > abs(dx)) {
                        gestureMode = if (gestureStartX < v.width / 2f) GESTURE_BRIGHTNESS else GESTURE_VOLUME
                    }
                    when (gestureMode) {
                        GESTURE_BRIGHTNESS -> {
                            val delta = dy / (v.height * 0.7f)
                            val next = (initialBrightness + delta).coerceIn(0.05f, 1.0f)
                            val lp = window.attributes
                            lp.screenBrightness = next
                            window.attributes = lp
                            showHud(R.drawable.ic_brightness, "${(next * 100).toInt()}%")
                        }
                        GESTURE_VOLUME -> {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            val delta = (dy / (v.height * 0.7f) * maxVol).toInt()
                            val next = (initialVolume + delta).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                            val pct = if (maxVol > 0) (next * 100 / maxVol) else 0
                            showHud(R.drawable.ic_volume, "$pct%")
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    gestureMode = GESTURE_NONE
                }
            }
            true
        }
    }

    private fun showHud(iconRes: Int, text: String) {
        binding.ivHudIcon.setImageResource(iconRes)
        binding.tvHudText.text = text
        binding.gestureHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudRunnable)
        handler.postDelayed(hideHudRunnable, 1100)
    }

    private fun setControlsVisible(visible: Boolean, autoHide: Boolean = true) {
        controlsVisible = visible
        binding.controlsOverlay.visibility = if (visible) View.VISIBLE else View.GONE
        handler.removeCallbacks(hideControlsRunnable)
        if (visible && autoHide) {
            scheduleAutoHide()
        }
    }

    private fun scheduleAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 4000)
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        } else {
            Toast.makeText(this, "PiP requires Android 8.0 or newer", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            setControlsVisible(false, autoHide = false)
            binding.channelDrawer.visibility = View.GONE
            binding.btnUnlockOnly.visibility = View.GONE
        } else {
            setControlsVisible(true)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Android TV remote D-pad channel zapping support
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                playChannelAt(currentIndex + 1)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                playChannelAt(currentIndex - 1)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                setControlsVisible(!controlsVisible)
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, binding.root).let { ctrl ->
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
            ctrl.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onPause() {
        super.onPause()
        val inPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) isInPictureInPictureMode else false
        if (!inPip) {
            player?.playWhenReady = false
        }
    }

    override fun onResume() {
        super.onResume()
        player?.playWhenReady = true
    }

    override fun onDestroy() {
        cancelPendingRetry()
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
        super.onDestroy()
    }

    private fun releasePlayer() {
        player?.let {
            it.removeListener(playerListener)
            it.release()
        }
        player = null
        binding.playerView.player = null
    }

    companion object {
        private const val GESTURE_NONE = 0
        private const val GESTURE_BRIGHTNESS = 1
        private const val GESTURE_VOLUME = 2
    }
}
