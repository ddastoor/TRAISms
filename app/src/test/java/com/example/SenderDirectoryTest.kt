package com.example

import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderDirectoryTest {

    @Test
    fun knownDltHeadersReadAsTheBusiness() {
        assertEquals("HDFC Bank", SenderDirectory.readableName("VM-HDFCBK-T"))
        assertEquals("HDFC Bank", SenderDirectory.readableName("VM_HDFCBK_T"))
        assertEquals("HDFC Bank", SenderDirectory.readableName("AX-HDFCBK"))
        assertEquals("BESCOM", SenderDirectory.readableName("AD_BESCOM_S"))
        assertEquals("Zomato", SenderDirectory.readableName("JD-ZOMATO-P"))
        assertEquals("IRCTC", SenderDirectory.readableName("vm-irctci"))
        assertEquals("Flipkart", SenderDirectory.readableName("BZ-FLPKRT-S"))
        assertEquals("Axis Bank", SenderDirectory.readableName("JK-AXISMR-P"))
    }

    @Test
    fun onlyTheTraiHeaderShapeIsLookedUp() {
        // A bare alphanumeric sender (e.g. an international route) or a phone number never borrows a bank's name.
        assertNull(SenderDirectory.readableName("HDFCBK"))
        assertNull(SenderDirectory.readableName("+919876543210"))
        assertNull(SenderDirectory.readableName("56767"))
        assertNull(SenderDirectory.readableName("hdfc_bank_official_agent@rbm.goog"))
        assertNull(SenderDirectory.readableName("VM-HDFCBK-T extra"))
        // Unknown headers stay unknown.
        assertNull(SenderDirectory.readableName("VM-QWERTY-S"))
    }

    @Test
    fun senderTitleFallsBackToTheExistingFormatter() {
        assertEquals("HDFC Bank", PhoneAndSenderNormalizer.formatSenderTitle("VM-HDFCBK-T"))
        assertEquals("VM-QWERTY-S", PhoneAndSenderNormalizer.formatSenderTitle("VM-QWERTY-S"))
        assertEquals("+919876543210", PhoneAndSenderNormalizer.formatSenderTitle("+919876543210"))
        assertEquals("HDFC Bank Official", PhoneAndSenderNormalizer.formatSenderTitle("hdfc_bank_official_agent@rbm.goog"))
        assertTrue(SenderDirectory.size >= 60)
    }
}
