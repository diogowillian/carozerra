package io.github.youxufkhan.carozerra

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** How the clips advance on their own. */
enum class PlayMode { SEQUENCE, RANDOM, FIXED }

/** Everything the launch menu chooses, persisted between runs. */
data class PlaySettings(
    val mode: PlayMode = PlayMode.SEQUENCE,
    val intervalSec: Int = 30,
    val animatedOnly: Boolean = true,
    val displayOnly: Boolean = false,
    val fixedClip: String = "",
) {
    /** The clips the automatic modes draw from. Stills never move, so they are optional. */
    val pool: List<String>
        get() = if (animatedOnly) ClipLibrary.all.filter { "still" !in it } else ClipLibrary.all

    fun save(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("mode", mode.name)
            .putInt("interval", intervalSec)
            .putBoolean("animated_only", animatedOnly)
            .putBoolean("display_only", displayOnly)
            .putString("fixed_clip", fixedClip)
            .apply()
    }

    companion object {
        private const val PREFS = "carozerra"
        val INTERVALS = intArrayOf(15, 30, 60, 120, 300)

        fun load(ctx: Context): PlaySettings {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val mode = runCatching { PlayMode.valueOf(p.getString("mode", null) ?: "") }
                .getOrDefault(PlayMode.SEQUENCE)
            return PlaySettings(
                mode = mode,
                intervalSec = p.getInt("interval", 30),
                animatedOnly = p.getBoolean("animated_only", true),
                displayOnly = p.getBoolean("display_only", false),
                fixedClip = p.getString("fixed_clip", "") ?: "",
            )
        }
    }
}

/**
 * Shown at launch and whenever the OEL screen is tapped. Picks the play mode,
 * how often clips change, which clips take part and the layout. If nobody
 * touches it, it starts on its own with the last choices -- the head unit
 * often launches the app while the driver is busy.
 */
class ModeMenu(
    context: Context,
    initial: PlaySettings,
    private val onStart: (PlaySettings) -> Unit,
    private val onExit: () -> Unit,
    private val onDownload: () -> Unit,
    private val onImport: () -> Unit,
) : FrameLayout(context) {

    private lateinit var libraryLabel: TextView
    private lateinit var downloadButton: TextView
    private lateinit var importButton: TextView

    /** Called by the activity as the download runs. */
    fun setLibraryStatus(text: String, busy: Boolean) {
        libraryLabel.text = text
        for (b in listOf(downloadButton, importButton)) {
            b.isEnabled = !busy
            b.alpha = if (busy) 0.4f else 1f
        }
    }

    fun refreshLibrary() {
        val n = ClipLibrary.downloadedCount
        val total = ClipCatalog.all.size
        val extra = ClipLibrary.installedCount - n
        setLibraryStatus(
            if (n == 0 && extra == 0) "Nenhum clipe instalado. Só o clipe de teste está disponível."
            else "$n de $total clipes do catálogo" + if (extra > 0) " + $extra importados" else "",
            busy = false,
        )
        downloadButton.text = if (n >= total) "Verificar clipes" else "Baixar clipes do repositório"
    }

    private var settings = initial
    private val handler = Handler(Looper.getMainLooper())
    private var countdown = 0
    private lateinit var countdownLabel: TextView
    private val rebuilders = ArrayList<() -> Unit>()

    val isShowing: Boolean get() = visibility == View.VISIBLE

    private val dp = context.resources.displayMetrics.density

    private val tick = object : Runnable {
        override fun run() {
            if (!isShowing) return
            if (countdown <= 0) { start(); return }
            countdownLabel.text = "Começa sozinho em $countdown s"
            countdown -= 1
            handler.postDelayed(this, 1000L)
        }
    }

    init {
        setBackgroundColor(0xF2050A0E.toInt())
        visibility = View.GONE
        isClickable = true

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (24 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }

        column.addView(label("CAROZERRA", 30f, bold = true))
        column.addView(label("Escolha como as animações vão rodar", 16f, alpha = 0.75f))

        section(column, "Modo")
        column.addView(choiceRow(
            listOf("Um a um" to PlayMode.SEQUENCE, "Aleatório" to PlayMode.RANDOM, "Fixa" to PlayMode.FIXED),
            { settings.mode }, { settings = settings.copy(mode = it) }
        ))

        section(column, "Trocar a cada")
        column.addView(choiceRow(
            PlaySettings.INTERVALS.map { s -> (if (s < 60) "$s s" else "${s / 60} min") to s },
            { settings.intervalSec }, { settings = settings.copy(intervalSec = it) }
        ))

        section(column, "Quais clipes")
        column.addView(choiceRow(
            listOf("Só animações" to true, "Todos (com imagens paradas)" to false),
            { settings.animatedOnly }, { settings = settings.copy(animatedOnly = it) }
        ))

        section(column, "Biblioteca")
        libraryLabel = label("", 15f, alpha = 0.85f)
        column.addView(libraryLabel)
        downloadButton = button("Baixar clipes do repositório", primary = false) { onDownload() }
        column.addView(downloadButton)
        column.addView(View(context), LinearLayout.LayoutParams(1, (10 * dp).toInt()))
        importButton = button("Importar de USB / HD externo", primary = false) { onImport() }
        column.addView(importButton)
        column.addView(label(
            "Fonte: github.com/${ClipDownloader.DEFAULT_REPO}\n" +
                "No disco, os arquivos .lkd podem estar em qualquer pasta; pioneer.png vira o painel.",
            12f, alpha = 0.5f))

        section(column, "Tela")
        column.addView(choiceRow(
            listOf("Rádio completo" to false, "Só o display" to true),
            { settings.displayOnly }, { settings = settings.copy(displayOnly = it) }
        ))

        column.addView(View(context), LinearLayout.LayoutParams(1, (20 * dp).toInt()))
        column.addView(button("COMEÇAR", primary = true) { start() })
        countdownLabel = label("", 14f, alpha = 0.6f)
        column.addView(countdownLabel)
        column.addView(View(context), LinearLayout.LayoutParams(1, (12 * dp).toInt()))
        column.addView(button("Sair do app", primary = false) { onExit() })
        column.addView(label(
            "Toque no display a qualquer momento para voltar a este menu.\n" +
                "No modo Fixa, a galeria abre para você escolher o clipe.",
            13f, alpha = 0.55f
        ))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        addView(scroll, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        // Any touch on the menu cancels the automatic start.
        setOnTouchListener { _, _ -> stopCountdown(); false }
        scroll.setOnTouchListener { _, _ -> stopCountdown(); false }
    }

    fun show(withCountdown: Boolean) {
        rebuilders.forEach { it() }
        refreshLibrary()
        visibility = View.VISIBLE
        handler.removeCallbacks(tick)
        if (withCountdown) {
            countdown = 10
            handler.post(tick)
        } else {
            countdownLabel.text = ""
        }
    }

    fun hide() {
        handler.removeCallbacks(tick)
        visibility = View.GONE
    }

    private fun stopCountdown() {
        handler.removeCallbacks(tick)
        countdownLabel.text = ""
    }

    private fun start() {
        hide()
        settings.save(context)
        onStart(settings)
    }

    // ---- small view helpers -------------------------------------------------

    private fun label(text: String, size: Float, bold: Boolean = false, alpha: Float = 1f) =
        TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(OEL_CYAN)
            this.alpha = alpha
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }

    private fun section(parent: LinearLayout, title: String) {
        parent.addView(View(context), LinearLayout.LayoutParams(1, (16 * dp).toInt()))
        parent.addView(label(title.uppercase(), 13f, bold = true, alpha = 0.8f))
    }

    private fun pill(selected: Boolean, primary: Boolean = false) = GradientDrawable().apply {
        cornerRadius = 28 * dp
        setStroke((2 * dp).toInt(), if (selected || primary) OEL_CYAN else 0xFF2A3A44.toInt())
        setColor(
            when {
                primary -> OEL_CYAN
                selected -> 0x3312E0FF
                else -> 0xFF0C1418.toInt()
            }
        )
    }

    private fun button(text: String, primary: Boolean, onClick: () -> Unit) =
        TextView(context).apply {
            this.text = text
            textSize = if (primary) 20f else 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (primary) 0xFF001014.toInt() else OEL_CYAN)
            background = pill(false, primary)
            minHeight = (56 * dp).toInt()
            minWidth = (240 * dp).toInt()
            val p = (24 * dp).toInt()
            setPadding(p, 0, p, 0)
            setOnClickListener { stopCountdown(); onClick() }
        }

    /** A wrapping row of mutually exclusive choices. */
    private fun <T> choiceRow(
        options: List<Pair<String, T>>, current: () -> T, pick: (T) -> Unit,
    ): View {
        val row = FlowRow(context, (8 * dp).toInt())
        val views = options.map { (text, value) ->
            TextView(context).apply {
                this.text = text
                textSize = 17f
                gravity = Gravity.CENTER
                minHeight = (52 * dp).toInt()
                val p = (20 * dp).toInt()
                setPadding(p, 0, p, 0)
                setOnClickListener {
                    stopCountdown(); pick(value); rebuilders.forEach { r -> r() }
                }
            }.also { row.addView(it) } to value
        }
        val refresh = {
            for ((v, value) in views) {
                val sel = value == current()
                v.background = pill(sel)
                v.setTextColor(if (sel) OEL_CYAN else 0xFFB8C8D0.toInt())
                v.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
        rebuilders.add(refresh)
        refresh()
        return row
    }
}

/** Lays children left to right, wrapping, each line centred. */
private class FlowRow(context: Context, private val gap: Int) : ViewGroup(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        var x = 0; var y = 0; var lineH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + gap; lineH = 0 }
            x += c.measuredWidth + gap
            lineH = maxOf(lineH, c.measuredHeight)
        }
        setMeasuredDimension(maxW, y + lineH + gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l
        var i = 0; var y = 0
        while (i < childCount) {
            // Collect one line, then centre it.
            var lineW = 0; var lineH = 0; var j = i
            while (j < childCount) {
                val c = getChildAt(j)
                val add = (if (j > i) gap else 0) + c.measuredWidth
                if (j > i && lineW + add > maxW) break
                lineW += add; lineH = maxOf(lineH, c.measuredHeight); j++
            }
            var x = (maxW - lineW) / 2
            for (k in i until j) {
                val c = getChildAt(k)
                c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + gap
            }
            y += lineH + gap
            i = j
        }
    }
}
