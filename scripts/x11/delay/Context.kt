package android.content
open class Context {
    val filesDir: java.io.File by lazy { java.nio.file.Files.createTempDirectory("x11-posts").toFile() }
    var data = "[]"
    var writes = 0
    var noAck = false
    var failRead = false
    var failRecord = false
}
