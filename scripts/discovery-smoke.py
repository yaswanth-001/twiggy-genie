"""Local-only integration smoke test. Start a disposable Twiggy server on 18123.
No third-party HTTP requests, provider credentials, or real payments are used."""
import datetime,json,time,urllib.request,urllib.error
from zoneinfo import ZoneInfo
BASE="http://127.0.0.1:18123"
opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
def req(path,body=None,token=None,method=None,status=200,raw=False):
    headers={"Content-Type":"application/json"}
    if token: headers["Authorization"]="Bearer "+token
    request=urllib.request.Request(BASE+path,headers=headers,data=None if body is None else json.dumps(body).encode(),method=method or ("POST" if body is not None else "GET"))
    try:
        with opener.open(request,timeout=20) as response: actual=response.status; payload=response.read()
    except urllib.error.HTTPError as e: actual=e.code;payload=e.read()
    assert actual==status, (path,actual,payload[:300])
    return payload.decode() if raw else json.loads(payload) if payload else None
def rpc(t,method,params):
    return req("/mcp",{"jsonrpc":"2.0","id":1,"method":method,"params":params},t)["result"]
def tool(t,name,args=None,fail=False):
    r=rpc(t,"tools/call",{"name":name,"arguments":args or {}})
    assert r["isError"]==fail,(name,r)
    return r.get("structuredContent")
def fresh():
    return req("/api/eval/token",{"diet":"veg","city":"Bengaluru","allergens":["peanut"],"budget":500})["token"]
a,b=fresh(),fresh()
assert req("/api/discovery/directory",token=a)["restaurants"]
directory=req("/api/discovery/directory",token=a)
assert len(directory["restaurants"])==20
r=next(x for x in directory["restaurants"] if x["is_open"] and x["eligible_dishes"]>0)
rid=r["id"]
assert r["distance_km"]>=0 and r["min_price"]<=r["max_price"]
assert req("/api/discovery/restaurants/"+rid,token=a)["restaurant"]["id"]==rid
assert req("/api/discovery/favorites/"+rid,{"saved":True},a,method="PUT")==[rid]
assert req("/api/discovery/favorites",token=b)==[]
assert req("/api/discovery/favorites/"+rid,{"saved":False},a,method="PUT")==[]
print("PASS catalogue, local discovery, details and per-account favourites")
init=rpc(a,"initialize",{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"local-smoke","version":"1"}})
assert "tools" in init["capabilities"]
assert len(rpc(a,"tools/list",{})["tools"])==8
dishes=tool(a,"search_restaurants",{"query":"dossa"})["dishes"]
assert dishes and all("dosa" in d["name"].lower() and d["veg_type"]=="veg" and "peanut" not in d["allergens"] for d in dishes)
tool(a,"add_to_cart",{"dish_id":"D0002"},fail=True)
tool(a,"place_order",{"confirmation_id":"made-up"},fail=True)
tool(a,"add_to_cart",{"dish_id":"D0001"})
assert tool(b,"view_cart")["total"]==0
preview=tool(a,"preview_order")
tool(b,"place_order",{"confirmation_id":preview["confirmation_id"]},fail=True)
order=tool(a,"place_order",{"confirmation_id":preview["confirmation_id"]})
tool(a,"place_order",{"confirmation_id":preview["confirmation_id"]},fail=True)
assert tool(a,"track_order",{"order_id":order["order_id"]})["order_id"]==order["order_id"]
tool(b,"track_order",{"order_id":order["order_id"]},fail=True)
assert tool(a,"cancel_order",{"order_id":order["order_id"]})["status"]=="CANCELLED"
print("PASS eight MCP tools, dosa title match, safety and isolated confirmation flow")
stream=req("/api/chat",{"message":"Where is my order?"},a,raw=True)
assert "event:order" in stream.replace("event: ","event:") and "CANCELLED" in stream
print("PASS real web agent MCP tracking stream")
day=(datetime.date.today()+datetime.timedelta(days=2)).isoformat()
booking={"day":day,"party":2,"meal":"Dinner","confirmed":True}
slots=req("/api/discovery/restaurants/"+rid+"/slots?day="+day+"&party=2&meal=Dinner",token=a)["slots"]
slot=next(s["time"] for s in slots if s["available"])
booking["time"]=slot
req("/api/discovery/restaurants/"+rid+"/reservations",booking,a,status=400)
user=req("/api/signup",{"email":"smoke-"+str(time.time_ns())+"@example.test","password":"demo-local-test-123","city":"Bengaluru","diet":"veg","allergens":[],"budget":500})["token"]
bad=dict(booking,party=10)
req("/api/discovery/restaurants/"+rid+"/reservations",bad,user,status=400)
created=req("/api/discovery/restaurants/"+rid+"/reservations",booking,user)
assert created["simulated"] and created["state"]=="BOOKED"
req("/api/discovery/restaurants/"+rid+"/reservations",booking,user,status=400)
assert req("/api/discovery/reservations",token=b)==[]
req("/api/discovery/reservations/"+created["id"]+"/cancel",{},b,status=400)
assert req("/api/discovery/reservations/"+created["id"]+"/cancel",{},user)["state"]=="CANCELLED"
req("/api/discovery/restaurants/"+rid+"/reviews",{"order_id":order["order_id"],"rating":5,"body":"Not eligible"},user,status=400)
print("PASS simulated booking, guest and invalid-party rejection, duplicate prevention, cancellation isolation, review authorization")
print("All local smoke checks passed.")
