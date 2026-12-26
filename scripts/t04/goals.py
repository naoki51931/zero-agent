"""Run locally with T04_CP. No network libraries in the dispatch path."""
import os, subprocess, tempfile, sys
from pathlib import Path
source = Path("app/src/main/java/com/zeroagent/app")
base = "c294cf354c10d03d6098ecd93676183161b47a65"
cp = os.environ["T04_CP"]
for old in ([True] if "--old" in sys.argv else [True,False]):
    with tempfile.TemporaryDirectory() as d:
        for name in ["EpisodeOutcomeVerifier", "BrowserAgent", "OpenRouterActionGateway", "OpenRouterGoalVerifier"] + ([] if old else ["openrouter/StrictJson","UsageJournal"]):
            path = source / (name+".kt")
            code = subprocess.check_output(["git","show",base+":"+str(path)],text=True) if old else path.read_text()
            code = code.replace("import android.util.Base64","").replace("System::nanoTime","::fakeTime")
            (Path(d)/path.name).write_text(code)
        adapter = """package com.zeroagent.app
suspend fun current(goal: String, screen: String, stale: Boolean): Boolean {
    var checks = 0
    return when (BrowserAgent.verifyGoalDecision("fixture-key","anthropic/claude-opus-5.5",goal,screen) {
        ++checks == 1 || !stale
    }) {
        GoalDecision.ACHIEVED -> true
        GoalDecision.UNMET -> false
        GoalDecision.UNKNOWN -> error("manual")
    }
}
"""
        if old:
            adapter = adapter.split("    var checks")[0] + '    return BrowserAgent.verifyGoal("fixture-key","anthropic/claude-opus-5.5",goal,screen)\n}'
        (Path(d)/'Adapter.kt').write_text(adapter)
        subprocess.run(["java","-cp",cp,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-stdlib",
            "-no-reflect","-cp",cp,"-d",d,d,"scripts/t04/GoalProbe.kt"],check=True)
        subprocess.run(["java","-cp",d+":"+cp,"com.zeroagent.app.GoalProbeKt","old" if old else "new"],check=True)
