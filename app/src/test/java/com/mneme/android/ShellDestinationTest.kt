package com.mneme.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShellDestinationTest {
    @Test
    fun launchStartsOnCapture() {
        assertEquals(ShellDestination.CAPTURE, ShellDestination.start)
    }

    @Test
    fun backFromCaptureFallsThroughToAndroid() {
        assertNull(ShellDestination.CAPTURE.backTarget)
    }

    @Test
    fun backFromEveryOtherTabReturnsDirectlyToCapture() {
        val secondaryTabs = listOf(
            ShellDestination.LIBRARY,
            ShellDestination.RECALL,
            ShellDestination.SETTINGS,
        )
        secondaryTabs.forEach { destination ->
            assertEquals(destination.name, ShellDestination.CAPTURE, destination.backTarget)
        }
    }
}
