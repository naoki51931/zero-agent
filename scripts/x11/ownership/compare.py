"""Compare the caller measurements. Each case gets a fresh mock store."""
from collections import Counter
from pathlib import Path
import sys

def read(path):
    cases = {}
    for line in Path(path).read_text().splitlines():
        group, name, *fields = line.split()
        row = dict(field.split('=', 1) for field in fields)
        expected = Counter(row['want'][1:-1].split(',')) if row['want'] != '[]' else Counter()
        owners = Counter(row['owner'][1:-1].split(',')) if row['owner'] != '[]' else Counter()
        counts = Counter({k: int(row[k]) for k in
                          'verified direct update capture insert stream delete put reads'.split()})
        counts.update(cases=1, owned=sum(owners.values()), extra=sum((owners-expected).values()),
                      missed=sum((expected-owners).values()),
                      posts=len(row['posts'][1:-1].split(',')) if row['posts'] != '[]' else 0)
        assert (group,name) not in cases
        cases[group,name] = counts
    return cases

old, new = map(read, sys.argv[1:])
assert len(old) == 65 and old.keys() == new.keys()
for group in ('reject','normal','mixed','time','privacy','budget','limit','all'):
    sides = [sum((v for (g,_),v in rows.items() if group in (g,'all')), Counter()) for rows in (old,new)]
    print(group, sides[0]['cases'], *[f'{k}={sides[0][k]}->{sides[1][k]}' for k in 'verified direct capture insert stream delete put owned extra missed posts update reads'.split()])
    assert all(sides[1][k] == 0 for k in ('extra','missed','update','delete','reads'))
    if group=='normal':
        assert sides[0] == sides[1]
assert old['reject','tweet']['owned']==1 and new['reject','tweet']['owned']==0
assert new['mixed','sibling']['owned']==1
assert new['time','lateChild']['owned']==0
