package com.example.data.sms

import java.util.Locale

enum class SenderCategory(val label: String) {
    MOBILE_NETWORK("Mobile Network"),
    FINANCIAL_SERVICE("Financial Service"),
    GOVERNMENT("Government Service"),
    UTILITY("Utility"),
    SERVICE("Service")
}

data class RecognizedSender(
    val displayName: String,
    val category: SenderCategory
)

/**
 * Exact-match registry for legitimate alphanumeric SMS Sender IDs used by
 * Tanzanian mobile networks, mobile money services, banks, public institutions,
 * and recognized utilities/services.
 *
 * Strict safety rules:
 * - Saved contacts ALWAYS take precedence via [resolveDisplayTitle].
 * - Ordinary/personal phone numbers (including all +255 / 07x / 06x / 02x / international
 *   numbers and purely numeric addresses) always return null so they display as "Unknown Number".
 * - Only exact normalized alphanumeric aliases match — no substring, prefix, or fuzzy guessing.
 */
object SenderIdRecognizer {

    private data class SenderEntry(
        val displayName: String,
        val category: SenderCategory,
        val aliases: List<String>
    )

    private val NON_ALNUM_REGEX = Regex("[^A-Z0-9]+")
    private val EDGE_PUNCT_REGEX = Regex("^[\\s'\".,:;!?()\\[\\]{}]+|[\\s'\".,:;!?()\\[\\]{}]+$")

    private val registeredSenders: List<SenderEntry> = listOf(
        // Tanzania Mobile Networks & Mobile Money
        SenderEntry(
            displayName = "Halotel",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("HALOTEL", "HALOTEL TZ", "HALOTELTZ", "HALOTEL 4G", "HALOTEL4G", "HALOTEL INFO")
        ),
        SenderEntry(
            displayName = "HaloPesa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("HALOPESA", "HALO PESA", "HALO-PESA", "HALOPESA TZ", "HALO_PESA")
        ),
        SenderEntry(
            displayName = "M-Pesa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("M-PESA", "MPESA", "M PESA", "VODAMPESA", "VODACOM MPESA", "MPESA TZ")
        ),
        SenderEntry(
            displayName = "Vodacom",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("VODACOM", "VODACOM TZ", "VODACOMTZ", "VODACOM 4G", "VODACOM4G", "VODACOM INFO", "VODA")
        ),
        SenderEntry(
            displayName = "Airtel",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("AIRTEL", "AIRTEL TZ", "AIRTELTZ", "AIRTEL 4G", "AIRTEL4G", "AIRTEL INFO")
        ),
        SenderEntry(
            displayName = "Airtel Money",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("AIRTELMONEY", "AIRTEL MONEY", "AIRTEL-MONEY", "AIRTELMONEY TZ")
        ),
        SenderEntry(
            displayName = "Tigo",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("TIGO", "TIGO TZ", "TIGOTZ", "TIGO 4G", "TIGO4G", "TIGO INFO")
        ),
        SenderEntry(
            displayName = "Tigo Pesa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("TIGOPESA", "TIGO PESA", "TIGO-PESA", "TIGOPESA TZ")
        ),
        SenderEntry(
            displayName = "Yas",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("YAS", "YAS TZ", "YASTZ", "YAS 4G", "YAS4G")
        ),
        SenderEntry(
            displayName = "Mixx by Yas",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("MIXXBYYAS", "MIXX BY YAS", "MIXX-BY-YAS", "MIXX", "MIXXYAS")
        ),
        SenderEntry(
            displayName = "TTCL",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("TTCL", "TTCL TZ", "TTCLTZ", "TTCL 4G", "TTCL4G", "TTCL INFO")
        ),
        SenderEntry(
            displayName = "T-Pesa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("TPESA", "T-PESA", "T PESA", "TPESA TZ")
        ),
        SenderEntry(
            displayName = "Zantel",
            category = SenderCategory.MOBILE_NETWORK,
            aliases = listOf("ZANTEL", "ZANTEL TZ", "ZANTELTZ")
        ),
        SenderEntry(
            displayName = "EzyPesa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("EZYPESA", "EZY PESA", "EZY-PESA")
        ),
        SenderEntry(
            displayName = "AzamPesa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("AZAMPESA", "AZAM PESA", "AZAM-PESA")
        ),
        SenderEntry(
            displayName = "Selcom",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("SELCOM", "SELCOMPESA", "SELCOM PAY", "SELCOMPAY")
        ),

        // Tanzania Government, Regulatory & Public Institutions
        SenderEntry(
            displayName = "GePG",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("GEPG", "GEPG-TZ", "GEPGTZ", "GEPG TZ", "GEPG-GOV", "E-GEPG", "EGEPG")
        ),
        SenderEntry(
            displayName = "HESLB",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("HESLB", "HESLB-TZ", "HESLBTZ", "HESLB TZ", "HESLB INFO", "HESLBINFO")
        ),
        SenderEntry(
            displayName = "TRA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("TRA", "TRA-TZ", "TRATZ", "TRA TZ", "TRA INFO", "TRAINFO")
        ),
        SenderEntry(
            displayName = "NIDA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("NIDA", "NIDA-TZ", "NIDATZ", "NIDA TZ", "NIDA INFO")
        ),
        SenderEntry(
            displayName = "NHIF",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("NHIF", "NHIF-TZ", "NHIFTZ", "NHIF TZ")
        ),
        SenderEntry(
            displayName = "NSSF",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("NSSF", "NSSF-TZ", "NSSFTZ", "NSSF TZ")
        ),
        SenderEntry(
            displayName = "PSSSF",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("PSSSF", "PSSSF-TZ", "PSSSFTZ", "PSSSF TZ")
        ),
        SenderEntry(
            displayName = "TANESCO",
            category = SenderCategory.UTILITY,
            aliases = listOf("TANESCO", "TANESCO-TZ", "TANESCOTZ", "TANESCO TZ")
        ),
        SenderEntry(
            displayName = "TANESCO LUKU",
            category = SenderCategory.UTILITY,
            aliases = listOf("LUKU", "TANESCOLUKU", "TANESCO LUKU")
        ),
        SenderEntry(
            displayName = "DAWASA",
            category = SenderCategory.UTILITY,
            aliases = listOf("DAWASA", "DAWASA-TZ", "DAWASATZ")
        ),
        SenderEntry(
            displayName = "BRELA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("BRELA", "BRELA-TZ", "BRELATZ")
        ),
        SenderEntry(
            displayName = "TCRA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("TCRA", "TCRA-TZ", "TCRATZ")
        ),
        SenderEntry(
            displayName = "RITA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("RITA", "RITA-TZ", "RITATZ")
        ),
        SenderEntry(
            displayName = "NECTA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("NECTA", "NECTA-TZ", "NECTATZ")
        ),
        SenderEntry(
            displayName = "TCU",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("TCU", "TCU-TZ", "TCUTZ")
        ),
        SenderEntry(
            displayName = "NACTVET",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("NACTVET", "NACTE", "NACTVET-TZ")
        ),
        SenderEntry(
            displayName = "Ajira Portal",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("AJIRA", "AJIRAPORTAL", "AJIRA PORTAL", "PSRS")
        ),
        SenderEntry(
            displayName = "Immigration TZ",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("UHAMIAJI", "IMMIGRATION", "IMMIGRATION TZ")
        ),
        SenderEntry(
            displayName = "TAMISEMI",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("TAMISEMI", "TAMISEMI-TZ")
        ),
        SenderEntry(
            displayName = "LATRA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("LATRA", "LATRA-TZ")
        ),
        SenderEntry(
            displayName = "EWURA",
            category = SenderCategory.GOVERNMENT,
            aliases = listOf("EWURA", "EWURA-TZ")
        ),
        SenderEntry(
            displayName = "TRC",
            category = SenderCategory.UTILITY,
            aliases = listOf("TRC", "SGR", "TRC SGR")
        ),

        // Tanzania Banks & Financial Services
        SenderEntry(
            displayName = "CRDB Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("CRDB", "CRDBBANK", "CRDB BANK", "SIMBANKING", "CRDB-TZ")
        ),
        SenderEntry(
            displayName = "NMB Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("NMB", "NMBBANK", "NMB BANK", "NMBMKONONI", "NMB MKONONI", "NMB-TZ")
        ),
        SenderEntry(
            displayName = "NBC Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("NBC", "NBCBANK", "NBC BANK", "NBCKIGANJANI", "NBC-TZ")
        ),
        SenderEntry(
            displayName = "Equity Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("EQUITY", "EQUITYBANK", "EQUITY BANK", "EQUITYTZ", "EQUITY-TZ")
        ),
        SenderEntry(
            displayName = "Exim Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("EXIM", "EXIMBANK", "EXIM BANK", "EXIMTZ", "EXIM-TZ")
        ),
        SenderEntry(
            displayName = "Absa Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("ABSA", "ABSABANK", "ABSA BANK", "ABSATZ", "ABSA TZ")
        ),
        SenderEntry(
            displayName = "Stanbic Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("STANBIC", "STANBICBANK", "STANBIC BANK", "STANBICTZ")
        ),
        SenderEntry(
            displayName = "Standard Chartered",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("STANCHART", "STANDARDCHARTERED", "SCBANK", "SC BANK")
        ),
        SenderEntry(
            displayName = "DTB Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("DTB", "DTBBANK", "DTB BANK", "DTBTZ")
        ),
        SenderEntry(
            displayName = "KCB Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("KCB", "KCBBANK", "KCB BANK", "KCBTZ")
        ),
        SenderEntry(
            displayName = "Azania Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("AZANIA", "AZANIABANK", "AZANIA BANK")
        ),
        SenderEntry(
            displayName = "PBZ Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("PBZ", "PBZBANK", "PBZ BANK", "PBZTZ")
        ),
        SenderEntry(
            displayName = "Tanzania Commercial Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("TCB", "TCBBANK", "TCB BANK", "TPB", "TPBBANK")
        ),
        SenderEntry(
            displayName = "NCBA Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("NCBA", "NCBABANK", "NCBA BANK", "NCBATZ")
        ),
        SenderEntry(
            displayName = "Access Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("ACCESSBANK", "ACCESS BANK", "ACCESSTZ")
        ),
        SenderEntry(
            displayName = "Ecobank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("ECOBANK", "ECOBANKTZ", "ECOBANK TZ")
        ),
        SenderEntry(
            displayName = "Amana Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("AMANA", "AMANABANK", "AMANA BANK")
        ),
        SenderEntry(
            displayName = "Mkombozi Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("MKOMBOZI", "MKOMBOZIBANK", "MKOMBOZI BANK")
        ),
        SenderEntry(
            displayName = "Maendeleo Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("MAENDELEO", "MAENDELEOBANK", "MAENDELEO BANK")
        ),
        SenderEntry(
            displayName = "Akiba Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("AKIBA", "AKIBABANK", "AKIBA BANK")
        ),
        SenderEntry(
            displayName = "FINCA",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("FINCA", "FINCATZ", "FINCA TZ")
        ),
        SenderEntry(
            displayName = "Mwalimu Bank",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("MWALIMU", "MWALIMUBANK", "MCB")
        ),
        SenderEntry(
            displayName = "Bank of Africa",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("BOATZ", "BOA TZ", "BANKOFAFRICA", "BANK OF AFRICA")
        ),

        // Requested & Recognized Service / Utility Sender IDs
        SenderEntry(
            displayName = "Ezreb",
            category = SenderCategory.SERVICE,
            aliases = listOf("EZREB", "EZREB-TZ", "EZREBTZ", "EZREB TZ")
        ),
        SenderEntry(
            displayName = "AzamTV",
            category = SenderCategory.SERVICE,
            aliases = listOf("AZAMTV", "AZAM TV", "AZAM-TV")
        ),
        SenderEntry(
            displayName = "DStv",
            category = SenderCategory.SERVICE,
            aliases = listOf("DSTV", "DSTV-TZ", "DSTVTZ")
        ),
        SenderEntry(
            displayName = "GOtv",
            category = SenderCategory.SERVICE,
            aliases = listOf("GOTV", "GOTV-TZ", "GOTVTZ")
        ),
        SenderEntry(
            displayName = "StarTimes",
            category = SenderCategory.SERVICE,
            aliases = listOf("STARTIMES", "STAR TIMES", "STARTIMES-TZ")
        ),
        SenderEntry(
            displayName = "Google",
            category = SenderCategory.SERVICE,
            aliases = listOf("GOOGLE", "GOOGLESMS")
        ),
        SenderEntry(
            displayName = "WhatsApp",
            category = SenderCategory.SERVICE,
            aliases = listOf("WHATSAPP")
        ),
        SenderEntry(
            displayName = "Telegram",
            category = SenderCategory.SERVICE,
            aliases = listOf("TELEGRAM")
        ),
        SenderEntry(
            displayName = "Facebook",
            category = SenderCategory.SERVICE,
            aliases = listOf("FACEBOOK", "FB")
        ),
        SenderEntry(
            displayName = "Instagram",
            category = SenderCategory.SERVICE,
            aliases = listOf("INSTAGRAM")
        ),
        SenderEntry(
            displayName = "Meta",
            category = SenderCategory.SERVICE,
            aliases = listOf("META")
        ),
        SenderEntry(
            displayName = "Apple",
            category = SenderCategory.SERVICE,
            aliases = listOf("APPLE", "APPLEID")
        ),
        SenderEntry(
            displayName = "Microsoft",
            category = SenderCategory.SERVICE,
            aliases = listOf("MICROSOFT", "MSFT")
        ),
        SenderEntry(
            displayName = "Bolt",
            category = SenderCategory.SERVICE,
            aliases = listOf("BOLT")
        ),
        SenderEntry(
            displayName = "Uber",
            category = SenderCategory.SERVICE,
            aliases = listOf("UBER")
        ),
        SenderEntry(
            displayName = "Glovo",
            category = SenderCategory.SERVICE,
            aliases = listOf("GLOVO")
        ),
        SenderEntry(
            displayName = "PayPal",
            category = SenderCategory.FINANCIAL_SERVICE,
            aliases = listOf("PAYPAL")
        ),
        SenderEntry(
            displayName = "GitHub",
            category = SenderCategory.SERVICE,
            aliases = listOf("GITHUB")
        ),
        SenderEntry(
            displayName = "Amazon",
            category = SenderCategory.SERVICE,
            aliases = listOf("AMAZON")
        ),
        SenderEntry(
            displayName = "Netflix",
            category = SenderCategory.SERVICE,
            aliases = listOf("NETFLIX")
        )
    )

    private val aliasLookup: Map<String, RecognizedSender> = buildMap {
        registeredSenders.forEach { entry ->
            val recognized = RecognizedSender(entry.displayName, entry.category)
            entry.aliases.forEach { alias ->
                val normalized = normalizeAliasKey(alias)
                if (normalized.isNotEmpty()) {
                    put(normalized, recognized)
                }
            }
        }
    }

    /**
     * Returns a [RecognizedSender] when [rawAddress] matches an exact known alphanumeric
     * service sender ID, or null for personal phone numbers and unrecognized senders.
     */
    fun recognize(rawAddress: String?): RecognizedSender? {
        if (rawAddress.isNullOrBlank()) return null
        val cleaned = ContactsDataSource.sanitizeRawPhone(rawAddress)
            .replace(EDGE_PUNCT_REGEX, "")
            .trim()
        if (cleaned.isEmpty()) return null

        // Strictly reject personal/numeric phone numbers so they can never be misclassified
        if (cleaned.none { it.isLetter() }) return null

        // Reject excessively long non-sender strings (e.g., full sentences or composite addresses)
        if (cleaned.length > 24) return null

        val key = normalizeAliasKey(cleaned)
        if (key.isEmpty()) return null
        return aliasLookup[key]
    }

    /**
     * Resolves display title with strict precedence:
     * 1. Saved contact name (when genuine, never raw phone fallback)
     * 2. Recognized institutional/network SMS Sender ID
     * 3. null (caller falls back to "Unknown Number")
     */
    fun resolveDisplayTitle(address: String, contactName: String?): String? {
        val canonicalKey = ContactsDataSource.normalizePhoneKey(address)
        if (!contactName.isNullOrBlank() &&
            ContactsDataSource.isActualContactName(contactName, canonicalKey)
        ) {
            return contactName
        }
        return recognize(address)?.displayName
    }

    private fun normalizeAliasKey(raw: String): String {
        return raw.uppercase(Locale.ROOT).replace(NON_ALNUM_REGEX, "")
    }
}
