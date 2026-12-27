"""Run at repository root with local Kotlin/JVM jars. No dependency resolution."""
import os, pathlib, subprocess, tempfile, sys
P = pathlib.Path
cp = os.environ['T04_CP']
src = P('app/src/main/java/com/zeroagent/app')
base = 'e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c'
evidence = '--evidence' in sys.argv
for ref in (['worktree'] if evidence else [base, 'worktree']):
    def read(name):
        path = src / (name + '.kt')
        return path.read_text() if ref == 'worktree' else subprocess.check_output(['git','show',ref+':'+str(path)],text=True)
    with tempfile.TemporaryDirectory() as d:
        catalog = ['UsageJournal','openrouter/PublicCatalog','openrouter/CatalogJson','openrouter/StrictJson'] if ref == 'worktree' else []
        for name in catalog + ['openrouter/OpenRouterClient','BrowserAgent','OpenRouterActionGateway',
                     'OpenRouterGoalVerifier','OkHttpOpenRouterActionTransport','ResearchVisionReviewer','CharacterDraftStore']:
            s = read(name)
            if name == 'CharacterDraftStore':
                s = s.split('/** A local')[0] + 'object CharacterDraftPlanner' + s.split('object CharacterDraftPlanner')[1]
            s = s.replace('import android.content.Context','').replace('import android.net.Uri','').replace('import android.util.Base64','')
            s = s.replace('OkHttpClient()', 'OkHttpClient.Builder().build()').replace('OkHttpClient.Builder()', 'com.zeroagent.app.probe()')
            assert 'OkHttpClient(' not in s and 'OkHttpClient.Builder(' not in s
            (P(d)/P(name+'.kt').name).write_text(s)
        probe = P('scripts/t04/Probe.kt').read_text()
        if catalog:
            probe = probe.replace('client.fetchModels(key)', 'client.fetchModels()').replace(
                '== "Bearer $key"', '== (if(path=="catalog") null else "Bearer $key")')
        (P(d)/'Probe.kt').write_text(probe)
        ui = read('GuidedBrowser')
        import re
        def initial(flag):
            return re.search('var '+flag+r' by remember \{ mutableStateOf\((true|false)',ui)[1]
        flags = [initial('autoCapture'),initial('visionEnabled'),str('autoRun = true' in ui.split('override fun onPageFinished')[1].split('if (autoCapture')[0]).lower()]
        if evidence: flags.append('evidence')
        print(ref,flags,flush=True)
        subprocess.run(['java','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-cp',cp,'-d',d,d],check=True)
        subprocess.run(['java','-cp',d+':'+cp,'com.zeroagent.app.ProbeKt',*flags],check=True)
