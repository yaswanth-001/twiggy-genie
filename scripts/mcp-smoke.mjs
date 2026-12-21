import {Client} from '@modelcontextprotocol/sdk/client/index.js';
import {StreamableHTTPClientTransport} from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import assert from 'node:assert/strict';
const base=process.env.BASE_URL||'http://localhost:8080';
const res=await fetch(base+'/api/eval/token',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({diet:'veg',allergens:['peanut'],city:'Bengaluru',budget:500})});
assert.ok(res.ok);
const {token}=await res.json();
const client=new Client({name:'twiggy-contract',version:'1.0.0'});
await client.connect(new StreamableHTTPClientTransport(new URL('/mcp',base),{requestInit:{headers:{Authorization:'Bearer '+token}}}));
try{
 const {tools}=await client.listTools();
 assert.equal(tools.length,8);
 const invoke=(name,args={})=>client.callTool({name,arguments:args});
 const ok=async(name,args)=>{const r=await invoke(name,args);assert.ok(!r.isError,JSON.stringify(r.content));return r.structuredContent};
 assert.ok((await ok('search_restaurants',{query:'dosa'})).dishes.length);
 assert.ok((await ok('get_menu',{restaurant_id:'R001'})).dishes.length);
 assert.ok((await invoke('add_to_cart',{dish_id:'D0002'})).isError);
 await ok('add_to_cart',{dish_id:'D0001'});
 assert.equal((await ok('view_cart')).total,343);
 const {confirmation_id}=await ok('preview_order');
 const {order_id}=await ok('place_order',{confirmation_id});
 assert.ok((await invoke('place_order',{confirmation_id})).isError);
 assert.equal((await ok('track_order',{order_id})).order_id,order_id);
 assert.equal((await ok('cancel_order',{order_id})).status,'CANCELLED');
 console.log('All eight tools passed over Streamable HTTP');
}finally{await client.close()}
