package org.stuvvion.einvoicing.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SpreadsheetTest {
    @Test
    fun `la plantilla escrita se vuelve a leer conservando ceros y celdas vacias`() {
        val rows = listOf(listOf("codigo", "nombre"), listOf("", "Café <premium> & \"té\""), listOf("0912345678", "x"))
        assertEquals(rows, Spreadsheet.read(Spreadsheet.write(rows)))
    }

    @Test
    fun `lee textos compartidos, numeros y celdas salteadas como los guarda Excel`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, body: String) { zip.putNextEntry(ZipEntry(name)); zip.write(body.toByteArray()); zip.closeEntry() }
            put("xl/sharedStrings.xml", "<sst><si><t>nombre</t></si><si><r><t>Con</t></r><r><t>sultoría</t></r></si></sst>")
            put("xl/worksheets/sheet1.xml", "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c></row>" +
                "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>1</v></c><c r=\"C2\"><v>1.0500000000000000E1</v></c></row></sheetData></worksheet>")
        }
        assertEquals(listOf(listOf("nombre"), listOf("Consultoría", "", "10.5")), Spreadsheet.read(out.toByteArray()))
    }

    @Test
    fun `CSV con punto y coma en latin1 y un ZIP que no es Excel`() {
        assertEquals(listOf(listOf("nombre", "precio"), listOf("Café", "2,50")), Spreadsheet.read("nombre;precio\nCafé;2,50\n".toByteArray(Charsets.ISO_8859_1)))
        assertThrows(ValidationException::class.java) { Spreadsheet.read("PKxx".toByteArray()) }
    }
}
