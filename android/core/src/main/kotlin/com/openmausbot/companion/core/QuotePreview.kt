package com.openmausbot.companion.core

data class QuoteReturnState(
    val threadId: String? = null,
    val anchorMessageId: String? = null,
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0,
    val followingLatest: Boolean = true,
)

data class QuotePreviewState(
    val quote: MessageQuote,
    val resolved: ResolvedQuote? = null,
    val messages: List<Message> = emptyList(),
    val hasMore: Boolean = false,
    val returnState: QuoteReturnState = QuoteReturnState(),
    val loadingOlder: Boolean = false,
) {
    val loading: Boolean get() = resolved == null
    val source: ResolvedQuote.Available? get() = resolved as? ResolvedQuote.Available
    val targetMessageId: String get() = quote.messageId

    val highlightedMessage: Message?
        get() {
            val available = source ?: return null
            return Message(
                id = available.messageId,
                role = if (available.role == Message.Role.USER) Message.Role.USER else Message.Role.BOT,
                kind = Message.Kind.TEXT,
                at = available.at,
                text = available.text,
            )
        }

    fun withResolved(next: ResolvedQuote): QuotePreviewState =
        if (next is ResolvedQuote.Available) {
            copy(
                quote = MessageQuote(next.threadId, next.messageId, next.kind),
                resolved = next,
            )
        } else {
            copy(resolved = next)
        }

    fun withOpeningPage(page: ThreadPage): QuotePreviewState {
        val available = source
        val fallback = if (available != null && page.messages.none { it.id == available.messageId }) {
            listOf(highlightedMessage ?: return this)
        } else {
            emptyList()
        }
        return copy(
            messages = (page.messages + fallback).distinctBy(Message::id),
            hasMore = page.hasMore == true,
        )
    }

    fun prependPage(page: ThreadPage): QuotePreviewState = copy(
        messages = (page.messages + messages).distinctBy(Message::id),
        hasMore = page.hasMore == true,
    )
}
