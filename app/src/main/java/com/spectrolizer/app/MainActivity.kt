package com.spectrolizer.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.spectrolizer.app.databinding.ActivityMainBinding
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var service: MediaService? = null
    private var bound = false
    private val handler = Handler(Looper.getMainLooper())
    private var seeking = false
    private val prefs by lazy { getSharedPreferences("spectrolizer", Context.MODE_PRIVATE) }
    private var tracks = mutableListOf<Track>()

    private val folderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            lifecycleScope.launch {
                val permissionError = withContext(Dispatchers.IO) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, flags)
                        null
                    } catch (error: Exception) {
                        error.localizedMessage ?: error.javaClass.simpleName
                    }
                }
                if (permissionError != null) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.folder_access_error, permissionError),
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                prefs.edit().putString("folder_uri", uri.toString()).apply()
                scanFolder(uri)
            }
        }
    }

    private val audioPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Toast.makeText(this, getString(R.string.permission_audio_message), Toast.LENGTH_LONG).show()
    }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as MediaService.MediaBinder).getService()
            bound = true
            service?.setCallbacks(
                { data -> binding.visualizer.updateSpectrum(data) },
                { isPlaying, index, _, _ ->
                    runOnUiThread { updatePlayButton(isPlaying); updateTrackInfo(index) }
                }
            )
            restoreQueue()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            service = null
        }
    }

    private val hideControls = Runnable { hideControls() }
    private val progressTask = object : Runnable {
        override fun run() {
            val duration = service?.duration() ?: 0
            val position = service?.position() ?: 0
            if (!seeking) {
                binding.seekBar.max = duration.coerceAtLeast(1).toInt()
                binding.seekBar.progress = position.toInt().coerceAtMost(binding.seekBar.max)
            }
            binding.timeText.text = "${formatTime(position)} / ${formatTime(duration)}"
            prefs.edit()
                .putLong("track_position", position)
                .putInt("track_index", service?.currentIndex() ?: 0)
                .apply()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installUncaughtExceptionHandler()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        setupService()
        setupControls()
        setupDrawers()
        setupVisualizerSpinners()
        setupEqualizer()
        requestPermissions()

        binding.root.setOnClickListener { showControls() }
        showControls()
        handler.post(progressTask)
        savedInstanceState?.let { }

        prefs.getString("folder_uri", null)?.let { Uri.parse(it) }?.let { scanFolder(it) }
    }

    override fun onStart() {
        super.onStart()
        hideSystemBars()
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressTask)
        if (bound) unbindService(connection)
        super.onDestroy()
    }

    private fun setupService() {
        val intent = Intent(this, MediaService::class.java)
        startService(intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private fun setupControls() {
        binding.btnFolder.setOnClickListener { folderPicker.launch(null) }
        binding.btnPlay.setOnClickListener {
            service?.playPause()
            showControls()
        }
        binding.btnNext.setOnClickListener { service?.next(); showControls() }
        binding.btnPrevious.setOnClickListener { service?.previous(); showControls() }
        binding.btnShuffle.setOnClickListener {
            val enabled = prefs.getBoolean("shuffle", false).not()
            prefs.edit().putBoolean("shuffle", enabled).apply()
            service?.shuffle(enabled)
            binding.btnShuffle.alpha = if (enabled) 1f else 0.45f
            showControls()
        }
        binding.btnRepeat.setOnClickListener {
            val nextMode = (prefs.getInt("repeat_mode", 0) + 1) % 3
            prefs.edit().putInt("repeat_mode", nextMode).apply()
            service?.setRepeat(nextMode)
            binding.btnRepeat.alpha = if (nextMode == 0) 0.45f else 1f
            binding.btnRepeat.contentDescription = when (nextMode) {
                1 -> getString(R.string.repeat_all)
                2 -> getString(R.string.repeat_one)
                else -> getString(R.string.repeat_off)
            }
            showControls()
        }
        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) binding.timeText.text = "${formatTime(progress.toLong())} / ${formatTime(seekBar?.max?.toLong() ?: 0)}"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                seeking = false
                service?.seekTo(seekBar?.progress?.toLong() ?: 0)
            }
        })
        binding.btnShuffle.alpha = if (prefs.getBoolean("shuffle", false)) 1f else 0.45f
        binding.btnRepeat.alpha = if (prefs.getInt("repeat_mode", 0) == 0) 0.45f else 1f
    }

    private fun setupDrawers() {
        binding.btnVisualSettings.setOnClickListener { showDrawer(Drawer.VISUAL) }
        binding.btnPlaylist.setOnClickListener { showDrawer(Drawer.PLAYLIST) }
        binding.btnEqualizer.setOnClickListener { showDrawer(Drawer.EQUALIZER) }
        binding.btnCloseDrawer.setOnClickListener { binding.rightDrawer.visibility = View.GONE }
        val adapter = PlaylistAdapter(tracks) { index ->
            service?.setTracks(tracks, index)
            service?.play()
            binding.rightDrawer.visibility = View.GONE
        }
        binding.playlistRecycler.layoutManager = LinearLayoutManager(this)
        binding.playlistRecycler.adapter = adapter
        binding.playlistRecycler.itemAnimator = null
    }

    private enum class Drawer { VISUAL, PLAYLIST, EQUALIZER }

    private fun showDrawer(drawer: Drawer) {
        binding.rightDrawer.visibility = View.VISIBLE
        binding.visualPanel.visibility = if (drawer == Drawer.VISUAL) View.VISIBLE else View.GONE
        binding.playlistPanel.visibility = if (drawer == Drawer.PLAYLIST) View.VISIBLE else View.GONE
        binding.equalizerPanel.visibility = if (drawer == Drawer.EQUALIZER) View.VISIBLE else View.GONE
        binding.drawerTitle.text = when (drawer) {
            Drawer.VISUAL -> getString(R.string.visual_settings)
            Drawer.PLAYLIST -> getString(R.string.playlist)
            Drawer.EQUALIZER -> getString(R.string.equalizer)
        }
        showControls()
    }

    private fun setupVisualizerSpinners() {
        val visualNames = resources.getStringArray(R.array.visual_presets)
        val palettes = resources.getStringArray(R.array.color_palettes)
        binding.presetSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, visualNames)
        binding.paletteSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, palettes)
        binding.presetSpinner.setSelection(prefs.getInt("preset", 0), false)
        binding.paletteSpinner.setSelection(prefs.getInt("palette", 0), false)
        binding.visualizer.renderer.preset = prefs.getInt("preset", 0)
        binding.visualizer.renderer.palette = prefs.getInt("palette", 0)
        binding.presetSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                binding.visualizer.renderer.preset = position
                prefs.edit().putInt("preset", position).apply()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        binding.paletteSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                binding.visualizer.renderer.palette = position
                prefs.edit().putInt("palette", position).apply()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        binding.sensitivityBar.progress = prefs.getInt("sensitivity", 100)
        binding.visualizer.renderer.sensitivity = binding.sensitivityBar.progress / 100f
        binding.sensitivityBar.setOnSeekBarChangeListener(simpleSeekBar { progress ->
            binding.visualizer.renderer.sensitivity = progress / 100f
            prefs.edit().putInt("sensitivity", progress).apply()
        })
        binding.densityBar.progress = prefs.getInt("density", 65)
        binding.visualizer.renderer.density = binding.densityBar.progress
        binding.densityBar.setOnSeekBarChangeListener(simpleSeekBar { progress ->
            binding.visualizer.renderer.density = progress
            prefs.edit().putInt("density", progress).apply()
        })
    }

    private fun setupEqualizer() {
        val names = resources.getStringArray(R.array.equalizer_presets)
        binding.eqPresetSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        binding.eqPresetSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                service?.setEqualizerPreset(position)
                prefs.edit().putInt("eq_preset", position).apply()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        binding.eqPresetSpinner.setSelection(prefs.getInt("eq_preset", 4), false)
        binding.bassBoostBar.progress = prefs.getInt("bass_boost", 0)
        binding.bassBoostBar.setOnSeekBarChangeListener(simpleSeekBar { progress ->
            service?.setBassBoost(progress)
            prefs.edit().putInt("bass_boost", progress).apply()
        })
        handler.postDelayed({
            if (bound) buildEqualizerBands()
        }, 800)
    }

    private fun buildEqualizerBands() {
        binding.eqBands.removeAllViews()
        val count = service?.equalizerBands() ?: 5
        val range = service?.equalizerBandRange() ?: intArrayOf(-1500, 1500)
        for (band in 0 until count) {
            val bar = SeekBar(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(0, 220, 1f)
                max = range[1] - range[0]
                progress = 1500
                rotation = -90f
                setOnSeekBarChangeListener(simpleSeekBar { progress ->
                    service?.setBandLevel(band, range[0] + progress)
                })
            }
            binding.eqBands.addView(bar)
        }
    }

    private fun simpleSeekBar(onProgress: (Int) -> Unit): SeekBar.OnSeekBarChangeListener =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onProgress(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }

    private fun scanFolder(root: Uri) {
        Toast.makeText(this, getString(R.string.scan_folder), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val scan = withContext(Dispatchers.IO) {
                scanFolderOnIo(root)
            }
            if (scan.error != null) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.folder_access_error, scan.error),
                    Toast.LENGTH_LONG
                ).show()
                if (scan.tracks.isEmpty()) return@launch
            }
            tracks = scan.tracks.toMutableList()
            (binding.playlistRecycler.adapter as PlaylistAdapter).replace(tracks)
            if (tracks.isEmpty()) {
                Toast.makeText(this@MainActivity, getString(R.string.folder_empty), Toast.LENGTH_LONG).show()
            } else {
                val savedIndex = prefs.getInt("track_index", 0).takeIf { it in tracks.indices } ?: 0
                service?.setTracks(tracks, savedIndex)
                if (prefs.getBoolean("auto_resume", true)) {
                    service?.seekTo(prefs.getLong("track_position", 0))
                    if (prefs.getBoolean("was_playing", false)) service?.play()
                }
            }
        }
    }

    private data class FolderScanResult(
        val tracks: List<Track>,
        val error: String? = null
    )

    private fun scanFolderOnIo(root: Uri): FolderScanResult {
        val foundTracks = mutableListOf<Track>()
        val scanErrors = mutableListOf<String>()
        return try {
            val rootDocument = DocumentFile.fromTreeUri(this, root)
                ?: return FolderScanResult(emptyList(), "Папка недоступна")

            fun walk(directory: DocumentFile) {
                val children = try {
                    directory.listFiles()
                } catch (error: Exception) {
                    scanErrors += error.localizedMessage ?: error.javaClass.simpleName
                    return
                }
                for (child in children) {
                    try {
                        if (child.isDirectory) {
                            walk(child)
                        } else {
                            val name = child.name.orEmpty()
                            val mime = child.type.orEmpty()
                            if (isSupported(name, mime)) {
                                foundTracks += readTrackMetadata(child.uri, stripExtension(name))
                            }
                        }
                    } catch (error: Exception) {
                        scanErrors += error.localizedMessage ?: error.javaClass.simpleName
                    }
                }
            }

            walk(rootDocument)
            FolderScanResult(foundTracks, scanErrors.firstOrNull())
        } catch (error: Exception) {
            FolderScanResult(
                foundTracks,
                error.localizedMessage ?: error.javaClass.simpleName
            )
        }
    }

    private fun readTrackMetadata(uri: Uri, fallbackTitle: String): Track {
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(this, uri)
            Track(
                uri = uri,
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf(String::isNotBlank) ?: fallbackTitle,
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf(String::isNotBlank) ?: getString(R.string.no_artist),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
            )
        } catch (_: Exception) {
            Track(uri, fallbackTitle)
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {
                // Metadata retrieval is best-effort; release failures must not stop playback.
            }
        }
    }

    private fun isSupported(name: String, mime: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return mime.startsWith("audio/") ||
            lower.endsWith(".mp3") || lower.endsWith(".flac") || lower.endsWith(".wav") ||
            lower.endsWith(".m4a") || lower.endsWith(".ogg")
    }

    private fun stripExtension(name: String): String =
        name.substringBeforeLast('.', name)

    private fun restoreQueue() {
        val saved = prefs.getString("folder_uri", null)
        if (saved != null && tracks.isEmpty()) return
        if (tracks.isNotEmpty()) service?.setTracks(tracks)
        service?.shuffle(prefs.getBoolean("shuffle", false))
        val repeatMode = prefs.getInt("repeat_mode", 0)
        service?.setRepeat(repeatMode)
        val index = prefs.getInt("track_index", 0)
        if (prefs.getBoolean("auto_resume", true) && index in tracks.indices) {
            service?.setTracks(tracks, index)
            service?.seekTo(prefs.getLong("track_position", 0))
            if (prefs.getBoolean("was_playing", false)) service?.play()
        }
    }

    private fun updateTrackInfo(index: Int) {
        val track = tracks.getOrNull(index) ?: service?.getTracks()?.getOrNull(index)
        binding.trackTitle.text = track?.title ?: getString(R.string.no_track)
        binding.trackArtist.text = track?.artist ?: getString(R.string.no_artist)
        prefs.edit().putInt("track_index", index).apply()
        if (track != null) loadAlbumArt(track.uri)
    }

    private fun loadAlbumArt(uri: Uri) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                var retriever: MediaMetadataRetriever? = null
                try {
                    retriever = MediaMetadataRetriever()
                    retriever.setDataSource(this@MainActivity, uri)
                    val artwork = retriever.embeddedPicture ?: return@withContext null
                    android.graphics.BitmapFactory.decodeByteArray(artwork, 0, artwork.size)
                } catch (_: Exception) {
                    null
                } finally {
                    try {
                        retriever?.release()
                    } catch (_: Exception) {
                        // Album art is optional and must not interrupt playback.
                    }
                }
            }
            if (bitmap != null) binding.albumArt.setImageBitmap(bitmap)
            else binding.albumArt.setImageDrawable(null)
        }
    }

    private fun installUncaughtExceptionHandler() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current is ReadableUncaughtExceptionHandler) return
        Thread.setDefaultUncaughtExceptionHandler(
            ReadableUncaughtExceptionHandler(applicationContext, current)
        )
    }

    private class ReadableUncaughtExceptionHandler(
        private val context: Context,
        private val delegate: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            try {
                val detail = error.localizedMessage ?: error.javaClass.simpleName
                Toast.makeText(
                    context,
                    context.getString(R.string.unexpected_error, detail),
                    Toast.LENGTH_LONG
                ).show()
            } catch (_: Throwable) {
                // Preserve the original uncaught-exception handling if UI reporting is unavailable.
            }
            delegate?.uncaughtException(thread, error)
        }
    }

    private fun updatePlayButton(isPlaying: Boolean) {
        binding.btnPlay.setImageResource(
            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        binding.btnPlay.contentDescription = getString(if (isPlaying) R.string.pause else R.string.play)
        prefs.edit().putBoolean("was_playing", isPlaying).apply()
        prefs.edit().putLong("track_position", service?.position() ?: 0).apply()
    }

    private fun showControls() {
        binding.topControls.visibility = View.VISIBLE
        binding.bottomControls.visibility = View.VISIBLE
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 5000)
    }

    private fun hideControls() {
        binding.topControls.visibility = View.GONE
        binding.bottomControls.visibility = View.GONE
        binding.rightDrawer.visibility = View.GONE
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun requestPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun formatTime(milliseconds: Long): String {
        val total = milliseconds / 1000
        val minutes = total / 60
        val seconds = total % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }
}
