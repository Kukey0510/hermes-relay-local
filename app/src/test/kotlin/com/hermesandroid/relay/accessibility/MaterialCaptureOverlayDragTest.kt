package com.hermesandroid.relay.accessibility

import org.junit.Assert.assertEquals
import org.junit.Test

class MaterialCaptureOverlayDragTest {
    @Test fun forwardFramesReturnNewLayoutCoordinatesWithoutRepeatingTheAnchor() {
        var layoutX = recorderDragDelta(240f, 10f, 25f, 0, 900, 7, 7)
        assertEquals(255f, layoutX, 0f)
        layoutX = recorderDragDelta(layoutX, 25f, 35f, 0, 900, 7, 7)
        assertEquals(265f, layoutX, 0f)
    }

    @Test fun secondFingerDoesNotMoveOrCancelTheFirstFinger() {
        var layoutX = recorderDragDelta(240f, 10f, 25f, 0, 900, 7, 7)
        layoutX = recorderDragDelta(layoutX, 0f, 500f, 0, 900, 7, 8)
        assertEquals(255f, layoutX, 0f)
        layoutX = recorderDragDelta(layoutX, 25f, 30f, 0, 900, 7, 7)
        assertEquals(260f, layoutX, 0f)
    }

    @Test fun rightAndLeftBoundsClampCoordinatesWithoutAccumulatingOvershoot() {
        var layoutX = recorderDragDelta(880f, 0f, 50f, 0, 900)
        assertEquals(900f, layoutX, 0f)
        layoutX = recorderDragDelta(layoutX, 50f, 70f, 0, 900)
        assertEquals(900f, layoutX, 0f)
        layoutX = recorderDragDelta(layoutX, 70f, 60f, 0, 900)
        assertEquals(890f, layoutX, 0f)
        assertEquals(0f, recorderDragDelta(15f, 100f, 0f, 0, 900), 0f)
    }

    @Test fun verticalBoundsRespectTopAndBottomInsets() {
        assertEquals(24f, recorderDragDelta(29f, 10f, 0f, 24, 800), 0f)
        assertEquals(800f, recorderDragDelta(790f, 10f, 60f, 24, 800), 0f)
    }

    @Test fun stationaryPointerLeavesTheLayoutCoordinateUnchanged() {
        assertEquals(265f, recorderDragDelta(265f, 30f, 30f, 0, 900), 0f)
    }

    @Test fun fractionalFramesAccumulateBeforeWindowCoordinatesAreRounded() {
        var layoutX = recorderDragDelta(240f, 10f, 10.25f, 0, 900)
        layoutX = recorderDragDelta(layoutX, 10.25f, 10.75f, 0, 900)
        assertEquals(240.75f, layoutX, 0f)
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
