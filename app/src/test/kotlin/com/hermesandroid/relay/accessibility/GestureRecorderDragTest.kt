package com.hermesandroid.relay.accessibility

import org.junit.Assert.assertEquals
import org.junit.Test

class GestureRecorderDragTest {
    @Test fun forwardFramesAccumulateOnlyPointerMovementAtNonzeroLayoutOffsets() {
        var translation = 0f
        translation += recorderDragDelta(10f, 25f, 240, translation, 0, 900, 7, 7)
        assertEquals(15f, translation, 0f)
        translation += recorderDragDelta(25f, 35f, 240, translation, 0, 900, 7, 7)
        assertEquals(25f, translation, 0f)
        // Releasing commits 240 + 25, rather than adding 240 again on each pointer frame.
        assertEquals(265f, 240 + translation, 0f)
    }

    @Test fun secondFingerDoesNotMoveOrCancelTheFirstFinger() {
        var translation = recorderDragDelta(10f, 25f, 240, 0f, 0, 900, 7, 7)
        translation += recorderDragDelta(0f, 500f, 240, translation, 0, 900, 7, 8)
        assertEquals(15f, translation, 0f)
        translation += recorderDragDelta(25f, 30f, 240, translation, 0, 900, 7, 7)
        assertEquals(20f, translation, 0f)
    }

    @Test fun rightAndLeftBoundsClampTranslationWithoutAccumulatingOvershoot() {
        var translation = recorderDragDelta(0f, 50f, 880, 0f, 0, 900, 7, 7)
        assertEquals(20f, translation, 0f)
        assertEquals(0f, recorderDragDelta(50f, 70f, 880, translation, 0, 900, 7, 7), 0f)
        translation += recorderDragDelta(70f, 60f, 880, translation, 0, 900, 7, 7)
        assertEquals(10f, translation, 0f)
        assertEquals(-15f, recorderDragDelta(100f, 0f, 15, 0f, 0, 900, 7, 7), 0f)
    }

    @Test fun verticalBoundsRespectTopAndBottomInsets() {
        assertEquals(-5f, recorderDragDelta(10f, 0f, 29, 0f, 24, 800, 7, 7), 0f)
        assertEquals(10f, recorderDragDelta(10f, 60f, 790, 0f, 24, 800, 7, 7), 0f)
    }

    @Test fun stationaryPointerDoesNotRepeatLayoutOrTranslation() {
        assertEquals(0f, recorderDragDelta(30f, 30f, 240, 25f, 0, 900, 7, 7), 0f)
    }

    @Test fun snappingOnlyAppliesWithinTenPercentOfEitherEdge() {
        assertEquals(0, recorderSnapX(100, 956, 1000))
        assertEquals(101, recorderSnapX(101, 956, 1000))
        assertEquals(450, recorderSnapX(450, 956, 1000))
        assertEquals(855, recorderSnapX(855, 956, 1000))
        assertEquals(956, recorderSnapX(856, 956, 1000))
        assertEquals(956, recorderSnapX(956, 956, 1000))
        assertEquals(0, recorderSnapX(0, 0, 44))
    }
}
