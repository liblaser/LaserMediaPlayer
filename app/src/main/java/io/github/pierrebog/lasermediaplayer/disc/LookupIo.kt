package io.github.pierrebog.lasermediaplayer.disc

import android.util.Log
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/* What the disc lookups share: their HTTP, their JSON, and their stores' files
 * and ids. */

/** The lookups' HTTP: TMDB, MusicBrainz and the Cover Art Archive. */
object Http {
    private const val TIMEOUT_MS = 10_000

    /** A connection to [url], trusting [ExtraRoots], with timeouts; it names
     * itself [userAgent] if there is one, and asks for JSON if [json]. */
    fun open(url: String, userAgent: String? = null, json: Boolean = false): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            ExtraRoots.apply(this)
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            if (userAgent != null) setRequestProperty("User-Agent", userAgent)
            if (json) setRequestProperty("Accept", "application/json")
        }

    /** What [use] makes of the answer to [url] (see [open]), its connection
     * closed after. */
    inline fun <T> get(url: String, userAgent: String? = null, json: Boolean = false,
                       use: (HttpURLConnection) -> T): T {
        val connection = open(url, userAgent, json)
        try {
            return use(connection)
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads [url] to [dest], through a temporary file: [dest] is whole,
     * or untouched. Null if there is nothing there, or it cannot be had. */
    fun download(url: String, dest: File, userAgent: String? = null): File? {
        val tmp = File(dest.path + ".tmp")
        return try {
            get(url, userAgent) { connection ->
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                connection.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            }
            if (tmp.renameTo(dest)) dest else null
        } catch (e: Exception) {
            Log.w(LASER_TAG, "cannot download $url", e)
            null
        } finally {
            tmp.delete()
        }
    }
}

/** The answer's text. */
fun HttpURLConnection.text(): String = inputStream.bufferedReader().use { it.readText() }

/** The array's objects; none without an array. */
fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** The text under [key]; null if there is none, if it is empty, or if it is a
 * JSON null, which optString() gives as "null". */
fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }

/**
 * Writes [text] to [file] through a temporary file, so that a reader never
 * sees half of it; creates the directory.
 *
 * @throws IOException if it cannot
 */
fun writeAtomically(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) {
        tmp.delete()
        throw IOException("cannot rename $tmp to $file")
    }
}

/** A short id for [text]: the start of its SHA-1, 20 hexadecimal digits. */
fun shortHash(text: String): String =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
        .take(10).joinToString("") { "%02x".format(it) }
