package io.github.pierrebog.lasermediaplayer.testing

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler

/**
 * The network, for the lookups' tests: no request leaves the machine. A
 * request is answered by the first answer whose text its URL contains; one
 * without an answer fails, as it does without a network.
 */
object FakeWeb {

    private class Answer(val part: String, val code: Int, val body: String,
                         val headers: Map<String, String>, var times: Int)

    private val answers = ArrayList<Answer>()

    /** The URLs asked for since [reset]. */
    val asked = ArrayList<String>()

    init {
        /* Once per process: Java allows no second one. */
        URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "https") null
            else object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection = Connection(url)
            }
        }
    }

    fun reset() {
        answers.clear()
        asked.clear()
    }

    /** Answers [body] to the URLs containing [part], [times] times. */
    fun answer(part: String, body: String, code: Int = 200,
               headers: Map<String, String> = emptyMap(), times: Int = Int.MAX_VALUE) {
        answers += Answer(part, code, body, headers, times)
    }

    private class Connection(url: URL) : HttpURLConnection(url) {
        private val answer: Answer? by lazy {
            asked += url.toString()
            answers.firstOrNull { it.times > 0 && it.part in url.toString() }?.also { it.times-- }
        }

        private fun answered(): Answer = answer ?: throw IOException("no network")

        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode(): Int = answered().code
        override fun getHeaderField(name: String): String? = answered().headers[name]
        override fun getInputStream(): InputStream {
            if (answered().code >= 400) throw IOException("HTTP ${answered().code}")
            return ByteArrayInputStream(answered().body.toByteArray())
        }
    }
}
