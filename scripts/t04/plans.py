"""Compare the actual click bodies outside Compose, without an HTTP stack."""
import os, subprocess, tempfile
from pathlib import Path
src = Path('app/src/main/java/com/zeroagent/app')
base = 'fefdc1c4bab224b0938e8dc4a979a2972b2826a7'
cp = os.environ['T04_CP']
def code(name, old):
    path = src / (name + '.kt')
    return subprocess.check_output(['git','show',base+':'+str(path)],text=True) if old else path.read_text()

def between(text, first, last):
    return text[text.index(first):].split(last,1)[0]

for old in [True, False]:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        ui = code('MainActivity',old)
        helpers = between(ui,'    fun stepsFromPlan','    var guideMessage')
        save = between(ui,'    fun saveCurrentPlanToSettings','    val researchStore')
        restore = between(ui,'                apiKey = settings.get','                backupMessage = "復元')
        if old:
            first = between(ui,'                    scope.launch { status = "PLANNING"', '\n')
            update = between(ui,'                                val answer = followupAnswer.trim()', '                            },\n                            modifier')
            handlers = 'fun cancelPlan() {}'
            edits = 'followupAnswer = it'
            persist = '\n'.join(line.split('{ ')[1].split(' }')[0] for line in ui.splitlines()
                if any('LaunchedEffect('+key+')' in line for key in ['result','planTitle','followupAnswer']))
        else:
            first = between(ui,'                    submitPlan(update = false)','\n')
            update = between(ui,'                                submitPlan(update = true)','\n')
            handlers = ('val plans = PlanRequests(scope) { clock }\n' +
                between(ui,'    fun planStopped()', '    DisposableEffect') +
                between(ui,'    fun submitPlan(', '    fun saveCurrentPlanToSettings'))
            edits = ui.split('value = followupAnswer,')[1].split('onValueChange = {')[1].split('},')[0]
            persist = ''
            (root/'StrictJson.kt').write_text(code('openrouter/StrictJson',old))
            (root/'UsageJournal.kt').write_text(code('UsageJournal',old))
            (root/'PlanRequests.kt').write_text(code('PlanRequests',old))
        (root/'Screen.kt').write_text(f"""package com.zeroagent.app
import kotlinx.coroutines.*
internal class Screen(scope: CoroutineScope, empty: Boolean): Fields(scope, empty) {{
{helpers}
{handlers}
{save}
fun first() {{ {first} }}
fun update() {{ {update} }}
fun edit(it:String) {{ {edits} }}
fun restore() {{
{restore}
}}
fun persist() {{
{persist}
}}
}}
""")
        (root/'Gateway.kt').write_text(code('OpenRouterActionGateway',old))
        client = code('openrouter/OpenRouterClient',old)
        # Keep the actual prompt and reasoning. Use a single deterministic dispatcher.
        client = '\n'.join(line for line in client.splitlines() if 'fun fetchModels(' not in line)
        (root/'Client.kt').write_text(client.replace('withContext(Dispatchers.IO)', 'kotlin.run'))
        subprocess.run(['java','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib',
            '-no-reflect','-cp',cp,'-d',tmp,tmp,'scripts/t04/PlanProbe.kt'],check=True)
        subprocess.run(['java','-cp',tmp+':'+cp,'com.zeroagent.app.PlanProbeKt','old' if old else 'new'],check=True)
