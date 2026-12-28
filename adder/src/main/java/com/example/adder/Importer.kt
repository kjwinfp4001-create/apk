package com.example.adder

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** 파일 → 줄 목록. 한 줄 = [단어, 뜻, 발음, 예문1, 해석1, …] */
object Importer {
    class Bad(msg: String) : Exception(msg)

    /** pdf 글자 뽑기는 앱(안드로이드)에서 넣어 줘요 */
    var pdfText: ((ByteArray) -> String)? = null

    fun read(name: String, bytes: ByteArray): List<List<String>> {
        val ext = name.substringAfterLast('.', "").lowercase()
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val isPdf = bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF"
        val rows = when {
            isPdf || ext == "pdf" -> {
                val t = try { pdfText?.invoke(bytes) ?: "" } catch (e: Exception) { throw Bad("PDF를 읽지 못했어요") }
                if (t.isBlank()) throw Bad("PDF에서 글자를 찾지 못했어요. 사진으로 찍은 PDF는 읽을 수 없어요")
                textRows(t)
            }
            isZip || ext == "xlsx" -> xlsx(bytes)
            ext == "xls" -> throw Bad("옛날 엑셀(.xls)은 읽을 수 없어요. 엑셀에서 .xlsx로 저장해 주세요")
            ext == "csv" -> csv(decode(bytes))
            else -> textRows(decode(bytes))
        }
        return rows.map { r -> r.map { it.trim() } }.filter { r -> r.any { it.isNotEmpty() } }
    }

    /** UTF-8이 아니면 한국어 엑셀이 쓰는 CP949로 읽어요 */
    fun decode(b: ByteArray): String {
        val start = if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) 3 else 0
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b, start, b.size - start)).toString()
        } catch (e: Exception) {
            String(b, charset("MS949"))
        }
    }

    /** 칸 나누기: 탭 → | → 쉼표. 없으면 "apple 사과"처럼 영어 다음 한글로 나눠요 */
    fun splitLine(l: String): List<String> {
        val sep = when { '\t' in l -> "\t"; '|' in l -> "|"; ',' in l -> ","; else -> null }
        if (sep != null) return l.split(sep).map { it.trim() }
        val m = Regex("^([A-Za-z][A-Za-z'\\- .]*?)\\s+([^A-Za-z].*)$").find(l.trim())
        return if (m != null) listOf(m.groupValues[1].trim(), m.groupValues[2].trim()) else listOf(l.trim())
    }

    fun textRows(t: String): List<List<String>> =
        t.replace("\r", "").split("\n").filter { it.isNotBlank() }.map { splitLine(it) }

    /** csv: 쉼표로 나눈 칸, 따옴표("") 안의 쉼표는 그대로 */
    fun csv(t: String): List<List<String>> {
        val lines = t.replace("\r", "").split("\n").filter { it.isNotBlank() }
        if (lines.any { '\t' in it || '|' in it } && lines.none { ',' in it }) return textRows(t)
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var q = false
        var i = 0
        val s = t.replace("\r", "")
        while (i < s.length) {
            val ch = s[i]
            if (q) {
                if (ch == '"') { if (i + 1 < s.length && s[i + 1] == '"') { cell.append('"'); i++ } else q = false }
                else cell.append(ch)
            } else when (ch) {
                '"' -> q = true
                ',' -> { row.add(cell.toString()); cell.clear() }
                '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = mutableListOf() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }

    /** xlsx: 첫 번째 시트만 읽어요 */
    fun xlsx(bytes: ByteArray): List<List<String>> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val n = e.name
                if (n == "xl/sharedStrings.xml" || n == "xl/workbook.xml" || n == "xl/_rels/workbook.xml.rels" || n.startsWith("xl/worksheets/sheet"))
                    files[n] = z.readBytes()
            }
        }
        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        fun doc(n: String) = files[n]?.let { dbf.newDocumentBuilder().parse(ByteArrayInputStream(it)) }
        fun texts(el: Element): String {
            val ts = el.getElementsByTagName("t")
            return (0 until ts.length).joinToString("") { ts.item(it).textContent ?: "" }
        }
        val shared = mutableListOf<String>()
        doc("xl/sharedStrings.xml")?.let { d ->
            val si = d.getElementsByTagName("si")
            for (k in 0 until si.length) shared.add(texts(si.item(k) as Element))
        }
        // 첫 시트 찾기
        var sheetPath: String? = null
        try {
            val wb = doc("xl/workbook.xml")
            val rels = doc("xl/_rels/workbook.xml.rels")
            val first = wb?.getElementsByTagName("sheet")?.item(0) as Element?
            val rid = first?.getAttribute("r:id")
            if (rels != null && !rid.isNullOrEmpty()) {
                val rs = rels.getElementsByTagName("Relationship")
                for (k in 0 until rs.length) {
                    val r = rs.item(k) as Element
                    if (r.getAttribute("Id") == rid) {
                        val t = r.getAttribute("Target").removePrefix("/xl/").removePrefix("/")
                        sheetPath = if (t.startsWith("xl/")) t else "xl/$t"
                    }
                }
            }
        } catch (_: Exception) { }
        if (sheetPath == null || files[sheetPath] == null)
            sheetPath = files.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .minByOrNull { it.filter(Char::isDigit).toIntOrNull() ?: 999 }
        val sheet = sheetPath?.let { doc(it) } ?: throw Bad("엑셀 파일을 읽지 못했어요")
        val rows = mutableListOf<List<String>>()
        val rs = sheet.getElementsByTagName("row")
        for (k in 0 until rs.length) {
            val r = rs.item(k) as Element
            val cells = r.getElementsByTagName("c")
            val line = mutableListOf<String>()
            for (m in 0 until cells.length) {
                val c = cells.item(m) as Element
                val ref = c.getAttribute("r")
                var col = 0
                for (ch in ref) if (ch.isLetter()) col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
                col = if (col == 0) line.size else col - 1
                val t = c.getAttribute("t")
                val v = c.getElementsByTagName("v").item(0)?.textContent ?: ""
                val value = when (t) {
                    "s" -> shared.getOrNull(v.trim().toIntOrNull() ?: -1) ?: ""
                    "inlineStr" -> texts(c)
                    else -> v.removeSuffix(".0")
                }
                while (line.size <= col) line.add("")
                line[col] = value
            }
            rows.add(line)
        }
        return rows
    }
}
