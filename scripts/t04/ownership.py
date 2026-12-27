"""Separate JVMs, no HTTP transport. Same T04_CP as usage.py."""
import os, subprocess as sp, tempfile
from pathlib import Path
cp = os.environ["T04_CP"]
base = '2eca27323298cdbab73e11358dfb147c3386c464'
for mode in ('old','new'):
    with tempfile.TemporaryDirectory() as d:
        for name in ('openrouter/StrictJson','openrouter/OpenRouterClient','OpenRouterActionGateway','UsageJournal'):
            path = Path('app/src/main/java/com/zeroagent/app',name+'.kt')
            text = sp.check_output(['git','show',base+':'+str(path)],text=True) if mode=='old' else path.read_text()
            (Path(d)/path.name).write_text('\n'.join(line for line in text.splitlines() if 'fun fetchModels(' not in line))
        sp.run(['java','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-cp',cp,'-d',d,d,'scripts/t04/OwnershipProbe.kt'],check=True)
        cmd = ['java','-cp',d+':'+cp,'com.zeroagent.app.OwnershipProbeKt']
        print(mode,flush=True)
        assert sp.run(cmd+['kill']).returncode == 23
        sp.run(cmd+[mode],check=True)
