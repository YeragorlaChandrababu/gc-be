package com.gullycricket.platform

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.roundToInt

data class NormalizedPhoto(val bytes:ByteArray,val width:Int,val height:Int)
object ImageNormalizer {
    const val MAX_UPLOAD=5*1024*1024
    fun normalize(input:ByteArray):NormalizedPhoto {
        require(input.isNotEmpty() && input.size<=MAX_UPLOAD){"Invalid upload size"}
        ImageIO.createImageInputStream(ByteArrayInputStream(input)).use { stream ->
            requireNotNull(stream)
            val readers=ImageIO.getImageReaders(stream)
            require(readers.hasNext()){"Unsupported image"}
            val reader=readers.next()
            try {
                require(reader.formatName.lowercase() in setOf("jpeg","jpg","png")){"Unsupported image format"}
                reader.setInput(stream,true,true)
                val w=reader.getWidth(0);val h=reader.getHeight(0)
                require(w in 1..4096 && h in 1..4096 && w.toLong()*h<=12000000){"Image dimensions exceed limit"}
                val src=reader.read(0)
                val scale=minOf(1.0,1024.0/maxOf(w,h))
                val width=(w*scale).roundToInt().coerceAtLeast(1)
                val height=(h*scale).roundToInt().coerceAtLeast(1)
                val target=BufferedImage(width,height,BufferedImage.TYPE_INT_RGB)
                val g=target.createGraphics()
                try {
                    g.color=Color.WHITE;g.fillRect(0,0,width,height)
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                    g.drawImage(src,0,0,width,height,null)
                } finally {g.dispose();src.flush()}
                val out=ByteArrayOutputStream()
                require(ImageIO.write(target,"jpeg",out)){"JPEG encoder unavailable"}
                target.flush()
                val bytes=out.toByteArray()
                require(bytes.size<=2097152){"Encoded image exceeds limit"}
                return NormalizedPhoto(bytes,width,height)
            } finally {reader.dispose()}
        }
    }
}
