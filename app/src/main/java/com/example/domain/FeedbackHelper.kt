package com.example.domain

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.BuildConfig

/**
 * Feedback categories mapped directly to GitHub Issue labels and prefixes.
 */
enum class FeedbackType(
    val displayLabel: String,
    val githubLabel: String,
    val titlePrefix: String,
    val descriptionHint: String
) {
    BUG(
        displayLabel = "Bug Report",
        githubLabel = "bug",
        titlePrefix = "[Bug] ",
        descriptionHint = "What happened, what you expected, and steps to reproduce..."
    ),
    SUGGESTION(
        displayLabel = "Feature Suggestion",
        githubLabel = "enhancement",
        titlePrefix = "[Suggestion] ",
        descriptionHint = "Describe the feature or quality-of-life improvement you'd like..."
    ),
    FEEDBACK(
        displayLabel = "General Feedback",
        githubLabel = "feedback",
        titlePrefix = "[Feedback] ",
        descriptionHint = "Share your thoughts, questions, or usability feedback..."
    )
}

/**
 * Strictly non-PII diagnostic snapshot. Never includes SMS bodies, phone numbers,
 * contacts, sender addresses, SIM identifiers, or database paths.
 */
data class SafeDeviceDiagnostics(
    val appVersionName: String,
    val appVersionCode: Int,
    val androidRelease: String,
    val sdkInt: Int,
    val deviceModel: String,
    val isDefaultSmsApp: Boolean
) {
    fun toMarkdownBlock(): String = buildString {
        appendLine("### Environment (Safe Diagnostics)")
        appendLine("- **App:** MySms v$appVersionName (build $appVersionCode)")
        appendLine("- **Android:** Android $androidRelease (API $sdkInt)")
        appendLine("- **Device:** $deviceModel")
        append("- **Default SMS App:** ${if (isDefaultSmsApp) "Yes" else "No"}")
    }

    fun toCompactPreview(): String =
        "MySms v$appVersionName ($appVersionCode) • Android $androidRelease (API $sdkInt) • $deviceModel • Default SMS: ${if (isDefaultSmsApp) "Yes" else "No"}"
}

/**
 * Result of generating a pre-filled GitHub Issue URL.
 * If [wasBodyTruncated] is true, the caller should copy [fullMarkdownReport] to the clipboard
 * and alert the user so nothing is lost to browser URL length limits.
 */
data class GitHubIssueUrlResult(
    val url: String,
    val wasBodyTruncated: Boolean,
    val fullMarkdownReport: String
)

/**
 * 100% offline GitHub repository & feedback intent/URL builder.
 * Uses zero network APIs, zero `java.net.*` imports, and zero `INTERNET` permissions.
 */
object FeedbackHelper {
    const val GITHUB_REPO_URL: String = "https://github.com/ddastoor/TRAISms"
    const val GITHUB_ISSUES_NEW_URL: String = "https://github.com/ddastoor/TRAISms/issues/new"
    const val MAX_GITHUB_URL_LENGTH: Int = 3600
    private const val TRUNCATION_NOTICE: String =
        "\n\n_(Report truncated for URL length — full text was copied to clipboard; paste here if needed.)_"
    private const val HEX_DIGITS: String = "0123456789ABCDEF"
    private const val HIGH_NIBBLE_SHIFT: Int = 4
    private const val LOW_NIBBLE_MASK: Int = 0x0F

    fun collectSafeDiagnostics(isDefaultSmsApp: Boolean): SafeDeviceDiagnostics {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val combinedModel = when {
            manufacturer.isEmpty() && model.isEmpty() -> "Android Device"
            manufacturer.isEmpty() -> model
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
        return SafeDeviceDiagnostics(
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            androidRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { "Unknown" },
            sdkInt = Build.VERSION.SDK_INT,
            deviceModel = combinedModel,
            isDefaultSmsApp = isDefaultSmsApp
        )
    }

    fun formatIssueTitle(type: FeedbackType, rawTitle: String): String {
        val cleaned = rawTitle.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) {
            return "${type.titlePrefix}${type.displayLabel}"
        }
        return if (cleaned.startsWith("[")) cleaned else "${type.titlePrefix}$cleaned"
    }

    fun buildFormattedIssueBody(
        type: FeedbackType,
        rawDescription: String,
        includeDiagnostics: Boolean,
        diagnostics: SafeDeviceDiagnostics,
        includeScreenshotPlaceholder: Boolean = true,
        hasLocalScreenshotPicked: Boolean = false
    ): String = buildString {
        val cleanedDesc = rawDescription.trim()
        appendLine("### ${type.displayLabel}")
        if (cleanedDesc.isNotEmpty()) {
            appendLine(cleanedDesc)
        } else {
            appendLine("_Describe your ${type.displayLabel.lowercase()} here._")
        }

        if (includeScreenshotPlaceholder) {
            appendLine()
            appendLine("### Screenshot (Optional)")
            if (hasLocalScreenshotPicked) {
                appendLine(
                    "_(Tap GitHub's **Attach files / image** button above or below this box to upload your selected screenshot — please blur sensitive SMS details first.)_"
                )
            } else {
                appendLine("_(Attach a screenshot here if helpful — please blur sensitive SMS details first.)_")
            }
        }

        if (includeDiagnostics) {
            appendLine()
            append(diagnostics.toMarkdownBlock())
        }
    }.trimEnd()

    fun buildPlainTextReport(
        type: FeedbackType,
        rawTitle: String,
        rawDescription: String,
        includeDiagnostics: Boolean,
        diagnostics: SafeDeviceDiagnostics
    ): String = buildString {
        appendLine(formatIssueTitle(type, rawTitle))
        appendLine()
        append(
            buildFormattedIssueBody(
                type = type,
                rawDescription = rawDescription,
                includeDiagnostics = includeDiagnostics,
                diagnostics = diagnostics,
                includeScreenshotPlaceholder = false
            )
        )
    }.trimEnd()

    fun buildGitHubNewIssueUrl(
        type: FeedbackType,
        rawTitle: String,
        rawDescription: String,
        includeDiagnostics: Boolean,
        diagnostics: SafeDeviceDiagnostics,
        hasLocalScreenshotPicked: Boolean = false,
        maxUrlLength: Int = MAX_GITHUB_URL_LENGTH
    ): GitHubIssueUrlResult {
        val formattedTitle = formatIssueTitle(type, rawTitle)
        val fullBody = buildFormattedIssueBody(
            type = type,
            rawDescription = rawDescription,
            includeDiagnostics = includeDiagnostics,
            diagnostics = diagnostics,
            includeScreenshotPlaceholder = true,
            hasLocalScreenshotPicked = hasLocalScreenshotPicked
        )
        val basePrefix = buildString {
            append(GITHUB_ISSUES_NEW_URL)
            append("?labels=").append(percentEncodeQueryComponent(type.githubLabel))
            append("&title=").append(percentEncodeQueryComponent(formattedTitle))
            append("&body=")
        }
        val encodedFullBody = percentEncodeQueryComponent(fullBody)
        val fullUrl = basePrefix + encodedFullBody
        if (fullUrl.length <= maxUrlLength) {
            return GitHubIssueUrlResult(
                url = fullUrl,
                wasBodyTruncated = false,
                fullMarkdownReport = fullBody
            )
        }

        val encodedNotice = percentEncodeQueryComponent(TRUNCATION_NOTICE)
        val budgetForBody = (maxUrlLength - basePrefix.length - encodedNotice.length).coerceAtLeast(0)
        val trimmedEncodedBody = truncatePercentEncodedPrefix(encodedFullBody, budgetForBody)
        return GitHubIssueUrlResult(
            url = basePrefix + trimmedEncodedBody + encodedNotice,
            wasBodyTruncated = true,
            fullMarkdownReport = fullBody
        )
    }

    /**
     * Pure-Kotlin RFC-3986 UTF-8 percent encoder (zero `java.net.*` imports).
     */
    fun percentEncodeQueryComponent(input: String): String {
        val bytes = input.encodeToByteArray()
        val out = StringBuilder(bytes.size)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            if (isUnreservedByte(code)) {
                out.append(code.toChar())
            } else {
                out.append('%')
                out.append(HEX_DIGITS[(code ushr HIGH_NIBBLE_SHIFT) and LOW_NIBBLE_MASK])
                out.append(HEX_DIGITS[code and LOW_NIBBLE_MASK])
            }
        }
        return out.toString()
    }

    private fun isUnreservedByte(code: Int): Boolean =
        (code in 'A'.code..'Z'.code) ||
            (code in 'a'.code..'z'.code) ||
            (code in '0'.code..'9'.code) ||
            code == '-'.code ||
            code == '_'.code ||
            code == '.'.code ||
            code == '~'.code

    /**
     * Truncates a percent-encoded string cleanly without splitting a `%XX` escape
     * or a multi-byte UTF-8 sequence.
     */
    private fun truncatePercentEncodedPrefix(encoded: String, maxChars: Int): String {
        if (encoded.length <= maxChars) return encoded
        var end = maxChars
        // Avoid cutting mid-%XX triplet
        if (end >= 1 && encoded[end - 1] == '%') {
            end -= 1
        } else if (end >= 2 && encoded[end - 2] == '%') {
            end -= 2
        }
        // Avoid cutting inside UTF-8 continuation bytes (%80..%BF)
        while (end >= 3 && encoded[end - 3] == '%') {
            val byteVal = encoded.substring(end - 2, end).toIntOrNull(16) ?: break
            if ((byteVal and 0xC0) == 0x80) {
                end -= 3
            } else if ((byteVal and 0x80) != 0) {
                // Leading byte of a multi-byte sequence whose continuation bytes were cut off
                end -= 3
                break
            } else {
                break
            }
        }
        return encoded.substring(0, end.coerceAtLeast(0))
    }

    fun buildOpenUrlIntent(url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun buildShareFeedbackIntent(
        subject: String,
        body: String,
        screenshotUri: Uri? = null
    ): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            if (screenshotUri != null) {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, screenshotUri)
                clipData = ClipData.newRawUri("MySms Feedback Screenshot", screenshotUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
        }
        return Intent.createChooser(sendIntent, "Share MySms Feedback").apply {
            if (screenshotUri != null) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launchUrlSafely(context: Context, url: String): Boolean = runCatching {
        context.startActivity(buildOpenUrlIntent(url))
        true
    }.getOrDefault(false)

    fun launchShareFeedbackSafely(
        context: Context,
        subject: String,
        body: String,
        screenshotUri: Uri? = null
    ): Boolean = runCatching {
        context.startActivity(buildShareFeedbackIntent(subject, body, screenshotUri))
        true
    }.getOrDefault(false)
}
