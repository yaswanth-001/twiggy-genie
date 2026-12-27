import json,urllib.request,urllib.error,time,re
base="http://127.0.0.1:18123";op=urllib.request.build_opener(urllib.request.ProxyHandler({}))
def req(path,body=None,token=None,method=None,raw=False):
 h={"Content-Type":"application/json"}
 if token:h["Authorization"]="Bearer "+token
 with op.open(urllib.request.Request(base+path,data=json.dumps(body).encode() if body is not None else None,headers=h,method=method),timeout=10) as r:
  return r.read().decode() if raw else json.load(r)
def chat(t,s):
 raw=req("/api/chat",{"message":s},t,raw=True);events=[]
 for event in raw.replace("\r","").split("\n\n"):
  m=re.search(r"^event:\s*(.+)$",event,re.M);d=re.search(r"^data:\s*(.+)$",event,re.M)
  if m and d: events.append((m.group(1),json.loads(d.group(1))))
 return events
for _ in range(15):
 try:
  assert req("/api/health")["status"]=="ready";break
 except Exception:time.sleep(1)
profile={"city":"Bengaluru","diet":"veg","budget":500,"allergens":[],"address":"MG Road"}
t=req("/api/guest",profile)["token"]
req("/api/profile",profile,t,"PUT")
events=chat(t,"show spicy dishes")
choices=[v for k,v in events if k=="choices"][-1];assert choices
chat(t,"pick 1")
before=req("/api/tools/view_cart",{},t)
events=chat(t,"no open taht restuarnt")
nav=[v for k,v in events if k=="navigate_restaurant"]
assert nav and nav[0]["restaurant_id"]==before["items"][0]["restaurant_id"],events
after=req("/api/tools/view_cart",{},t);assert before==after
assert any(k=="tool" and v["name"]=="get_menu" and v["ok"] for k,v in events)
assert req("/api/discovery/restaurants/"+nav[0]["restaurant_id"],token=t)["restaurant"]["id"]==nav[0]["restaurant_id"]
assert req("/api/discovery/directory",token=t)["restaurants"]
print("PASS exact typo navigation, get_menu trace, correct selected restaurant, unchanged cart, accessible directory")
