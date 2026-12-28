"""Run the actual result checks, capture, local association and verified post write in memory."""
from pathlib import Path
import sys
d, out = map(Path, sys.argv[1:])
s = (d/'ChromeAssistService.kt').read_text()
def take(src, a, b):
    i = src.index(a)
    return src[i:src.index(b,i)]
def service(a,b):
    return take(s,a,b)
node = Path('../Node.kt').read_text().replace('    var packageName', '''
    companion object { fun obtain(node:AccessibilityNodeInfo) = node }
    var isFocused = false
    val hintText get()="Search X".also { reads++ }
    var packageName''')
(out/'Node.kt').write_text(node)
stub = Path('../delay/Delay.kt').read_text().split('fun main()')[0]
(out/'Platform.kt').write_text(stub.replace('object XSearchEvidence { enum class Destination { RESULTS } }',''))
mem = (d/'PopularPostMemory.kt').read_text()
probe = Path('../Probe.kt').read_text()
integrated = (d/'PostArrayReader.kt').is_file()
if integrated:
    # Use the actual #288 store in the integrated tree, not a simplified merge stub.
    (out/'PopularPostMemory.kt').write_text(mem)
    (out/'PostArrayReader.kt').write_text((d/'PostArrayReader.kt').read_text())
    (out/'Posts.kt').write_text(probe.split('// Unused')[0]+take(probe,'object XPostExtractor','fun main('))
else:
    (out/'Posts.kt').write_text(probe.split('// Unused')[0]+'''
class PopularPostMemory {
    private val maxPosts=500
    var rows = listOf<Post>()
    private fun read()=rows
    private fun persist(value:List<Post>) { rows=value }
'''+take(mem,'    data class Post(', '    @Synchronized')+
take(mem,'    data class VerifiedWrite','    @Synchronized\n    fun saveAll')+
'}\n'+take(probe,'object XPostExtractor','fun main('))
caller = Path("Service.in").read_text()
if integrated:
    caller = caller.replace("PopularPostMemory()", "PopularPostMemory(this)")
caller += "    val integratedStorage = " + str(integrated).lower() + "\n"
caller += "    fun verifiedRows() = xVerifiedMemory." + ("popular(limit = 500)" if integrated else "rows") + "\n"
caller += service("    private fun xNodes(", "    private fun xSearchObservation")
caller += service("    private fun xCollectVerified(", "    /** Scroll a visible")
caller += service("    private fun hasRelevantResult", "    private fun startXResearch")
caller += service("    private fun visibleBrowserUrl()", "    private suspend fun screenChanged")
caller += '''
    suspend fun runPage() {
        val token=xResearchToken
        val query="test"
        var incomplete=false
        var capturedScreens=0
        queries@ for(i in 1..1) {
            for(page in 1..1) {
'''
caller += service("                    if (!xResearchActive || token != xResearchToken) break\n                    if (xResultDestination(query)","                        val candidateLabels = xEvidenceLabels").replace("return@launch", "break@queries")
caller += '''
                        updated=identified.updated
                    }
                }
            }
    }
}
'''
(out/'Caller.kt').write_text(caller)
