package android.graphics
class Path { fun moveTo(x:Float,y:Float) {} }
class Rect(other:Rect?=null) {
    var top:Int=other?.top ?: 1500
    val left=550
    val isEmpty=false
    fun width()=400
    fun height()=100
    fun centerX()=750
    fun centerY()=top+50
    fun union(r:Rect) {}
    fun flattenToString()="box"
}
