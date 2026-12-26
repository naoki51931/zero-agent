"""Separate local comparison, using the old fetch method and a synthetic UI."""
from pathlib import Path
import os, subprocess, tempfile
cp = os.environ["T04_CP"]
src = Path("app/src/main/java/com/zeroagent/app")
old = "80f86c297946815a2adebe9261b8c326d3917b59"
def before(name):
    return subprocess.check_output(["git","show",old+":"+str(src/name)],text=True)
assert "LaunchedEffect(Unit) { loadModels() }" in before("MainActivity.kt")
ui = (src/"MainActivity.kt").read_text()
assert "loadModels()" not in ui and ui.count("catalog.click()") == 1
assert "Lifecycle.Event.ON_STOP" in ui and "catalog.cancel(); apiKey" in ui
assert "catalog.cancel(); model = m.id" in ui and "model = manualId.trim()" in ui
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    # Keep the activity's actual field assignments and selection callbacks.
    legacy = before("MainActivity.kt")
    load = legacy[legacy.index("    suspend fun loadModels()"):legacy.index("    // Persist selections")]
    def body(source, start, end):
        return source.split(start,1)[1].split(end,1)[0]
    publish = body(ui, "{ loaded, message, busy ->", "        })")
    key = "value = apiKey, onValueChange = { "
    select = "filteredModels.forEach"
    def selection(source):
        return body(source.split(select)[1], "onClick = { ", " })")
    manual = body(ui, "validModel(manualId.trim()), onClick = {", "}) { Text(")
    (root/"Fields.kt").write_text(f"""package com.zeroagent.app.openrouter
import kotlinx.coroutines.*
internal class Fields(val scope: CoroutineScope, val new: Boolean, var apiKey: String) {{
    fun changeSettings() {{}} // No plan request in this catalog-only fixture.
    var models = listOf(OpenRouterModel("old","old"))
    var model = "sample/saved"
    var manualId = "sample/manual"
    var modelMenu = true
    var modelLoadMessage = ""
    var status = "READY"
    var loadingModels = false
    var result = "existing"
    val openRouter = Old()
    val catalog = CatalogLoader(scope, New()::fetchModels, {{ loaded, message, busy ->
        {publish}
    }}, {{ 0L }})
    {load}
    fun click() {{ if (new) catalog.click() else scope.launch {{ loadModels() }} }}
    fun changeKey(it: String) {{
        if (new) {{ {body(ui,key," },")} }} else {{ {body(legacy,key," },")} }}
    }}
    fun select(m: OpenRouterModel) {{
        if (new) {{ {selection(ui)} }} else {{ {selection(legacy)} }}
    }}
    fun manual() {{ if (new) {{ {manual} }} }}
}}
""")
    for ref, code in [("Old", before("openrouter/OpenRouterClient.kt")),
                      ("New", (src/"openrouter/OpenRouterClient.kt").read_text())]:
        code = code.split("    suspend fun createPlan")[0] + "}\n"
        code = code.replace("import com.zeroagent.app.requestCompletion","")
        if ref == "Old":
            code = code.replace("data class OpenRouterModel(val id: String, val name: String)","")
        code = code.replace("class OpenRouterClient", "class "+ref)
        code = code.replace("OkHttpClient.Builder()", "synthetic()")
        assert "OkHttpClient.Builder()" not in code
        (root/(ref+".kt")).write_text(code)
    transport = (src/"openrouter/PublicCatalog.kt").read_text()
    assert transport.count("OkHttpClient.Builder()") == 1
    (root/"PublicCatalog.kt").write_text(transport.replace("OkHttpClient.Builder()", "synthetic()"))
    subprocess.run(["java","-cp",cp,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-stdlib",
                    "-no-reflect","-cp",cp,"-d",tmp,tmp,str(src/"openrouter/CatalogJson.kt"),str(src/"openrouter/StrictJson.kt"),
                    "scripts/t04/CatalogProbe.kt"],check=True)
    subprocess.run(["java","-cp",tmp+":"+cp,"com.zeroagent.app.openrouter.CatalogProbeKt"],check=True)
