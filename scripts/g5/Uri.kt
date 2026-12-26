package android.net
data class Uri(val key: String) {
    companion object { fun parse(value: String) = Uri(value) }
}
