"""Small clients for the local Blockbench 5.2.4 bridge and Builder MCP desktop."""
import json, urllib.request as http
from pathlib import Path
ROOT=Path(__file__).resolve().parents[4]
ART=ROOT/'art/field'
ASSETS=ROOT/'mods/HD2Mission/src/main/resources/assets/hd2mission'
def bb(action,**params):
    data=json.dumps(dict(action=action,id=1,params=params)).encode()
    with http.urlopen(http.Request('http://127.0.0.1:8787',data,{'Content-Type':'application/json'}),timeout=90) as r:
        reply=json.load(r)
    if not reply['ok']:raise RuntimeError(reply.get('error'))
    return reply['result']
class Builder:
    def __init__(self):
        self.headers={'Accept':'application/json, text/event-stream','Content-Type':'application/json'}
        self.i=0
        self.rpc('initialize',dict(protocolVersion='2025-03-26',capabilities={},clientInfo=dict(name='field',version='1')))
        self.rpc('notifications/initialized',{},True)
    def rpc(self,method,params,notify=False):
        message=dict(jsonrpc='2.0',method=method,params=params)
        self.i+=1
        if not notify:message['id']=self.i
        with http.urlopen(http.Request('http://127.0.0.1:38741/mcp',json.dumps(message).encode(),self.headers),timeout=120) as r:
            if r.headers.get('Mcp-Session-Id'):self.headers['Mcp-Session-Id']=r.headers['Mcp-Session-Id']
            raw=r.read().decode()
        if notify:return
        reply=json.loads(next((l[5:] for l in raw.splitlines() if l.startswith('data:') and 'jsonrpc' in l),raw))
        if 'error' in reply:raise RuntimeError(reply['error'])
        return reply['result']
    def call(self,tool,**args):
        reply=self.rpc('tools/call',dict(name=tool,arguments=args))
        content=reply['content'][0]
        if reply.get('isError'):raise RuntimeError(str(content)[:500])
        if content['type']=='image':return content['data']
        try:return json.loads(content['text'])
        except ValueError:return content['text']
if __name__=='__main__':
    print(bb('get_status').get('blockbench_version'))
    m=Builder()
    print(str(m.call('get_scene'))[:580])
    print(str(m.call('search_palette',query='smooth_stone_slab',limit=2))[:300])
    print([i['name'] for i in m.rpc('tools/list',{})['tools']])
