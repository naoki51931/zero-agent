package android.net
class Uri private constructor(value: String) {
    private val uri = java.net.URI(value)
    val scheme = uri.scheme
    val host = uri.host
    val pathSegments = uri.path.split("/").filter { it.isNotEmpty() }
    companion object { fun parse(value: String) = Uri(value) }
}
