"""Generate the two original suits through Blockbench MCP. Requires Pillow and local YSM 2.6.5."""
import json,base64,zipfile,sys,time,urllib.request as u
from pathlib import Path
from wrist import screen
from PIL import Image,ImageDraw
ROOT=Path(__file__).resolve().parents[4]
asset=ROOT/'mods/HD2Mission/src/main/resources/assets/hd2mission/armory'
art=ROOT/'art/armory'
asset.mkdir(parents=True,exist_ok=True)
art.mkdir(parents=True,exist_ok=True)
z=zipfile.ZipFile(sys.argv[1])
ref='assets/yes_steve_model/builtin/misc/2_steve/'
def skeleton(name):
    g=json.loads(z.read(ref+'models/'+name+'.json'))['minecraft:geometry'][0]
    return [{k:b[k] for k in ['name','parent','pivot'] if k in b} for b in g['bones']]
def call(action,**params):
    d=dict(action=action,params=params,id=1)
    r=json.load(u.urlopen(u.Request('http://127.0.0.1:8787',json.dumps(d).encode(),{'Content-Type':'application/json'}),timeout=60))
    if not r['ok']:raise ValueError(r['error'])
    return r['result']
def write(p,obj):p.write_text(json.dumps(obj,separators=(',',':')),encoding='utf8')
# Shared material atlas. Different edge colors, seams, vents and faceted visor reflections.
colors=['151c26','293342','455469','687b8d','eeb337','ffdd75','101822','37627b','7ae4ff','263c38','425e4d','658466','b1c584','192927','194c4c','69f7ce','978263','e3e5d7','a53932','0c1017']
im=Image.new('RGB',(128,128))
for mat,h in enumerate(colors):
    x0=(mat%8)*16;y0=(mat//8)*16
    rgb=bytes.fromhex(h)
    for y in range(16):
        for x in range(16):
            light=(15 if y==0 else 7 if x==0 else -20 if y==15 else -10 if x==15 else 0)+((x*2+y*7+x*y)%7-3)
            if mat in (7,14):
                light=([35,20,7,-4,-9,-15,-20,-26][y//2]+(49 if 2<=x+y//3<=3 else 20 if x+y//3==12 else 0))
            if mat==6:light+=9 if y%4==0 else 0
            if mat in (2,10) and x in (2,13) and y in (2,13):light+=32
            im.putpixel((x0+x,y0+y),tuple(max(0,min(255,c+light)) for c in rgb))
im.save(asset/'alloy.png')
def build(scout):
    name='scout' if scout else 'basic'
    groups=skeleton('main')
    groups=[dict(name=b['name'],parent=b.get('parent'),origin=[-b['pivot'][0],*b['pivot'][1:]]) for b in groups]
    print(call('new_project',format='bedrock',name='HD2_'+name,geometry_name='hd2_'+name,texture_width=128,texture_height=128))
    tex=call('import_texture',path=str(asset/'alloy.png'))['uuid']
    time.sleep(.35)
    call('add_groups',groups=groups)
    cubes=[]
    # x positive towards wearer's right, center X/Z and bottom Y in pixels.
    def box(b,n,x,y,z,w,h,d,mat,r=0,tilt=0):
        low=[x-w/2,y,z-d/2];high=[x+w/2,y+h,z+d/2]
        u=(mat%8)*16;v=(mat//8)*16
        faces={face:dict(uv=[u+.1,v+.1,u+15.9,v+15.9],texture=tex) for face in ('north','south','up','down','east','west')}
        cubes.append(dict(parent=b,name=n,origin=[x,y+h/2,z],rotation=[tilt,0,r],box_uv=False,autouv=0,faces=faces,
                          **{'from':[round(t,4) for t in low],'to':[round(t,4) for t in high]}))
    plate,edge,under,mark,lit,glass=(10,11,9,12,15,14) if scout else (2,3,1,4,8,7)
    H='Head'
    box(H,'pressure seal',0,24,0,7.8,7.7,7.6,under)
    box(H,'crown',0,30.15,0,8.2,1.9,8.1,plate)
    box(H,'cap',0,32,0,6.7,.42,6.8,edge)
    box(H,'gasket',0,26,-3.9,7.88,4.2,.75,19)
    box(H,'visor',0,27.55 if scout else 26.8,-4.29,7.45,1.7 if scout else 3.05,.42,glass)
    box(H,'light stripe',0,29.12 if scout else 29.65,-4.52,6.9,.16,.08,lit)
    box(H,'brow',0,29.55 if scout else 30,-4.27,8.35,.56,1.65 if scout else 1,plate,tilt=-8)
    box(H,'breather',0,24.26,-3.95,3.5,2.1 if scout else 1.64,1.64,plate,tilt=10)
    box(H,'intake',0,24.62,-4.84,2.3,1 if scout else .7,.18,6)
    for s in (-1,1):
        box(H,'temple',s*3.82,26.05,0,1,4,7.85,plate)
        box(H,'ear seal',s*4.39,26.3,0,.42,3.4,3.5,19)
        box(H,'receiver',s*4.64,26.75,0,.33,2.5,2.5,edge)
        box(H,'cheek',s*2.95,24.76,-3.97,2.15,2.5 if scout else 1.75,1.2,edge,s*25)
        box(H,'chevron',s*2.95,25.52,-4.61,1.7,.44,.17,mark,s*25)
        box(H,'jaw',s*3.69,24.4,-1.26,.92,2.07,5,plate)
        box(H,'rim',s*3.75,27,-4.32,.4,2.7,.56,under,s*9)
    if scout:
        box(H,'optic housing',2.5,29.8,-4,2.1,1.6,2,9)
        box(H,'optic',2.5,30.05,-5.08,1.18,1.05,.38,15)
        box(H,'sensor vane',-4.25,29,2,.35,4.3,.64,13,-9)
        box(H,'scarf',0,23.3,0,8.8,1.72,8.46,10,tilt=5)
    else:
        box(H,'gold spine',0,32.39,0,1.5,.14,6.85,4)
        box(H,'forehead',0,30.52,-4.11,1.5,1.5,.26,4)
    T='UpperBody';B='UpBody'
    box(T,'vest',0,18,0,8,6,4.36,under)
    box(T,'back yoke',0,18.4,2.54,7.5,5.1,.85,plate)
    box(T,'cuirass',0,18.15,-2.4,7.96,4.98,1,plate,tilt=-6)
    box(T,'gorget',0,22.92,-1,7.7,.95,3.7,edge)
    box(T,'sternum',0,19.65,-3.05,1.4,1.35,.42,19)
    box(T,'indicator',0,20,-3.3,.82,.34,.14,lit)
    box(B,'waist',0,12,0,7.58,6,4,6)
    for i in range(3):box(B,'flex',0,14+i*1.28,-2.03,6.62+i*.43,1.09,.92,under,tilt=-8)
    box(B,'belt',0,12.3,0,8.34,1.54,4.78,0)
    box(B,'clasp',0,12.46,-2.64,2.05,1.26,.53,edge)
    if scout:box(T,'sling',.5,17.6,-3.46,1.12,7.5,.47,16,-43)
    for s,side in [(-1,'Left'),(1,'Right')]:
        box(T,'mantle',s*2,21.03,-2.97,3.88,1.12,.6,edge,s*14)
        box(T,'stripe',s*2,20.9,-3.31,3.43,.4,.1,mark,s*14)
        box(B,'pouch',s*2.67,12,-2.84,2.25,2.44,1.36,16 if scout else under)
        box(B,'flap',s*2.67,13.37,-3.58,2.31,.87,.24,edge)
        A=side+'Arm';F=side+'ForeArm';L=side+'Leg';K=side+'LowerLeg'
        box(A,'sleeve',s*6,17.45,0,3.86,6,3.92,under)
        box(A,'pauldron',s*6.25,20.42 if scout else 19.55,0,4.45,3.37 if scout else 4.46,5.15,plate,s*8)
        box(A,'rank',s*6.28,21,-2.62,3.65,.7,.25,mark,s*8)
        box(A,'cap',s*6.06,23.43,0,4.38,.82,4.94,edge,s*8)
        box(F,'glove',s*6,11.5,0,3.82,6,3.86,0)
        box(F,'bracer',s*6,13.62,0,4.09,3.15,4.33,plate)
        box(F,'cuff',s*6,13.4,0,4.18,.66,4.44,mark if not scout else 16)
        box(F,'knuckle',s*6,11.65,-1.94,3.22,1.24,.4,under)
        if side == 'Left':
            for instrument in screen(scout):box(F,*instrument)
        box(L,'thigh',s*2,6.05,0,3.94,6.1,3.91,under)
        box(L,'thigh guard',s*2,7.68,-1.97,3.41,3.05,.7,plate)
        box(L,'band',s*2,8.28,0,3.99,.75,4.81,16 if scout else 0)
        box(K,'shin',s*2,.13,0,3.9,6,4.1,0)
        box(K,'greave',s*2,1.75,-2,3.36,3.44,.82,under if scout else plate)
        box(K,'knee',s*2,4.88,-2.19,3.55,2.3,1.27,edge,tilt=-9)
        box(K,'boot',s*2,0,-.35,3.96,1.85,5.18,19)
        box(K,'toe',s*2,.36,-2.54,3.8,1.18,1.3,under,tilt=-14)
    print(call('add_cubes',cubes=cubes)['created'])
    call('save_project',path=str(art/(name+'.bbmodel')))
    call('export_project',path=str(asset/(name+'.json')))
    time.sleep(.6)
    shot=call('screenshot',view='front',width=512,height=600,annotate=False)
    for val in shot.values():
        if isinstance(val,str) and len(val)>500:
            (art/(name+'.png')).write_bytes(base64.b64decode(val.split(',')[-1]))
if __name__=='__main__':
    for n in sys.argv[2:] or ['basic','scout']:build(n=='scout')
