package android.util

/* Android's, which the tests' android.jar only declares: MusicBrainz's disc
 * ID needs it. */
@Suppress("unused")
object Base64 {
    const val NO_WRAP = 2

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String {
        require(flags == NO_WRAP)
        return java.util.Base64.getEncoder().encodeToString(input)
    }
}
