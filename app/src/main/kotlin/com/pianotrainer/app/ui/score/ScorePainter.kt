package com.pianotrainer.app.ui.score

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.pianotrainer.transcribe.Align
import com.pianotrainer.transcribe.Mark
import com.pianotrainer.transcribe.Score
import com.pianotrainer.transcribe.ScoreLayout
import java.io.OutputStream

/**
 * Draws laid-out music on an Android canvas; the screen and the PDF share it.
 * [space] is one staff space in canvas units, and [pageWidth] is the page's width in staff spaces.
 */
class ScorePainter(private val music: Typeface, private val space: Float, private val pageWidth: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.BLACK }
    private val path = Path()

    fun draw(canvas: Canvas, marks: List<Mark>, offsetY: Float = 0f, selected: Int? = null) {
        val s = space
        for (m in marks) when (m) {
            is Mark.Glyph -> {
                fill.color = if (selected != null && m.sourceId == selected) SELECTED else Color.BLACK
                fill.typeface = music
                fill.textAlign = Paint.Align.LEFT
                fill.textSize = 4 * m.scale * s
                canvas.drawText(String(Character.toChars(m.code)), m.x * s, (m.y - offsetY) * s, fill)
            }
            is Mark.Line -> {
                stroke.strokeWidth = m.width * s
                canvas.drawLine(m.x1 * s, (m.y1 - offsetY) * s, m.x2 * s, (m.y2 - offsetY) * s, stroke)
            }
            is Mark.Beam -> {
                path.rewind()
                path.moveTo(m.x1 * s, (m.y1 - offsetY) * s)
                path.lineTo(m.x2 * s, (m.y2 - offsetY) * s)
                path.lineTo(m.x2 * s, (m.y2 + m.thickness - offsetY) * s)
                path.lineTo(m.x1 * s, (m.y1 + m.thickness - offsetY) * s)
                path.close()
                fill.color = Color.BLACK
                canvas.drawPath(path, fill)
            }
            is Mark.Tie -> {
                // Two arcs a little apart: thin at the ends, thicker in the middle.
                val c = (m.x2 - m.x1) * 0.25f
                val y = (m.y1 + m.y2) / 2 - offsetY
                val outer = (y + m.bulge * 1.33f) * s
                val inner = (y + m.bulge * 1.05f) * s
                path.rewind()
                path.moveTo(m.x1 * s, (m.y1 - offsetY) * s)
                path.cubicTo((m.x1 + c) * s, outer, (m.x2 - c) * s, outer, m.x2 * s, (m.y2 - offsetY) * s)
                path.cubicTo((m.x2 - c) * s, inner, (m.x1 + c) * s, inner, m.x1 * s, (m.y1 - offsetY) * s)
                path.close()
                fill.color = Color.BLACK
                canvas.drawPath(path, fill)
            }
            is Mark.Wiggle -> {
                path.rewind()
                m.points().forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * s, (y - offsetY) * s) else path.lineTo(x * s, (y - offsetY) * s) }
                stroke.strokeWidth = Mark.Wiggle.WIDTH * s
                canvas.drawPath(path, stroke)
                if (m.arrow) {
                    path.rewind()
                    path.moveTo((m.x - 0.5f) * s, (m.bottom - 0.2f - offsetY) * s)
                    path.lineTo((m.x + 0.5f) * s, (m.bottom - 0.2f - offsetY) * s)
                    path.lineTo(m.x * s, (m.bottom + 0.7f - offsetY) * s)
                    path.close()
                    fill.color = Color.BLACK
                    canvas.drawPath(path, fill)
                }
            }
            is Mark.Text -> {
                fill.color = Color.BLACK
                fill.typeface = Typeface.create(Typeface.SERIF, (if (m.bold) Typeface.BOLD else 0) or (if (m.italic) Typeface.ITALIC else 0))
                fill.textAlign = when (m.align) { Align.LEFT -> Paint.Align.LEFT; Align.CENTER -> Paint.Align.CENTER; Align.RIGHT -> Paint.Align.RIGHT }
                fill.textSize = m.size * s
                // A long title shrinks to stay on the page.
                val room = pageWidth * s * 0.94f
                val w = fill.measureText(m.text)
                if (m.align == Align.CENTER && w > room) fill.textSize *= room / w
                canvas.drawText(m.text, m.x * s, (m.y - offsetY) * s, fill)
            }
        }
    }

    companion object {
        private val SELECTED = Color.rgb(0x02, 0x88, 0xD1)

        @Volatile private var font: Typeface? = null
        fun musicFont(context: Context): Typeface =
            font ?: Typeface.createFromAsset(context.applicationContext.assets, "fonts/Bravura.otf").also { font = it }

        // A4 in points (1/72 inch), with 7 mm tall staves.
        private const val PAGE_W = 595
        private const val PAGE_H = 842
        private const val MARGIN = 34f
        private const val PDF_SPACE = 5f

        fun writePdf(context: Context, score: Score, out: OutputStream) {
            val laid = ScoreLayout(score, (PAGE_W - 2 * MARGIN) / PDF_SPACE).layOut()
            val pages = ScoreLayout.paginate(laid, (PAGE_H - 2 * MARGIN - 12) / PDF_SPACE)
            val painter = ScorePainter(musicFont(context), PDF_SPACE, laid.width)
            val doc = PdfDocument()
            try {
                pages.forEachIndexed { i, page ->
                    val p = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, i + 1).create())
                    p.canvas.translate(MARGIN, MARGIN)
                    if (i == 0) painter.draw(p.canvas, laid.header)
                    page.systems.forEach { painter.draw(p.canvas, it.marks, page.offsetY) }
                    if (pages.size > 1) {
                        val y = (PAGE_H - 2 * MARGIN) / PDF_SPACE + 1
                        painter.draw(p.canvas, listOf(Mark.Text("${i + 1}", laid.width / 2, y, 2f, Align.CENTER)))
                    }
                    doc.finishPage(p)
                }
                doc.writeTo(out)
            } finally {
                doc.close()
            }
        }
    }
}
