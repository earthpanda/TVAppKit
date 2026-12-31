package com.example.appupdater

import android.app.Activity
import android.app.Dialog
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import kotlin.math.roundToInt

/** Optional full-card focus. Layout dimensions are in pt, drawing bounds in pixels. */
data class DiscoveryCard(val width: Int, val height: Int, val gap: Int, val background: Background) {
    fun interface Background {
        fun draw(canvas: Canvas, paint: Paint, width: Int, height: Int, focused: Boolean)
    }
}

data class DiscoveryStyle @JvmOverloads constructor(
    val accent: Int = 0xffa8dafa.toInt(), val foreground: Int = 0xfff7f6fb.toInt(),
    val muted: Int = 0xffa9a8b7.toInt(), val surface: Int = 0xff20212b.toInt(),
    val highlight: Int = 0xff33434f.toInt(), val iconSize: Int = 156,
    val corner: Int = 36, val columns: Int = 5, val font: Typeface = Typeface.DEFAULT,
    val card: DiscoveryCard? = null,
    val iconOutset: Int = 0
)

/** Embeddable 1524 x 1080 pt content area. The host owns its navigation and theme. */
class DiscoveryPanel @JvmOverloads constructor(
    private val host: Activity, private val session: DiscoverySession,
    private val scale: Float, private val exit: Runnable,
    private val style: DiscoveryStyle = DiscoveryStyle()
) : FrameLayout(host) {
    private var ui = MainScope()
    private val cols = style.columns.also { require(it > 0) }
    private val card = style.card
    private val outset = style.iconOutset
    private val rowWidth = 1524 + 2 * outset
    private val tileWidth = card?.width ?: (style.iconSize + 2 * ((1524 / cols - style.iconSize) / 2))
    private val tileHeight = card?.height ?: 360
    private val inset = (tileWidth - style.iconSize) / 2
    private val grid = VerticalGridView(host)
    private val emptyArea = FrameLayout(host)
    private val foot = FrameLayout(host)
    private val info = text(22, style.foreground)
    private val version = text(22, style.muted)
    private val detail = text(22, style.accent)
    private val actions = LinearLayout(host).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private val ok = text(23, style.foreground)
    private val summary = text(22, style.muted)
    private val menuKey = text(23, style.foreground)
    private var retry: View? = null
    private var menu: Dialog? = null
    private var selected = 0
    private var column = 0
    private var jump = false
    private var pending = -1
    private var rapidMove = false
    private var attached = false
    private fun pt(v: Int) = (v * scale).roundToInt()
    private fun bg(color: Int, radius: Int, focus: Boolean = false) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = pt(radius).toFloat()
        if (focus) setStroke(pt(2).coerceAtLeast(1), style.accent)
    }
    private fun text(size: Int, color: Int, bold: Boolean = false) = TextView(host).apply {
        typeface = if (bold) Typeface.create(style.font, Typeface.BOLD) else style.font
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, pt(size).toFloat())
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }
    private fun FrameLayout.put(v: View, x: Int, y: Int, w: Int, h: Int) {
        addView(v, LayoutParams(pt(w), pt(h)).apply { leftMargin=pt(x); topMargin=pt(y) })
    }
    private fun hint(key: String, title: TextView, click: () -> Unit) {
        val cap = text(18, style.accent, true).apply {
            gravity = Gravity.CENTER
            text = key
            background = bg(style.highlight, 10)
        }
        val view = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pt(38), 0, pt(6), 0)
            addView(cap, pt(if (key == "MENU") 83 else 55), pt(38))
            addView(title, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, pt(74)).apply {
                leftMargin = pt(14)
            })
            setOnClickListener { click() }
            isFocusable = false
        }
        actions.addView(view, LayoutParams.WRAP_CONTENT, pt(74))
    }

    init {
        require(outset == 0 || (card == null && cols > 1 && outset in 1..inset))
        setPadding(pt(outset), 0, pt(outset), 0)
        if (outset > 0) clipToPadding = false
        if (card == null) {
            require(style.iconSize > 0 && tileWidth >= style.iconSize + 48)
        } else {
            require(card.gap >= 0 && tileWidth >= style.iconSize && style.iconSize > 0)
            require(tileWidth * cols + card.gap * (cols - 1) <= 1524)
            require(tileHeight >= inset + style.iconSize + 50)
            grid.setVerticalSpacing(pt(card.gap))
        }
        put(text(38, style.foreground, true).apply { text = "发现" }, 0, 47, 800, 57)
        put(text(21, style.muted).apply { text = "推荐应用" }, 0, 110, 800, 35)
        summary.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        put(summary, 808, 54, 710, 60)
        grid.setNumColumns(1)
        grid.setDefaultFocusHighlightEnabled(false)
        grid.setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE)
        if (card == null) {
            grid.setWindowAlignmentOffset(pt(tileHeight / 2))
            grid.setWindowAlignmentOffsetPercent(-1f)
        }
        grid.setItemViewCacheSize(1)
        grid.recycledViewPool.setMaxRecycledViews(0, 3)
        grid.setHasFixedSize(true)
        grid.itemAnimator = null
        grid.overScrollMode = OVER_SCROLL_NEVER
        grid.visibility = GONE
        put(grid, -outset, 190, rowWidth, 728)
        put(emptyArea, 0, 190, 1524, 728)
        put(foot, 0, 948, 1524, 89)
        foot.put(View(host).apply { setBackgroundColor(0x22ffffff) }, 0, 0, 1524, 2)
        val metadata = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(info, LayoutParams.WRAP_CONTENT, pt(74))
            version.maxWidth = pt(242)
            addView(version, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, pt(74)).apply {
                leftMargin = pt(24)
            })
            addView(View(host).apply { setBackgroundColor(0x44ffffff) },
                LinearLayout.LayoutParams(pt(2).coerceAtLeast(1), pt(22)).apply {
                    leftMargin = pt(22)
                    rightMargin = pt(22)
                })
            addView(detail, LinearLayout.LayoutParams(0, pt(74), 1f))
        }
        foot.put(metadata, 0, 12, 960, 74)
        foot.put(actions, 972, 12, 552, 74)
        hint("OK", ok) { activate() }
        menuKey.text = "管理应用"
        hint("MENU", menuKey) { manage() }
        foot.visibility = GONE
        loading()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (attached) return
        attached = true
        if (!ui.isActive) ui = MainScope()
        session.page = this
        session.load()
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && session.page === this) session.windowReturned()
    }
    override fun onDetachedFromWindow() {
        detach()
        super.onDetachedFromWindow()
    }
    internal fun detach() {
        if (session.page === this) {
            session.leavePage()
            session.page = null
        }
        attached = false
        cancelEntry()
        menu?.dismiss()
        ui.cancel()
    }
    private fun loading() {
        emptyArea.removeAllViews()
        retry = null
        emptyArea.put(ProgressBar(host), 728, 320, 68, 68)
    }
    internal fun empty(message: String, canRetry: Boolean) {
        grid.visibility = GONE
        foot.visibility = GONE
        summary.text = ""
        emptyArea.visibility = VISIBLE
        emptyArea.removeAllViews()
        emptyArea.put(text(28,style.muted).apply {
            text=message
            gravity=Gravity.CENTER
        }, 212, 255, 1100, 70)
        if (!canRetry) return
        val button = text(24, style.foreground).apply {
            text = "重新加载"
            gravity = Gravity.CENTER
            isFocusable = true
            background = bg(style.surface,14)
            setOnFocusChangeListener { v, f -> v.background=bg(if(f) style.highlight else style.surface,14,f) }
            setOnClickListener { jump=hasFocus(); loading(); session.load() }
            setOnKeyListener { _, key, event ->
                if (key==KeyEvent.KEYCODE_DPAD_LEFT && event.action==KeyEvent.ACTION_DOWN) {
                    exit.run()
                    true
                } else false
            }
        }
        retry = button
        emptyArea.put(button, 645, 360, 234, 76)
        if (jump) { jump=false; button.requestFocus() }
    }

    internal fun renderList() {
        if (session.items.isEmpty()) return
        val focus = jump || grid.hasFocus()
        jump = false
        selected = selected.coerceIn(0,session.items.lastIndex)
        emptyArea.visibility = GONE
        grid.visibility = VISIBLE
        foot.visibility = VISIBLE
        grid.adapter = Rows()
        grid.selectedPosition = selected / cols
        update()
        if (focus) {
            jump = true
            grid.post { if (attached && jump) enter() }
        }
    }
    fun enter() {
        if (grid.visibility != VISIBLE) {
            retry?.requestFocus() ?: run { jump=true }
            return
        }
        jump = false
        go(selected)
    }
    fun cancelEntry() { jump=false; pending=-1 }
    private fun go(i: Int) {
        if (i !in session.items.indices) return
        selected = i
        pending = i
        val row = i / cols
        if (focusTile(i)) return
        grid.setSelectedPosition(row, object : androidx.leanback.widget.ViewHolderTask {
            override fun run(holder: RecyclerView.ViewHolder) {
                if (attached && pending == i && holder.bindingAdapterPosition == row) focusTile(i)
            }
        })
    }
    private fun tileAt(index: Int): Tile? =
        (grid.findViewHolderForAdapterPosition(index / cols) as? Holder)?.row?.cells?.get(index % cols)
    private fun focusTile(index: Int): Boolean {
        val tile = tileAt(index) ?: return false
        if (!tile.requestFocus()) return false
        pending = -1
        footer()
        tile.refresh()
        return true
    }

    private fun navigate(i: Int, key: Int): Boolean {
        val total = session.items.size
        val target = if (pending >= 0) pending else i
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (target % cols == 0) { cancelEntry(); exit.run() }
                else { column=(target-1)%cols; go(target-1) }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (target % cols < cols-1 && target+1 < total) {
                column=(target+1)%cols
                go(target+1)
            }
            KeyEvent.KEYCODE_DPAD_UP -> if (target >= cols) go((target/cols-1)*cols+column)
            KeyEvent.KEYCODE_DPAD_DOWN -> if ((target/cols+1)*cols < total)
                go(minOf((target/cols+1)*cols+column,total-1))
            else -> return false
        }
        return true
    }

    private fun status(item: Listing): String = when(item.phase) {
        Phase.ACTIVE -> if(item.installed) "更新中" else "下载中"
        Phase.PAUSED -> "已暂停"
        Phase.QUEUED -> "排队中"
        Phase.STOPPING -> "正在停止"
        Phase.CHECKING -> "正在校验"
        Phase.READY -> if(item.installed) "更新包待安装" else "待安装"
        Phase.FAILED -> item.error
        Phase.IDLE -> when {
            item.blocked.isNotBlank() -> item.blocked
            item.newer -> "可更新"
            item.installed -> "已安装"
            else -> "未安装"
        }
    }

    private fun meta(item: Listing) = "v${item.app.release.versionName}   ·   ${item.totalSize}"
    private fun activate() {
        val item=session.items.getOrNull(selected) ?: return
        session.act(item,item.action)
    }
    private var lastItem: Listing? = null
    private var showingProgress = false
    // Reserve the entire range once, including sub-MB files rounding up to 1024.0 KB.
    private val progressWidth by lazy {
        val paint = detail.paint
        val maxLabel = maxOf(paint.measureText("下载中 100% · 888.8 MB / 888.8 MB"),
            paint.measureText("已暂停 100% · 8888.8 KB / 8888.8 KB"))
        maxOf(pt(416), maxLabel.roundToInt() + pt(18))
    }
    private fun showStatus(item: Listing) {
        val value = when (item.phase) {
            Phase.ACTIVE, Phase.PAUSED -> status(item) + " " + item.progressText
            Phase.QUEUED -> {
                val position = session.waiting.indexOf(item.id) + 1
                if (position > 0) "排队中 · 第 $position 位" else "排队中"
            }
            else -> status(item)
        }
        if (detail.text != value) detail.text = value
    }
    private fun footer() {
        val item = session.items.getOrNull(selected) ?: return
        if (ok.text != item.action) ok.text = item.action
        showStatus(item)
        val progress = item.phase == Phase.ACTIVE || item.phase == Phase.PAUSED
        if (lastItem === item && showingProgress == progress) return
        lastItem = item
        showingProgress = progress
        val label = if (progress) "v${item.app.release.versionName}" else meta(item)
        version.text = label
        val versionWidth = minOf(version.maxWidth, version.paint.measureText(label).roundToInt() + pt(4))
        val reserved = if (progress) progressWidth else pt(242)
        // Keep the divider and key hints stationary as the byte count gains digits.
        info.maxWidth = (pt(960) - pt(24 + 46) - versionWidth - reserved).coerceAtLeast(0)
        info.text = item.app.name
    }
    internal fun update() {
        val updates = session.items.count { it.newer }
        summary.text = if (updates > 0) "↻  $updates 个可更新" else ""
        footer()
        for (n in 0 until grid.childCount) (grid.getChildAt(n) as? Row)?.cells?.forEach { it.refresh() }
    }
    internal fun progress(item: Listing) {
        if (session.items.getOrNull(selected) === item) showStatus(item)
        for (n in 0 until grid.childCount) {
            val row = grid.getChildAt(n) as? Row ?: continue
            row.cells.firstOrNull { it.entry === item }?.let { it.redrawProgress(); return }
        }
    }

    private inner class Holder(val row: Row) : RecyclerView.ViewHolder(row)
    private inner class Rows : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = (session.items.size + cols - 1) / cols
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = Holder(Row())
        override fun onBindViewHolder(holder: Holder, position: Int) = holder.row.bind(position)
        override fun onViewAttachedToWindow(holder: Holder) { holder.row.cells.forEach { it.refresh() } }
        override fun onViewRecycled(holder: Holder) { holder.row.cells.forEach { it.recycle() } }
    }

    // Leanback scrolls whole rows. Only populated children take focus.
    private inner class Row : FrameLayout(host) {
        val cells = List(cols) { Tile() }
        private var start = 0
        private var count = 0
        init {
            layoutParams = RecyclerView.LayoutParams(pt(rowWidth), pt(tileHeight))
            isFocusable = false
            cells.forEachIndexed { c, cell ->
                val x = if (card == null) c * (rowWidth - tileWidth) / maxOf(1, cols - 1)
                    else c * (tileWidth + card.gap)
                put(cell, x, 0, tileWidth, tileHeight)
            }
        }
        fun bind(row: Int) {
            start = row * cols
            count = minOf(cols, session.items.size - start)
            cells.forEachIndexed { c, tile ->
                if (c < count) tile.bind(session.items[start + c], start + c) else tile.recycle()
            }
        }
        override fun onRequestFocusInDescendants(direction: Int, rect: Rect?): Boolean {
            if (count == 0) return false
            val target = if (pending >= 0) pending else selected
            if (pending >= 0 && target / cols != start / cols) return false
            val c = if (target / cols == start / cols) target % cols else column
            return cells[minOf(c, count - 1)].requestFocus(direction, rect)
        }
    }

    private inner class IconView(private val radius: Int) : View(host) {
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        private val transform = Matrix()
        var bitmap: Bitmap? = null
            private set
        fun bind(value: Bitmap?) {
            bitmap = value
            brush.shader = value?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            adjust()
            invalidate()
        }
        override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = adjust()
        private fun adjust() {
            val src = bitmap ?: return
            if (width == 0 || height == 0) return
            val zoom = maxOf(width.toFloat() / src.width, height.toFloat() / src.height)
            transform.setScale(zoom, zoom)
            transform.postTranslate((width - src.width * zoom) / 2, (height - src.height * zoom) / 2)
            brush.shader?.setLocalMatrix(transform)
        }
        override fun onDraw(canvas: Canvas) {
            if (bitmap == null) return
            val r = pt(radius).toFloat()
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, brush)
        }
    }

    // Draw inside the top-right corner, in a 205 pt icon coordinate system.
    private val ribbon = Path().apply {
        moveTo(-100f, 0f)
        lineTo(-52f, 0f)
        lineTo(0f, 52f)
        lineTo(0f, 100f)
        close()
    }
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 21f
        typeface = Typeface.create(this@DiscoveryPanel.style.font, Typeface.BOLD)
    }
    private val ribbonBaseline = -(ribbonPaint.ascent() + ribbonPaint.descent()) / 2f

    private inner class Tile : FrameLayout(host) {
        var entry: Listing? = null
        private var position = 0
        private var imageJob: Job? = null
        private val size = style.iconSize
        val image = IconView(style.corner)
        private val title = text(if (card == null) 28 else 20, style.foreground, card != null)
        private val placeholder = text(62,style.accent,true)
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        private val backgroundPaint = card?.let { Paint(Paint.ANTI_ALIAS_FLAG) }
        private val ring = RectF()
        private val focusRect = RectF()
        private val artwork = object : FrameLayout(host) {
            override fun dispatchDraw(canvas: Canvas) {
                val item = entry ?: return
                super.dispatchDraw(canvas)
                drawIconOverlay(canvas, item)
                val badge = item.ribbon
                if (badge != null) {
                    canvas.save()
                    canvas.translate(image.right.toFloat(), image.top.toFloat())
                    val factor = image.width / 205f
                    canvas.scale(factor, factor)
                    ribbonPaint.color = when {
                        item.phase == Phase.READY -> 0xffffd18a.toInt()
                        item.newer -> style.accent
                        else -> 0xffb3e6cf.toInt()
                    }
                    canvas.drawPath(ribbon, ribbonPaint)
                    canvas.translate(-38f, 38f)
                    canvas.rotate(45f)
                    ribbonPaint.color = 0xff102232.toInt()
                    canvas.drawText(badge, 0f, ribbonBaseline, ribbonPaint)
                    canvas.restore()
                }
            }
        }
        private val bold = Typeface.create(style.font, Typeface.BOLD)
        private fun setZoom(focused: Boolean, animate: Boolean) {
            if (card != null) return
            artwork.animate().cancel()
            val zoom = if (focused) 1f + minOf(.06f, 13f / size) else 1f
            if (animate && isLaidOut && isAttachedToWindow) {
                artwork.animate().scaleX(zoom).scaleY(zoom).setDuration(150).start()
            } else {
                artwork.scaleX = zoom
                artwork.scaleY = zoom
            }
        }

        init {
            isClickable=true
            setDefaultFocusHighlightEnabled(false)
            placeholder.gravity=Gravity.CENTER
            placeholder.background=bg(style.highlight,style.corner)
            val top = if (card == null) 19 else inset
            put(artwork, 0, 0, tileWidth, size + top * 2)
            artwork.put(placeholder, inset, top, size, size)
            artwork.put(image, inset, top, size, size)
            title.gravity=Gravity.CENTER
            val bottom = top + size
            if (card == null) {
                put(title, 6, bottom + 23, tileWidth - 12, 42)
            } else {
                put(title, inset, bottom + (tileHeight - bottom - 32) / 2, size, 32)
            }
            setOnFocusChangeListener { _, focused ->
                if (focused && (pending < 0 || pending == position)) {
                    if (pending < 0) column = position % cols
                    selected=position
                    pending=-1
                    footer()
                }
                if (card == null) title.typeface = if (focused) bold else style.font
                setZoom(focused, focused && pending < 0 && !rapidMove)
                refresh()
            }
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    cancelEntry()
                    column = position % cols
                    v.requestFocusFromTouch()
                }
                false
            }
            setOnKeyListener { _, key, event ->
                if(event.action==KeyEvent.ACTION_DOWN) {
                    rapidMove = event.repeatCount > 0
                    try { navigate(position,key) } finally { rapidMove = false }
                } else false
            }
            setOnClickListener {
                selected=position
                footer()
                activate()
            }
            setOnLongClickListener {
                selected=position
                manage()
                true
            }
        }
        fun recycle() {
            setZoom(false, false)
            imageJob?.cancel()
            image.bind(null)
            entry=null
            title.text = ""
            placeholder.text = ""
            contentDescription = null
            isFocusable = false
            visibility = GONE
        }
        override fun onDetachedFromWindow() {
            setZoom(false, false)
            super.onDetachedFromWindow()
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            setZoom(isFocused, false)
        }
        fun bind(item: Listing, index: Int) {
            recycle()
            entry=item
            visibility = VISIBLE
            isFocusableInTouchMode = true
            position=index
            title.text=item.app.name
            placeholder.text=item.app.name.take(1)
            placeholder.visibility = VISIBLE
            image.visibility=INVISIBLE
            imageJob=ui.launch {
                val bitmap=try { session.icon(item, pt(size)) }
                    catch(e: CancellationException){throw e}
                    catch(_: Exception){null}
                if(entry===item && bitmap!=null) {
                    placeholder.visibility = INVISIBLE
                    image.bind(bitmap)
                    image.visibility=VISIBLE
                }
            }
            refresh()
        }
        fun redrawProgress() = artwork.invalidate()
        fun refresh() {
            val item=entry ?: return
            val state=status(item)
            contentDescription=item.app.name+"，"+state+"，确定"+item.action
            artwork.invalidate()
            if (card != null) invalidate()
        }
        override fun dispatchDraw(canvas: Canvas) {
            if (entry == null) return
            card?.background?.draw(canvas, requireNotNull(backgroundPaint), width, height, isFocused && pending < 0)
            super.dispatchDraw(canvas)
        }
        private fun drawIconOverlay(canvas: Canvas, item: Listing) {
            val cx=image.left + image.width/2f
            val cy=image.top + image.height/2f
            val radius=pt(style.corner).toFloat()
            val focused = isFocused && pending < 0
            if (card == null) {
                val border = if (focused) pt(8).toFloat() else -scale
                focusRect.set(image.left-border,image.top-border,image.right+border,image.bottom+border)
                pen.color=if (focused) style.accent else 0x14ffffff
                pen.style=Paint.Style.STROKE
                pen.strokeWidth=if (focused) pt(2).coerceAtLeast(1).toFloat() else 1.5f * scale
                canvas.drawRoundRect(focusRect,radius+border,radius+border,pen)
            }
            if (item.phase != Phase.ACTIVE && item.phase != Phase.PAUSED && item.phase != Phase.QUEUED) return
            pen.style=Paint.Style.FILL
            pen.color=0x99050913.toInt()
            canvas.drawRoundRect(image.left.toFloat(),image.top.toFloat(),image.right.toFloat(),image.bottom.toFloat(),radius,radius,pen)
            canvas.save()
            canvas.translate(cx,cy)
            canvas.scale(scale,scale)
            pen.style=Paint.Style.STROKE
            pen.strokeWidth=6f
            pen.strokeCap=Paint.Cap.ROUND
            pen.color=0x55ffffff
            canvas.drawCircle(0f,0f,49f,pen)
            pen.color=Color.WHITE
            ring.set(-49f,-49f,49f,49f)
            when (item.phase) {
                Phase.QUEUED -> {
                    canvas.drawLine(0f,-24f,0f,0f,pen)
                    canvas.drawLine(0f,0f,16f,10f,pen)
                }
                else -> {
                    canvas.drawArc(ring,-90f,item.percent*3.6f,false,pen)
                    if (item.phase == Phase.PAUSED) {
                        canvas.drawLine(-10f,-16f,15f,0f,pen)
                        canvas.drawLine(-10f,16f,15f,0f,pen)
                        canvas.drawLine(-10f,-16f,-10f,16f,pen)
                    } else {
                        pen.strokeWidth=9f
                        canvas.drawLine(-9f,-15f,-9f,15f,pen)
                        canvas.drawLine(9f,-15f,9f,15f,pen)
                    }
                }
            }
            canvas.restore()
        }
    }

    fun manage() {
        val item=session.items.getOrNull(selected) ?: return
        if (menu?.isShowing==true) return
        val actions=item.options()
        val menuPhase=item.phase
        val dialog=Dialog(host,android.R.style.Theme_Material_NoActionBar)
        menu=dialog
        val panel=FrameLayout(host)
        panel.background=bg(style.surface,30)
        val icon = IconView(24)
        icon.bind(tileAt(selected)?.image?.bitmap)
        panel.put(icon,40,42,104,104)
        panel.put(text(33,style.foreground,true).apply {text=item.app.name},170,42,394,54)
        panel.put(text(21,style.muted).apply {text=meta(item)+"  ·  "+status(item)},170,98,402,40)
        val controls=actions.mapIndexed { i, action ->
            val button=text(26,style.foreground).apply {
                text=action
                setPadding(pt(26),0,0,0)
                isFocusable=true
                setDefaultFocusHighlightEnabled(false)
                background=bg(0x18ffffff,14)
                setOnFocusChangeListener { v,f ->
                    v.background=bg(if(f) style.highlight else 0x18ffffff,14,f)
                }
                setOnClickListener {
                    dialog.dismiss()
                    if (menuPhase == item.phase && action in item.options()) session.act(item,action)
                    else if (action != "返回") Toast.makeText(host, "状态已变化，请重新选择", Toast.LENGTH_SHORT).show()
                }
            }
            panel.put(button,40,178+i*85,530,76)
            button
        }
        dialog.setContentView(panel)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.7f)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(pt(610),pt(210+85*actions.size))
        }
        dialog.setOnDismissListener { menu=null; if(attached) enter() }
        dialog.setOnKeyListener { _,key,e ->
            if(key==KeyEvent.KEYCODE_MENU) {
                if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0) dialog.dismiss()
                true
            } else false
        }
        dialog.show()
        controls.first().requestFocus()
    }
}
