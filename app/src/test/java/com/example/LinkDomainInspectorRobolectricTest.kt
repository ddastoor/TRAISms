package com.example

import com.example.data.db.SmsCategory
import com.example.domain.security.LinkDomainInspector
import com.example.domain.security.ScamShieldDetector
import com.example.ui.common.highlightLinkDomains
import com.example.ui.common.linkDestinationLabel
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real link destinations, brand-impersonation warnings, and the bold domain in message bubbles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkDomainInspectorRobolectricTest {

    @Test
    fun registrableDomainIgnoresWhatScamsPutInFront() {
        assertEquals("verify-kyc.top", LinkDomainInspector.registrableDomain("sbi.co.in.verify-kyc.top"))
        assertEquals("hdfcbank.com", LinkDomainInspector.registrableDomain("netbanking.hdfcbank.com"))
        assertEquals("sbi.co.in", LinkDomainInspector.registrableDomain("retail.onlinesbi.sbi.co.in"))
        assertEquals("sbi.bank.in", LinkDomainInspector.registrableDomain("www.sbi.bank.in"))
        assertEquals("incometax.gov.in", LinkDomainInspector.registrableDomain("eportal.incometax.gov.in"))
    }

    @Test
    fun findsSchemeAndBareLinksButNotAbbreviationsOrEmails() {
        val text = "KYC due. Update at sbi.co.in.verify-kyc.top/login or https://bit.ly/3xYz. " +
            "Sr.No. 12, e.g. Rs.500. Mail care@hdfcbank.com"
        val links = LinkDomainInspector.findLinks(text)
        assertEquals(listOf("verify-kyc.top", "bit.ly"), links.map { it.registrableDomain })
        assertEquals("https://sbi.co.in.verify-kyc.top/login", links.first().url)
        assertEquals("verify-kyc.top", text.substring(links.first().domainRange.first, links.first().domainRange.last + 1))
    }

    @Test
    fun brandMismatchIsFlaggedOfficialGovAndBankDomainsAreNot() {
        val kyc = "Dear SBI customer, your YONO account is blocked. Update KYC at sbi.co.in.verify-kyc.top"
        assertEquals("SBI", LinkDomainInspector.impersonatedBrand(kyc, "verify-kyc.top"))
        assertNull(LinkDomainInspector.impersonatedBrand(kyc, "sbi.co.in"))
        assertNull(LinkDomainInspector.impersonatedBrand(kyc, "onlinesbi.sbi"))
        assertNull(LinkDomainInspector.impersonatedBrand(kyc, "sbi.bank.in"))
        assertNull(LinkDomainInspector.impersonatedBrand("Income tax refund pending, verify", "incometax.gov.in"))
        assertNull(LinkDomainInspector.impersonatedBrand("Bob sent the photos, see this", "youtube.com"))
    }

    @Test
    fun scamShieldWarnsWhenAnUnverifiedNumberImpersonatesABank() {
        val body = "Dear HDFC customer your netbanking will be blocked today. Verify KYC: hdfc-kyc-update.top/verify"
        val fromMobile = ScamShieldDetector.assess(
            rawAddress = "+919876543210",
            body = body,
            isSavedContact = false,
            category = SmsCategory.UNKNOWN
        )
        assertTrue(fromMobile.isSuspicious)
        assertTrue(fromMobile.reasons.any { it == "Mentions HDFC Bank, but the link goes to hdfc-kyc-update.top" })
        assertTrue(fromMobile.detectedUrls.any { it.contains("hdfc-kyc-update.top") })
        assertEquals("hdfc-kyc-update.top", linkDestinationLabel(fromMobile.detectedUrls.first { it.contains("hdfc-kyc") }))

        // The bank's own registered (DLT) header with its real site is not flagged by this rule.
        val genuine = ScamShieldDetector.assess(
            rawAddress = "VM-HDFCBK-S",
            body = "Update your KYC at https://www.hdfcbank.com/kyc before 31 Dec",
            isSavedContact = false,
            category = SmsCategory.SERVICE
        )
        assertFalse(genuine.reasons.any { it.startsWith("Mentions ") })
    }

    @Test
    fun messageBubbleBoldsOnlyTheRealDomain() {
        val text = "Login at https://sbi.co.in.verify-kyc.top/login now"
        val styled = highlightLinkDomains(text)
        assertEquals(text, styled.text)
        val bold = styled.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("verify-kyc.top", text.substring(bold.start, bold.end))
        assertTrue(highlightLinkDomains("No links here, Sr.No. 5").spanStyles.isEmpty())
    }
}
