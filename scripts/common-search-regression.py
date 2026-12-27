"""Regression for common food terms and fresh discovery; no order placement."""
import json,re,urllib.request,urllib.error,os
BASE=os.getenv('TWIGGY_TEST_URL','http://127.0.0.1:18125');op=urllib.request.build_opener(urllib.request.ProxyHandler({}))
def req(path,body=None,t=None,method=None,status=200,raw=False):
 h={'Content-Type':'application/json'}
 if t:h['Authorization']='Bearer '+t
 try:
  with op.open(urllib.request.Request(BASE+path,headers=h,data=json.dumps(body).encode() if body is not None else None,method=method),timeout=25) as r:code=r.status;value=r.read().decode()
 except urllib.error.HTTPError as e:code=e.code;value=e.read().decode()
 assert code==status,(path,code,value[:200]);return value if raw else json.loads(value)
def fresh(diet='veg',allergens=None):
 p={'city':'Bengaluru','diet':diet,'budget':500,'allergens':allergens or [],'address':'Test address'}
 t=req('/api/guest',p)['token'];req('/api/profile',p,t,'PUT');return t
def tool(t,name,body=None,status=200):return req('/api/tools/'+name,body or {},t,status=status)
def chat(t,msg):
 raw=req('/api/chat',{'message':msg},t,raw=True);events=[]
 for part in raw.replace('\r','').split('\n\n'):
  m=re.search(r'^event:\s*(.+)$',part,re.M);d=re.search(r'^data:\s*(.+)$',part,re.M)
  if m and d:events.append((m.group(1),json.loads(d.group(1))))
 return ''.join(v for k,v in events if k=='delta'),next((v for k,v in events if k=='choices'),[])
def choices(t,msg,word):
 reply,items=chat(t,msg);assert items and all(word in x['name'].lower() for x in items),(msg,reply,items);return items
v=fresh();n=fresh('nonveg');e=fresh('eggetarian');allergy=fresh('nonveg',['egg'])
for word in ['idly','idli','idlis','idly sambar']:
 assert all('idli' in x['name'].lower() for x in tool(v,'search_restaurants',{'query':word})['dishes']); choices(v,'i want '+word,'idli')
print('PASS idly/idli/idlis and dish variants in MCP and Genie')
r,_=chat(v,'biryani');assert 'not listed in bengaluru' in r.lower() and 'rice dishes instead' in r,r
choices(v,'yes','rice')
for word in ['chicken','egg']:
 r,items=chat(v,word);assert 'vegetarian' in r and 'dietary preference' in r and not items,r
 choices(n,word,word)
choices(e,'egg','egg');r,items=chat(e,'chicken');assert not items and 'eggetarian' in r,r
r,items=chat(allergy,'egg');assert not items and 'allergen restriction (egg)' in r,r
print('PASS real city availability, rice alternatives, vegetarian/eggetarian/nonveg and egg allergy')
old=tool(v,'add_to_cart',{'dish_id':'D2718','quantity':5});assert old['total']==460
r,items=chat(v,'Show spicy dishes');assert items and all(x['spice_level']>=4 for x in items),r
assert tool(v,'view_cart')==old
assert any(x['restaurant_id']!=old['items'][0]['restaurant_id'] for x in items),items
r,items=chat(v,'i want idly');assert items and all('idli' in x['name'].lower() for x in items),r
assert tool(v,'view_cart')==old
r,_=chat(v,'pick 1');assert 'another restaurant' in r.lower(),r
assert tool(v,'view_cart')==old
print('PASS fresh city-wide browse with ₹460 basket, no stale restaurant or budget lock, safe cross-restaurant refusal')
assert req('/api/orders',t=v)==[]

