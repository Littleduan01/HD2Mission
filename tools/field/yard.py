"""Build the independent  field testing range. Never edits an existing project."""
from editor import Builder,ROOT
import base64,json
from pathlib import Path
from hashlib import sha256
m=Builder()
out=ROOT/'maps/field-0017'
out.mkdir(exist_ok=True,parents=True)
if any(out.glob('yard.*')):raise SystemExit('Export exists. Back it up before rebuilding.')
if m.call('get_scene')['dirty']:raise SystemExit('Editor has unsaved changes.')
layout={}
def fill(x,y,z,X,Y,Z,material):
    for a in range(x,X+1):
        for b in range(y,Y+1):
            for c in range(z,Z+1):layout[a,b,c]=material
def one(x,y,z,material):fill(x,y,z,x,y,z,material)
dark='polished_deepslate'
light='smooth_stone'
edge='polished_blackstone_bricks'
yellow='yellow_concrete'
lamp='sea_lantern'
orange='orange_concrete'
metal='iron_block'
slab='smooth_stone_slab'
fill(0,0,0,32,0,22,dark)
fill(1,0,1,31,0,21,'deepslate_tiles')
for z in [0,22]:
    for x in range(33):
        one(x,0,z,lamp if x%8==0 else yellow if x%3==0 else edge)
for x in [0,32]:
    for z in range(1,22):
        one(x,0,z,lamp if z%5==0 else edge)
# West straight lane. A 2.0 m header, a 1.5 m passage and a 1.0 m crawl.
for x in [2,6]:
    fill(x,1,3,x,2,12,edge)
    for z in (3,7,11):
        one(x,2,z,lamp)
        one(x,1,z,orange)
fill(2,3,3,6,3,6,metal)
fill(2,3,7,6,3,9,light)
fill(3,2,7,5,2,9,'top')
fill(2,2,10,6,2,12,dark)
for z in [3,7,10]:
    fill(2,3,z,6,3,z,yellow)
for z in (1,13,15,17,19):
    fill(3,0,z,5,0,z,light)
# Central lane. Climb five half steps, turn and descend.
for i in range(11):
    h=min(i,10-i)
    z=5+i
    if h>=2:fill(10,1,z,13,h//2,z,light)
    if h%2:fill(10,h//2+1,z,13,h//2+1,z,slab)
    for x in [9,14]:
        fill(x,1,z,x,1+h//2,z,dark)
        one(x,1+h//2,z,lamp if i in (0,5,10) else orange)
# L and U shaped corners with 1- and 2-wide passages.
for x,z,X,Z in [(8,17,17,17),(8,17,8,21),(10,19,15,19),(17,17,17,21),(16,2,16,13),(18,2,18,10),(18,12,20,12)]:
    fill(x,1,z,X,2,Z,edge)
    for a in range(x,X+1):
        for b in range(z,Z+1):one(a,2,b,yellow if (a+b)%4==0 else dark)
# Clear drop area. 9x9 perimeter, four illuminated approaches. No props in clearance.
for x in range(21,32):
    for z in range(5,16):
        a,b=abs(x-26),abs(z-10)
        if max(a,b)==5:one(x,0,z,orange if (a+b)%2 else edge)
        elif max(a,b)==4:one(x,0,z,lamp if a*b==0 else light)
        elif a+b<=2:one(x,0,z,yellow if a*b==0 else dark)
for x in (21,31):
    for z in (4,16):
        fill(x,1,z,x,3,z,edge)
        one(x,2,z,orange);one(x,4,z,lamp);one(x,5,z,slab)
for x in (22,25,28,31):
    fill(x,0,18,x,0,21,'cyan_concrete')
    one(x,0,18,lamp)
m.call('new_project',name='0017_FieldRange',minecraft_version='1.21.1')
palette={}
for name in set(layout.values())-{'top'}:
    full='minecraft:'+name
    match=next(x for x in m.call('search_palette',query=name,limit=80)['items'] if x['name']==full)
    palette[name]=full
for key,typ in [('top','top'),(slab,'bottom')]:
    palette[key]=dict(name='minecraft:'+slab,properties=dict(type=typ))
m.call('set_blocks',blocks=[dict(pos=list(p),state=palette[s]) for p,s in layout.items()])
assert m.call('get_scene')['blockCount']==len(layout)
for name,view in [('isometric',dict(preset='isometric')),('top',dict(preset='top')),('entry',dict(projection='perspective',position=[25,2.62,21],target=[24,1.4,10]))]:
    m.call('set_camera',**view)
    shot=m.call('capture_screenshot',transparent=True,width=1152)
    (out/(name+'.png')).write_bytes(base64.b64decode(shot))
m.call('set_camera',preset='isometric')
for ext in ('litematic','nbt'):
    p=out/('yard.'+ext)
    result=m.call('save_project',path=str(p))
    assert result['bytes']==p.stat().st_size
    print(p.name,result['bytes'],sha256(p.read_bytes()).hexdigest())
print(len(layout),'blocks',len(palette),'states',m.call('get_scene')['dirty'])
