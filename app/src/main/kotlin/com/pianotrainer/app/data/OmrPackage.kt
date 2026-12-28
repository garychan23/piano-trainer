package com.pianotrainer.app.data

import com.pianotrainer.importer.ImportException
import com.pianotrainer.model.Accent
import com.pianotrainer.model.EditedNote
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Roll
import com.pianotrainer.model.ScoreCorrections
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/** One page image of a converted PDF. Box coordinates in [OmrMeasureBox] are in its pixels. */
data class OmrPage(val image: File, val width: Int, val height: Int)

/** Where a written measure is on its page, and how sure the converter was about it. */
data class OmrMeasureBox(
    val index: Int,
    val number: String,
    /** Page index, or -1 if the converter couldn't place it. */
    val page: Int,
    val x: Int, val y: Int, val w: Int, val h: Int,
    val staffTop: Int, val staffBottom: Int,
    val confidence: Float,
    val reasons: List<String>,
    val notesFound: Int,
    val notesPrinted: Int?,
)

/** The converter's layout.json for a song stored as a folder (score.musicxml + pages/). */
data class OmrLayout(
    val title: String,
    val source: String,
    val pages: List<OmrPage>,
    val measures: List<OmrMeasureBox>,
    val lowThreshold: Float,
) {
    fun isLow(writtenIndex: Int): Boolean =
        measures.getOrNull(writtenIndex)?.let { it.confidence < lowThreshold } ?: false

    companion object {
        fun read(dir: File): OmrLayout = parse(File(dir, LAYOUT).readText(), dir)

        fun parse(json: String, dir: File): OmrLayout {
            val o = JSONObject(json)
            if (o.optString("format") != "pianotrainer-omr") throw ImportException("Not a Piano Trainer score package")
            val pages = o.getJSONArray("pages").objects().map {
                OmrPage(File(dir, it.getString("image")), it.optInt("width"), it.optInt("height"))
            }
            val measures = o.getJSONArray("measures").objects().mapIndexed { i, m ->
                val b = m.optJSONArray("bbox") ?: JSONArray(listOf(0, 0, 0, 0))
                val st = m.optJSONArray("staff") ?: JSONArray(listOf(b.optInt(1), b.optInt(1) + b.optInt(3)))
                OmrMeasureBox(
                    index = m.optInt("index", i),
                    number = m.optString("number", "${i + 1}"),
                    page = m.optInt("page", -1),
                    x = b.optInt(0), y = b.optInt(1), w = b.optInt(2), h = b.optInt(3),
                    staffTop = st.optInt(0), staffBottom = st.optInt(1),
                    confidence = m.optDouble("confidence", 1.0).toFloat(),
                    reasons = m.optJSONArray("reasons")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
                    notesFound = m.optInt("notesFound"),
                    notesPrinted = if (m.isNull("notesPrinted") || !m.has("notesPrinted")) null else m.getInt("notesPrinted"),
                )
            }
            val low = o.optJSONObject("thresholds")?.optDouble("low", 0.75)?.toFloat() ?: 0.75f
            return OmrLayout(o.optString("title"), o.optString("source"), pages, measures, low)
        }

        const val LAYOUT = "layout.json"
        const val SCORE = "score.musicxml"
        const val CORRECTIONS = "corrections.json"

        /** True when [bytes] is a zip with layout.json at its root. */
        fun isPackage(bytes: ByteArray): Boolean = zipEntryNames(bytes).contains(LAYOUT)

        /** Names of the score packages inside a library pack (a zip of .pianoscore.zip files). */
        fun packEntries(bytes: ByteArray): List<String> =
            zipEntryNames(bytes).filter { it.endsWith(".pianoscore.zip") }

        fun zipEntryNames(bytes: ByteArray): List<String> {
            if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return emptyList()
            val names = mutableListOf<String>()
            runCatching {
                ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                    while (true) { val e = z.nextEntry ?: break; names += e.name }
                }
            }
            return names
        }

        /** Every file of a zip, by name. */
        fun unzip(bytes: ByteArray): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory) out[e.name] = z.readBytes()
                }
            }
            return out
        }

        /**
         * Writes a package into [dir]. Only the files a package should have are accepted
         * (layout.json, score.musicxml, pages/page-N.png), so a crafted zip can't write elsewhere.
         */
        fun extractTo(bytes: ByteArray, dir: File) {
            val files = unzip(bytes)
            if (LAYOUT !in files || SCORE !in files) throw ImportException("The score package is incomplete")
            dir.mkdirs()
            File(dir, "pages").mkdirs()
            for ((name, data) in files) {
                val ok = name == LAYOUT || name == SCORE || Regex("pages/page-\\d+\\.png").matches(name)
                if (!ok) continue
                File(dir, name).writeBytes(data)
            }
        }
    }
}

private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

/** Reads and writes corrections.json next to a converted score. */
object CorrectionsJson {
    fun read(dir: File): ScoreCorrections {
        val f = File(dir, OmrLayout.CORRECTIONS)
        if (!f.exists()) return ScoreCorrections()
        return runCatching { parse(f.readText()) }.getOrDefault(ScoreCorrections())
    }

    fun write(dir: File, c: ScoreCorrections) {
        val tmp = File(dir, OmrLayout.CORRECTIONS + ".tmp")
        tmp.writeText(toJson(c))
        if (!tmp.renameTo(File(dir, OmrLayout.CORRECTIONS))) {
            File(dir, OmrLayout.CORRECTIONS).writeText(tmp.readText()); tmp.delete()
        }
    }

    fun toJson(c: ScoreCorrections): String {
        val o = JSONObject()
        o.put("version", 1)
        c.startBpm?.let { o.put("startBpm", it) }
        o.put("reviewed", JSONArray(c.reviewed.sorted()))
        val ms = JSONObject()
        for ((idx, notes) in c.measures.toSortedMap()) {
            ms.put(idx.toString(), JSONArray(notes.map { n ->
                JSONObject().put("p", n.pitch).put("o", n.offsetBeats).put("d", n.durationBeats)
                    .put("h", if (n.hand == Hand.LEFT) "L" else "R").put("v", n.velocity)
                    .apply {
                        n.accent?.let { put("a", it.name) }
                        n.roll?.let { put("r", (if (it.down) "down" else "up") + if (it.acrossHands) "2" else "") }
                    }
            }))
        }
        o.put("measures", ms)
        return o.toString(1)
    }

    fun parse(json: String): ScoreCorrections {
        val o = JSONObject(json)
        val reviewed = o.optJSONArray("reviewed")?.let { a -> List(a.length()) { a.getInt(it) }.toSet() } ?: emptySet()
        val measures = mutableMapOf<Int, List<EditedNote>>()
        o.optJSONObject("measures")?.let { ms ->
            for (key in ms.keys()) {
                val a = ms.getJSONArray(key)
                measures[key.toInt()] = List(a.length()) { i ->
                    val n = a.getJSONObject(i)
                    EditedNote(n.getInt("p"), n.getDouble("o"), n.getDouble("d"),
                        if (n.optString("h") == "L") Hand.LEFT else Hand.RIGHT, n.optInt("v", 80),
                        accent = Accent.entries.firstOrNull { it.name == n.optString("a") },
                        roll = n.optString("r").ifEmpty { null }?.let { Roll(down = it.startsWith("down"), acrossHands = it.endsWith("2")) })
                }
            }
        }
        val bpm = if (o.has("startBpm")) o.getDouble("startBpm") else null
        return ScoreCorrections(measures, bpm, reviewed)
    }
}
