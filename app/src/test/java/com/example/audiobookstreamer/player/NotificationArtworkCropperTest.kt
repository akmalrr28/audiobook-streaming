package com.example.audiobookstreamer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class NotificationArtworkCropperTest {

    @Test
    fun `square cover cropped for wide notification preserves exact destination aspect ratio`() {
        val crop = NotificationArtworkCropper.computeCenterCropRect(
            srcWidth = 320,
            srcHeight = 320,
            dstWidth = 720,
            dstHeight = 256,
            verticalBias = 0.36f
        )

        assertEquals(0, crop.left)
        assertEquals(320, crop.right)
        assertTrue(crop.top >= 0 && crop.bottom <= 320)

        val expectedAspect = 720f / 256f
        val actualAspect = crop.width.toFloat() / crop.height.toFloat()
        assertTrue(
            "Expected zero stretch (expected=$expectedAspect, actual=$actualAspect)",
            abs(expectedAspect - actualAspect) < 0.05f
        )
    }

    @Test
    fun `ultra-wide source image crops left and right symmetrically`() {
        val crop = NotificationArtworkCropper.computeCenterCropRect(
            srcWidth = 1000,
            srcHeight = 200,
            dstWidth = 720,
            dstHeight = 256
        )

        assertEquals(0, crop.top)
        assertEquals(200, crop.bottom)
        assertTrue(abs(crop.left - (1000 - crop.right)) <= 1)
        val expectedAspect = 720f / 256f
        val actualAspect = crop.width.toFloat() / crop.height.toFloat()
        assertTrue(abs(expectedAspect - actualAspect) < 0.05f)
    }

    @Test
    fun `vertical bias frames upper-middle of portrait cover`() {
        val upperCrop = NotificationArtworkCropper.computeCenterCropRect(
            srcWidth = 300,
            srcHeight = 500,
            dstWidth = 720,
            dstHeight = 128,
            verticalBias = 0.25f
        )
        val lowerCrop = NotificationArtworkCropper.computeCenterCropRect(
            srcWidth = 300,
            srcHeight = 500,
            dstWidth = 720,
            dstHeight = 128,
            verticalBias = 0.75f
        )
        assertTrue(upperCrop.top < lowerCrop.top)
        assertEquals(upperCrop.height, lowerCrop.height)
    }
}
