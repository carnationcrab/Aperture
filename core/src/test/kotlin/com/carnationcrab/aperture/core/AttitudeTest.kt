package com.carnationcrab.aperture.core

import org.junit.Assert.*
import org.junit.Test

class AttitudeTest {
    @Test fun roll() {
        assertEquals(0f, Attitude.roll(0f, 9.8f, 0f)!!, 0.01f)
        // Turned clockwise, the right-hand edge points down, so gravity's reaction lies along −x.
        assertEquals(90f, Attitude.roll(-9.8f, 0f, 0f)!!, 0.01f)
        assertNull("flat on a table", Attitude.roll(0.1f, 0.2f, 9.8f))
        assertNull("sensors switched off give zeros", Attitude.roll(0f, 0f, 0f))
    }

    @Test fun `way up does not flicker near the diagonal`() {
        assertEquals(0, Attitude.quarter(50f, 0))
        assertEquals(90, Attitude.quarter(70f, 0))
        assertEquals(90, Attitude.quarter(40f, 90))
        assertEquals(270, Attitude.quarter(-85f, 0))
        assertEquals(180, Attitude.quarter(178f, 90))
        assertEquals(90, Attitude.quarter(null, 90))
    }

    @Test fun tilt() {
        assertEquals(-2f, Attitude.tilt(88f), 0.01f)
        assertEquals(3f, Attitude.tilt(-177f), 0.01f)
    }

    @Test fun `picture rotation`() {
        assertEquals(90, Attitude.pictureRotation(90, 0, false))
        assertEquals(180, Attitude.pictureRotation(90, 90, false))
        assertEquals(0, Attitude.pictureRotation(90, 270, false))
        assertEquals(270, Attitude.pictureRotation(270, 0, true))
        assertEquals(180, Attitude.pictureRotation(270, 90, true))
    }

    @Test fun `preview points land on the sensor`() {
        // Back sensor turned 90°: the top right of the upright picture is the sensor's top left.
        assertEquals(0f to 0f, Attitude.toSensor(1f, 0f, 90, false))
        assertEquals(0f to 1f, Attitude.toSensor(0f, 0f, 90, false))
        // Front, 270°, mirrored.
        assertEquals(1f to 1f, Attitude.toSensor(0f, 0f, 270, true))
        assertEquals(0.5f to 0.5f, Attitude.toSensor(0.5f, 0.5f, 270, true))
    }

    @Test fun `and back again`() {
        for (turn in listOf(0, 90, 180, 270)) for (front in listOf(true, false)) {
            val (sx, sy) = Attitude.toSensor(0.2f, 0.7f, turn, front)
            val (x, y) = Attitude.toPreview(sx, sy, turn, front)
            assertEquals(0.2f, x, 1e-5f)
            assertEquals(0.7f, y, 1e-5f)
        }
    }

    @Test fun pitch() {
        assertEquals(0f, Attitude.pitch(0f, 9.8f, 0f), 0.01f)
        assertEquals("flat on a table, looking down", -90f, Attitude.pitch(0f, 0f, 9.8f), 0.01f)
    }
}
