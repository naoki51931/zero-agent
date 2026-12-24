package android.graphics

class Path {
    fun moveTo(x: Float, y: Float): Unit = error("Unexpected gesture")
}

class Rect(other: Rect? = null) {
    val left = 100
    val top = 600
    val isEmpty = false
    fun width() = 900
    fun height() = 400
    fun centerX() = 550
    fun centerY() = 800
    fun flattenToString() = "fixed"
    fun union(other: Rect) = Unit
}
