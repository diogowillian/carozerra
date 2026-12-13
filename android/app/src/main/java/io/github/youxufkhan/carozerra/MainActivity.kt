package io.github.youxufkhan.carozerra

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : Activity() {

    private lateinit var repo: ClipRepository
    private lateinit var view: FaceplateView
    private lateinit var gallery: GalleryOverlay
    internal lateinit var modeMenu: ModeMenu
    private var settings = PlaySettings()
    private val random = java.util.Random()
    private val autoplay = object : Runnable {
        override fun run() {
            advance()
            poll.postDelayed(this, settings.intervalSec * 1000L)
        }
    }
    internal lateinit var card: CardOverlay
    private lateinit var audio: AudioBridge
    private lateinit var level: LevelSource
    private val poll = android.os.Handler(android.os.Looper.getMainLooper())
    private val pollVolume = object : Runnable {
        override fun run() {
            // The car's own volume buttons move the stream behind our back.
            view.volumePercent = audio.refreshVolume()
            poll.postDelayed(this, 1000L)
        }
    }

    internal val faceplate: FaceplateView get() = view

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Without this the dashboard blanks part-way through a clip.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // One repository for the whole app: the gallery and the view share its
        // LRU and its thumbnail cache.
        ClipLibrary.init(this)
        repo = ClipRepository(assets)
        view = FaceplateView(this, repo)
        audio = AudioBridge(this)
        level = LevelSource(audio)
        maybeRequestMicPermission()
        view.levelProvider = { level.level }
        view.availableProvider = { level.available }
        view.volumePercent = audio.refreshVolume()
        view.onVolumeDrag = { pct ->
            audio.setVolumePercent(Math.round(pct))
            view.volumePercent = audio.volumePercent
        }
        view.onKnobTap = {
            if (view.blackout) wake() else blackoutOn()
        }
        view.onKnobLongPress = { blackoutOn() }
        view.onBandLongPress = { finish() }
        view.onScreenTap = { openMenu() }
        view.onControl = { hit ->
            when (hit.control) {
                Control.PRESET -> { view.selectPreset(hit.data); true }
                Control.SOURCE -> { view.cycleCategory(); true }
                Control.FUNCTION -> { view.glow = !view.glow; true }
                Control.DISPLAY -> { view.overlays.displayMode += 1; view.invalidate(); true }
                Control.TEXT -> {
                    view.overlays.textLine = !view.overlays.textLine
                    view.invalidate(); true
                }
                Control.EQ -> {
                    view.glowIntensity = (view.glowIntensity + 1) % 3
                    true
                }
                Control.EQEX -> {
                    view.scanlines = !view.scanlines
                    true
                }
                Control.TA -> { audio.toggleMute(); view.volumePercent = audio.volumePercent; true }
                Control.AUDIO -> {
                    if (!level.available) {
                        view.overlays.meters = false
                        view.flash("NO SIGNAL")
                    } else {
                        view.overlays.meters = !view.overlays.meters
                    }
                    true
                }
                Control.NAV_CENTER -> { audio.playPause(); true }
                Control.NAV -> {
                    when (hit.data) {
                        Geometry.NAV_UP -> view.fps += 2
                        Geometry.NAV_DOWN -> view.fps -= 2
                        Geometry.NAV_RIGHT -> audio.nextTrack()
                        Geometry.NAV_LEFT -> audio.previousTrack()
                    }
                    true
                }
                Control.ENT -> { gallery.show(); true }
                Control.OPEN -> { card.show(); true }
                Control.BAND -> { bandPressed(); true }
                else -> false
            }
        }
        val root = android.widget.FrameLayout(this)
        root.addView(view)
        gallery = GalleryOverlay(this, repo) { name ->   // the same repository the view uses
            view.select(name)
            if (settings.mode == PlayMode.FIXED) {
                settings = settings.copy(fixedClip = name)
                settings.save(this)
            }
        }
        root.addView(gallery)
        card = CardOverlay(this)
        root.addView(card)
        settings = PlaySettings.load(this)
        view.displayOnly = settings.displayOnly
        modeMenu = ModeMenu(this, settings,
            onStart = { applySettings(it) }, onExit = { finish() },
            onDownload = { startDownload() },
            onImport = { startImport() })
        root.addView(modeMenu)
        setContentView(root)

        // SelftestTest explicitly dismisses this before sampling the OEL -- if you
        // add another overlay that auto-shows at launch, update that test too.
        modeMenu.show(withCountdown = true)
    }

    private val downloader by lazy { ClipDownloader(this) }

    private fun startDownload() {
        modeMenu.setLibraryStatus("Conectando ao GitHub…", busy = true)
        downloader.start(
            onProgress = { done, total, failed ->
                modeMenu.setLibraryStatus(
                    "Baixando $done de $total" + if (failed > 0) " ($failed com erro)" else "",
                    busy = true,
                )
            },
            onDone = { failed ->
                view.reloadFace()
                modeMenu.refreshLibrary()
                if (failed > 0) modeMenu.setLibraryStatus(
                    "${ClipLibrary.downloadedCount} de ${ClipCatalog.all.size} clipes. " +
                        "$failed arquivos falharam: confira a internet e toque de novo.",
                    busy = false,
                )
            },
        )
    }

    private val importer by lazy { ClipImporter(this) }

    /** Pick a folder on the USB drive / HDD; fall back to scanning mounts directly. */
    private fun startImport() {
        val pick = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQ_IMPORT_TREE)
            modeMenu.setLibraryStatus("Escolha a pasta do pendrive ou HD com os arquivos .lkd", busy = false)
        } catch (e: android.content.ActivityNotFoundException) {
            // Head units without the system file picker: read the mounted volumes.
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) scanMounted()
            else androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), REQ_STORAGE)
        }
    }

    private fun scanMounted() {
        val roots = importer.mountedRoots()
        if (roots.isEmpty()) {
            modeMenu.setLibraryStatus("Nenhum pendrive ou HD encontrado. Conecte o disco e tente de novo.", busy = false)
            return
        }
        modeMenu.setLibraryStatus("Procurando em ${roots.size} disco(s)…", busy = true)
        importer.fromMountedVolumes(::importProgress, ::importDone)
    }

    private fun importProgress(text: String) = modeMenu.setLibraryStatus(text, busy = true)

    private fun importDone(r: ClipImporter.Result) {
        if (r.faceplate) view.reloadFace()
        modeMenu.refreshLibrary()
        val msg = when {
            r.installed == 0 && !r.faceplate -> "Nenhum arquivo .lkd válido encontrado nessa pasta."
            else -> "${r.installed} clipe(s) instalado(s)" +
                (if (r.faceplate) " + painel do rádio" else "") +
                (if (r.skipped > 0) ". ${r.skipped} arquivo(s) inválido(s) ignorado(s)." else ".")
        }
        modeMenu.setLibraryStatus(msg, busy = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_TREE) return
        val tree = data?.data
        if (resultCode != RESULT_OK || tree == null) {
            modeMenu.refreshLibrary(); return
        }
        modeMenu.setLibraryStatus("Lendo a pasta…", busy = true)
        importer.fromTree(tree, ::importProgress, ::importDone)
    }

    private fun openMenu() {
        poll.removeCallbacks(autoplay)
        modeMenu.show(withCountdown = false)
    }

    private fun applySettings(s: PlaySettings) {
        settings = s
        view.displayOnly = s.displayOnly
        poll.removeCallbacks(autoplay)
        when (s.mode) {
            PlayMode.FIXED -> {
                if (s.fixedClip in ClipLibrary.all) view.select(s.fixedClip)
                gallery.show()
            }
            else -> {
                advance()
                poll.postDelayed(autoplay, s.intervalSec * 1000L)
            }
        }
    }

    /** Next clip for the automatic modes, drawn from the chosen pool. */
    private fun advance() {
        val pool = settings.pool
        if (pool.isEmpty()) return
        val next = when (settings.mode) {
            PlayMode.RANDOM -> {
                if (pool.size == 1) pool[0] else {
                    var pick: String
                    do { pick = pool[random.nextInt(pool.size)] } while (pick == view.clipName)
                    pick
                }
            }
            PlayMode.SEQUENCE -> pool[(pool.indexOf(view.clipName) + 1).mod(pool.size)]
            PlayMode.FIXED -> return
        }
        view.select(next)
    }

    /**
     * Shown once, ever, before the system permission dialog: RECORD_AUDIO reads
     * this device's own playing audio for the level meters, not the microphone --
     * Android just gates both behind the same permission.
     */
    private fun maybeRequestMicPermission() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return

        val prefs = getSharedPreferences("carozerra", MODE_PRIVATE)
        if (prefs.getBoolean("mic_rationale_shown", false)) return

        micRationaleDialog = android.app.AlertDialog.Builder(this)
            .setTitle("Level meters need audio access")
            .setMessage(
                "The AUDIO button drives live level meters from whatever is " +
                    "actually playing on this device, the way a real head unit " +
                    "shows a live signal. Android requires the same RECORD_AUDIO " +
                    "permission for reading on-device playback as it does for the " +
                    "microphone -- this app never accesses microphone audio.\n\n" +
                    "You can skip this; the meters will just stay off."
            )
            .setPositiveButton("Continue") { _, _ ->
                prefs.edit().putBoolean("mic_rationale_shown", true).apply()
                androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
            }
            .setNegativeButton("Not now") { _, _ ->
                prefs.edit().putBoolean("mic_rationale_shown", true).apply()
            }
            .setCancelable(false)
            .show()
    }

    // Dismissed explicitly rather than left to the system: an AlertDialog
    // outlives its Activity's window unless dismissed, which Android reports
    // as a leaked window if onDestroy runs while it's still showing (e.g. the
    // user backgrounds the app before tapping either button).
    private var micRationaleDialog: android.app.AlertDialog? = null

    override fun onDestroy() {
        micRationaleDialog?.dismiss()
        super.onDestroy()
    }

    private fun blackoutOn() {
        view.blackout = true
        window.attributes = window.attributes.apply { screenBrightness = 0.01f }
    }

    private fun wake() {
        view.blackout = false
        window.attributes = window.attributes.apply { screenBrightness = -1f }
    }

    private fun bandPressed() {
        when {
            modeMenu.isShowing -> modeMenu.hide()
            gallery.isShowing -> gallery.hide()
            card.isShowing -> card.hide()
            else -> view.flash("HOLD TO EXIT")
        }
    }

    // The gallery and card overlays sit above FaceplateView and consume every
    // touch themselves (a thumbnail pick, or dismiss-on-any-tap) before
    // Geometry.hit ever runs — so BAND's own hitbox is otherwise unreachable
    // while either is open. Intercept at the activity level instead of
    // duplicating BAND-hitbox logic in both overlay classes.
    private var absorbingBandGesture = false

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            absorbingBandGesture = false
            if (gallery.isShowing || card.isShowing) {
                val (bx, by) = view.toBase(ev.x, ev.y).let { it[0] to it[1] }
                if (Geometry.hit(bx, by)?.control == Control.BAND) {
                    absorbingBandGesture = true
                }
            }
        }
        if (absorbingBandGesture) {
            if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) {
                bandPressed()
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        poll.post(pollVolume)
        if (::modeMenu.isInitialized && !modeMenu.isShowing && settings.mode != PlayMode.FIXED) {
            poll.removeCallbacks(autoplay)
            poll.postDelayed(autoplay, settings.intervalSec * 1000L)
        }
        startLevelSourceIfGranted()
    }

    override fun onPause() {
        level.stop()
        poll.removeCallbacks(pollVolume)
        poll.removeCallbacks(autoplay)
        super.onPause()
    }

    private fun startLevelSourceIfGranted() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            level.start()
            view.overlays.meters = level.available
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        val granted = grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (requestCode == 1 && granted) startLevelSourceIfGranted()
        if (requestCode == REQ_STORAGE) {
            if (granted) scanMounted()
            else modeMenu.setLibraryStatus("Sem permissão para ler o pendrive/HD.", busy = false)
        }
    }

    private companion object {
        const val REQ_IMPORT_TREE = 41
        const val REQ_STORAGE = 42
    }
}
