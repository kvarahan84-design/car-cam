package com.carcam.app

enum class SortBy(val label: String) { DATE("Date"), SIZE("Size") }

/** How the list of videos is ordered: latest first until asked otherwise. */
data class ListOrder(val by: SortBy = SortBy.DATE, val ascending: Boolean = false) {
    /** Tapping the order in use turns it round; another starts from the newest or biggest. */
    fun tapped(on: SortBy) = if (on == by) copy(ascending = !ascending) else ListOrder(on)

    fun <T> arrange(items: List<T>, date: (T) -> Long, size: (T) -> Long): List<T> {
        val key = if (by == SortBy.DATE) date else size
        return if (ascending) items.sortedBy { key(it) } else items.sortedByDescending { key(it) }
    }
}

object Ticks {
    /** Ticks the whole of [group], or unticks it if all of it was ticked already. */
    fun toggle(ticked: Set<String>, group: Collection<String>): Set<String> =
        if (group.isNotEmpty() && ticked.containsAll(group)) ticked - group.toSet() else ticked + group
}
