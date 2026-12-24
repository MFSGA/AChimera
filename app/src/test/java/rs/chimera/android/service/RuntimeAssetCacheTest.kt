package rs.chimera.android.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry

class RuntimeAssetCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun reusesMatchingFilesAndRepairsMissingTruncatedOrCorruptData() {
        val target = folder.newFile("test.dat")
        var opens = 0
        fun install(value: String) {
            RuntimeAssetCache.install(target, entry(value)) {
                opens++
                value.byteInputStream()
            }
            assertEquals(value, target.readText())
        }

        install("first")
        install("first")
        assertEquals(1, opens)
        target.writeText("wrong")
        install("first")
        target.writeText("f")
        install("first")
        target.delete()
        install("first")
        install("newer")
        assertEquals(5, opens)
    }

    @Test
    fun failedReplacementKeepsOldFileAndRemovesTemporaryOutput() {
        val target = folder.newFile("test.dat").apply { writeText("previous") }
        assertThrows(IllegalStateException::class.java) {
            RuntimeAssetCache.install(target, entry("correct")) { "corrupt".byteInputStream() }
        }
        assertThrows(IOException::class.java) {
            RuntimeAssetCache.install(target, entry("correct")) { throw IOException("read failed") }
        }
        assertEquals("previous", target.readText())
        assertEquals(listOf(target), folder.root.listFiles()!!.toList())
    }

    private fun entry(value: String) = ZipEntry("test.dat").apply {
        size = value.toByteArray().size.toLong()
        crc = CRC32().apply { update(value.toByteArray()) }.value
    }
}
