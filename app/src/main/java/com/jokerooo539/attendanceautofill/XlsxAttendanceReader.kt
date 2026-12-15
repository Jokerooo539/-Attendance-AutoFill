package com.jokerooo539.attendanceautofill

import android.content.ContentResolver
import android.net.Uri
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.zip.ZipInputStream

/** Local, review-only XLSX reader for a standard Excel workbook. */
class XlsxAttendanceReader(private val resolver: ContentResolver) {
    fun read(uri: Uri, preferredSheet: String): List<AttendanceRow> {
        val entries = linkedMapOf<String, ByteArray>()
        resolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Unable to open workbook" }
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory) entries[e.name] = zip.readBytes()
                }
            }
        }
        val shared = parseSharedStrings(entries["xl/sharedStrings.xml"])
        val sheetPath = resolveSheet(entries, preferredSheet)
        val cells = parseSheet(requireNotNull(entries[sheetPath]) { "Worksheet not found: $preferredSheet" }, shared)
        return convertGrid(cells)
    }

    private fun parser(bytes: ByteArray): XmlPullParser =
        XmlPullParserFactory.newInstance().newPullParser().apply { setInput(bytes.inputStream(), "UTF-8") }

    private fun parseSharedStrings(bytes: ByteArray?): List<String> {
        if (bytes == null) return emptyList()
        val p = parser(bytes); val out = mutableListOf<String>(); var inSi = false; val current = StringBuilder()
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (p.name == "si") { inSi = true; current.clear() } else if (inSi && p.name == "t") current.append(p.nextText())
                XmlPullParser.END_TAG -> if (p.name == "si") { out += current.toString(); inSi = false }
            }
            event = p.next()
        }
        return out
    }

    private fun attributeByLocalName(p: XmlPullParser, localName: String): String? {
        for (i in 0 until p.attributeCount) {
            val name = p.getAttributeName(i)
            if (name.substringAfter(':').equals(localName, ignoreCase = true)) {
                return p.getAttributeValue(i)
            }
        }
        return null
    }

    private fun normalizeWorksheetTarget(target: String): String {
        val raw = target.replace('\\\\', '/')
        val combined = if (raw.startsWith("/")) raw.removePrefix("/") else "xl/$raw"
        val parts = mutableListOf<String>()
        combined.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += part
            }
        }
        return parts.joinToString("/")
    }

    private fun resolveSheet(entries: Map<String, ByteArray>, wanted: String): String {
        val workbookBytes = entries.entries.firstOrNull { it.key.equals("xl/workbook.xml", true) }?.value
            ?: error("Invalid XLSX: workbook.xml missing")
        val relBytes = entries.entries.firstOrNull { it.key.equals("xl/_rels/workbook.xml.rels", true) }?.value
            ?: error("Invalid XLSX: workbook relationships file missing")

        val relationships = mutableMapOf<String, String>()
        val relParser = parser(relBytes)
        var event = relParser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG &&
                relParser.name.substringAfter(':').equals("Relationship", true)) {
                val id = attributeByLocalName(relParser, "Id")
                val target = attributeByLocalName(relParser, "Target")
                if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                    relationships[id] = normalizeWorksheetTarget(target)
                }
            }
            event = relParser.next()
        }

        val workbookParser = parser(workbookBytes)
        var sheetPath: String? = null
        event = workbookParser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG &&
                workbookParser.name.substringAfter(':').equals("sheet", true)) {
                val sheetName = attributeByLocalName(workbookParser, "name")
                if (sheetName.equals(wanted, ignoreCase = true)) {
                    val relationshipId = attributeByLocalName(workbookParser, "id")
                        ?: error("Sheet '$wanted' has no relationship id in workbook.xml")
                    sheetPath = relationships[relationshipId]
                        ?: error("Sheet relationship '$relationshipId' is missing from workbook.xml.rels")
                    break
                }
            }
            event = workbookParser.next()
        }

        val resolved = sheetPath ?: error("Sheet '$wanted' not found. Check the worksheet tab name.")
        if (entries.keys.none { it.equals(resolved, ignoreCase = true) }) {
            error("Worksheet file '$resolved' is missing from the XLSX archive")
        }
        return entries.keys.first { it.equals(resolved, ignoreCase = true) }
    }

    private fun parseSheet(bytes: ByteArray, shared: List<String>): Map<Int, Map<Int, String>> {
        val p = parser(bytes); val grid = mutableMapOf<Int, MutableMap<Int, String>>()
        var row = -1; var col = -1; var type = ""; var value = ""; var inValue = false; var event = p.eventType
        fun colIndex(ref: String): Int {
            val letters = ref.takeWhile { it.isLetter() }.uppercase()
            var n = 0; letters.forEach { n = n * 26 + (it - 'A' + 1) }; return n - 1
        }
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> row = (p.getAttributeValue(null, "r")?.toIntOrNull() ?: 1) - 1
                    "c" -> { col = colIndex(p.getAttributeValue(null, "r") ?: "A1"); type = p.getAttributeValue(null, "t") ?: ""; value = "" }
                    "v" -> inValue = true
                    "t" -> if (type == "inlineStr") value += p.nextText()
                }
                XmlPullParser.TEXT -> if (inValue) value += p.text
                XmlPullParser.END_TAG -> when (p.name) {
                    "v" -> inValue = false
                    "c" -> {
                        val resolved = if (type == "s") shared.getOrNull(value.toIntOrNull() ?: -1).orEmpty() else value
                        if (row >= 0 && col >= 0) grid.getOrPut(row) { mutableMapOf() }[col] = resolved
                    }
                }
            }
            event = p.next()
        }
        return grid
    }

    private fun convertGrid(grid: Map<Int, Map<Int, String>>): List<AttendanceRow> {
        val result = mutableListOf<AttendanceRow>(); var block = "Unknown"
        grid.toSortedMap().forEach { (_, cells) ->
            val first = cells[0]?.trim().orEmpty()
            if (first.contains("Block", true)) { block = first.replace(Regex("[^A-Za-z ]"), "").trim(); return@forEach }
            if (first.equals("Name", true) || first.isBlank()) return@forEach
            for (c in 1..31) {
                val raw = cells[c]?.trim().orEmpty()
                if (raw.isBlank()) continue
                val date = "%02d".format(c)
                val status = when {
                    Regex("\\bPP\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw) -> "2P"
                    Regex("\\bP1\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw) -> "1½P"
                    Regex("HALF|1/2", RegexOption.IGNORE_CASE).containsMatchIn(raw) -> "½"
                    Regex("\\bA\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw) -> "A"
                    Regex("\\bP\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw) -> "P"
                    else -> "REVIEW"
                }
                val amountText = raw.replace(Regex("P1|PP|HALF|1/2|P|A", RegexOption.IGNORE_CASE), " ")
                val amount = Regex("\\d+").findAll(amountText).mapNotNull { it.value.toIntOrNull() }.sum()
                val warn = if (status == "REVIEW") "Unrecognized attendance code" else null
                result += AttendanceRow(first, block, date, status,
                    when(status) { "2P" -> 2.0; "1½P" -> 1.5; "½" -> 0.5; "P" -> 1.0; else -> 0.0 },
                    amount, warn)
            }
        }
        return result
    }
}
