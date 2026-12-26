package io.github.hoons1994.shuttersoundzero.diagnostics

import io.github.hoons1994.shuttersoundzero.R
import org.junit.Assert.*
import org.junit.Test

class DiagnosticEmailTest {
    private val reminder get() = defaultDiagnosticText(R.string.diag_attach_txt)

    @Test fun bodyContainsOnlyTheUnmodifiedDescriptionAndAttachmentReminder() {
        val description = "  한글 설명\n둘째 줄 & + ? # % = 😀  "
        assertEquals("$description\n\n$reminder", DiagnosticEmail.body(description, ::defaultDiagnosticText))
    }

    @Test fun blankDescriptionAndMaximumLengthsAreExplicit() {
        assertEquals(reminder, DiagnosticEmail.body("", ::defaultDiagnosticText))
        val maximum = "나".repeat(DiagnosticEmail.MAX_DESCRIPTION_CHARS)
        assertEquals("$maximum\n\n$reminder", DiagnosticEmail.body(maximum, ::defaultDiagnosticText))
        assertEquals("  \n\n$reminder", DiagnosticEmail.body("  ", ::defaultDiagnosticText))
        assertThrows(IllegalArgumentException::class.java) {
            DiagnosticReportBuilder.Report("제목", "x".repeat(DiagnosticReportBuilder.MAX_DIAGNOSTIC_CHARS + 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DiagnosticEmail.body("x".repeat(DiagnosticEmail.MAX_DESCRIPTION_CHARS + 1), ::defaultDiagnosticText)
        }
    }
}
