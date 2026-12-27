"""Run from repository root with kotlinc and kotlin. Optional argument is a local git revision."""
from pathlib import Path
import os, sys, subprocess, tempfile

src = Path('app/src/main/java/com/zeroagent/app')
def read(name):
    p = src / (name + '.kt')
    return p.read_text() if len(sys.argv)==1 else subprocess.check_output(
        ['git','show',sys.argv[1]+':'+str(p)], text=True)

with tempfile.TemporaryDirectory() as d:
    tmp = Path(d)
    for name in ['SeaArtAndroidFlow','SeaArtAuthGate','SeaArtGenerationEvidence',
                 'SeaArtIrreversibleStep','LocalSettings']:
        (tmp/(name+'.kt')).write_text(read(name))
    activity = read('CharacterDraftActivity')
    service = read('ChromeAssistService')
    # Compile the actual listeners and event scheduling block against a deterministic queue.
    buttons = activity[activity.index('body.addView(button("SeaArt指定'):activity.index('body.addView(button("プロンプトをコピー')]
    event = service[service.index('val pending = LocalSettings(this).get("seaartPendingState")'):service.index('if (demonstrating && (event.eventType')].rsplit('}',1)[0]
    template = Path('scripts/t02/Caller.in').read_text()
    native = os.getenv('T02_NO_PROVIDER') == '1'
    if not native and 'SeaArtOwnerEvidence' in read('SeaArtAndroidFlow'):
        template = template.replace('/* PROOF */', ', SeaArtOwnerEvidence').replace(
            '// VERIFY', 'override fun confirms(root:android.view.accessibility.AccessibilityNodeInfo, job:String, since:String, step:String)=proof(root)')
    connect = service.split('override fun onServiceConnected() {',1)[1].split('val manager =',1)[0]
    template = template.replace('// CONNECT', connect)
    ui = "fun showLoginHandoff() {}"
    if 'private fun showLoginHandoff()' in activity:
        ui = activity[activity.index('private fun showLoginHandoff()'):activity.index('private fun render()')]
        ui = ui.replace('private fun showLoginHandoff()', 'fun showLoginHandoff()')
    pause = activity.split('override fun onPause() {',1)[1].split('super.onPause()',1)[0] if 'override fun onPause() {' in activity else ''
    template = template.replace('// HANDOFF', ui).replace('// PAUSE',pause)
    (tmp/'Caller.kt').write_text(template.replace('// BUTTONS',buttons).replace('// EVENT',event))
    jar = str(tmp/'test.jar')
    subprocess.run(['kotlinc','-nowarn',*map(str,tmp.glob('*.kt')),
                    *map(str,Path('scripts/t02').glob('*.kt')),'-d',jar],check=True)
    suites = ['NoProviderKt','ManualKt'] if native else ['ProbeKt','ContinuityKt']
    if native and os.getenv('T02_REPLAY'):
        suites.append('ProbeKt')
    for suite in suites:
        command = ['kotlin','-classpath',jar,'com.zeroagent.app.'+suite]
        if os.getenv('T02_TRACE'):
            command = ['strace','-f','-qq','-s','0','-e','trace=connect,sendto,sendmsg,sendmmsg',
                       '-o',os.environ['T02_TRACE']+suite] + command
        subprocess.run(command,check=True)
