package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class FavouriteTest {
    private val shop = Place("Coffee Shop", "1 Example Road, Springfield", 10.0, 10.0)
    private val branch = Place("Coffee Shop", "9 Other Road, Springfield", 10.05, 10.0)

    @Test fun starringAddsAndStarringAgainRemoves() {
        val both = Places.toggled(Places.toggled(emptyList(), shop), branch)
        assertEquals(listOf(shop, branch), both)
        // Worded differently by another lookup, a few metres off.
        assertEquals(listOf(branch), Places.toggled(both, shop.copy(name = "coffee shop", detail = "Springfield", lat = 10.00005)))
    }
}
