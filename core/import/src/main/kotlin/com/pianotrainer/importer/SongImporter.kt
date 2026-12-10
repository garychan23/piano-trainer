package com.pianotrainer.importer

import com.pianotrainer.model.Song
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class ImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class SourceFormat { MUSICXML, MXL, MIDI }

/** Entry point for importing a file: detects the format from its bytes and parses it. */
object SongImporter {

    fun detect(fileName: String, bytes: ByteArray): SourceFormat {
        if (bytes.size >= 4 && bytes[0] == 'M'.code.toByte() && bytes[1] == 'T'.code.toByte() &&
            bytes[2] == 'h'.code.toByte() && bytes[3] == 'd'.code.toByte()) return SourceFormat.MIDI
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) return SourceFormat.MXL
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".mid") || lower.endsWith(".midi") -> SourceFormat.MIDI
            lower.endsWith(".mxl") -> SourceFormat.MXL
            else -> SourceFormat.MUSICXML
        }
    }

    fun import(fileName: String, bytes: ByteArray): Song {
        val title = fileName.substringAfterLast('/').substringBeforeLast('.')
            .replace('_', ' ').trim().ifBlank { "Untitled" }
        return try {
            when (detect(fileName, bytes)) {
                SourceFormat.MIDI -> MidiFileParser().parse(bytes, title)
                SourceFormat.MXL -> MusicXmlParser().parse(ByteArrayInputStream(extractMxl(bytes)), title)
                SourceFormat.MUSICXML -> MusicXmlParser().parse(ByteArrayInputStream(bytes), title)
            }
        } catch (e: ImportException) {
            throw e
        } catch (e: Exception) {
            throw ImportException("Couldn't read $fileName: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    /** Compressed MusicXML (.mxl): read META-INF/container.xml to find the root score. */
    fun extractMxl(bytes: ByteArray): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) entries[e.name] = zip.readBytes()
            }
        }
        val container = entries["META-INF/container.xml"]
        val rootPath = container?.let {
            val doc = MusicXmlParser.newDocumentBuilderFactory().newDocumentBuilder().parse(ByteArrayInputStream(it))
            val nodes = doc.getElementsByTagName("rootfile")
            (0 until nodes.length).map { i -> (nodes.item(i) as org.w3c.dom.Element).getAttribute("full-path") }
                .firstOrNull { p -> p.isNotBlank() }
        }
        return rootPath?.let { entries[it] }
            ?: entries.entries.firstOrNull { (k, _) -> !k.startsWith("META-INF") && (k.endsWith(".xml") || k.endsWith(".musicxml")) }?.value
            ?: throw ImportException("No score found inside the .mxl file")
    }
}
