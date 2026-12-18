package com.gullycricket

import com.gullycricket.platform.ImageNormalizer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

class ImageNormalizerTest {
    private fun png(w:Int,h:Int):ByteArray=ByteArrayOutputStream().also{ImageIO.write(BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB),"png",it)}.toByteArray()
    @Test fun resizesAndEncodesJpeg() {
        val photo=ImageNormalizer.normalize(png(1600,800))
        assertEquals(1024,photo.width);assertEquals(512,photo.height)
        assertEquals(1024,ImageIO.read(ByteArrayInputStream(photo.bytes)).width)
        assertEquals(0xff,photo.bytes[0].toInt() and 255)
        assertEquals(0xd8,photo.bytes[1].toInt() and 255)
    }
    @Test fun rejectsInvalidAndOversizedDimensions() {
        assertThrows(IllegalArgumentException::class.java){ImageNormalizer.normalize(byteArrayOf(1,2,3))}
        assertThrows(IllegalArgumentException::class.java){ImageNormalizer.normalize(png(4097,1))}
    }
}
