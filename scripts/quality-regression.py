"""Regression checks against an isolated local Twiggy server; no order placement."""
import json, re, time, urllib.request, urllib.error, os
BASE=os.getenv('TWIGGY_TEST_URL','http://127.0.0.1:18123')
op=urllib.request.build_opener(urllib.request.ProxyHandler({}))
def req(path,body=None,t=None,method=None,status=200,raw=False):
    h={'Content-Type':'application/json'}
    if t:h['Authorization']='Bearer '+t
    try:
        with op.open(urllib.request.Request(BASE+path,headers=h,data=json.dumps(body).encode() if body is not None else None,method=method),timeout=25) as r: code=r.status; value=r.read().decode()
    except urllib.error.HTTPError as e:code=e.code;value=e.read().decode()
    assert code==status,(path,code,value[:240])
    return value if raw else json.loads(value)
def guest(allergens):
    p={'city':'Bengaluru','diet':'veg','budget':500,'allergens':allergens,'address':'Test address'}
    t=req('/api/guest',p)['token'];assert req('/api/profile',p,t,'PUT')['preferences_confirmed'];return t
def tool(t,name,body=None,status=200):return req('/api/tools/'+name,body or {},t,status=status)
def chat(t,msg):
    raw=req('/api/chat',{'message':msg},t,raw=True)
    return ''.join(json.loads(x) for x in re.findall(r'event:\s*delta\r?\ndata:\s*(.*)',raw))
a=guest(['peanut']);b=guest([])
bad={'city':'Bengaluru','diet':'veg','budget':500,'allergens':[],'lat':12.97};assert 'both' in req('/api/profile',bad,b,'PUT',400)['error'].lower()
for q,reason in [('peanut chikki','allergen restriction'),('pizza','not listed')]:
    result=tool(a,'search_restaurants',{'query':q});assert not result['dishes'];assert reason in result['no_match_reason'].lower(),result
    response=chat(a,'Show me '+q).lower();assert q in response and reason in response,response
assert tool(a,'search_restaurants',{'query':'fruit custard'})['dishes']
assert 'allergen' in tool(a,'add_to_cart',{'dish_id':'D2718'},400)['error'].lower()
print('PASS query-specific root causes, safe custard results, direct allergen rejection')
c=tool(b,'add_to_cart',{'dish_id':'D2718','quantity':5});assert c['total']==460 and c['free_delivery_eligible']
error=tool(b,'add_to_cart',{'dish_id':'D2718'},400)['error'];assert 'would exceed' in error and 'unchanged' in error,error
assert tool(b,'view_cart')==c and not tool(a,'view_cart')['items']
assert tool(b,'preview_order')['confirmation_id']
assert tool(b,'place_order',{'confirmation_id':'not-a-valid-id'},400)
assert tool(b,'add_to_cart',{'mode':'clear','revision':c['revision']})['total']==0
print('PASS 460 unchanged after attempted 552, free delivery threshold, isolated baskets, preview and invalid placement rejection')
d=tool(b,'search_restaurants',{'query':'idli sambar','limit':100})['dishes'];combo=next(x for x in d if x['price']==343)
assert 'would exceed' in tool(b,'add_to_cart',{'dish_id':combo['id'],'quantity':2},400)['error'];assert not tool(b,'view_cart')['items']
assert req('/api/discovery/directory',t=b)['restaurants']
assert len(req('/api/discovery/directory',t=b)['restaurants'])==20
assert all(x['eta_minutes']<=30 for x in tool(b,'search_restaurants',{'max_eta':30,'limit':100})['dishes'])
print('PASS oversized variant rollback and ETA <=30, discovery data')
user=req('/api/signup',{'email':f'quality-{time.time_ns()}@example.test','password':'local-test-pass','address':'Test address'},b)['token']
c=tool(user,'add_to_cart',{'dish_id':'D2718','quantity':5});p=tool(user,'preview_order');discount=req('/api/offer',{'code':'FIRST100'},user)
assert discount['discount']==100 and discount['total']==360
assert tool(user,'preview_order')['confirmation_id']!=p['confirmation_id']
assert req('/api/orders',t=user)==[]
print('PASS registration, coupon calculation, fresh preview and no orders')

