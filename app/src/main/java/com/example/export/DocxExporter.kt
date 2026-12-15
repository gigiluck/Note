package com.example.export

import android.content.Context
import com.example.data.model.ActionItem
import com.example.data.model.Meeting
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DocxExporter {

    fun suggestedFileName(meeting: Meeting): String {
        val safeTitle = meeting.title
            .lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "notulen_rapat" }
        return "$safeTitle.docx"
    }

    fun createShareableDocxFile(
        context: Context,
        meeting: Meeting,
        actionItems: List<ActionItem>,
    ): File {
        val exportsDir = File(context.applicationContext.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportsDir, suggestedFileName(meeting))
        FileOutputStream(file).use { out ->
            writeDocxToOutputStream(meeting, actionItems, out)
        }
        return file
    }

    fun writeDocxToOutputStream(
        meeting: Meeting,
        actionItems: List<ActionItem>,
        outputStream: OutputStream,
    ) {
        ZipOutputStream(outputStream).use { zip ->
            writeEntry(zip, "[Content_Types].xml", contentTypesXml())
            writeEntry(zip, "_rels/.rels", rootRelsXml())
            writeEntry(zip, "word/_rels/document.xml.rels", documentRelsXml())
            writeEntry(zip, "word/styles.xml", stylesXml())
            writeEntry(zip, "word/document.xml", buildDocumentXml(meeting, actionItems))
        }
    }

    fun buildPlainTextSummary(meeting: Meeting, actionItems: List<ActionItem>): String = buildString {
        appendLine(meeting.title)
        appendLine("Tanggal: ${formatMeetingDate(meeting)}")
        appendLine("Durasi: ${formatDuration(meeting.durationSeconds)}")
        if (meeting.topics.isNotEmpty()) {
            appendLine("Topik: ${meeting.topics.joinToString(", ")}")
        }
        appendLine()
        appendLine("=== RINGKASAN RAPAT ===")
        appendLine(meeting.summary.ifBlank { "Belum ada ringkasan." })
        appendLine()
        appendLine("=== DAFTAR TUGAS (${actionItems.size}) ===")
        if (actionItems.isEmpty()) {
            appendLine("- Tidak ada daftar tugas.")
        } else {
            actionItems.forEach { item ->
                val mark = if (item.completed) "[Selesai]" else "[Belum]"
                val assignee = item.assignee.ifBlank { "Umum" }
                val due = if (item.dueDateHint.isNotBlank()) " | Tenggat: ${item.dueDateHint}" else ""
                appendLine("$mark ${item.title} — PJ: $assignee (${item.parsedPriority.labelId})$due")
            }
        }
        if (meeting.transcript.isNotBlank()) {
            appendLine()
            appendLine("=== TRANSKRIP ===")
            appendLine(meeting.transcript)
        }
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun buildDocumentXml(meeting: Meeting, actionItems: List<ActionItem>): String {
        val dateText = formatMeetingDate(meeting)
        val durationText = formatDuration(meeting.durationSeconds)
        val topicsText = if (meeting.topics.isEmpty()) "-" else meeting.topics.joinToString(" • ")

        val body = StringBuilder()

        // Title
        body.append(
            paragraphXml(
                text = "NOTULEN RAPAT",
                fontSizeHalfPt = 20,
                bold = true,
                colorHex = "0F766E",
                spacingAfter = 60,
            )
        )
        body.append(
            paragraphXml(
                text = meeting.title.ifBlank { "Rapat Tanpa Judul" },
                fontSizeHalfPt = 40,
                bold = true,
                colorHex = "0F172A",
                spacingAfter = 180,
            )
        )

        // Metadata line
        body.append(
            paragraphXml(
                text = "Tanggal: $dateText   |   Durasi: $durationText",
                fontSizeHalfPt = 20,
                bold = false,
                colorHex = "475569",
                spacingAfter = 80,
            )
        )
        body.append(
            paragraphXml(
                text = "Topik Utama: $topicsText",
                fontSizeHalfPt = 20,
                bold = false,
                colorHex = "475569",
                spacingAfter = 280,
            )
        )

        // Section 1: Ringkasan Rapat
        body.append(sectionHeadingXml("1. Ringkasan Rapat"))
        val summaryLines = meeting.summary
            .ifBlank { "Belum ada ringkasan rapat." }
            .lines()
            .filter { it.isNotBlank() }
        summaryLines.forEach { line ->
            body.append(
                paragraphXml(
                    text = line.trim(),
                    fontSizeHalfPt = 22,
                    bold = false,
                    colorHex = "1E293B",
                    spacingAfter = 100,
                )
            )
        }

        // Section 2: Daftar Tugas
        body.append(sectionHeadingXml("2. Daftar Tugas (Action Items)"))
        if (actionItems.isEmpty()) {
            body.append(
                paragraphXml(
                    text = "Tidak ada daftar tugas yang tercatat pada rapat ini.",
                    fontSizeHalfPt = 22,
                    bold = false,
                    colorHex = "64748B",
                    spacingAfter = 180,
                )
            )
        } else {
            body.append(buildTasksTableXml(actionItems))
            body.append(paragraphXml("", fontSizeHalfPt = 16, bold = false, colorHex = "1E293B", spacingAfter = 120))
        }

        // Section 3: Transkrip Percakapan
        body.append(sectionHeadingXml("3. Transkrip Percakapan"))
        val transcriptLines = meeting.transcript
            .ifBlank { "Transkrip belum tersedia." }
            .lines()
            .filter { it.isNotBlank() }
        transcriptLines.forEach { line ->
            body.append(
                paragraphXml(
                    text = line.trim(),
                    fontSizeHalfPt = 21,
                    bold = false,
                    colorHex = "334155",
                    spacingAfter = 100,
                )
            )
        }

        // Footer note
        body.append(
            paragraphXml(
                text = "Diekspor otomatis dari Notula AI",
                fontSizeHalfPt = 18,
                bold = false,
                colorHex = "94A3B8",
                spacingBefore = 320,
                spacingAfter = 0,
            )
        )

        return """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                $body
                <w:sectPr>
                  <w:pgSz w:w="11906" w:h="16838"/>
                  <w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
    }

    private fun sectionHeadingXml(title: String): String =
        paragraphXml(
            text = title,
            fontSizeHalfPt = 28,
            bold = true,
            colorHex = "0F766E",
            spacingBefore = 240,
            spacingAfter = 120,
        )

    private fun paragraphXml(
        text: String,
        fontSizeHalfPt: Int,
        bold: Boolean,
        colorHex: String,
        spacingBefore: Int = 0,
        spacingAfter: Int = 120,
    ): String {
        val escaped = xmlEscape(text)
        val boldTag = if (bold) "<w:b/>" else ""
        return """
            <w:p>
              <w:pPr>
                <w:spacing w:before="$spacingBefore" w:after="$spacingAfter" w:line="276" w:lineRule="auto"/>
              </w:pPr>
              <w:r>
                <w:rPr>
                  <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/>
                  $boldTag
                  <w:color w:val="$colorHex"/>
                  <w:sz w:val="$fontSizeHalfPt"/>
                  <w:szCs w:val="$fontSizeHalfPt"/>
                </w:rPr>
                <w:t xml:space="preserve">$escaped</w:t>
              </w:r>
            </w:p>
        """.trimIndent()
    }

    private fun buildTasksTableXml(items: List<ActionItem>): String {
        val headerRow = tableRowXml(
            cells = listOf("Status", "Tugas", "Penanggung Jawab", "Tenggat", "Prioritas"),
            isHeader = true,
            colWidths = listOf(1300, 4000, 1900, 1300, 1138),
        )
        val dataRows = items.joinToString("\n") { item ->
            tableRowXml(
                cells = listOf(
                    if (item.completed) "Selesai" else "Belum",
                    item.title,
                    item.assignee.ifBlank { "-" },
                    item.dueDateHint.ifBlank { "-" },
                    item.parsedPriority.labelId,
                ),
                isHeader = false,
                colWidths = listOf(1300, 4000, 1900, 1300, 1138),
            )
        }
        return """
            <w:tbl>
              <w:tblPr>
                <w:tblW w:w="9638" w:type="dxa"/>
                <w:tblBorders>
                  <w:top w:val="single" w:sz="4" w:space="0" w:color="CBD5E1"/>
                  <w:left w:val="single" w:sz="4" w:space="0" w:color="CBD5E1"/>
                  <w:bottom w:val="single" w:sz="4" w:space="0" w:color="CBD5E1"/>
                  <w:right w:val="single" w:sz="4" w:space="0" w:color="CBD5E1"/>
                  <w:insideH w:val="single" w:sz="4" w:space="0" w:color="E2E8F0"/>
                  <w:insideV w:val="single" w:sz="4" w:space="0" w:color="E2E8F0"/>
                </w:tblBorders>
              </w:tblPr>
              $headerRow
              $dataRows
            </w:tbl>
        """.trimIndent()
    }

    private fun tableRowXml(
        cells: List<String>,
        isHeader: Boolean,
        colWidths: List<Int>,
    ): String {
        val bgHex = if (isHeader) "0F766E" else "FFFFFF"
        val fgHex = if (isHeader) "FFFFFF" else "1E293B"
        val boldTag = if (isHeader) "<w:b/>" else ""
        val cellsXml = cells.mapIndexed { idx, value ->
            val width = colWidths.getOrElse(idx) { 1800 }
            """
            <w:tc>
              <w:tcPr>
                <w:tcW w:w="$width" w:type="dxa"/>
                <w:shd w:val="clear" w:color="auto" w:fill="$bgHex"/>
                <w:tcMar>
                  <w:top w:w="100" w:type="dxa"/>
                  <w:left w:w="120" w:type="dxa"/>
                  <w:bottom w:w="100" w:type="dxa"/>
                  <w:right w:w="120" w:type="dxa"/>
                </w:tcMar>
              </w:tcPr>
              <w:p>
                <w:pPr><w:spacing w:before="0" w:after="0"/></w:pPr>
                <w:r>
                  <w:rPr>
                    <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/>
                    $boldTag
                    <w:color w:val="$fgHex"/>
                    <w:sz w:val="20"/>
                    <w:szCs w:val="20"/>
                  </w:rPr>
                  <w:t xml:space="preserve">${xmlEscape(value)}</w:t>
                </w:r>
              </w:p>
            </w:tc>
            """.trimIndent()
        }.joinToString("\n")
        return "<w:tr>$cellsXml</w:tr>"
    }

    private fun contentTypesXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
          <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
        </Types>
    """.trimIndent()

    private fun rootRelsXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
        </Relationships>
    """.trimIndent()

    private fun documentRelsXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
        </Relationships>
    """.trimIndent()

    private fun stylesXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
            <w:name w:val="Normal"/>
            <w:rPr>
              <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/>
              <w:sz w:val="22"/>
            </w:rPr>
          </w:style>
        </w:styles>
    """.trimIndent()

    private fun xmlEscape(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '\t', '\n', '\r' -> sb.append(ch)
                else -> if (ch.code >= 0x20) sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun formatMeetingDate(meeting: Meeting): String {
        val date = meeting.createdAt?.toDate() ?: Date()
        return SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("id", "ID")).format(date)
    }

    private fun formatDuration(seconds: Long): String {
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hrs > 0) "%d:%02d:%02d".format(hrs, mins, secs) else "%02d:%02d".format(mins, secs)
    }
}
