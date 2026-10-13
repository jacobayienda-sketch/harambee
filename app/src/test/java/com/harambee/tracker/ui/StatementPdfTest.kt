package com.harambee.tracker.ui

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harambee.tracker.core.StatementParser
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** A password-protected statement PDF is opened, its text extracted and parsed, as the app does. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class StatementPdfTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun statementPdf(password: String): File {
        PDFBoxResourceLoader.init(context)
        val file = File(context.cacheDir, "statement.pdf")
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { s ->
                s.beginText()
                s.setFont(PDType1Font.HELVETICA, 9f)
                s.setLeading(14f)
                s.newLineAtOffset(30f, 740f)
                listOf(
                    "M-PESA STATEMENT",
                    "Receipt No Completion Time Details Transaction Status Paid In Withdrawn Balance",
                    "UJ1C68SPRQ 2026-10-01 15:33:12 Funds received from - 0723***873 SANDRA SIRMA Completed 1,000.00 6,103.82",
                    "UJ1C68SPRS 2026-10-01 16:00:00 Customer Transfer of Funds Charge Completed -87.00 6,016.82",
                ).forEach { s.showText(it); s.newLine() }
                s.endText()
            }
            doc.protect(StandardProtectionPolicy("owner-secret", password, AccessPermission()).apply { encryptionKeyLength = 128 })
            doc.save(file)
        }
        return file
    }

    @Test
    fun opensProtectedStatement() = runBlocking {
        val uri = Uri.fromFile(statementPdf("12345678"))
        val wrong = runCatching { StatementPdf.text(context, uri, "") }.exceptionOrNull()
        assertTrue("asks for the password", wrong is StatementPdf.NeedsPassword)
        val rows = StatementParser.parse(StatementPdf.text(context, uri, "12345678"))
        assertEquals(listOf("UJ1C68SPRQ", "UJ1C68SPRS"), rows.map { it.code })
        assertEquals(100_000L, rows[0].amountCents)
        assertTrue(rows[1].isCharge)
    }
}
