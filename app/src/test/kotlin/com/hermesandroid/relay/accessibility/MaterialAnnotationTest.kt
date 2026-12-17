package com.hermesandroid.relay.accessibility

import com.hermesandroid.relay.network.upstream.models.MaterialAnnotation.Point
import com.hermesandroid.relay.network.upstream.models.MaterialAnnotation.Rect
import com.hermesandroid.relay.network.upstream.models.MaterialAnnotations
import com.hermesandroid.relay.network.upstream.models.MaterialShotMeta
import com.hermesandroid.relay.network.upstream.models.MaterialUpload
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaterialAnnotationTest {
    @Test fun landscapeImageUsesVerticalLetterboxAndRoundsToOriginalPixels() {
        val fit = MaterialImageFit(2460, 1080, 1230, 740)
        assertEquals(0.5f, fit.scale, 0f)
        assertEquals(100f, fit.offsetY, 0f)
        assertEquals(Point(123, 457), fit.toImage(61.3f, 328.3f))
        assertEquals(Point(0, 0), fit.toImage(-5f, 10f))
        assertEquals(Point(2459, 1079), fit.toImage(1230f, 740f))
    }

    @Test fun portraitImageUsesHorizontalLetterboxAndRoundTripsBoundaryPixels() {
        val fit = MaterialImageFit(1080, 2460, 1600, 1230)
        assertEquals(530f, fit.offsetX, 0f)
        assertEquals(Point(0, 40), fit.toImage(500f, 20f))
        assertEquals(Point(1079, 100), fit.toImage(1100f, 50f))
        val edge = Point(1079, 2459)
        assertEquals(edge, fit.toImage(fit.displayX(edge.x), fit.displayY(edge.y)))
    }

    @Test fun twoCornersCreateAPositiveRectInEitherOrder() {
        val topLeft = Point(10, 20)
        val bottomRight = Point(60, 60)
        assertEquals(Rect(10, 20, 50, 40), materialRect(topLeft, bottomRight))
        assertEquals(Rect(10, 20, 50, 40), materialRect(bottomRight, topLeft))
        assertNull(materialRect(topLeft, Point(10, 40)))
        assertNull(materialRect(topLeft, Point(30, 20)))
    }

    @Test fun uploadSerializesAnnotationKindsAndContractFieldNames() {
        val upload = MaterialUpload(
            game = "jc",
            shotId = "s20261217-093012-a1b2",
            meta = MaterialShotMeta(2460, 1080, 0, "com.example.game", "Example Phone"),
            ann = MaterialAnnotations(1, listOf(Point(123, 456), Rect(10, 20, 50, 40))),
            pngBase64 = "iVBORw0KGgo=",
        )
        val expected = Json.parseToJsonElement(
            """
            {
              "game": "jc",
              "shot_id": "s20261217-093012-a1b2",
              "meta": {"w": 2460, "h": 1080, "rotation": 0, "package": "com.example.game", "device": "Example Phone"},
              "ann": {"version": 1, "items": [
                {"kind": "point", "x": 123, "y": 456},
                {"kind": "rect", "x": 10, "y": 20, "w": 50, "h": 40}
              ]},
              "png_base64": "iVBORw0KGgo="
            }
            """.trimIndent(),
        )
        assertEquals(expected, Json.parseToJsonElement(Json.encodeToString(upload)))
    }

    @Test fun emptyAnnotationsSerializeAsAnEmptyArray() {
        val encoded = Json.encodeToString(MaterialAnnotations(1, emptyList()))
        assertEquals(Json.parseToJsonElement("""{"version":1,"items":[]}"""), Json.parseToJsonElement(encoded))
    }
}
