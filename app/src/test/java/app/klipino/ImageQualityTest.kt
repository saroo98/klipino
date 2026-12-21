package app.klipino

import app.klipino.client.imageFit
import app.klipino.client.imageSample
import app.klipino.client.imageStill
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class ImageQualityTest {
    @Test fun aPictureWithinTheLimitKeepsItsSize() {
        assertEquals(1920 to 1080,imageFit(1920,1080,2560))
        assertEquals(2560 to 1440,imageFit(2560,1440,2560))
        assertEquals(1 to 1,imageFit(1,1,1600))
        // Never enlarged, whatever its shape.
        assertEquals(300 to 2000,imageFit(300,2000,2560))
    }
    @Test fun aLargerPictureIsReducedInItsOwnProportions() {
        assertEquals(2560 to 1920,imageFit(4000,3000,2560))
        assertEquals(1920 to 2560,imageFit(3000,4000,2560))
        assertEquals(1600 to 1200,imageFit(4000,3000,1600))
        assertEquals(1600 to 1600,imageFit(5000,5000,1600))
        // The longest side lands on the limit exactly; the other is rounded, never to nothing.
        assertEquals(2560 to 1707,imageFit(6000,4000,2560))
        assertEquals(2560 to 1,imageFit(30000,2,2560))
        assertEquals(1 to 1600,imageFit(3,20000,1600))
    }
    @Test fun noLimitChangesNothing() {
        assertEquals(9000 to 7000,imageFit(9000,7000,0))
        assertEquals(1,imageSample(9000,7000,0))
    }
    @Test fun decodingThinsAHugePictureButNeverBelowTheLimit() {
        // Within twice the limit: decoded whole, then reduced once with smoothing.
        assertEquals(1,imageSample(4000,3000,2560))
        assertEquals(1,imageSample(5119,100,2560))
        assertEquals(2,imageSample(5120,100,2560))
        assertEquals(2,imageSample(4000,3000,1600))
        assertEquals(4,imageSample(12000,9000,2560))
        assertEquals(8,imageSample(3000,16000,1600))
        assertEquals(1,imageSample(800,600,1600))
        // What comes out of the decoder is at least the limit on its longest side, and under twice the limit.
        for(side in listOf(2560,2561,5119,5120,9999,16384,40000)) for(limit in listOf(1600,2560)) {
            val decoded=side/imageSample(side,side/3,limit)
            assertTrue("$side at $limit",decoded>=limit && decoded<limit*2)
            val (width,height)=imageFit(decoded,decoded/3,limit)
            assertEquals(limit,width);assertTrue(height in 1..limit)
        }
    }

    private fun bytes(fill:DataOutputStream.()->Unit)=ByteArrayOutputStream().also { DataOutputStream(it).fill() }.toByteArray().inputStream()
    private fun DataOutputStream.name(value:String)=write(value.toByteArray(Charsets.ISO_8859_1))
    private fun png(vararg parts:String)=bytes {
        write(byteArrayOf(0x89.toByte(),'P'.code.toByte(),'N'.code.toByte(),'G'.code.toByte(),13,10,26,10))
        parts.forEach { part -> writeInt(5);name(part);write(ByteArray(5));writeInt(0) }
    }
    private fun webp(first:String,flags:Int=0)=bytes { name("RIFF");writeInt(0);name("WEBP");name(first);writeInt(10);write(flags);write(ByteArray(9)) }
    private fun heif(vararg brands:String)=bytes { writeInt(16+4*(brands.size-1));name("ftyp");name(brands[0]);writeInt(0);brands.drop(1).forEach { name(it) } }

    @Test fun aPictureThatMovesIsToldFromAStillOne() {
        assertTrue(imageStill("image/jpeg",bytes {}))
        assertTrue(imageStill("image/png",png("IHDR","iCCP","IDAT","IEND")))
        assertFalse(imageStill("image/png",png("IHDR","acTL","IDAT","IEND")))
        assertTrue(imageStill("image/webp",webp("VP8 ")))
        assertTrue(imageStill("image/webp",webp("VP8L")))
        assertTrue(imageStill("image/webp",webp("VP8X",0x10)))
        assertFalse(imageStill("image/webp",webp("VP8X",0x12)))
        assertTrue(imageStill("image/heif",heif("heic","mif1","heic")))
        assertFalse(imageStill("image/heif",heif("heic","mif1","msf1")))
        assertTrue(imageStill("image/avif",heif("avif","mif1","miaf")))
        assertFalse(imageStill("image/avif",heif("avis","avif","msf1")))
    }
    @Test fun whatCannotBeReadOrIsNotKnownIsLeftAsCopied() {
        assertFalse(imageStill("image/gif",bytes { name("GIF89a") }))
        assertFalse(imageStill("image/bmp",bytes { name("BM") }))
        assertFalse(imageStill(null,bytes {}))
        // Cut short before the answer.
        assertFalse(imageStill("image/png",png("IHDR")))
        assertFalse(imageStill("image/webp",bytes { name("RIFF") }))
        assertFalse(imageStill("image/heif",bytes { writeInt(8);name("free") }))
    }
}
