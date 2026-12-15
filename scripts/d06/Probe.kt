import android.content.Context
import android.content.Resolver
import com.zeroagent.app.XResearchLog
import java.io.IOException
import java.nio.file.Files
import org.json.JSONObject

fun main() {
    val root = Files.createTempDirectory("d06-").toFile()
    val internal = root.resolve("x_research_latest.jsonl")
    val shared = root.resolve("session.jsonl")
    val old = root.resolve("previous-session.jsonl")
    old.writeText("fixture")
    check(old.setLastModified(1L))
    val log = XResearchLog(Context(root, Resolver { shared.outputStream() }))
    // Constructor already recorded row 1.
    for (n in 2..601) {
        log.record("event-$n", "界".repeat(241))
        if (n < 599) continue
        val lines = shared.readLines()
        check(lines.size == minOf(n, 600))
        check(JSONObject(lines.first()).getString("event") ==
            if (n == 601) "event-2" else "log_initialized")
        val last = JSONObject(lines.last())
        check(last.getString("event") == "event-$n")
        check(last.getString("detail") == "界".repeat(240))
        check(shared.readBytes().contentEquals(internal.readBytes()))
        println("events=$n rows=${lines.size} bytes=${shared.length()}")
    }
    check(old.readText() == "fixture")

    // A regular file cannot serve as filesDir. Both read and write fail.
    val invalid = old.resolve(internal.name)
    check(runCatching { invalid.readBytes() }.exceptionOrNull() is IOException)
    check(runCatching { invalid.outputStream().close() }.exceptionOrNull() is IOException)
    val other = root.resolve("other.jsonl")
    XResearchLog(Context(old, Resolver { other.outputStream() })).record("continued")
    check(JSONObject(other.readLines().last()).getString("event") == "continued")
    check(old.readText() == "fixture")

    // Even a successful internal write cannot mask shared output failures.
    val fresh = Files.createDirectory(root.toPath().resolve("fresh")).toFile()
    val failure = runCatching { XResearchLog(Context(fresh, Resolver { null })) }
    check(failure.exceptionOrNull() is IllegalStateException)
    check(fresh.resolve(internal.name).isFile)
    var fail = false
    val session = XResearchLog(Context(fresh, Resolver {
        if (fail) throw IOException("synthetic")
        fresh.resolve(shared.name).outputStream()
    }))
    fail = true
    check(runCatching { session.record("later") }.exceptionOrNull() is IOException)
    println("JVM probe passed")
}
