package com.openmausbot.companion.ui

import com.openmausbot.companion.core.Session

/** Per-connection calendar and task-list choices, stored as hidden ids so new items start visible. */
internal data class AgendaSelection(
    val hiddenCalendarIds: Set<String> = emptySet(),
    val hiddenTaskListIds: Set<String> = emptySet(),
) {
    fun isCalendarSelected(id: String): Boolean = id !in hiddenCalendarIds

    fun isTaskListSelected(id: String): Boolean = id !in hiddenTaskListIds

    fun toggleCalendar(id: String): AgendaSelection =
        copy(hiddenCalendarIds = hiddenCalendarIds.toggle(id))

    fun toggleTaskList(id: String): AgendaSelection =
        copy(hiddenTaskListIds = hiddenTaskListIds.toggle(id))
}

private fun Set<String>.toggle(value: String): Set<String> =
    if (value in this) this - value else this + value

internal object AgendaSelectionStore {
    private val remembered =
        java.util.WeakHashMap<Session, MutableMap<String?, AgendaSelection>>()

    fun get(session: Session): AgendaSelection = synchronized(remembered) {
        remembered[session]?.get(session.connection.value?.id) ?: AgendaSelection()
    }

    fun set(session: Session, selection: AgendaSelection) {
        synchronized(remembered) {
            val byConnection = remembered.getOrPut(session) { mutableMapOf() }
            byConnection[session.connection.value?.id] = selection
        }
    }
}

internal fun agendaToneFor(id: String, orderedIds: List<String>, first: StudioTone = StudioTone.VIOLET): StudioTone {
    val index = orderedIds.indexOf(id).takeIf { it >= 0 }
        ?: Math.floorMod(id.hashCode(), StudioTone.entries.size)
    return StudioTone.entries[Math.floorMod(first.ordinal + index, StudioTone.entries.size)]
}
