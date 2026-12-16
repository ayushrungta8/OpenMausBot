package com.openmausbot.companion.ui

import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotOverview
import com.openmausbot.companion.core.Markdown
import com.openmausbot.companion.core.MarkdownBlock
import com.openmausbot.companion.core.Session

internal enum class BrowserCapabilityState { AVAILABLE, UNAVAILABLE, UNKNOWN }

internal data class BrowserCapability(
    val state: BrowserCapabilityState,
    val value: String,
    val detail: String,
)

internal enum class ComputerPreference { AUTO, CLOUD, CLOUD_VPS, LOCAL_VM, THIS_COMPUTER, BROWSER_ONLY, OFF, UNKNOWN }

internal data class ComputerCapability(
    val preference: ComputerPreference,
    val value: String,
    val detail: String,
)

internal data class OverviewFailure(
    val title: String,
    val message: String,
    val nextStep: String?,
    val canRetry: Boolean,
)

internal object OverviewRules {
    fun title(name: String): String = if (name.isBlank()) "Bot overview" else "What $name does"

    private val comments = Regex("""<!--[\s\S]*?(?:-->|$)""")
    private val profileHistory = Regex("""^([a-zA-Z][a-zA-Z0-9_]*): .+ → .+$""")
    private const val COMPUTER_PREFIX = "Computer preference: "
    private const val BROWSER_LINE = "Has the built-in browser."

    /** The desktop may include document metadata or end the excerpt at a heading. */
    fun instructions(source: String): String = Markdown.blocks(source.replace(comments, ""))
        .mapNotNull { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> block.text
                is MarkdownBlock.Bullet -> block.text
                is MarkdownBlock.Ordered -> block.text
                is MarkdownBlock.Quote -> block.text
                else -> null
            }
        }
        .map { InlineMarkdown.plain(InlineMarkdown.parse(it)).trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ")

    fun changeSummary(summary: String): String {
        val clean = summary.trim()
        val field = profileHistory.matchEntire(clean)?.groupValues?.get(1) ?: return clean
        return when (field) {
            "soul" -> "Standing instructions updated"
            "name" -> "Name updated"
            "title" -> "Title updated"
            "description" -> "Description updated"
            "cwd" -> "Working folder updated"
            "notifications" -> "Notification preference updated"
            "speakReplies" -> "Spoken replies preference updated"
            else -> "Profile setting updated"
        }
    }

    fun browserCapability(overview: BotOverview?): BrowserCapability {
        if (overview == null) {
            return BrowserCapability(
                state = BrowserCapabilityState.UNKNOWN,
                value = "Couldn’t check",
                detail = "Load the overview while connected to check whether this bot can use its built-in browser.",
            )
        }
        val available = overview.reaches.any { it.trim().equals(BROWSER_LINE, ignoreCase = true) }
        return if (available) {
            BrowserCapability(
                state = BrowserCapabilityState.AVAILABLE,
                value = "Available",
                detail = "This bot can use its built-in browser during chats.",
            )
        } else {
            BrowserCapability(
                state = BrowserCapabilityState.UNAVAILABLE,
                value = "Not available",
                detail = "This bot can’t use the built-in browser.",
            )
        }
    }

    fun computerCapability(overview: BotOverview?, bot: Bot?): ComputerCapability {
        val line = overview?.reaches?.firstOrNull { it.startsWith(COMPUTER_PREFIX, ignoreCase = true) }
        if (line != null) {
            val raw = line.substring(COMPUTER_PREFIX.length).trim().removeSuffix(".").trim()
            return parseComputerLine(raw, bot)
        }
        if (overview != null) {
            return ComputerCapability(
                preference = ComputerPreference.OFF,
                value = "No computer",
                detail = "This bot can’t use a computer.",
            )
        }
        return ComputerPolicy.capabilityForBot(bot)
    }

    private fun parseComputerLine(raw: String, bot: Bot?): ComputerCapability {
        val lower = raw.lowercase()
        val unavailable = lower.contains("isn't available on my cloud") || lower.contains("isn’t available on my cloud")
        return when {
            lower.startsWith("cloud computer") -> if (bot?.cloudBackend == "vps") {
                ComputerCapability(
                    preference = ComputerPreference.CLOUD_VPS,
                    value = "Cloud computer (VPS)",
                    detail = "Preview only. This server can’t open a live desktop for a VPS-backed bot.",
                )
            } else {
                ComputerCapability(
                    preference = ComputerPreference.CLOUD,
                    value = "Cloud computer",
                    detail = "The bot works on its cloud desktop.",
                )
            }
            lower.startsWith("local vm") -> ComputerCapability(
                preference = ComputerPreference.LOCAL_VM,
                value = "Local VM",
                detail = if (unavailable) "Not available on My Cloud." else "The bot works in a local virtual machine.",
            )
            lower.startsWith("this computer") -> ComputerCapability(
                preference = ComputerPreference.THIS_COMPUTER,
                value = "This computer",
                detail = if (unavailable) "Not available on My Cloud." else "The bot works on the paired computer.",
            )
            lower.startsWith("browser only") -> ComputerCapability(
                preference = ComputerPreference.BROWSER_ONLY,
                value = "Browser only",
                detail = "The bot uses the built-in browser instead of a computer.",
            )
            lower.startsWith("auto") -> ComputerCapability(
                preference = ComputerPreference.AUTO,
                value = "Auto",
                detail = "A computer is chosen when a task starts.",
            )
            else -> ComputerCapability(
                preference = ComputerPreference.UNKNOWN,
                value = lineDisplay(raw),
                detail = "The computer reported this preference.",
            )
        }
    }

    private fun lineDisplay(raw: String): String = raw.replaceFirstChar { it.uppercase() }

    /** The computer's preference lines have their own section; keep the remaining reach list concise. */
    fun otherReaches(reaches: List<String>): List<String> = reaches.filterNot { line ->
        line.startsWith(COMPUTER_PREFIX, ignoreCase = true) || line.trim().equals(BROWSER_LINE, ignoreCase = true)
    }

    fun loadFailure(status: Session.Status, error: Throwable?): OverviewFailure {
        val response = error as? APIError.Status
        val reason = error?.message?.trim()?.takeIf { it.isNotEmpty() }
        val lower = reason?.lowercase().orEmpty()
        return when {
            response?.code == 401 || status == Session.Status.Unauthorized -> OverviewFailure(
                title = "This phone is no longer paired",
                message = "The computer removed this phone’s pairing, so it can’t load the overview.",
                nextStep = "Open Settings → Connection on this phone and pair it again from Phone settings on your computer.",
                canRetry = false,
            )
            status == Session.Status.Unpaired -> OverviewFailure(
                title = "This phone isn’t paired",
                message = "Pair this phone with your computer to load the overview.",
                nextStep = "Open Settings → Connection on this phone and pair it from Phone settings on your computer.",
                canRetry = false,
            )
            status is Session.Status.Offline -> OverviewFailure(
                title = "Can’t reach your computer",
                message = reason ?: status.message,
                nextStep = "Check that your computer is on and connected, then try again.",
                canRetry = true,
            )
            status == Session.Status.Connecting -> OverviewFailure(
                title = "Still connecting to your computer",
                message = "The overview will load once this phone reaches your computer.",
                nextStep = "Wait for the connection in Settings → Connection, then try again.",
                canRetry = true,
            )
            response?.code == 403 -> OverviewFailure(
                title = "This pairing can’t load the overview",
                message = if (lower.contains("lacks the admin scope")) {
                    "This pairing does not have owner or admin access to the overview."
                } else {
                    reason ?: "The computer refused access to the overview."
                },
                nextStep = "Open the bot’s overview in OpenMausBot on your computer. To use it on this phone, check that your pairing in Settings → Connection is with your own computer.",
                canRetry = false,
            )
            response?.code == 404 && lower.contains("no such bot") -> OverviewFailure(
                title = "This bot is no longer on your computer",
                message = reason ?: "The bot was removed or is no longer visible to this phone.",
                nextStep = "Go back and choose another bot.",
                canRetry = false,
            )
            response?.code == 404 -> OverviewFailure(
                title = "Overview unavailable on this computer",
                message = reason ?: "The computer didn’t provide an overview.",
                nextStep = "Update OpenMausBot on your computer, then open this bot again.",
                canRetry = false,
            )
            reason != null -> OverviewFailure(
                title = "Couldn’t load the overview",
                message = reason,
                nextStep = "Try again in a moment. If it keeps failing, check the connection to your computer.",
                canRetry = true,
            )
            else -> OverviewFailure(
                title = "Couldn’t load the overview",
                message = "The computer didn’t send an overview for this bot.",
                nextStep = "Try again in a moment. If it keeps failing, check the connection to your computer.",
                canRetry = true,
            )
        }
    }

    const val EMPTY_DOES: String = "Nothing scheduled or learned yet."
    const val EMPTY_RECENT: String = "No changes recorded yet."
    const val FAILED: String = "Overview unavailable"

    const val WHO: String = "About"
    const val ACCESS: String = "Browser and computer"
    const val BROWSER: String = "Built-in browser"
    const val COMPUTER: String = "Computer"
    const val DOES: String = "What it does"
    const val REACHES: String = "Can reach"
    const val WONT: String = "Won't"
    const val RECENT: String = "Recent changes"
}
