package rs.chimera.android.service

import android.content.Context
import rs.chimera.android.Global
import rs.chimera.android.util.PrivacySafeLog
import rs.chimera.android.util.runCatchingRecoverable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

internal object TunRuntimeFiles {
    fun resolveProfilePath(context: Context): String {
        val path =
            if (Global.profilePath.isBlank()) {
                Global.restoreProfilePath()
            } else {
                Global.profilePath
            }.trim()

        return RuntimeProfilePathPolicy.requireAvailable(
            rawPath = path,
            unavailableMessage = context.getString(rs.chimera.android.R.string.service_profile_required),
        )
    }

    fun copyRuntimeAssetsIfAvailable(
        context: Context,
        cacheDir: File,
    ) {
        val names = listOf("Country.mmdb", "geosite.dat")
        val entries = runCatchingRecoverable {
            ZipFile(context.applicationInfo.sourceDir).use { apk ->
                names.associateWith { apk.getEntry("assets/clash-res/$it") }
            }
        }.getOrNull()
        names.forEach { name ->
            runCatchingRecoverable {
                RuntimeAssetCache.install(File(cacheDir, name), entries?.get(name)) {
                    context.assets.open("clash-res/$name")
                }
            }.onFailure { error ->
                PrivacySafeLog.warning(TAG, "Runtime asset unavailable", error, debugDetail = name)
                appendRuntimeLog("runtime asset unavailable: $name", error)
            }
        }
    }

    fun appendRuntimeLog(
        message: String,
        error: Throwable? = null,
    ) {
        val file = Global.runtimeLogFile()
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val line =
            buildString {
                append('[')
                append(timestamp)
                append("] ")
                append(message)
                if (error != null) {
                    append(": ")
                    append(error.message ?: error.javaClass.simpleName)
                }
            }
        runCatching {
            RuntimeLogStore.shared.append(file, line)
        }
    }

    private const val TAG = "ChimeraTunService"
}

internal fun appendRuntimeLog(
    message: String,
    error: Throwable? = null,
) {
    TunRuntimeFiles.appendRuntimeLog(message, error)
}
