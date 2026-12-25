"""Emit Kotlin for an isolated JVM test. Run from repo root:
python3 scripts/a04-jvm.py > /tmp/A04.kt
kotlinc app/src/main/java/com/zeroagent/app/SeaArtIrreversibleStep.kt /tmp/A04.kt -cp "$CP" -d /tmp/a04.jar
kotlin -cp "/tmp/a04.jar:$CP" A04Kt
CP contains kotlinx-coroutines-{core,test}-jvm 1.9.0.
"""
from pathlib import Path

source = Path("app/src/main/java/com/zeroagent/app/ChromeAssistService.kt").read_text()


def section(start, end):
    left = source.index(start)
    return source[left:source.index(end, left)]


print("""
import com.zeroagent.app.SeaArtIrreversibleStep
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

class Ui {
    var text = ""
    var isEnabled = false
    var visibility = 0
}
class Node(val fail: Boolean = false) {
    var releases = 0
    fun recycle() { releases++; check(!fail) }
    val isEditable = true
    val isClickable = true
    val isVisibleToUser = true
    fun refresh() = true
}
class Window(val detached: Boolean) {
    var removes = 0
    fun removeView(view: Ui) { removes++; require(!detached) }
}
open class Service {
    var destroys = 0
    open fun onDestroy() { destroys++ }
    open fun onInterrupt() {}
}
class Action {
    val type = "click"
    val selector = "[data-za-id=\\"0\\"]"
    val value = ""
    val explanation = "fake"
}
class Owner(dispatcher: CoroutineDispatcher, detached: Boolean, badNode: Boolean): Service() {
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    val window = Window(detached)
    var wm: Window? = window
    val ui = Ui()
    var panel: Ui? = ui
    var approve: Ui? = ui
    var message: Ui? = ui
    var showXResearchPanel: (() -> Unit)? = {}
    var minimizeForResearch: (() -> Unit)? = {}
    var destroyed = false
    var autoRunning = false
    var runToken = 0
    var xResearchToken = 0
    var xResearchActive = true
    val originals = listOf(Node(badNode), Node())
    var nodes = originals
    val nodeLabels = listOf("fake")
    var proposedIndex: Int? = null
    var proposedAction: Action? = null
    var sends = 0
    var taps = 0
    var successes = 0
    val response = CompletableDeferred<Action>()
    val BrowserAgent = this
    suspend fun suggest(vararg ignored: String): Action { sends++; return response.await() }
    val runKey = ""; val key = ""; val runModel = ""; val model = ""
    val goal = ""; val pageContext = ""
    fun screenFingerprint() = "after"
    fun request(automatic: Boolean = false, token: Int = runToken) = scope.launch {
""")
print(section("                val action = BrowserAgent.suggest", "                    if (automatic) {"))
print("""
        }
    }
    fun learnClick(goal: String, label: String, changed: Boolean) {}
    fun rememberOutcome(goal: String, label: String, type: String, result: String) {
        if (result == "screen_changed") successes++
    }
    fun accept(automatic: Boolean = false): Boolean {
""")
print(section("        val index = proposedIndex", "        val before = if (!automatic)"))
print("""
        taps++
        val success = true
        val before = "before"
        val learningGoal = goal
        val learningLabel = "fake"
""")
print(section("            if (success && !automatic) scope.launch", "            return success"))
print("""
        return true
    }
""")
print(section("    private suspend fun screenChanged", "    private fun clickNodeOrTap"))
print(section("    override fun onInterrupt()", "\n}"))
print("""
}
@OptIn(ExperimentalCoroutinesApi::class)
fun main() = runTest {
    var failures = 0
    for ((detached, badNode) in listOf(false to false, true to false, false to true)) {
        for (phase in listOf("waiting", "approved", "timer", "finished")) {
            val owner = Owner(StandardTestDispatcher(testScheduler), detached, badNode)
            with(owner) {
                request()
                runCurrent()
                onInterrupt()
                if (phase != "waiting") {
                    response.complete(Action())
                    runCurrent()
                    check(ui.isEnabled)
                    if (phase != "approved") check(accept())
                }
                advanceTimeBy(if (phase == "finished") 451 else 449)
                val expected = if (phase == "finished") 1 else 0
                check(successes == expected)
                var paid = 0
                var state = "awaiting_generate"
                val step = SeaArtIrreversibleStep({ state }, {
                    state = it.toMap().getValue("seaartPendingState")
                    true
                }, { state = it })
                fun issue() = step.run(setOf("awaiting_generate"),
                    "generation_submission_unknown", "awaiting_download") { paid++; false }
                check(issue() == false)
                val errors = List(2) { runCatching { onDestroy() }.exceptionOrNull() }
                response.complete(Action())
                advanceUntilIdle()
                check(state == "generation_submission_unknown" && issue() == null && paid == 1)
                val latePanel = ui.isEnabled
                request()
                advanceUntilIdle()
                val beforeTap = taps
                val stale = accept()
                advanceUntilIdle()
                println("detached=$detached badNode=$badNode $phase errors=${errors.count { it != null }} " +
                    "remove=${window.removes} sends=$sends latePanel=$latePanel stale=$stale successes=$successes")
                if (errors.any { it != null } || destroys != 1 || window.removes != 1 ||
                    originals.any { it.releases != 1 } || scope.isActive || runToken != 1 ||
                    sends != 1 || latePanel || stale || taps != beforeTap || ui.isEnabled || successes != expected) failures++
                scope.cancel()
            }
        }
    }
    check(failures == 0) { "$failures failed" }
}
""")
