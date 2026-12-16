package com.openmausbot.companion.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

sealed interface BrowserPreview {
    data object Loading : BrowserPreview
    data class Frame(val bytes: ByteArray) : BrowserPreview
    data object Closed : BrowserPreview
    data object Unavailable : BrowserPreview
    data object Offline : BrowserPreview
    data object PermissionDenied : BrowserPreview
}

internal fun pollBrowserPreview(request: suspend () -> BrowserPreview): Flow<BrowserPreview> = flow {
    emit(BrowserPreview.Loading)
    var retryMillis = 3_000L
    var previous: BrowserPreview = BrowserPreview.Loading
    while (currentCoroutineContext().isActive) {
        val preview = try {
            request()
        } catch (error: APIError.Status) {
            when (error.code) {
                401, 403 -> BrowserPreview.PermissionDenied
                404 -> {
                    emit(BrowserPreview.Unavailable)
                    return@flow
                }
                else -> BrowserPreview.Unavailable
            }
        } catch (_: APIError) {
            BrowserPreview.Offline
        }
        val changed = if (previous is BrowserPreview.Frame && preview is BrowserPreview.Frame) {
            !previous.bytes.contentEquals(preview.bytes)
        } else {
            previous != preview
        }
        if (changed) {
            emit(preview)
            previous = preview
        }
        when (preview) {
            BrowserPreview.PermissionDenied -> return@flow
            is BrowserPreview.Frame -> {
                retryMillis = 3_000L
                delay(1_500L)
            }
            else -> {
                delay(retryMillis)
                retryMillis = (retryMillis * 2).coerceAtMost(15_000L)
            }
        }
    }
}
