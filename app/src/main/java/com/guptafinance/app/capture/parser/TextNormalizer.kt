package com.guptafinance.app.capture.parser

/**
 * Text canonicalisation used for matching counterparties and aliases.
 *
 * The same person appears as "KARAN SHARMA", "Karan  Sharma.", "UPI/KARAN SHARMA/"
 * and "karan sharma" across different banks and apps. Matching raw text would
 * treat those as four different people, so every alias and every counterparty is
 * reduced to one canonical form before comparison.
 */
object TextNormalizer {

    private val nonAlphanumeric = Regex("[^A-Z0-9 ]")
    private val whitespaceRun = Regex("\\s+")
    private val lineEnding = Regex("\\r\\n?")
    private val horizontalSpaceRun = Regex("[ \\t\\u00A0]+")
    private val blankLineRun = Regex("\\n{2,}")

    /** Beyond this a "message" is a data error, not an SMS. */
    const val MAX_BODY_CHARS = 4000

    /**
     * Tidies a message body for parsing without changing what it says.
     *
     * Case and punctuation are left exactly as they are — every pattern in the parser
     * depends on both. Only the spacing is regularised, because the multi-line UPI
     * templates arrive with ragged indentation and non-breaking spaces, and
     * "Sent&nbsp;&nbsp;Rs.765.00" has to read the same as "Sent Rs.765.00".
     *
     * Line breaks are preserved deliberately: several patterns use `[^\n]` to stop at
     * the end of a clause, and flattening the message would let them run across it.
     */
    fun tidyBody(input: String): String =
        input.take(MAX_BODY_CHARS)
            .replace(lineEnding, "\n")
            .replace(horizontalSpaceRun, " ")
            .replace(blankLineRun, "\n")
            .trim()

    /** Uppercase, strip punctuation, collapse whitespace. */
    fun normalize(input: String): String =
        input.uppercase()
            .replace(nonAlphanumeric, " ")
            .replace(whitespaceRun, " ")
            .trim()

    /**
     * Normalizes a phone number to its last ten digits.
     *
     * Indian numbers arrive as "9876543210", "+919876543210", "091-9876543210" and
     * "0 98765 43210"; the last ten digits are the stable part across all of them.
     */
    fun normalizePhone(input: String): String {
        val digits = input.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    /**
     * Extracts a probable person name from a UPI VPA.
     * "karan.sharma@okaxis" -> "KARAN SHARMA". Returns null for handles that are
     * clearly not names, like a bare phone number or a merchant ID.
     */
    fun nameFromVpa(vpa: String): String? {
        val localPart = vpa.substringBefore('@').ifBlank { return null }
        if (localPart.all { it.isDigit() }) return null
        val candidate = normalize(localPart.replace('.', ' ').replace('_', ' ').replace('-', ' '))
        return candidate.ifBlank { null }
    }

    /**
     * Strips the wrapper noise Indian banks put around a counterparty inside a
     * UPI narration: "UPI/KARAN SHARMA/512345/Payment" -> "KARAN SHARMA".
     */
    fun cleanCounterparty(raw: String): String {
        var text = raw.trim().trim('/', '-', '*', '.', ':')

        // Drop leading scheme markers.
        for (prefix in listOf("UPI/", "UPI-", "IMPS/", "NEFT/", "RTGS/", "POS ", "ATM ", "ACH/")) {
            if (text.startsWith(prefix, ignoreCase = true)) {
                text = text.substring(prefix.length)
            }
        }

        // A UPI narration is slash-delimited; the name is whichever segment is
        // alphabetic rather than a reference number or a bank code.
        if (text.contains('/')) {
            val segments = text.split('/').map { it.trim() }.filter { it.isNotEmpty() }
            val nameLike = segments.firstOrNull { segment ->
                segment.length >= 3 &&
                    segment.count { it.isLetter() } >= segment.length / 2 &&
                    !segment.equals("UPI", ignoreCase = true)
            }
            if (nameLike != null) text = nameLike
        }

        return text.trim().take(60)
    }
}
