package com.agentdock.app.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import java.io.File
import java.io.OutputStream

/** Writes a chat as plain text or as a PDF: what was said, without the steps in between. Not for the main thread. */
object ChatFile {
    /** Paper to draw on, one page after the other. */
    interface Pages { fun start(): Canvas; fun end() }

    const val WIDTH = 595 // A4, in points.
    const val HEIGHT = 842
    private const val MARGIN = 48f

    fun text(title: String, items: List<Item>): String = buildString {
        append(title).append("\n\n")
        parts(items).forEach { (who, said) ->
            append(who).append(":\n")
            said.forEach { i -> when (i) {
                is UserItem -> { if (i.photos > 0) append(if (i.photos == 1) "[1 picture]\n" else "[${i.photos} pictures]\n"); if (i.text.isNotEmpty()) append(i.text).append('\n') }
                is TextItem -> append(i.text.trim()).append('\n')
                else -> Unit
            }; append('\n') }
        }
    }.trimEnd() + "\n"

    fun pdf(title: String, items: List<Item>, file: (String) -> File?, out: OutputStream) {
        val doc = PdfDocument()
        var page: PdfDocument.Page? = null
        var n = 0
        draw(title, items, file, object : Pages {
            override fun start(): Canvas = doc.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++n).create()).also { page = it }.canvas
            override fun end() { page?.let(doc::finishPage); page = null }
        })
        doc.writeTo(out)
        doc.close()
    }

    /** Messages one after the other by the same one belong together. */
    private fun parts(items: List<Item>): List<Pair<String, List<Item>>> {
        val out = ArrayList<Pair<String, ArrayList<Item>>>()
        for (i in items) {
            val who = when (i) { is UserItem -> "You"; is TextItem -> "Claude"; else -> continue }
            if (out.lastOrNull()?.first == who) out.last().second += i else out += who to arrayListOf(i)
        }
        return out
    }

    fun draw(title: String, items: List<Item>, file: (String) -> File?, pages: Pages) {
        val w = Writer(pages)
        w.text(title, w.paint(20f, bold = true), after = 16f)
        parts(items).forEach { (who, said) ->
            w.text(who, w.paint(11f, bold = true, colour = if (who == "You") 0xFFB0512F.toInt() else 0xFF555555.toInt()), after = 3f)
            for (i in said) when (i) {
                is UserItem -> { i.pictures.forEach { w.picture(File(it)) }; w.text(i.text, w.body) }
                is TextItem -> Markdown.parse(i.text).forEach { w.block(it, file) }
                else -> Unit
            }
            w.space(10f)
        }
        w.finish()
    }

    private class Writer(private val pages: Pages) {
        private var canvas: Canvas? = null
        private var y = 0f
        private val wide = WIDTH - 2 * MARGIN

        fun paint(size: Float, bold: Boolean = false, mono: Boolean = false, colour: Int = 0xFF1F1E1D.toInt()) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; color = colour
            typeface = if (mono) Typeface.MONOSPACE else if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val body = paint(11f)
        private val code = paint(9f, mono = true)
        private val quiet = paint(11f, colour = 0xFF666666.toInt())

        /** The page to draw on, with room for [h] below [y]; a new one when this is full. */
        private fun room(h: Float): Canvas {
            canvas?.let { if (y + h <= HEIGHT - MARGIN || y <= MARGIN) return it; pages.end() }
            y = MARGIN
            return pages.start().also { canvas = it }
        }

        fun space(h: Float) { y += h }

        fun finish() { if (canvas == null) room(0f); pages.end(); canvas = null }

        fun text(t: CharSequence, paint: TextPaint, indent: Float = 0f, after: Float = 8f) {
            if (t.isBlank()) return
            val l = StaticLayout.Builder.obtain(t, 0, t.length, paint, (wide - indent).toInt()).setLineSpacing(0f, 1.2f).build()
            for (i in 0 until l.lineCount) { // Line by line, so a long text goes on over the page's end.
                val top = l.getLineTop(i)
                val bottom = l.getLineBottom(i)
                val c = room((bottom - top).toFloat())
                c.save()
                c.translate(MARGIN + indent, y - top)
                c.clipRect(0, top, l.width, bottom)
                l.draw(c)
                c.restore()
                y += bottom - top
            }
            y += after
        }

        private fun styled(t: String): CharSequence = SpannableStringBuilder().apply {
            Markdown.inline(t).forEach { s ->
                val at = length
                append(s.text)
                fun mark(what: Any) = setSpan(what, at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (Markdown.Style.BOLD in s.styles) mark(StyleSpan(Typeface.BOLD))
                if (Markdown.Style.ITALIC in s.styles) mark(StyleSpan(Typeface.ITALIC))
                if (Markdown.Style.CODE in s.styles) mark(TypefaceSpan("monospace"))
                if (Markdown.Style.LINK in s.styles) mark(ForegroundColorSpan(0xFF2A5DB0.toInt()))
            }
        }

        fun block(b: Block, file: (String) -> File?) {
            when (b) {
                is Block.Heading -> text(styled(b.text), paint(if (b.level <= 2) 15f else 13f, bold = true), after = 6f)
                is Block.Para -> text(styled(b.text), body)
                is Block.Code -> text(b.text, code, indent = 10f)
                is Block.Bullet -> text(SpannableStringBuilder(b.marker + "  ").append(styled(b.text)), body, indent = 8f + b.indent * 14f, after = 4f)
                is Block.Quote -> text(styled(b.text), quiet, indent = 14f)
                is Block.Table -> { b.rows.forEachIndexed { i, r -> text(styled(r.joinToString("  |  ")), if (i == 0) paint(10f, bold = true) else paint(10f), after = 3f) }; space(5f) }
                is Block.Rule -> { val c = room(8f); c.drawLine(MARGIN, y, WIDTH - MARGIN, y, quiet); y += 10f }
                is Block.Image -> file(b.src)?.let(::picture) ?: text(b.alt, quiet)
            }
        }

        fun picture(f: File) {
            val bmp = decode(f) ?: return
            val scale = minOf(wide / bmp.width, 320f / bmp.height, 1f)
            val h = bmp.height * scale
            val c = room(h)
            c.drawBitmap(bmp, null, RectF(MARGIN, y, MARGIN + bmp.width * scale, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            y += h + 8f
        }

        private fun decode(f: File): Bitmap? = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var n = 1
            while (maxOf(o.outWidth, o.outHeight) / n > 1400) n *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n })
        }.getOrNull()
    }
}
