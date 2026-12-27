"""Offline, same input on previous draft and worktree. Run from repository root."""
import os, subprocess, sys, tempfile
from pathlib import Path
source = Path("app/src/main/java/com/zeroagent/app")
base = "a1a9b09c40ded0de835753c8b034c81252557566"
cp = os.environ["T04_CP"]
for old in ([True] if "--old" in sys.argv else [True,False]):
    with tempfile.TemporaryDirectory() as d:
        root = Path(d)
        for name in ["BrowserAgent","ResearchVisionReviewer","CharacterDraftStore","openrouter/OpenRouterClient",
                     "OpenRouterActionGateway","OpenRouterGoalVerifier","openrouter/StrictJson"] + ([] if old else ["UsageJournal"]):
            path = source / (name+".kt")
            code = subprocess.check_output(["git","show",base+":"+str(path)],text=True) if old else path.read_text()
            if name == "CharacterDraftStore":
                code = code.split("/** A local")[0] + "object CharacterDraftPlanner" + code.split("object CharacterDraftPlanner")[1]
            code = "\n".join(line for line in code.splitlines() if not line.startswith("import android.") and "fun fetchModels(" not in line)
            assert "OkHttpClient(" not in code and "OkHttpClient.Builder" not in code
            (root/path.name).write_text(code.replace("System::nanoTime","::fakeTime"))
        (root/"Fakes.kt").write_text(Path("scripts/t04/Probe.kt").read_text().split("private var evidenceMode")[0])
        if old:
            (root/"Display.kt").write_text('package com.zeroagent.app\nfun observed() = "NO_DISPLAY"\n')
        else:
            (root/"Display.kt").write_text('package com.zeroagent.app\nfun observed() = usageJournal.state.value.rows.first().status.name\n')
        subprocess.run(["java","-cp",cp,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-stdlib",
            "-no-reflect","-cp",cp,"-d",d,d,"scripts/t04/UsageProbe.kt"],check=True)
        subprocess.run(["java","-cp",d+":"+cp,"com.zeroagent.app.UsageProbeKt","old" if old else "new"],check=True)
