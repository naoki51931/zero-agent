"""Run from repository root with kotlinc and java. Optional argument is a local git revision."""
from pathlib import Path
import sys, subprocess, tempfile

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
    (tmp/'Caller.kt').write_text(template.replace('// BUTTONS',buttons).replace('// EVENT',event))
    jar = str(tmp/'test.jar')
    subprocess.run(['kotlinc','-nowarn',*map(str,tmp.glob('*.kt')),
                    *map(str,Path('scripts/t02').glob('*.kt')),'-d',jar],check=True)
    subprocess.run(['kotlin','-classpath',jar,'com.zeroagent.app.ProbeKt'],check=True)
