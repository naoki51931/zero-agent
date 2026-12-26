"""Insert comparison hooks into the temporary JVM copy only. Fail on source drift."""
import sys
from pathlib import Path

path = Path(sys.argv[1])
source = path.read_text()


def replace(old, new):
    global source
    assert source.count(old) == 1, old
    source = source.replace(old, new)


replace("import org.json.JSONArray", "import com.zeroagent.app.*\nimport org.json.JSONArray")
replace("fun main() {", "fun originalInputs() {")
replace("s.run(manual)", """if (comparison) {
            s.compare(manual, null, false)
            check(s.writes.isEmpty() && s.records == 0)
            println("no-grant $id writes=0")
            return
        }
        s.run(manual)""")
replace("class Bundle {", Path("Cases.kt.in").read_text() + "\nclass Bundle {")
replace("    fun run(manual:", Path("Host.kt.in").read_text() + "\n    fun run(manual:")
replace("called=true", "called=true; suggestions++")
replace("p:String) = false", "p:String): Boolean { verifications++; return false }")
replace("fun stop() {", "fun stop() {\n        if (comparison) gate.cancel()")
replace("    fun performAction(action:", """    var destination = "A"
    val deliveries = mutableListOf<String>()
    fun performAction(action:""")
replace("return writes.add(args.value)", "deliveries.add(destination); return writes.add(args.value)")
replace("val isClickable = false", 'val isClickable = comparison && text == "詳細"')
replace('Boolean = error("click")', 'Boolean = (++clicks == 1)')
replace('Unit = error("click")', 'Unit = Unit')
replace('if (writes.isEmpty()) "failed"', 'if (writes.isEmpty() && clicks == 0) "failed"')
replace("private fun delay(ms: Int) {", """private fun delay(ms: Int) {
        if (comparison) change()""")
replace("            return reply", """            if (comparison && event=="late-panel") gate.cancel()
            return reply""")
replace("                    proposedAction = action", """                    if (comparison) {
                        val view = snapshot(action, index)
                        if (!gate.publish(view)) {
                            autoRunning = false
                            return@launch
                        }
                        button = view
                    }
                    proposedAction = action""")
# Preserve the existing refresh and safety predicates before consuming.
replace("            val success = if (action.type", """            if (comparison && !gate.consume(snapshot(action, index), automatic, true)) {
                root?.recycle()
                return false
            }
            val success = if (action.type""")
replace("                            val succeeded = clickApproved(true)", """                            val succeeded = clickApproved(true)
                            if (comparison && !succeeded) {
                                gate.cancel()
                                autoRunning = false
                                return@launch
                            }""")
path.write_text(source)
