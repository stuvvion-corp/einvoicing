package org.stuvvion.einvoicing.shared

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

/**
 * Lo mínimo de Excel (.xlsx) y CSV para las cargas masivas: lee la primera hoja como texto y escribe plantillas.
 * Sin dependencias: un .xlsx es un ZIP con XML. No calcula fórmulas (usa el valor guardado) ni interpreta formatos de fecha.
 */
object Spreadsheet {
    const val MAX_FILE_BYTES = 2_000_000
    const val MAX_ROWS = 2000
    private const val MAX_ENTRY_BYTES = 15_000_000
    const val XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    /** Filas no vacías, incluida la cabecera; como máximo [MAX_ROWS] + 2, para que quien llama note el exceso. */
    fun read(bytes: ByteArray): List<List<String>> {
        val rows = if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) readXlsx(bytes) else readCsv(bytes)
        return rows.filter { row -> row.any { it.isNotBlank() } }.take(MAX_ROWS + 2)
    }

    private fun readCsv(bytes: ByteArray): List<List<String>> {
        val utf8 = bytes.toString(Charsets.UTF_8)
        // Excel en Windows guarda CSV en latin1: si UTF-8 produce caracteres de reemplazo, se relee.
        val text = if ('\uFFFD' in utf8) bytes.toString(Charsets.ISO_8859_1) else utf8.removePrefix("\uFEFF")
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(MAX_ROWS + 2).toList()
        // El separador lo define la cabecera: en los datos, "2,50" no debe contar como separador.
        val separator = lines.firstOrNull()?.let(CsvLine::separator) ?: ','
        return lines.map { CsvLine.parse(it, separator) }
    }

    private fun readXlsx(bytes: ByteArray): List<List<String>> {
        val parts = mutableMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                generateSequence { zip.nextEntry }.forEach { e ->
                    if (e.name != "xl/sharedStrings.xml" && !e.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml"))) return@forEach
                    val data = zip.readNBytes(MAX_ENTRY_BYTES + 1)
                    if (data.size > MAX_ENTRY_BYTES) throw ValidationException(listOf("el archivo es demasiado grande"))
                    parts[e.name] = data
                }
            }
            val sheet = parts.keys.filter { it.startsWith("xl/worksheets/") }.minByOrNull { it.filter(Char::isDigit).toInt() }
                ?: throw ValidationException(listOf("el archivo no es un Excel válido"))
            val strings = parts["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
            return sheetRows(parts.getValue(sheet), strings)
        } catch (e: ValidationException) {
            throw e
        } catch (e: Exception) {
            throw ValidationException(listOf("el archivo no es un Excel válido"))
        }
    }

    private fun <T> xml(data: ByteArray, block: (XMLStreamReader) -> T): T {
        val factory = XMLInputFactory.newFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        }
        val reader = factory.createXMLStreamReader(ByteArrayInputStream(data))
        return try { block(reader) } finally { reader.close() }
    }

    private fun sharedStrings(data: ByteArray): List<String> = xml(data) { r ->
        val out = mutableListOf<String>(); val current = StringBuilder(); var phonetic = false
        while (r.hasNext()) {
            when (r.next()) {
                XMLStreamConstants.START_ELEMENT -> when (r.localName) {
                    "si" -> current.clear()
                    "rPh" -> phonetic = true
                    "t" -> r.elementText.let { if (!phonetic) current.append(it) }
                }
                XMLStreamConstants.END_ELEMENT -> when (r.localName) {
                    "si" -> out += current.toString()
                    "rPh" -> phonetic = false
                }
            }
        }
        out
    }

    private fun sheetRows(data: ByteArray, strings: List<String>): List<List<String>> = xml(data) { r ->
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>(); var column = 0; var type = ""; val value = StringBuilder()
        while (r.hasNext() && rows.size < MAX_ROWS + 2) {
            when (r.next()) {
                XMLStreamConstants.START_ELEMENT -> when (r.localName) {
                    "row" -> { row = mutableListOf(); column = 0 }
                    "c" -> {
                        type = r.getAttributeValue(null, "t").orEmpty()
                        r.getAttributeValue(null, "r")?.let { ref -> column = columnIndex(ref) }
                        value.clear()
                    }
                    "v", "t" -> value.append(r.elementText)
                }
                XMLStreamConstants.END_ELEMENT -> when (r.localName) {
                    "c" -> {
                        if (value.isNotEmpty() && column < 50) {
                            while (row.size <= column) row.add("")
                            row[column] = when (type) {
                                "s" -> strings.getOrNull(value.toString().toInt()).orEmpty()
                                "", "n" -> value.toString().toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: value.toString()
                                else -> value.toString()
                            }
                        }
                        column++
                    }
                    "row" -> if (row.any { it.isNotBlank() }) rows += row
                }
            }
        }
        rows
    }

    private fun columnIndex(ref: String): Int = ref.takeWhile { it.isLetter() }.fold(0) { n, c -> n * 26 + (c.uppercaseChar() - 'A' + 1) } - 1

    /** Libro de una hoja con todas las columnas en formato texto, para que Excel no borre ceros a la izquierda (cédulas, RUC, códigos). */
    fun write(rows: List<List<String>>): ByteArray {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val pkg = "http://schemas.openxmlformats.org/package/2006/relationships"
        val ct = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        val columns = rows.maxOf { it.size }
        val data = rows.mapIndexed { y, row ->
            "<row r=\"${y + 1}\">" + row.mapIndexed { x, v ->
                "<c r=\"${'A' + x}${y + 1}\" s=\"1\" t=\"inlineStr\"><is><t>${esc(v)}</t></is></c>"
            }.joinToString("") + "</row>"
        }.joinToString("")
        val files = mapOf(
            "[Content_Types].xml" to "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"$ct.sheet.main+xml\"/>" +
                "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"$ct.worksheet+xml\"/>" +
                "<Override PartName=\"/xl/styles.xml\" ContentType=\"$ct.styles+xml\"/></Types>",
            "_rels/.rels" to "<Relationships xmlns=\"$pkg\"><Relationship Id=\"rId1\" Type=\"$rel/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
            "xl/workbook.xml" to "<workbook xmlns=\"$main\" xmlns:r=\"$rel\"><sheets><sheet name=\"Datos\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to "<Relationships xmlns=\"$pkg\"><Relationship Id=\"rId1\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"$rel/styles\" Target=\"styles.xml\"/></Relationships>",
            "xl/styles.xml" to "<styleSheet xmlns=\"$main\"><fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
                "<fills count=\"1\"><fill/></fills><borders count=\"1\"><border/></borders><cellStyleXfs count=\"1\"><xf/></cellStyleXfs>" +
                "<cellXfs count=\"2\"><xf/><xf numFmtId=\"49\" applyNumberFormat=\"1\"/></cellXfs></styleSheet>",
            "xl/worksheets/sheet1.xml" to "<worksheet xmlns=\"$main\"><cols><col min=\"1\" max=\"$columns\" width=\"22\" style=\"1\" customWidth=\"1\"/></cols>" +
                "<sheetData>$data</sheetData></worksheet>",
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, body) -> zip.putNextEntry(ZipEntry(name)); zip.write(body.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
        }
        return out.toByteArray()
    }
}

/** Parser CSV mínimo con comillas dobles y separador coma o punto y coma. */
internal object CsvLine {
    fun separator(line: String): Char = if (line.count { it == ';' } > line.count { it == ',' }) ';' else ','

    fun parse(line: String, sep: Char = separator(line)): List<String> {
        val out = mutableListOf<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && line.getOrNull(i + 1) == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == sep && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}
