package com.example.data.sms

import com.example.data.db.SmsCategory
import com.example.data.db.SmsDao
import com.example.domain.classifier.PhoneAndSenderNormalizer
import java.io.ByteArrayOutputStream

enum class SimulatedTransport {
    SMS,
    RCS,
    MMS_WAP_PUSH,
    MMS_RETRIEVED
}

data class SimulatedAttachmentSpec(
    val contentType: String,
    val fileName: String,
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SimulatedAttachmentSpec) return false
        return contentType == other.contentType &&
            fileName == other.fileName &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = contentType.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class SimulatedScenario(
    val id: String,
    val label: String,
    val rawAddress: String,
    val body: String,
    val transport: SimulatedTransport,
    val expectedCategory: SmsCategory,
    val expectedOtp: String? = null,
    val expectedRead: Boolean = false,
    val expectedHiddenReaction: Boolean = false,
    val expectedTransport: String = "SMS",
    val mmsSubject: String? = null,
    val toAddresses: List<String> = emptyList(),
    val attachments: List<SimulatedAttachmentSpec> = emptyList()
)

data class SimulationResult(
    val scenarioId: String,
    val threadKey: String,
    val messageId: Long?,
    val actualCategory: SmsCategory?,
    val actualOtp: String?,
    val actualRead: Boolean?,
    val actualHiddenReaction: Boolean?,
    val actualTransport: String?,
    val passed: Boolean,
    val detail: String
)

/**
 * Pure-Kotlin 100% offline simulator covering TRAI `_` DLT headers, RCS handles/reactions,
 * MMS WAP Push / Retrieve.conf PDUs, and phone-only categorization scenarios.
 */
object TraiMessageSimulator {

    private val TINY_PNG = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    )

    fun buildDefaultScenarios(nowMillis: Long = System.currentTimeMillis()): List<SimulatedScenario> {
        val _unusedNow = nowMillis
        return listOf(
            SimulatedScenario(
                id = "trai_underscore_t",
                label = "TRAI _T Header",
                rawAddress = "VM_HDFCBK_T",
                body = "Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal INR 51,220.40.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_underscore_s",
                label = "TRAI _S Header",
                rawAddress = "AD_AIRTEL_S",
                body = "Your Airtel Fiber installation ticket #BLR9821 is scheduled for tomorrow.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.SERVICE,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_underscore_p",
                label = "TRAI _P Header (Auto-Read)",
                rawAddress = "JD_MYNTRA_P",
                body = "End of Season Sale: Flat 60% off on sneakers today! Shop now.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.PROMOTIONAL,
                expectedRead = true,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_underscore_g",
                label = "TRAI _G Header",
                rawAddress = "AX_NDMAEW_G",
                body = "NDMA Advisory: Heavy rainfall alert for coastal districts for next 24 hrs.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.GOVERNMENT,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_two_part_t",
                label = "TRAI 2-Part Underscore _T",
                rawAddress = "SBI_T",
                body = "Your SBI A/C XXXXX1902 credited with INR 12,000.00 via IMPS.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_two_char_s",
                label = "TRAI 2-Char Entity _S",
                rawAddress = "VI_S",
                body = "Your Vi 2GB add-on data pack has been activated.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.SERVICE,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_long_entity_t",
                label = "TRAI Long Entity _T",
                rawAddress = "AD_HDFCBANKCORP_T",
                body = "Corporate payroll mandate processed for INR 85,000.00.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_long_entity_g",
                label = "TRAI Long Entity _G",
                rawAddress = "VK_MYGOVINDIA_G",
                body = "MyGov Civic Bulletin: Digital Health ID camp open this weekend.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.GOVERNMENT,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_mixed_sep_t",
                label = "TRAI Mixed Separator - and _ (_T)",
                rawAddress = "VM-HDFC_BK-T",
                body = "NEFT transfer of INR 9,500.00 completed from A/C XX3104.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_mixed_sep_s",
                label = "TRAI Mixed Separator _ and - (_S)",
                rawAddress = "VM_HDFC-BK_S",
                body = "Your debit card dispatch tracking ID is BD994120.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.SERVICE,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_lowercase_t",
                label = "TRAI Lowercase Header",
                rawAddress = "vm_hdfcbk_t",
                body = "AutoPay mandate INR 799.00 executed for fiber broadband.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_127_prefixed",
                label = "TRAI 127xxx Prefixed Consent",
                rawAddress = "AD_127001",
                body = "DLT Consent verification request for utility notifications.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.SERVICE,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_127_shortcode",
                label = "TRAI 127xxx Shortcode",
                rawAddress = "127001",
                body = "Consent ID 99124 for bank alerts.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.SERVICE,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_unknown_suffix_x",
                label = "Unknown Suffix _X Fallback",
                rawAddress = "VM_BRAND_X",
                body = "Internal marker alpha-42 stored cleanly.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.OTHER,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_unknown_suffix_try",
                label = "Unknown Multi-Char Suffix _TRY Fallback",
                rawAddress = "VM_TEST_TRY",
                body = "General notice beta-17 logged.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.OTHER,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "trai_p_with_otp",
                label = "TRAI _P With Strict OTP Override",
                rawAddress = "JD_ZOMATO_P",
                body = "482910 is your Zomato login OTP. Valid for 10 mins. Do not share.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.OTP,
                expectedOtp = "482910",
                expectedRead = false,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "unsaved_phone_otp",
                label = "Unsaved Numeric Phone OTP",
                rawAddress = "+919988776655",
                body = "739104 is your verification code for account login. Do not share.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.OTP,
                expectedOtp = "739104",
                expectedRead = false,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "casual_valid_mins_non_otp",
                label = "Casual 'valid for 10 mins' Promo (Not OTP)",
                rawAddress = "JD_CAFE_P",
                body = "Offer valid for 10 mins at Gate 4520 for free coffee!",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.PROMOTIONAL,
                expectedOtp = null,
                expectedRead = true,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "unsaved_phone_plain",
                label = "Unsaved Numeric Phone (No OTP)",
                rawAddress = "+919988776655",
                body = "Hi, please call me when you reach.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.UNKNOWN,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "unsaved_idd_00_phone",
                label = "Unsaved 00-Prefixed International Phone",
                rawAddress = "00447911123456",
                body = "Checking if my parcel arrived at reception.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.UNKNOWN,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "shortcode_56767",
                label = "Commercial Shortcode 56767",
                rawAddress = "56767",
                body = "Your courier package #PK4412 has been shipped and is out for delivery.",
                transport = SimulatedTransport.SMS,
                expectedCategory = SmsCategory.SERVICE,
                expectedTransport = "SMS"
            ),
            SimulatedScenario(
                id = "rcs_rbm_trai_t",
                label = "RCS RBM TRAI _T Handle",
                rawAddress = "VM_HDFCBK_T@rbm.goog",
                body = "Your credit card bill of INR 8,200.00 has been paid.",
                transport = SimulatedTransport.RCS,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "RCS"
            ),
            SimulatedScenario(
                id = "rcs_sip_unsaved",
                label = "RCS SIP Phone Handle",
                rawAddress = "sip:+919988776655@ims.mnc001.mcc404.3gppnetwork.org",
                body = "Are we still meeting at 6 PM?",
                transport = SimulatedTransport.RCS,
                expectedCategory = SmsCategory.UNKNOWN,
                expectedTransport = "RCS"
            ),
            SimulatedScenario(
                id = "mms_wap_push_pending",
                label = "MMS M-Notification.ind Pending Download",
                rawAddress = "VM_HDFCBK_T",
                body = "",
                mmsSubject = "Monthly E-Statement",
                transport = SimulatedTransport.MMS_WAP_PUSH,
                expectedCategory = SmsCategory.TRANSACTIONAL,
                expectedTransport = "MMS"
            ),
            SimulatedScenario(
                id = "mms_retrieved_blank_body_subject",
                label = "MMS M-Retrieve.conf Blank Body With Subject & Attachment",
                rawAddress = "+919988776655",
                body = "",
                mmsSubject = "Invoice Scan",
                toAddresses = listOf("+919811112222"),
                attachments = listOf(
                    SimulatedAttachmentSpec(
                        contentType = "image/png",
                        fileName = "invoice.png",
                        data = TINY_PNG
                    )
                ),
                transport = SimulatedTransport.MMS_RETRIEVED,
                expectedCategory = SmsCategory.UNKNOWN,
                expectedTransport = "MMS"
            ),
            SimulatedScenario(
                id = "rbm_burger_king_carousel",
                label = "RBM Rich Carousel (Burger King India)",
                rawAddress = "Burger King India",
                body = "",
                mmsSubject = "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
                toAddresses = listOf("+919811112222"),
                attachments = listOf(
                    SimulatedAttachmentSpec(
                        contentType = "${RcsInteropCodec.MIME_RBM_BOT_MESSAGE_PREFIX}.v1.0+json",
                        fileName = "rbm_carousel.json",
                        data = """{"message":{"contentMessage":{"richCard":{"carouselCard":{"cardContents":[{"title":"BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤","description":"Grab the Avengers Doomsday Whopper Deals with Limited-Edition Tumbler starting at just ₹549*. Visit Burger King India before Black Friday ends!","media":{"contentInfo":{"mimeType":"image/png"}},"suggestions":[{"action":{"displayText":"Order Now","openUrlAction":{"url":"https://burgerkingindia.example/order"}}}]},{"title":"Two Whoppers Black Friday Deal","description":"Grab 2 Veg Whoppers starting at ₹159*! Visit Burger King now! 👑","suggestions":[{"action":{"displayText":"Order Now"}}]}]}}}}}""".toByteArray(Charsets.UTF_8)
                    )
                ),
                transport = SimulatedTransport.MMS_RETRIEVED,
                expectedCategory = SmsCategory.PROMOTIONAL,
                expectedRead = true,
                expectedTransport = "RCS"
            )
        )
    }

    fun buildNotificationIndPdu(
        transactionId: String,
        fromAddress: String,
        contentLocation: String,
        subject: String? = null,
        messageSizeBytes: Long = 2048L,
        epochSeconds: Long = System.currentTimeMillis() / 1000L
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C) // X-Mms-Message-Type
        out.write(MmsPduType.NOTIFICATION_IND.code)
        out.write(0x98) // X-Mms-Transaction-Id
        writeTextString(out, transactionId.ifBlank { "tx_notif_${epochSeconds}" })
        out.write(0x8D) // X-Mms-MMS-Version
        out.write(0x90) // 1.0
        out.write(0x89) // From
        val cleanFrom = fromAddress.trim()
        if (cleanFrom.isEmpty()) {
            out.write(1)
            out.write(0x81)
        } else {
            val formatted = if ("@" in cleanFrom || "/TYPE=" in cleanFrom.uppercase()) {
                cleanFrom
            } else {
                "$cleanFrom/TYPE=PLMN"
            }
            val fromBuf = ByteArrayOutputStream()
            fromBuf.write(0x80)
            writeEncodedString(fromBuf, formatted)
            val fromPayload = fromBuf.toByteArray()
            writeValueLength(out, fromPayload.size)
            out.write(fromPayload)
        }
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let { subj ->
            out.write(0x96) // Subject
            writeEncodedString(out, subj)
        }
        out.write(0x8E) // X-Mms-Message-Size
        writeLongInteger(out, messageSizeBytes.coerceAtLeast(1L))
        out.write(0x85) // Date
        writeLongInteger(out, epochSeconds.coerceAtLeast(0L))
        out.write(0x83) // X-Mms-Content-Location
        writeTextString(out, contentLocation)
        return out.toByteArray()
    }

    fun buildRetrieveConfPdu(
        transactionId: String,
        fromAddress: String,
        toAddresses: List<String>,
        subject: String? = null,
        epochSeconds: Long = System.currentTimeMillis() / 1000L,
        parts: List<MmsPart>
    ): ByteArray {
        val pdu = MmsPduCodec.encodeSendReq(
            MmsSendReqInput(
                transactionId = transactionId,
                toAddresses = toAddresses.ifEmpty { listOf("+919800000000") },
                fromAddress = fromAddress,
                subject = subject,
                epochSeconds = epochSeconds,
                deliveryReport = false,
                readReport = false,
                parts = parts
            )
        )
        // Byte 0 is HEADER_MESSAGE_TYPE (0x8C), byte 1 is MmsPduType code -> switch SEND_REQ (0x80) to RETRIEVE_CONF (0x84)
        if (pdu.size >= 2 && pdu[0] == 0x8C.toByte()) {
            pdu[1] = MmsPduType.RETRIEVE_CONF.code.toByte()
        }
        return pdu
    }

    suspend fun simulateScenario(
        repository: SmsRepository,
        smsDao: SmsDao,
        scenario: SimulatedScenario,
        timestampMillis: Long = System.currentTimeMillis()
    ): SimulationResult {
        val threadKey = if (scenario.toAddresses.size > 1) {
            val allMembers = (listOf(scenario.rawAddress) + scenario.toAddresses)
                .map { PhoneAndSenderNormalizer.normalizeThreadKey(it) }
                .distinct()
                .sorted()
                .joinToString("|")
            val digest = com.example.data.crypto.BackupCryptoEngine.sha256Hex(allMembers).take(12)
            "GRP_$digest"
        } else {
            PhoneAndSenderNormalizer.normalizeThreadKey(scenario.rawAddress)
        }

        val beforeIds = smsDao.getAllMessagesSnapshot().map { it.id }.toHashSet()
        when (scenario.transport) {
            SimulatedTransport.SMS, SimulatedTransport.RCS -> {
                repository.handleIncomingSms(
                    rawAddress = scenario.rawAddress,
                    body = scenario.body,
                    timestampMillis = timestampMillis
                )
            }
            SimulatedTransport.MMS_WAP_PUSH -> {
                val txId = "sim_push_${scenario.id}_$timestampMillis"
                val pdu = buildNotificationIndPdu(
                    transactionId = txId,
                    fromAddress = scenario.rawAddress,
                    contentLocation = "http://localhost/mms/$txId",
                    subject = scenario.mmsSubject,
                    messageSizeBytes = 4096L,
                    epochSeconds = timestampMillis / 1000L
                )
                repository.handleIncomingMmsWapPush(
                    pduBytes = pdu,
                    timestampMillis = timestampMillis
                )
            }
            SimulatedTransport.MMS_RETRIEVED -> {
                val txId = "sim_ret_${scenario.id}_$timestampMillis"
                val parts = mutableListOf<MmsPart>()
                if (scenario.body.isNotBlank()) {
                    parts.add(
                        MmsPart(
                            contentType = "text/plain",
                            contentId = "<text_0>",
                            contentLocation = "text_0.txt",
                            fileName = "text_0.txt",
                            data = scenario.body.toByteArray(Charsets.UTF_8)
                        )
                    )
                }
                scenario.attachments.forEachIndexed { idx, att ->
                    parts.add(
                        MmsPart(
                            contentType = att.contentType,
                            contentId = "<att_$idx>",
                            contentLocation = att.fileName,
                            fileName = att.fileName,
                            data = att.data
                        )
                    )
                }
                val pdu = buildRetrieveConfPdu(
                    transactionId = txId,
                    fromAddress = scenario.rawAddress,
                    toAddresses = scenario.toAddresses,
                    subject = scenario.mmsSubject,
                    epochSeconds = timestampMillis / 1000L,
                    parts = parts
                )
                repository.handleIncomingMmsWapPush(
                    pduBytes = pdu,
                    timestampMillis = timestampMillis
                )
            }
        }

        val inserted = smsDao.getAllMessagesSnapshot()
            .filter { it.id !in beforeIds }
            .maxByOrNull { it.id }

        if (inserted == null) {
            return SimulationResult(
                scenarioId = scenario.id,
                threadKey = threadKey,
                messageId = null,
                actualCategory = null,
                actualOtp = null,
                actualRead = null,
                actualHiddenReaction = null,
                actualTransport = null,
                passed = false,
                detail = "No message persisted for scenario ${scenario.id}"
            )
        }

        val failures = mutableListOf<String>()
        if (inserted.category != scenario.expectedCategory) {
            failures.add("category=${inserted.category} != expected=${scenario.expectedCategory}")
        }
        if (inserted.extractedOtp != scenario.expectedOtp) {
            failures.add("otp=${inserted.extractedOtp} != expected=${scenario.expectedOtp}")
        }
        if (inserted.isRead != scenario.expectedRead) {
            failures.add("isRead=${inserted.isRead} != expected=${scenario.expectedRead}")
        }
        if (inserted.isHiddenReaction != scenario.expectedHiddenReaction) {
            failures.add("hiddenReaction=${inserted.isHiddenReaction} != expected=${scenario.expectedHiddenReaction}")
        }
        if (inserted.transportType != scenario.expectedTransport) {
            failures.add("transport=${inserted.transportType} != expected=${scenario.expectedTransport}")
        }

        return SimulationResult(
            scenarioId = scenario.id,
            threadKey = inserted.threadKey,
            messageId = inserted.id,
            actualCategory = inserted.category,
            actualOtp = inserted.extractedOtp,
            actualRead = inserted.isRead,
            actualHiddenReaction = inserted.isHiddenReaction,
            actualTransport = inserted.transportType,
            passed = failures.isEmpty(),
            detail = if (failures.isEmpty()) "OK" else failures.joinToString("; ")
        )
    }

    suspend fun runAllScenarios(
        repository: SmsRepository,
        smsDao: SmsDao,
        scenarios: List<SimulatedScenario> = buildDefaultScenarios()
    ): List<SimulationResult> {
        val baseTs = 1_732_500_000_000L
        return scenarios.mapIndexed { idx, scenario ->
            simulateScenario(
                repository = repository,
                smsDao = smsDao,
                scenario = scenario,
                timestampMillis = baseTs + (idx * 1000L)
            )
        }
    }

    private fun writeTextString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) >= 0x80) {
            out.write(0x7F)
        }
        out.write(bytes)
        out.write(0x00)
    }

    private fun writeEncodedString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.all { (it.toInt() and 0xFF) < 0x80 }) {
            writeTextString(out, text)
        } else {
            val payload = ByteArrayOutputStream()
            payload.write(106 or 0x80)
            writeTextString(payload, text)
            val raw = payload.toByteArray()
            writeValueLength(out, raw.size)
            out.write(raw)
        }
    }

    private fun writeValueLength(out: ByteArrayOutputStream, len: Int) {
        if (len <= 30) {
            out.write(len)
        } else {
            out.write(31)
            writeUintvar(out, len)
        }
    }

    private fun writeUintvar(out: ByteArrayOutputStream, value: Int) {
        val chunks = ArrayList<Int>(5)
        var v = value.coerceAtLeast(0)
        do {
            chunks.add(v and 0x7F)
            v = v ushr 7
        } while (v > 0)
        for (i in chunks.indices.reversed()) {
            val b = chunks[i] or if (i > 0) 0x80 else 0x00
            out.write(b)
        }
    }

    private fun writeLongInteger(out: ByteArrayOutputStream, value: Long) {
        val safe = value.coerceAtLeast(0L)
        if (safe == 0L) {
            out.write(1)
            out.write(0)
            return
        }
        val bytes = ArrayList<Int>(8)
        var rem = safe
        while (rem > 0L) {
            bytes.add((rem and 0xFFL).toInt())
            rem = rem ushr 8
        }
        out.write(bytes.size)
        for (i in bytes.indices.reversed()) {
            out.write(bytes[i])
        }
    }
}
