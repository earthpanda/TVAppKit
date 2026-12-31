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
import java.util.Locale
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
    val card: DiscoveryCard? = null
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
    private val tileWidth = card?.width ?: (1524 / cols)
    private val tileHeight = card?.height ?: 360
    private val inset = (tileWidth - style.iconSize) / 2
    private val grid = VerticalGridView(host)
    private val emptyArea = FrameLayout(host)
    private val foot = FrameLayout(host)
    private val info = text(22, style.muted)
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
        if (card == null) {
            require(tileWidth >= style.iconSize + 48)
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
        put(grid, 0, 190, 1524, 728)
        put(emptyArea, 0, 190, 1524, 728)
        put(foot, 0, 948, 1524, 89)
        foot.put(View(host).apply { setBackgroundColor(0x22ffffff) }, 0, 0, 1524, 2)
        foot.put(info, 0, 12, 860, 74)
        foot.put(actions, 878, 12, 646, 74)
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
    override fun onDetachedFromWindow() {
        detach()
        super.onDetachedFromWindow()
    }
    internal fun detach() {
        if (session.page === this) session.page = null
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
        tile.invalidate()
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
        Phase.ACTIVE -> (if(item.installed) "更新中 " else "下载中 ") + item.percent + "%"
        Phase.PAUSED -> "已暂停 · ${item.percent}%"
        Phase.QUEUED -> "排队中 · 第 ${session.waiting.indexOf(item.id)+1} 位"
        Phase.STOPPING -> "正在停止"
        Phase.CHECKING -> "正在校验"
        Phase.READY -> if(item.installed) "更新包待安装" else "待安装"
        Phase.FAILED -> item.error
        Phase.IDLE -> when {
            item.installed -> "已安装"
            item.blocked.isNotBlank() -> item.blocked
            else -> "下载"
        }
    }

    private fun meta(item: Listing): String {
        val release = item.app.release
        val size = if (release.size < 1024*1024) "%.1f KB".format(Locale.ROOT,release.size/1024.0)
            else "%.1f MB".format(Locale.ROOT,release.size/1048576.0)
        return "v${release.versionName}   ·   $size"
    }
    private fun activate() {
        val item=session.items.getOrNull(selected) ?: return
        session.act(item,item.action)
    }
    private fun footer() {
        val item = session.items.getOrNull(selected) ?: return
        info.text = android.text.SpannableString(item.app.name + "      " + meta(item)).apply {
            setSpan(android.text.style.ForegroundColorSpan(style.foreground), 0, item.app.name.length, 0)
        }
        ok.text = item.action
    }
    internal fun update() {
        val count = session.items.count { it.phase == Phase.ACTIVE || it.phase == Phase.CHECKING }
        val updates = session.items.count { it.newer }
        val queued = session.waiting.size
        summary.text = listOfNotNull(
            if (count > 0) "↓  $count 个下载中" else null,
            if (queued > 0) "$queued 个排队中" else null,
            if (updates > 0) "↻  $updates 个可更新" else null
        ).joinToString("     |     ")
        footer()
        for (n in 0 until grid.childCount) (grid.getChildAt(n) as? Row)?.cells?.forEach { it.refresh() }
    }
    internal fun progress(item: Listing) {
        for (n in 0 until grid.childCount) {
            val row = grid.getChildAt(n) as? Row ?: continue
            row.cells.firstOrNull { it.entry === item }?.let { it.refresh(); return }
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
            layoutParams = RecyclerView.LayoutParams(pt(1524), pt(tileHeight))
            isFocusable = false
            cells.forEachIndexed { c, cell ->
                val x = if (card == null) c * 1524 / cols else c * (tileWidth + card.gap)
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

    private inner class Tile : FrameLayout(host) {
        var entry: Listing? = null
        private var position = 0
        private var imageJob: Job? = null
        private val size = style.iconSize
        val image = IconView(style.corner)
        private val title = text(if (card == null) 26 else 20, style.foreground, card != null)
        private val sub = text(if (card == null) 21 else 17, style.muted)
        private val badge = text(19,style.surface,true)
        private val placeholder = text(62,style.accent,true)
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        private val backgroundPaint = card?.let { Paint(Paint.ANTI_ALIAS_FLAG) }
        private val ring = RectF()
        private val focusRect = RectF()

        init {
            isClickable=true
            setDefaultFocusHighlightEnabled(false)
            placeholder.gravity=Gravity.CENTER
            placeholder.background=bg(style.highlight,style.corner)
            val top = if (card == null) 19 else inset
            put(placeholder, inset, top, size, size)
            put(image, inset, top, size, size)
            title.gravity=Gravity.CENTER
            sub.gravity=Gravity.CENTER
            badge.gravity=Gravity.CENTER
            badge.text="可更新"
            badge.background=bg(style.accent,22).also { it.setStroke(pt(3),style.surface) }
            val bottom = top + size
            if (card == null) {
                put(title, 6, bottom + 23, tileWidth - 12, 42)
                put(sub, 0, bottom + 65, tileWidth, 35)
                put(badge, inset + size - 70, 9, 93, 41)
            } else {
                val labelTop = bottom + (tileHeight - bottom - 46) / 2
                put(title, inset, labelTop, size, 25)
                put(sub, inset, labelTop + 25, size, 21)
                put(badge, inset + size - 99, top + 6, 93, 41)
            }
            setOnFocusChangeListener { _, focused ->
                if (focused && (pending < 0 || pending == position)) {
                    if (pending < 0) column = position % cols
                    selected=position
                    pending=-1
                    footer()
                }
                if (card == null) title.typeface = if (focused) Typeface.create(style.font, Typeface.BOLD) else style.font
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
                if(event.action==KeyEvent.ACTION_DOWN) navigate(position,key) else false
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
            imageJob?.cancel()
            image.bind(null)
            entry=null
            title.text = ""
            sub.text = ""
            placeholder.text = ""
            contentDescription = null
            isFocusable = false
            visibility = GONE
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
        fun refresh() {
            val item=entry ?: return
            val state=status(item)
            val line=when (state) { "已安装" -> "✓  已安装"; "下载" -> "↓  下载"; else -> state }
            if(sub.text!=line) sub.text=line
            sub.setTextColor(if(isFocused || item.phase==Phase.ACTIVE || item.phase==Phase.READY) style.accent else style.muted)
            badge.visibility=if(item.newer) VISIBLE else GONE
            contentDescription=item.app.name+"，"+state+(if(item.newer)"，可更新" else "")+"，确定"+item.action
            invalidate()
        }
        override fun dispatchDraw(canvas: Canvas) {
            val item=entry ?: return
            val cx=image.left + image.width/2f
            val cy=image.top + image.height/2f
            val radius=pt(style.corner).toFloat()
            val focused = isFocused && pending < 0
            if (card != null) {
                card.background.draw(canvas, requireNotNull(backgroundPaint), width, height, focused)
            } else if (focused) {
                val border = pt(12).toFloat()
                focusRect.set(image.left-border,image.top-border,image.right+border,image.bottom+border)
                pen.color=style.accent
                pen.style=Paint.Style.STROKE
                pen.strokeWidth=pt(4).coerceAtLeast(1).toFloat()
                canvas.drawRoundRect(focusRect,radius+border,radius+border,pen)
            }
            super.dispatchDraw(canvas)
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
