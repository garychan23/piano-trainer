package com.pianotrainer.transcribe

import java.util.Locale

/** Draws laid-out music as SVG, to look at the engraving without a phone. */
internal object SvgWriter {
    fun write(laid: LaidScore, fontUrl: String, px: Float = 8f): String = buildString {
        fun f(v: Float) = "%.2f".format(Locale.ROOT, v * px)
        append("<svg xmlns='http://www.w3.org/2000/svg' width='${f(laid.width)}' height='${f(laid.height)}'>")
        append("<style>@font-face{font-family:B;src:url($fontUrl)} .g{font-family:B}</style><rect width='100%' height='100%' fill='white'/>")
        for (m in laid.header + laid.systems.flatMap { it.marks }) when (m) {
            is Mark.Glyph -> append("<text class='g' x='${f(m.x)}' y='${f(m.y)}' font-size='${f(4 * m.scale)}'>&#${m.code};</text>")
            is Mark.Line -> append("<line x1='${f(m.x1)}' y1='${f(m.y1)}' x2='${f(m.x2)}' y2='${f(m.y2)}' stroke='black' stroke-width='${f(m.width)}'/>")
            is Mark.Beam -> append("<path d='M${f(m.x1)} ${f(m.y1)}L${f(m.x2)} ${f(m.y2)}V${f(m.y2 + m.thickness)}L${f(m.x1)} ${f(m.y1 + m.thickness)}Z'/>")
            is Mark.Tie -> {
                val c = (m.x2 - m.x1) * 0.25f
                val y = (m.y1 + m.y2) / 2
                append("<path d='M${f(m.x1)} ${f(m.y1)}C${f(m.x1 + c)} ${f(y + m.bulge * 1.33f)} ${f(m.x2 - c)} ${f(y + m.bulge * 1.33f)} ${f(m.x2)} ${f(m.y2)}")
                append("C${f(m.x2 - c)} ${f(y + m.bulge * 1.05f)} ${f(m.x1 + c)} ${f(y + m.bulge * 1.05f)} ${f(m.x1)} ${f(m.y1)}Z'/>")
            }
            is Mark.Wiggle -> {
                val p = m.points()
                append("<path fill='none' stroke='black' stroke-width='${f(Mark.Wiggle.WIDTH)}' d='M${p.joinToString("L") { (x, y) -> "${f(x)} ${f(y)}" }}'/>")
                if (m.arrow) append("<path d='M${f(m.x - 0.5f)} ${f(m.bottom - 0.2f)}L${f(m.x + 0.5f)} ${f(m.bottom - 0.2f)}L${f(m.x)} ${f(m.bottom + 0.7f)}Z'/>")
            }
            is Mark.Text -> append(
                "<text x='${f(m.x)}' y='${f(m.y)}' font-family='serif' font-size='${f(m.size)}' font-weight='${if (m.bold) 700 else 400}' " +
                    "font-style='${if (m.italic) "italic" else "normal"}' text-anchor='${mapOf(Align.LEFT to "start", Align.CENTER to "middle", Align.RIGHT to "end")[m.align]}'>${m.text}</text>",
            )
        }
        append("</svg>")
    }
}
