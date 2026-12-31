"""Read-only check after pack.py: python check_wrist.py <pack target>."""
import json
import sys
from pathlib import Path
from wrist import screen

root=Path(__file__).resolve().parents[4]
custom=Path(sys.argv[1])/'config/yes_steve_model/custom'

def watch(path):
    bones=json.loads(path.read_bytes())['minecraft:geometry'][0]['bones']
    forearm,=[b for b in bones if b['name']=='LeftForeArm']
    assert forearm['parent']=='LeftArm'
    assert len(forearm['cubes'])==4+len(screen(False))
    return forearm['cubes'][4:]

def children(nodes,identifier):
    for node in nodes:
        if isinstance(node,dict):
            if node['uuid']==identifier:return node['children']
            result=children(node['children'],identifier)
            if result is not None:return result

for body in ['basic','scout']:
    source=json.loads((root/'art/armory'/f'{body}.bbmodel').read_bytes())
    branch,=[g for g in source['groups'] if g['name']=='LeftForeArm']
    ids=children(source['outliner'],branch['uuid'])
    visible=[c for c in source['elements'] if c['uuid'] in ids and c['name'].startswith('wrist ')]
    lines=screen(body=='scout')
    assert len(visible)==len(lines)
    expected=watch(root/f'mods/HD2Mission/src/main/resources/assets/hd2mission/armory/{body}.json')
    for c,box,line in zip(visible,expected,lines,strict=True):
        label,x,y,z,w,h,d,color=line
        assert c['name']==label
        assert c['from']==[round(x-w/2,5),y,round(z-d/2,5)]
        assert c['to']==[round(x+w/2,5),round(y+h,5),round(z+d/2,5)]
        assert box['origin']==[-c['to'][0],c['from'][1],c['from'][2]]
        assert box['size']==[w,h,d]
        assert box['uv']['north']['uv']==[color%8*16+.1,color//8*16+.1]
        assert 11.5<=y<y+h<=17.5 and z<0
    for helmet in ['basic','scout']:
        name=f'hd2_{helmet}_{body}'
        directory=custom/name/'models'
        assert watch(directory/'main.json')==expected
        for a,b in zip(watch(directory/'arm.json'),expected,strict=True):
            assert a['size']==b['size'] and a['uv']==b['uv']
            x,y,z=b['origin']
            assert a['origin']==[x-4,y+5.25,z]
        print('PASS',name,len(lines),'LeftForeArm parts in editable, exported, YSM main and first-person geometry')
