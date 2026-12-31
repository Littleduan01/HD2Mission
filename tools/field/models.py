"""Build the two editable field props using Blockbench MCP. Run once in an empty BB window."""
from editor import ASSETS, ART, ROOT, bb
from PIL import Image,ImageDraw
import base64,json,time
P=['111920','26313e','394958','657987','a6b3ba','eadfc8','fff4de','db691b',
   'ffa22b','ffcd48','10453f','058961','21d599','7ffff0','ffffff','8f4020']
def atlas(path):
    im=Image.new('RGB',(128,64))
    for i,h in enumerate(P):
        for x in range(16):
            for y in range(16):
                light=14 if y==0 else 6 if x==0 else -20 if y==15 else -11 if x==15 else 0
                if i in (11,12):light+=22 if x in [2,3,4] else -15 if x>12 else 0
                if i in (2,3,5) and x in (2,13) and y in (2,13):light+=19
                light+=((x*3+y*7+x*y)%7-3)
                im.putpixel(((i%8)*16+x,(i//8)*16+y),tuple(max(0,min(255,c+light)) for c in bytes.fromhex(h)))
    path.parent.mkdir(parents=True,exist_ok=True)
    im.crop((0,0,128,32)).save(path)
def prop(name):
    tex=ASSETS/f'textures/entity/{name}.png'
    atlas(tex)
    bb('new_project',format='bedrock',name=name,geometry_name=name,texture_width=128,texture_height=32)
    uid=bb('import_texture',path=str(tex))['uuid']
    time.sleep(.3)
    gr=[dict(name='root',origin=[0,0,0])]
    cubes=[]
    def bone(n,x,y,z):gr.append(dict(name=n,parent='root',origin=[x,y,z]))
    def box(n,x,y,z,w,h,d,mat,b='root',r=0):
        u=(mat%8)*16;v=mat//8*16
        faces={f:dict(uv=[u+.2,v+.2,u+15.8,v+15.8],texture=uid) for f in ('north','south','east','west','up','down')}
        cubes.append(dict(name=n,parent=b,origin=[x,y,z],rotation=[0,0,r],autouv=0,faces=faces,box_uv=False,
                         **{'from':[round(x-w/2,4),round(y-h/2,4),round(z-d/2,4)],
                            'to':[round(x+w/2,4),round(y+h/2,4),round(z+d/2,4)]}))
    if name=='stim':
        bone('press',0,4,0)
        box('grip',0,0,.55,3.25,9,2.1,1)
        for y in [-2,-.67,.67,2]:box('grip rib',0,y,1.55,3.43,.62,.65,2)
        box('rail',0,0,-.66,3.5,7.3,1.6,3)
        box('cell',0,0,-1.32,2.94,5.2,1.28,11)
        box('window',0,0,-1.99,2.35,4.56,.1,12)
        box('highlight',-1,0,-2.06,.17,4.31,.08,13)
        box('signal',0,0,-2.1,1.95,.7,.14,14)
        box('signal',0,0,-2.1,.7,1.95,.14,14)
        for s in (-1,1):
            box('band',0,2.88*s,-.25,3.97,.83,3.9,4)
            box('bezel',0,3.78*s,-.48,3.66,1.06,3.4,2)
            box('status',0,3.78*s,-2.2,1.36,.43,.15,13)
            box('guard',1.69*s,3.75,-.15,.64,1.91,3.6,3)
        box('contact',0,-4.66,-.16,2.95,.8,2.96,0)
        box('contact light',0,-5.03,-.16,2.15,.2,2.25,12)
        box('thumb',0,4.7,0,2.5,1.36,2.95,7,'press')
        for z in (-1,0,1):box('thumb ridge',0,5.43,z,2.35,.24,.5,8,'press')
    else:
        box('foot',0,1,0,22,2,22,0)
        box('lower rim',0,3.15,0,23,2.4,23,2)
        box('pedestal',0,13.45,0,10,18.8,10,1)
        box('upper rim',0,23.55,0,22.5,2.25,22.5,2)
        box('hatch track',0,25.26,0,21,1.2,21,0)
        for x in (-1,1):
            lid='lid_left' if x<0 else 'lid_right'
            bone(lid,x*5.5,26,0)
            box('slider',x*5.4,26.8,0,10.73,1.85,21.9,3,lid)
            box('cap',x*5.3,28,0,9.6,.8,20.1,2,lid)
            for z in (-8,8):box('safety',x*6,28.53,z,7,.3,2.25,8,lid)
            box('panel',x*3,28.57,0,2.4,.4,9,4,lid)
            for z in (-1,1):
                box('rail',x*9.5,13.4,z*9.5,2.9,18.3,2.9,1)
                box('bumper',x*9.6,2,z*9.6,4.7,4,4.7,3)
                box('pad',x*9.6,4.21,z*9.6,4.6,.56,4.6,8)
                box('corner',x*9.6,23.5,z*9.6,3.9,2.4,3.9,8)
        for i in range(4):
            group=f'box_{i}'
            def face(n,x,y,z,w,h,d,mat,b='root'):
                coords=[(x,-z),(z,x),(-x,z),(-z,-x)]
                X,Z=coords[i]
                if i%2:w,d=d,w
                box(n,X,y,Z,w,h,d,mat,b)
            bone(group,*[(0,13,-8),(8,13,0),(0,13,8),(-8,13,0)][i])
            face('bay',0,13.5,5.11,11,17.7,.4,0)
            face('lamp',0,23.65,11.35,5.2,.69,.46,13)
            for s in (-1,1):
                face('guide',s*6.49,13.52,7.97,1.29,18,5.99,3)
                face('catch',s*6.47,19.9,11.07,1.33,3,.34,8)
                face('foot stripe',s*3,3.1,11.6,3,.55,.25,9)
            face('case',0,13.5,7.93,10.89,14.75,4.63,5,group)
            face('inset',0,13.41,10.27,8.65,9.28,.27,6,group)
            for y in (6.71,20.26):
                face('binding',0,y,8.16,11.1,1.13,4.86,4,group)
            face('handle',0,17.87,11.41,6.22,1.15,1.12,7,group)
            for s in (-1,1):
                face('pivot',2.53*s,18.55,10.87,1.18,2.01,1.94,8,group)
            face('lock plate',0,12,10.65,4.82,4.8,.57,10,group)
            face('live',0,12,11,3.86,3.86,.31,12,group)
            face('cross',0,12,11.23,2.98,1,.2,14,group)
            face('cross',0,12,11.23,1,2.98,.2,14,group)
    bb('add_groups',groups=gr)
    assert bb('add_cubes',cubes=cubes)['created']==len(cubes)
    bb('save_project',path=str(ART/(name+'.bbmodel')))
    file=ASSETS/'geo'/f'{name}.geo.json'
    file.parent.mkdir(parents=True,exist_ok=True)
    bb('export_project',path=str(file))
    geo=json.loads(file.read_bytes())['minecraft:geometry'][0]
    assert geo['description']['identifier']=='geometry.'+name
    assert {b['name'] for b in geo['bones']}=={g['name'] for g in gr}
    print(name,len(cubes),geo['description'])
    shot=bb('screenshot',view='isometric',width=672,height=672,annotate=False)
    data=next(s for s in shot.values() if isinstance(s,str) and len(s)>500)
    (ART/(name+'.png')).write_bytes(base64.b64decode(data.split(',')[-1]))
if __name__=='__main__':
    for name in ['stim','supply']:prop(name)
