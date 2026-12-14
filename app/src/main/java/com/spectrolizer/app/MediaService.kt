package com.spectrolizer.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.support.v4.media.session.MediaSessionCompat
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import android.content.Context

class MediaService : android.app.Service() {
    inner class MediaBinder : Binder() {
        fun getService(): MediaService = this@MediaService
    }

    private val binder = MediaBinder()
    lateinit var player: ExoPlayer
        private set
    private var visualizer: Visualizer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var mediaSession: MediaSessionCompat? = null
    private var foregroundStarted = false
    private var tracks = mutableListOf<Track>()
    private var onSpectrum: ((FloatArray) -> Unit)? = null
    private var onState: ((Boolean, Int, Int, Int) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    promoteToForeground()
                    attachEffects()
                } else if (foregroundStarted) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    foregroundStarted = false
                }
                if (isPlaying) updateNotification()
                onState?.invoke(isPlaying, player.currentMediaItemIndex, player.duration.coerceAtLeast(0).toInt(), player.currentPosition.toInt())
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (foregroundStarted) updateNotification()
            }
            override fun onPlayerError(error: PlaybackException) {
                if (player.hasNextMediaItem()) player.seekToNext()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateNotification()
            }
        })
        mediaSession = MediaSessionCompat(this, "SpectrolizerMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { player.play() }
                override fun onPause() { player.pause() }
                override fun onSkipToNext() { player.seekToNext() }
                override fun onSkipToPrevious() { player.seekToPrevious() }
                override fun onSeekTo(pos: Long) { player.seekTo(pos) }
            })
            isActive = true
        }
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    fun setTracks(items: List<Track>, startIndex: Int = 0) {
        tracks = items.toMutableList()
        player.setMediaItems(items.map { MediaItem.fromUri(it.uri) })
        player.prepare()
        if (startIndex in items.indices) player.seekTo(startIndex, 0)
    }

    fun playPause() {
        if (player.isPlaying) player.pause() else player.play()
    }
    fun play() = player.play()
    fun pause() = player.pause()
    fun next() = player.seekToNext()
    fun previous() = player.seekToPrevious()
    fun seekTo(position: Long) = player.seekTo(position)
    fun shuffle(enabled: Boolean) {
        player.shuffleModeEnabled = enabled
    }
    fun setRepeat(mode: Int) {
        player.repeatMode = when (mode) {
            1 -> Player.REPEAT_MODE_ALL
            2 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun setVolume(volume: Float) = player.setVolume(volume)
    fun currentIndex(): Int = player.currentMediaItemIndex
    fun duration(): Long = player.duration.coerceAtLeast(0)
    fun position(): Long = player.currentPosition
    fun isPlaying(): Boolean = player.isPlaying
    fun getTracks(): List<Track> = tracks

    fun setCallbacks(
        spectrum: ((FloatArray) -> Unit)?,
        state: ((Boolean, Int, Int, Int) -> Unit)?
    ) {
        onSpectrum = spectrum
        onState = state
    }

    private fun promoteToForeground() {
        try {
            if (!foregroundStarted) {
                startForeground(
                    1001,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
                foregroundStarted = true
            } else {
                updateNotification()
            }
        } catch (_: Throwable) {
            foregroundStarted = false
        }
    }

    private fun attachEffects() {
        val audioSessionId = player.audioSessionId
        if (!player.isPlaying || audioSessionId <= 0) return
        if (visualizer == null) {
            var candidate: Visualizer? = null
            try {
                candidate = Visualizer(audioSessionId).apply {
                    val range = Visualizer.getCaptureSizeRange()
                    captureSize = range[1].coerceAtMost(1024)
                    scalingMode = Visualizer.SCALING_MODE_NORMALIZED
                    setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int
                        ) {}
                        override fun onFftDataCapture(
                            visualizer: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int
                        ) {
                            if (fft == null) return
                            val bands = FloatArray(128)
                            for (i in 0 until 128) {
                                val index = i * 2
                                val real = if (index < fft.size) fft[index].toInt() else 0
                                val imaginary = if (index + 1 < fft.size) fft[index + 1].toInt() else 0
                                val magnitude = kotlin.math.sqrt((real * real + imaginary * imaginary).toDouble()).toFloat()
                                val smooth = (magnitude / 128f).coerceIn(0f, 1f)
                                bands[i] = smooth
                            }
                            onSpectrum?.invoke(bands)
                        }
                    }, Visualizer.getMaxCaptureRate(), false, true)
                    enabled = true
                }
                visualizer = candidate
            } catch (_: Throwable) {
                try {
                    candidate?.release()
                } catch (_: Throwable) {
                    // Hardware visualizer failures must not interrupt playback.
                }
                visualizer = null
            }
        }
        try {
            if (equalizer == null) equalizer = Equalizer(0, audioSessionId)
            if (bassBoost == null) bassBoost = BassBoost(0, audioSessionId)
            val prefs = getSharedPreferences("spectrolizer", Context.MODE_PRIVATE)
            setEqualizerPreset(prefs.getInt("eq_preset", 4))
            setBassBoost(prefs.getInt("bass_boost", 0))
        } catch (_: Throwable) {
            // Audio effects are optional and must not interrupt playback.
        }
    }

    fun setEqualizerPreset(index: Int) {
        val equalizer = equalizer ?: return
        val bands = equalizer.numberOfBands.toInt()
        val presets = arrayOf(
            intArrayOf(400, 200, 0, -200, -400),
            intArrayOf(500, 300, 100, 300, 500),
            intArrayOf(300, 100, 0, 100, 300),
            intArrayOf(700, 500, 200, 0, -200),
            intArrayOf(0, 0, 0, 0, 0)
        )
        val levels = presets[index.coerceIn(presets.indices)]
        for (band in 0 until bands) {
            val millibels = levels[(band * levels.size / bands).coerceAtMost(levels.lastIndex)]
            equalizer.setBandLevel(band.toShort(), millibels.toShort())
        }
    }

    fun setBandLevel(band: Int, millibels: Int) {
        equalizer?.setBandLevel(band.toShort(), millibels.toShort())
    }
    fun setBassBoost(percent: Int) {
        bassBoost?.setStrength(percent.coerceIn(0, 1000).toShort())
    }
    fun equalizerBandRange(): IntArray =
        equalizer?.bandLevelRange?.let { intArrayOf(it[0].toInt(), it[1].toInt()) }
            ?: intArrayOf(-1500, 1500)
    fun equalizerBands(): Int = equalizer?.numberOfBands?.toInt() ?: 5

    private fun createChannel() {
        val channel = NotificationChannel(
            "spectrolizer_playback",
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = getString(R.string.channel_description) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val title = tracks.getOrNull(player.currentMediaItemIndex)?.title ?: getString(R.string.app_name)
        val openIntent = PendingIntent.getActivity(
            this, 0,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val actionText = if (player.isPlaying) getString(R.string.pause) else getString(R.string.play)
        return NotificationCompat.Builder(this, "spectrolizer_playback")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(actionText)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(player.isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
            )
            .build()
    }

    private fun updateNotification() {
        if (foregroundStarted && android.os.Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).notify(1001, buildNotification())
        }
    }

    override fun onDestroy() {
        visualizer?.release()
        equalizer?.release()
        bassBoost?.release()
        mediaSession?.release()
        if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        player.release()
        super.onDestroy()
    }
}
