package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ListOrderTest {
    /** Date, then size. */
    private val videos = listOf(1L to 50L, 3L to 10L, 2L to 90L)

    private fun dates(order: ListOrder) = order.arrange(videos, { it.first }, { it.second }).map { it.first }

    @Test fun latestFirstUntilTappedToTurnItRound() {
        assertEquals(listOf(3L, 2L, 1L), dates(ListOrder()))
        assertEquals(listOf(1L, 2L, 3L), dates(ListOrder().tapped(SortBy.DATE)))
    }

    @Test fun sizeStartsWithTheBiggest() {
        val bySize = ListOrder().tapped(SortBy.SIZE)
        assertEquals(listOf(2L, 1L, 3L), dates(bySize))
        assertEquals(listOf(3L, 1L, 2L), dates(bySize.tapped(SortBy.SIZE)))
    }

    @Test fun aGroupIsTickedWholeAndUntickedWhole() {
        val some = setOf("a", "x")
        val all = Ticks.toggle(some, listOf("a", "b"))
        assertEquals(setOf("a", "b", "x"), all)
        assertEquals(setOf("x"), Ticks.toggle(all, listOf("a", "b")))
        assertEquals(some, Ticks.toggle(some, emptyList()))
    }
}
