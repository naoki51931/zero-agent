package android.graphics

class Path { fun moveTo(x: Float, y: Float): Unit = error("gesture") }
class Rect(var left: Int = 0, var top: Int = 0, var right: Int = 0, var bottom: Int = 0) {
    constructor(r: Rect) : this(r.left, r.top, r.right, r.bottom)
    val isEmpty get() = width() <= 0 || height() <= 0
    fun centerX() = (left + right) / 2
    fun centerY() = (top + bottom) / 2
    fun width() = right - left
    fun height() = bottom - top
    fun flattenToString() = "$left $top $right $bottom"
    fun union(r: Rect) { error("unexpected paired button") }
}
