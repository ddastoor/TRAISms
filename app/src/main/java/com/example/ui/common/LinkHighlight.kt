package com.example.ui.common

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.example.domain.security.LinkDomainInspector

/**
 * Message text with the real website of every link in bold: in "https://sbi.co.in.verify-kyc.top/login" only
 * "verify-kyc.top" is bold. Scam links hide their destination at the front; the registrable domain at the end is
 * where they really go.
 */
fun highlightLinkDomains(text: String): AnnotatedString {
    val links = LinkDomainInspector.findLinks(text)
    if (links.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        links.forEach { link ->
            val start = link.domainRange.first.coerceIn(0, text.length)
            val end = (link.domainRange.last + 1).coerceIn(start, text.length)
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
        }
    }
}

/** "verify-kyc.top" for a flagged link chip, falling back to the URL itself. */
fun linkDestinationLabel(url: String): String =
    LinkDomainInspector.findLinks(url).firstOrNull()?.registrableDomain ?: url
