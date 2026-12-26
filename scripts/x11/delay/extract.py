from pathlib import Path
import sys
s = Path(sys.argv[1]).read_text()
def section(a,b):
    i = s.index(a)
    return s[i:s.index(b,i)]
print(Path("Service.in").read_text())
print("    fun notifyChange(event: Event = Event(AccessibilityEvent.TYPE_VIEW_SCROLLED)) {")
if "private val xCaptures" in s:
    print(section("        // Content notifications", "        if (event.packageName?.toString() == packageName)"))
print("    }")
print(section("    private data class XCaptureEvidence" if "class XCaptureEvidence" in s else "    private val xCaptures", "    private fun xImageFrame"))
print(section("    private suspend fun captureResearchEvidence", "    /** Excludes search fields"))
print("""
    suspend fun runPage() {
        running = coroutineContext.job
        val token = xResearchToken
        val query = "test"
        var incomplete = false
        var capturedScreens = 0
        val relevant = false
        queries@ for (i in 1..1) {
            for (page in 1..2) {
""")
print(section("                    // A text-only gate", "                        val identified = xCollectVerified"))
print("                        downstream++; break")
if "private val xCaptures" in s:
    print(section("                    } else {\n                        incomplete = true\n                        log.record(\"research_stopped\", \"association_unconfirmed", "                    memory.record(\"x.com\", query, \"read-results"))
else:
    print("                    }")
print(section("                    if (page < 5)", "                }\n                }\n                if (xResearchActive"))
print("            } } } }")
