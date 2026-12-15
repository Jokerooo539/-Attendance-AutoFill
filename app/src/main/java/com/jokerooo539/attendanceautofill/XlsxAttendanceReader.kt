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

    private fun resolveSheet(entries: Map<String, ByteArray>, wanted: String): String {
        val wb = entries["xl/workbook.xml"] ?: error("Invalid XLSX: workbook.xml missing")
        val rel = entries["xl/_rels/workbook.xml.rels"] ?: error("Invalid XLSX relationships")
        val rp = parser(rel); val rels = mutableMapOf<String, String>(); var ev = rp.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && rp.name == "Relationship") {
                rels[rp.getAttributeValue(null, "Id")] = rp.getAttributeValue(null, "Target")
            }
            ev = rp.next()
        }
        val p = parser(wb); var found: String? = null; ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && p.name == "sheet" &&
                p.getAttributeValue(null, "name").equals(wanted, ignoreCase = true)) {
                val id = p.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                val target = rels[id] ?: error("Sheet relationship missing")
                found = if (target.startsWith("/")) target.removePrefix("/") else "xl/$target"
                found = found.replace("xl/worksheets/../", "xl/")
                break
            }
            ev = p.next()
        }
        return found ?: error("Sheet '$wanted' not found")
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
