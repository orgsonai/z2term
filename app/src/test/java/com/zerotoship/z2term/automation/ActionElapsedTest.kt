package com.zerotoship.z2term.automation

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionElapsedTest {
    @Test fun roundsBeforeSplitting() {
        assertEquals(ActionElapsed.Parts(0, 0, 0.0), ActionElapsed.parts(-5))
        assertEquals(ActionElapsed.Parts(0, 0, 20.1), ActionElapsed.parts(20_064))
        assertEquals(ActionElapsed.Parts(0, 1, 0.0), ActionElapsed.parts(59_960))
        assertEquals(ActionElapsed.Parts(1, 0, 0.0), ActionElapsed.parts(3_599_999))
        assertEquals(ActionElapsed.Parts(26, 3, 4.5), ActionElapsed.parts(((26 * 60 + 3) * 60 + 4) * 1000L + 500))
    }
}
