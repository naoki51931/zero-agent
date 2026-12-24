package android.net

data class Uri(val path: String) {
    override fun toString() = path
    companion object { fun parse(path: String) = Uri(path) }
}
