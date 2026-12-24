package rs.chimera.android.service

import java.io.File
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import java.util.zip.ZipEntry

internal object RuntimeAssetCache {
    private const val BUFFER_BYTES = 64 * 1024

    // The APK directory supplies the uncompressed size and CRC without inflating the asset.
    fun install(destination: File, entry: ZipEntry?, open: () -> InputStream) {
        if (
            entry != null &&
            destination.isFile &&
            destination.length() == entry.size &&
            destination.checksum() == entry.crc
        ) return

        val temporary = File.createTempFile(".${destination.name}-", ".tmp", destination.parentFile)
        try {
            val checksum = CRC32()
            val size = open().use { input ->
                CheckedOutputStream(temporary.outputStream(), checksum).use { output ->
                    input.copyTo(output, BUFFER_BYTES)
                }
            }
            check(size > 0 && (entry == null || (size == entry.size && checksum.value == entry.crc))) {
                "Incomplete runtime asset: ${destination.name}"
            }
            check(temporary.renameTo(destination)) { "Unable to replace runtime asset: ${destination.name}" }
        } finally {
            temporary.delete()
        }
    }

    private fun File.checksum(): Long = inputStream().use { input ->
        val checksum = CRC32()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            checksum.update(buffer, 0, count)
        }
        checksum.value
    }
}
