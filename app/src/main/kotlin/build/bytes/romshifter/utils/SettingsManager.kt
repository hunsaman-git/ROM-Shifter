package build.bytes.romshifter.utils

import android.content.SharedPreferences
import android.os.Environment
import androidx.core.content.edit
import com.topjohnwu.superuser.Shell

object SettingsManager {

    fun getDefaultPath(): String {
        return "${Environment.getExternalStorageDirectory().absolutePath}/Shifter"
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    // Retain the source on purpose: a failed cross-volume copy must not
    // destroy the only known-good backup. Never overwrite existing backups.
    fun migrateFolder(oldPath: String, newPath: String, prefs: SharedPreferences) {
        if (oldPath.trimEnd('/') == newPath.trimEnd('/')) return
        require(oldPath.startsWith("/") && newPath.startsWith("/") &&
            oldPath.trimEnd('/').isNotEmpty() && newPath.trimEnd('/').isNotEmpty())
        check(Shell.getShell().isRoot) { "Root access is required" }

        val command = """
            set -e
            old=${shellQuote(oldPath)}
            new=${shellQuote(newPath)}
            mkdir -p "${'$'}new"
            new_real=${'$'}(realpath "${'$'}new")
            if [ -e "${'$'}old" ]; then
                [ -d "${'$'}old" ]
                old_real=${'$'}(realpath "${'$'}old")
                if [ "${'$'}old_real" != "${'$'}new_real" ]; then
                    case "${'$'}new_real/" in "${'$'}old_real/"*) exit 1 ;; esac
                    case "${'$'}old_real/" in "${'$'}new_real/"*) exit 1 ;; esac
                    for entry in "${'$'}old"/.[!.]* "${'$'}old"/..?* "${'$'}old"/*; do
                        [ -e "${'$'}entry" ] || [ -L "${'$'}entry" ] || continue
                        name=${'$'}{entry##*/}
                        [ "${'$'}name" = ".shifter_dir" ] && continue
                        [ ! -e "${'$'}new/${'$'}name" ] && [ ! -L "${'$'}new/${'$'}name" ] || exit 1
                    done
                    for entry in "${'$'}old"/.[!.]* "${'$'}old"/..?* "${'$'}old"/*; do
                        [ -e "${'$'}entry" ] || [ -L "${'$'}entry" ] || continue
                        name=${'$'}{entry##*/}
                        [ "${'$'}name" = ".shifter_dir" ] && continue
                        cp -R "${'$'}entry" "${'$'}new/${'$'}name"
                    done
                fi
            fi
            touch "${'$'}new/.shifter_dir"
        """.trimIndent()
        val result = Shell.cmd("sh -c " + shellQuote(command)).exec()
        check(result.isSuccess) { "Backup copy failed; source retained" }
        prefs.edit { putString("base_path", newPath) }
    }

    fun autoDetectFolder(prefs: SharedPreferences): String? {
        val out = Shell.cmd("find /storage /data/media/0 /mnt/media_rw -maxdepth 5 -type f -name '.shifter_dir' 2>/dev/null | head -n 1").exec().out.joinToString("").trim()
        if (out.isNotEmpty()) {
            val detectedPath = out.substringBeforeLast("/")
            prefs.edit { putString("base_path", detectedPath) }
            return detectedPath
        }
        return null
    }

    fun resolveDocumentPath(docId: String): String {
        val parts = docId.split(":")
        val volumeId = parts[0]
        val basePath = Environment.getExternalStorageDirectory().absolutePath

        val resolved = when {
            "primary".equals(volumeId, true) -> {
                val relativePath = parts.getOrNull(1) ?: ""
                "$basePath/$relativePath"
            }

            volumeId.matches(Regex("[0-9A-F]{4}-[0-9A-F]{4}")) -> {
                val relativePath = parts.getOrNull(1) ?: ""
                "/storage/$volumeId/$relativePath"
            }

            parts.any { it.startsWith("/") } -> {
                parts.find { it.startsWith("/") }!!
            }

            else -> {
                if (parts.size > 1) "/storage/$volumeId/${parts[1]}" else "/storage/$volumeId"
            }
        }

        val cleanPath = resolved.replace("//", "/")
        return if (cleanPath.endsWith("Shifter")) cleanPath
        else if (cleanPath.endsWith("/")) "${cleanPath}Shifter"
        else "$cleanPath/Shifter"
    }

    fun getStorageRoot(path: String): String {
        val basePath = Environment.getExternalStorageDirectory().absolutePath
        return when {
            path.startsWith(basePath) || path.startsWith("/storage/emulated") -> "internal"
            path.startsWith("/data") -> "data"
            path.startsWith("/storage/") -> path.split("/").getOrNull(2) ?: "other"
            else -> "other"
        }
    }
}
