package com.openmausbot.companion.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** One widget a bot pinned for the phone's home screen, listed by GET /api/home-widgets. */
@Serializable
data class HomeWidget(
    val id: String,
    val botId: String,
    val threadId: String,
    val title: String,
    val size: String = "medium",
    val root: JsonElement = JsonObject(emptyMap()),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class HomeWidgetList(val widgets: List<HomeWidget> = emptyList())

val List<HomeWidget>.newest: HomeWidget?
    get() = maxWithOrNull(compareBy<HomeWidget> { it.updatedAt }.thenBy { it.createdAt })
