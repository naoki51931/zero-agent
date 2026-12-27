"""Each read, transition, or fault runs in a different JVM on temporary files."""
import subprocess as sp
import tempfile
from pathlib import Path
from uuid import uuid4

with tempfile.TemporaryDirectory() as d:
    sp.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-d',d,'scripts/t04/RecoveryProbe.java'],check=True)
    prefix = ['java','-cp',d,'RecoveryProbe']
    owner, req = str(uuid4()), str(uuid4())
    def launch(path,stage='read',who=owner,key=req,fault='ok'):
        return sp.Popen(prefix+[str(path),stage,who,key,fault],stdout=sp.PIPE,text=True)
    def verify(proc,code=0,output=''):
        result = proc.communicate(timeout=20)[0].strip()
        assert (proc.returncode,result)==(code,output),(proc.returncode,result)
    def rejected(*args):
        verify(launch(*args),2,'UNKNOWN')
    def check(label,path,result):
        verify(launch(path),0,result)
        print(label,result)

    p = Path(d)/'events'
    verify(launch(p,'INTENT'))
    check('intent-restart',p,'1 0 0')
    rejected(p,'DISPATCH',str(uuid4()))
    verify(launch(p,'DISPATCH',fault='kill'),23,'fake-dispatched')
    check('killed-after-dispatch',p,'1 0 0')
    rejected(p,'UNSENT')
    rejected(p,'DISPATCH')
    rejected(p,'REPORTED',str(uuid4()))
    check('cancel-replay-stale-owner',p,'1 0 0')
    other = str(uuid4())
    verify(launch(p,'INTENT',key=other))
    verify(launch(p,'UNSENT',key=other))
    check('proven-unsent',p,'1 1 0')
    third = str(uuid4())
    verify(launch(p,'INTENT',key=third))
    verify(launch(p,'DISPATCH',key=third,fault='commit'),24)
    check('lost-commit-ack',p,'2 1 0')
    rejected(p,'DISPATCH',owner,third)
    rejected(p,'REPORTED',owner,third,'write')
    check('failed-final-write',p,'2 1 0')
    fourth = str(uuid4())
    verify(launch(p,'INTENT',key=fourth))
    verify(launch(p,'DISPATCH',key=fourth))
    verify(launch(p,'REPORTED',key=fourth))
    rejected(p,'REPORTED',owner,fourth)
    rejected(p,'INTENT',owner,str(uuid4()))
    check('duplicate-and-full',p,'2 1 1')
    bad = Path(d)/'bad'
    data = bytearray(p.read_bytes())
    data[0] ^= 1
    bad.write_bytes(data)
    rejected(bad)
    rejected(bad,'INTENT')
    assert data==bad.read_bytes()
    print('corrupt UNKNOWN unchanged')
    torn = Path(d)/'torn'
    verify(launch(torn,'INTENT'))
    verify(launch(torn,'DISPATCH',fault='partial'),24)
    rejected(torn)
    rejected(torn,'INTENT')
    assert torn.stat().st_size==61
    print('partial UNKNOWN unchanged')
    race = Path(d)/'race'
    procs = [launch(race,'INTENT') for _ in range(4)]
    assert sorted(q.wait(timeout=20) for q in procs)==[0,2,2,2]
    check('same-request-race',race,'1 0 0')
    procs = [launch(race,'INTENT',str(uuid4()),str(uuid4())) for _ in range(4)]
    assert sorted(q.wait(timeout=20) for q in procs)==[0,0,0,2]
    check('capacity-race',race,'4 0 0')
    changed = Path(d)/'settings'
    verify(launch(changed,'INTENT'))
    verify(launch(changed,'DISPATCH'))
    verify(launch(changed,'RETIRED'))
    current = str(uuid4())
    verify(launch(changed,'INTENT',current,other))
    verify(launch(changed,'DISPATCH',current,other))
    verify(launch(changed,'REPORTED',current,other))
    rejected(changed,'REPORTED')
    rejected(changed,'REPORTED',owner,other)
    check('settings-retired-and-current',changed,'1 0 1')
