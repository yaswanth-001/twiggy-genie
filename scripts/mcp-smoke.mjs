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
 const headers={Authorization:'Bearer '+token,'Content-Type':'application/json'};
 const connection=await fetch(base+'/api/connection',{headers});
 assert.ok(connection.ok);
 assert.equal((await connection.json()).connected,true);
 async function chat(message){
   const response=await fetch(base+'/api/chat',{method:'POST',headers,body:JSON.stringify({message})});
   assert.ok(response.ok);
   return (await response.text()).split(/\r?\n\r?\n/).filter(Boolean).map(event=>{
     const lines=event.split(/\r?\n/);
     return {type:lines[0].slice(6).trim(),value:JSON.parse(lines[1].slice(5))};
   });
 }
 const latest=await chat('Where is my order?');
 assert.ok(latest.some(e=>e.type==='order'&&e.value.order_id===order_id&&e.value.status==='CANCELLED'));
 await ok('add_to_cart',{dish_id:'D0001'});
 const preview=await chat('Preview order');
 assert.ok(preview.some(e=>e.type==='tool'&&e.value.name==='preview_order'&&e.value.ok));
 await chat('no');
 assert.equal((await ok('view_cart')).total,343);
 await ok('add_to_cart',{dish_id:'D0001',mode:'remove'});
 console.log('Eight SDK tools, web MCP connection, shared cart and order status passed.');
}finally{await client.close()}
