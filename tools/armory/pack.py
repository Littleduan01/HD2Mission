"""Stage four independent YSM combinations from the two Blockbench exports.
Animations and pivots are read locally from the bundled CC0 rig, never from a game asset archive.
"""
from pathlib import Path
import sys,json,zipfile,copy,shutil,hashlib
ROOT=Path(__file__).resolve().parents[4]
base=ROOT/'mods/HD2Mission/src/main/resources/assets/hd2mission/armory'
def read(data):return json.loads(data)['minecraft:geometry'][0]
def stage(jar,target):
    digest=hashlib.sha512(jar.read_bytes()).hexdigest()
    if digest!='75a655fe095565d949aeea5e333f3e1501443b796b250aeabe1ac230c47a99cbac6b7470956b4458f5c982c2cf8a17f170b53e0805b4f4079874fc9975b10dce':raise ValueError('Expected official NeoForge 1.21.1 YSM 2.6.5')
    z=zipfile.ZipFile(jar); ref='assets/yes_steve_model/builtin/misc/2_steve/'
    meta=json.loads(z.read(ref+'ysm.json'))
    assert meta['metadata']['license']['type']=='CC 0'
    meta['metadata']={'name':'MyHD2','authors':[{'name':'MyHD2','role':'Design'}],'tips':'Animation: YSM bundled CC0 rig'}
    meta['files']['player']['texture']=['textures/alloy.png']
    meta['properties']['free']=False
    suits={n:read((base/(n+'.json')).read_bytes()) for n in ['basic','scout']}
    for head in suits:
        for body in suits:
            name='hd2_'+head+'_'+body
            folder=target/'config'/'yes_steve_model'/'custom'/name
            def save(key,data):
                f=folder/key;f.parent.mkdir(exist_ok=True,parents=True)
                f.write_bytes(data if isinstance(data,bytes) else json.dumps(data,separators=(',',':')).encode())
            main=copy.deepcopy(suits[body])
            main['description']['identifier']='geometry.'+name
            main['bones']=[b if b['name']!='Head' else next(h for h in suits[head]['bones'] if h['name']=='Head') for b in main['bones']]
            arm=copy.deepcopy(main)
            arm['description']['identifier']='geometry.'+name+'_arm'
            arm['bones']=[]
            for b in read(z.read(ref+'models/arm.json'))['bones']:
                bone={k:v for k,v in b.items() if k in ['name','parent','pivot']}
                cubes=copy.deepcopy(next(i for i in main['bones'] if i['name']==b['name']).get('cubes',[]))
                for c in cubes:
                    for key in ('origin','pivot'):
                        if key in c:
                            c[key][0]+=4 if b['name'].startswith('Right') else -4
                            c[key][1]+=5.25
                if cubes:bone['cubes']=cubes
                arm['bones'].append(bone)
            for mode,g in [('arm',arm),('main',main)]:
                assert all('uv' in c for b in g['bones'] for c in b.get('cubes',[]))
                save('models/'+mode+'.json',{'format_version':'1.12.0','minecraft:geometry':[g]})
            meta['metadata']['name']=name
            for f in meta['files']['player']['animation'].values():save(f,z.read(ref+f))
            save('textures/alloy.png',(base/'alloy.png').read_bytes())
            save('ysm.json',meta)
            print(name,sum(len(b.get('cubes',[])) for b in main['bones']))
    (target/'mods').mkdir(parents=True,exist_ok=True)
    shutil.copy2(jar,target/'mods'/jar.name)
if __name__=='__main__':stage(Path(sys.argv[1]),Path(sys.argv[2]))
