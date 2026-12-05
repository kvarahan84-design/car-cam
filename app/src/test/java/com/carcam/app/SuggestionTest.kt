package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestionTest {
    @Test fun readsNamedPlacesAndPlainAddresses() {
        val answer = """{"features":[
          {"properties":{"name":"Town Hall","housenumber":"1","street":"Main Street","city":"Sampletown","country":"Nowhere"},
           "geometry":{"coordinates":[-45.5,12.25]}},
          {"properties":{"housenumber":"7","street":"Side Road","city":"Sampletown"},"geometry":{"coordinates":[1,2]}},
          {"properties":{"city":"Nameless"},"geometry":{"coordinates":[1,2]}}]}"""
        val found = Places.parseSuggestions(answer)
        assertEquals(listOf("Town Hall", "7 Side Road"), found.map { it.name })
        assertEquals("1 Main Street, Sampletown, Nowhere", found[0].detail)
        assertEquals("Sampletown", found[1].detail)
        assertEquals(12.25, found[0].lat, 0.0)
    }

    @Test fun matchingNamesComeFirstNearestAtTheTop() {
        val far = Place("Starbucks", "far", 1.0, 0.0)
        val close = Place("Starbucks", "close", 0.01, 0.0)
        val other = Place("All Star Pizza", "", 0.0, 0.0)
        val here = Fix(0, 0.0, 0.0, 0f, null, 5f)
        assertEquals(listOf(close, far, other), Places.rank("star bucks", listOf(other, far, close), here))
    }

    @Test fun copiedAddressBecomesOneLine() {
        val copied = listOf("Joe's Diner", "12 Main St,", "", "  Springfield ", "https://maps.example/x")
        assertEquals("Joe's Diner, 12 Main St, Springfield", Places.tidy(copied.joinToString(System.lineSeparator())))
        assertEquals("", Places.tidy("   "))
    }

    @Test fun canStaySilentUntilTheTurn() {
        val route = Route(listOf(Point(0.0, 0.0), Point(0.01, 0.0)),
            listOf(Step("turn", "left", "A Road", 0, 1000.0, 0.0, 0.0)), 1000.0, 60.0)
        val announcer = Announcer { Units(false) }
        assertEquals(null, announcer.say(route, Progress(0, 200.0, 200.0, 0.0, 0.0), 10f, early = false))
        assertEquals("Turn left onto A Road", announcer.say(route, Progress(0, 40.0, 40.0, 0.0, 0.0), 10f, early = false))
    }
}
