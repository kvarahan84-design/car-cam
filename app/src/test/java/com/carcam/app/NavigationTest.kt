package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    // A made-up route: about 1 km north, then right and about 700 m east.
    private val answer = """{"code":"Ok","routes":[{"distance":1700,"duration":170,"legs":[{"steps":[
      {"name":"First Street","distance":1000,"duration":100,"maneuver":{"type":"depart"},
       "geometry":{"coordinates":[[10.0,50.0],[10.0,50.0045],[10.0,50.009]]}},
      {"name":"Second Road","distance":700,"duration":70,"maneuver":{"type":"turn","modifier":"right"},
       "geometry":{"coordinates":[[10.0,50.009],[10.01,50.009]]}},
      {"name":"Second Road","distance":0,"duration":0,"maneuver":{"type":"arrive"},
       "geometry":{"coordinates":[[10.01,50.009],[10.01,50.009]]}}]}]}]}"""

    private val route = Route.parse(answer)

    @Test fun readsTheTurns() {
        assertEquals(listOf("Head out on First Street", "Turn right onto Second Road", "Arrive at your destination"),
            route.steps.map { it.instruction })
        assertEquals(1002.0, route.steps[1].at, 3.0)
        assertEquals(90f, route.steps[1].angle)
    }

    @Test fun followsTheCar() {
        val progress = Follower(route).at(50.0045, 10.0001)
        assertEquals(1, progress.step)
        assertEquals(501.0, progress.toStep, 3.0)
        assertEquals(120.0, progress.secondsLeft, 2.0)
        assertEquals(7.0, progress.offBy, 1.0)
    }

    @Test fun noticesAWrongTurn() {
        assertTrue(Follower(route).at(50.0045, 10.003).offBy > 100)
    }

    @Test fun saysEachTurnTwiceAtMost() {
        val announcer = Announcer { Units(false) }
        fun at(toStep: Double) = announcer.say(route, Progress(1, toStep, toStep, 0.0, 0.0), 10f)
        assertNull(at(600.0))
        assertEquals("In 300 metres, turn right onto Second Road", at(300.0))
        assertNull(at(200.0))
        assertEquals("Turn right onto Second Road", at(50.0))
        assertNull(at(20.0))
    }

    @Test fun saysDistancesInTheChosenUnits() {
        assertEquals("0.5 mi", Units(true).short(800.0))
        assertEquals("350 ft", Units(true).short(105.0))
        assertEquals("1.2 kilometres", Units(false).spoken(1200.0))
    }
}
