import React,{useState,useEffect,useRef} from 'react';
import {createRoot} from 'react-dom/client';
import {FiArrowUp,FiShoppingBag,FiMic,FiVolume2,FiVolumeX,FiMapPin,FiCheck,FiX,FiUser,FiClock,FiShield,FiChevronDown,FiPlus,FiMinus,FiTrash2,FiActivity,FiStar} from 'react-icons/fi';
import Bowl from './Bowl.jsx';

const initial={diet:'veg',city:'Bengaluru',budget:500,allergens:[],address:''};
const empty={items:[],total:0};
let token=sessionStorage.getItem('twiggy');
async function api(path,body,method=body?'POST':'GET',signal){
 const result=await fetch('/api/'+path,{method,signal,headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},body:body?JSON.stringify(body):undefined});
 if(!result.ok){
   const problem=await result.json().catch(()=>({}));
   throw Error(problem.error||(result.status===401?'Sign in again.':'Check your details and try again.'));
 }
 if(result.headers.get('content-type')?.includes('event-stream'))return result;
 const raw=await result.text();
 return raw?JSON.parse(raw):{};
}
async function stream(response,handle){
 const reader=response.body.pipeThrough(new TextDecoderStream()).getReader();
 let buffer='';
 while(true){
   const {done,value}=await reader.read();
   if(done)break;
   const events=(buffer+value).replaceAll('\r','').split('\n\n');
   buffer=events.pop();
   for(const event of events){
     const [type,data]=event.split('\n');
     if(data?.startsWith('data:'))handle(type.slice(6).trim(),JSON.parse(data.slice(5)));
   }
 }
}
function Profile({profile,close,save,logout}){
 const [mode,setMode]=useState(profile?'profile':'signup');
 const [form,set]=useState(profile||initial);
 const [error,fail]=useState('');
 const [saving,busy]=useState(false);
 const field=(key,value)=>set(old=>({...old,[key]:value,...(key==='city'?{lat:'',lng:'',address:''}:{})}));
 const bind=key=>({value:form[key]??'',onChange:e=>field(key,e.target.value)});
 async function submit(e){
  e.preventDefault();busy(true);
  try{
   const body={...form,budget:Number(form.budget)};
   for(const k of ['lat','lng'])if(body[k]===''||body[k]==null)delete body[k];else body[k]=Number(body[k]);
   const result=await api(mode,body,mode==='profile'?'PUT':'POST');
   await save(result.token);
  }catch(e){fail(e.message)}finally{busy(false)}
 }
 return <div className="overlay"><form className="modal" onSubmit={submit}>
 <button className="close" type="button" onClick={close} aria-label="Close"><FiX/></button>
 <h2>{mode==='profile'?'Delivery profile':mode==='signup'?'Create account':'Welcome back'}</h2>
 {mode!=='profile'&&<><label>Email<input required type="email" {...bind('email')}/></label>
 <label>Password<input type="password" minLength="8" required {...bind('password')}/></label></>}
 {mode!=='login'&&<>
 <div className="fields"><label>City<select {...bind('city')}>{['Bengaluru','Mumbai','Delhi','Chennai','Hyderabad','Pune'].map(c=><option key={c}>{c}</option>)}</select></label>
 <label>Diet<select {...bind('diet')}>{Object.entries({veg:'Vegetarian',nonveg:'Non-veg',jain:'Jain',eggetarian:'Eggetarian'}).map(([k,v])=><option value={k} key={k}>{v}</option>)}</select></label></div>
 <label>Delivery address<input {...bind('address')} placeholder="Defaults to city centre"/></label>
 <details><summary>Delivery coordinates for ETA</summary><div className="fields">{['lat','lng'].map(k=><label key={k}>{k==='lat'?'Latitude':'Longitude'}<input type="number" step="any" {...bind(k)}/></label>)}</div><small>Address text is a label. ETA uses these coordinates or the city centre.</small></details>
 <label>Maximum per order (₹)<input type="number" min="1" max="100000" required {...bind('budget')}/></label>
 <label>Avoid allergens</label><div className="pills">{['peanut','tree_nut','egg','gluten','soy','dairy','shellfish'].map(x=>{
 const active=form.allergens.includes(x);
 return <button type="button" key={x} aria-pressed={active} onClick={()=>field('allergens',active?form.allergens.filter(a=>a!==x):[...form.allergens,x])}>{active&&<FiCheck/>}{x.replace('_',' ')}</button>})}</div></>}
 {error&&<p role="alert">{error}</p>}
 {mode==='profile'&&<small>Saving your preferences clears your basket and pending preview.</small>}
 <button className="primary" disabled={saving}>{mode==='profile'?'Save profile':mode==='signup'?'Create account':'Sign in'}</button>
 <button className="link" type="button" onClick={mode==='profile'?logout:()=>setMode(mode==='signup'?'login':'signup')}>{mode==='profile'?'Sign out':mode==='signup'?'Already registered? Sign in':'Create an account'}</button>
 </form></div>
}
function App(){
 const [profile,setProfile]=useState(null),[modal,show]=useState(false),[cart,setCart]=useState(empty);
 const [input,setInput]=useState(''),[messages,update]=useState([]),[busy,working]=useState(false);
 const [audio,speak]=useState(false),[recording,listen]=useState(false),[order,track]=useState(null);
 const [error,fail]=useState(''),bottom=useRef(), chatBox=useRef();
 const p=profile||initial;
 const refresh=()=>api('tools/view_cart',{}).then(setCart);
 async function auth(next){
   if(next){token=next;sessionStorage.setItem('twiggy',token)}
   setProfile(await api('profile'));await refresh();show(false);update([]);track(null);fail('');
 }
 useEffect(()=>{if(token)auth().catch(()=>{token=null;sessionStorage.removeItem('twiggy');fail("Your session ended. Sign in to continue.")})},[]);
 useEffect(()=>{bottom.current?.scrollIntoView?.({block:'nearest'})},[messages,order]);
 useEffect(()=>{
   if(!order?.order_id)return;
   const abort=new AbortController();
   api('orders/'+order.order_id+'/events',null,'GET',abort.signal).then(r=>stream(r,(_,v)=>track(v)))
   .catch(e=>{if(e.name!=='AbortError')fail('Tracking paused. Ask Genie to track your order.')});
   return ()=>abort.abort();
 },[order?.order_id]);
 function last(fn){update(old=>[...old.slice(0,-1),fn(old.at(-1))])}
 async function send(value){
  const message=value.trim();if(!message||busy)return;
  if(!profile){setInput(message);show(true);return}
  working(true);setInput('');fail('');
  update(old=>[...old,{user:message,text:'',tools:[]}]);
  let answer='';
  try{
   await stream(await api('chat',{message}),(kind,data)=>{
    if(kind==='tool')last(m=>({...m,tools:[...m.tools,data]}));
    if(kind==='cart')setCart(data);
    if(kind==='choices')last(m=>({...m,choices:data.slice(0,3)}));
    if(kind==='order')track(data);
    if(kind==='delta'){answer+=data;last(m=>({...m,text:m.text+data}))}
   });
   await refresh();
   if(audio&&window.speechSynthesis){const speech=new SpeechSynthesisUtterance(answer);speech.lang='en-IN';window.speechSynthesis.speak(speech)}
  }catch(e){fail(e.message)}finally{working(false)}
 }
 function mic(){
   const Recognition=window.SpeechRecognition||window.webkitSpeechRecognition;
   if(!Recognition)return fail('Voice input needs a supported browser such as Chrome.');
   const rec=new Recognition();rec.lang='en-IN';
   rec.onresult=e=>setInput(e.results[0][0].transcript);
   rec.onend=()=>listen(false);rec.onerror=()=>fail('Could not hear you. Check microphone access.');
   listen(true);rec.start();
 }
 async function change(d,quantity){
   if(busy)return;
   working(true);
   try{
    setCart(await api('tools/add_to_cart',{mode:quantity?'set':'remove',quantity:quantity||1,dish_id:d.id,revision:cart.revision}));
    update(old=>[...old,{tools:[],text:'Cart updated. Review the new total before confirming.'}]);fail('')
   }catch(e){fail(e.message)}finally{working(false)}
 }
 const prompts=['Something spicy under ₹300','Suggest food for right now','Find dinner in 30 minutes'];
 return <>
 <header><div className="brand"><span>✦</span>Twiggy <em>Genie</em></div>
 <button className="location" disabled={busy} onClick={()=>show(true)}><FiMapPin/>{p.city}<FiChevronDown/></button>
 <button className="profile" disabled={busy} onClick={()=>show(true)}><FiUser/>{profile?'Profile':'Sign in'}</button></header>
 <main><section className="conversation">
 <div className="history" ref={chatBox}>
 {!messages.length?<div className="welcome">
 <Bowl/><div className="eyebrow">YOUR FOOD ASSISTANT</div>
 <h1>What are you<br/>craving <em>today?</em></h1>
 <p>Tell me your favourites, budget or how soon you want to eat.</p>
 <div className="suggestions">{prompts.map((s,i)=><button key={s} onClick={()=>send(s)}>{[<FiStar/>,<FiShield/>,<FiClock/>][i]} {s}</button>)}</div>
 </div>:messages.map((m,i)=><article key={i}>
 {m.user&&<div className="question">{m.user}</div>}
 <div className="author"><span>✦</span> Genie</div>
 {m.tools.length>0&&<details className="trace"><summary><FiActivity/> {m.tools.length} tool calls · {m.tools.reduce((t,x)=>t+x.ms,0)} ms</summary>
 {m.tools.map((t,k)=><div key={k}>{t.ok?'✓':'×'} {t.name} · {t.ms} ms</div>)}</details>}
 <div className="answer">{m.text||(busy?'Looking into it…':'')}</div>
 {m.choices?.map((d,k)=><button className="choice" key={d.id} disabled={busy||i!==messages.length-1} onClick={()=>send('pick '+(k+1))}><span>{d.name}<small>{d.restaurant} · {d.eta_minutes} min · ★ {d.rating}</small></span>₹{d.price}<FiPlus/></button>)}
 {!busy&&i===messages.length-1&&/reply yes|show other dishes/i.test(m.text)&&<div className="pills"><button onClick={()=>send('yes')}>{m.text.includes('Show other dishes')?'Yes, show options':'Yes, confirm'}</button><button onClick={()=>send('no')}>No thanks</button></div>}
 </article>)}
 {order&&<div className="tracking"><FiClock/> Order {order.order_id.slice(0,6)} · {order.status.replaceAll('_',' ')} · ₹{order.total}</div>}
 <div ref={bottom}/></div>
 <div className="composer">{error&&<p role="alert">{error}</p>}
 <form onSubmit={e=>{e.preventDefault();send(input)}}>
 <input aria-label="Message Genie" maxLength="800" value={input} onChange={e=>setInput(e.target.value)} placeholder={recording?'Listening…':'Ask Genie for food…'}/>
 <button type="button" title="Read replies aloud" aria-label="Speak replies" aria-pressed={audio} onClick={()=>speak(!audio)}>{audio?<FiVolume2/>:<FiVolumeX/>}</button>
 <button type="button" title="Speak your order" aria-label="Dictate" aria-pressed={recording} disabled={recording} onClick={mic}><FiMic/></button>
 <button className="send" aria-label="Send" disabled={busy||!input.trim()}><FiArrowUp/></button></form>
 <small>Demo orders only · Genie always asks before placing an order.</small></div>
 </section>
 <aside><h2><FiShoppingBag/> Your basket <b>{cart.items.reduce((v,d)=>v+d.quantity,0)}</b></h2>
 <div className="prefs"><FiShield/> {({veg:'Vegetarian',nonveg:'Non-veg',jain:'Jain',eggetarian:'Eggetarian'})[p.diet]} · ₹{p.budget} limit
 {p.allergens.length>0&&<small>Avoiding {p.allergens.join(', ').replaceAll('_',' ')}</small>}</div>
 {!cart.items.length?<div className="empty"><FiShoppingBag/><h3>Your basket is empty</h3><p>Items you choose in chat<br/>will appear here.</p></div>:
 <><h3>{cart.items[0].restaurant}</h3>{cart.items.map(d=><div className="line" key={d.id}>
 <strong>{d.name}</strong><small>{d.veg_type} · Spice {d.spice_level}/5 · {d.eta_minutes} min</small>
 <small>Allergens: {d.allergens.join(', ')||'None listed'}</small>
 <div className="count"><button disabled={busy} onClick={()=>change(d,d.quantity-1)}>{d.quantity===1?<FiTrash2/>:<FiMinus/>}</button>{d.quantity}
 <button disabled={busy} onClick={()=>change(d,d.quantity+1)}><FiPlus/></button><strong>₹{d.price*d.quantity}</strong></div></div>)}
 <p><FiMapPin/> {cart.address}</p></>}
 <div className="total">Total <strong>₹{cart.total}</strong></div>
 <button className="primary" disabled={!cart.items.length||busy} onClick={()=>send('Preview order')}>Review order <FiArrowUp/></button>
 </aside></main>
 {modal&&<Profile profile={profile} close={()=>show(false)} save={auth} logout={async()=>{try{await api('logout',{})}finally{sessionStorage.removeItem('twiggy');location.reload()}}}/>}
 </>
}
createRoot(document.getElementById('root')).render(<App/>);
