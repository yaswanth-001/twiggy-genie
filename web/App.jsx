import React,{useState,useEffect,useRef,useLayoutEffect} from 'react';
import {createRoot} from 'react-dom/client';
import {FiArrowUp,FiShoppingBag,FiMic,FiVolume2,FiVolumeX,FiMapPin,FiCheck,FiX,FiUser,FiClock,FiShield,FiChevronDown,FiPlus,FiMinus,FiTrash2,FiActivity,FiStar,FiArrowLeft,FiTag,FiChevronRight,FiHome,FiHeart,FiSearch,FiSliders} from 'react-icons/fi';
import Bowl from './Bowl.jsx';
import {Directory,RestaurantDetail,Bookings,CatalogueMap} from './Discovery.jsx';

const initial={diet:'veg',city:'Bengaluru',budget:500,allergens:[],address:''};
const empty={items:[],total:0};
let token=sessionStorage.getItem('twiggy');
async function api(path,body,method=body?'POST':'GET',signal){
 let result;try{result=await fetch('/api/'+path,{method,signal,headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},body:body?JSON.stringify(body):undefined})}catch(e){if(e.name==='AbortError')throw e;throw Object.assign(Error('Twiggy server is unreachable. Start run.cmd in D:\\twiggy-genie, keep its window open, and retry.'),{code:'OFFLINE'})}
 if(!result.ok){
   const problem=await result.json().catch(()=>({}));
   const fallback=result.status===401?'Check your email and password.':result.status>=500?'The service could not finish that request. Please try again.':'Check your details and try again.';
   const message=result.status>=500?fallback:(problem.code?problem.error:result.status===401?fallback:problem.error);
   throw Object.assign(Error(message||fallback),{code:problem.code,status:result.status});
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
const paths={Genie:'/home',Restaurants:'/restaurants','Dining out':'/dining',Explore:'/explore',Offers:'/offers','My orders':'/orders',Cart:'/cart',Checkout:'/checkout',Admin:'/admin'};
const labels=Object.fromEntries(Object.entries(paths).map(([k,v])=>[v,k]));
const authPaths={login:'/signin',signup:'/register',profile:'/profile'};
const promos=[
 {code:'FIRST100',amount:100,min:199,title:'Welcome offer',detail:'Your first order on Twiggy.',rule:'New registered customers only.'},
 {code:'MEAL50',amount:50,min:349,title:'Meal saver',detail:'A little extra for a bigger meal.',rule:'All registered customers.'},
 {code:'PARTNER75',amount:75,min:399,title:'Restaurant special',detail:'Save at participating restaurants.',rule:'Only on qualifying restaurants.'},
 {code:'VALUE40',amount:40,min:249,title:'Neighbourhood saver',detail:'Save at value kitchens.',rule:'Participating budget restaurants.'},
 {code:'TOP80',amount:80,min:449,title:'Top-rated treat',detail:'Enjoy a highly rated kitchen.',rule:'Participating restaurants rated 4.5 or more.'}
];
function readRoute(){
 const raw=location.hash.slice(1)||'/home';
 function pageRoute(value){
   const [path,query]=value.split('?');
   const match=path.match(/^\/restaurants\/(R\d{3})$/);
   return {tab:match?'Restaurants':labels[path]||'Genie',restaurantId:match?.[1],menuTab:new URLSearchParams(query||'').get('tab')==='order'?'Order menu':'Overview'};
 }
 const [path,query]=raw.split('?');
 const auth=Object.keys(authPaths).find(k=>authPaths[k]===path);
 if(auth){const from=new URLSearchParams(query||'').get('from')||'/home';const clean=labels[from]||/^\/restaurants\/R\d{3}(?:\?tab=order)?$/.test(from)?from:'/home';return {...pageRoute(clean),modal:auth,from:clean,path:raw}}
 return {...pageRoute(raw),modal:null,path:raw}
}
function OfferCards({cart,profile,apply,busy,compact=false}){
 const guest=!profile||profile.guest;
 return <div className={'offerCards '+(compact?'compactOffers':'')}>{promos.map(o=>{
   const chosen=cart.coupon_code===o.code;
   const eligible=guest||o.code==='MEAL50'||o.code==='FIRST100'&&cart.welcome_eligible||o.code==='PARTNER75'&&cart.partner_eligible||o.code==='VALUE40'&&cart.value_eligible||o.code==='TOP80'&&cart.top_eligible;
   return <article className={'offerTile '+(chosen?'chosenOffer':'')} key={o.code}>
    <div className="offerTitle"><FiTag/><span>{o.title}</span>{chosen&&<small>Selected</small>}</div>
    <strong>₹{o.amount} off</strong><small>On orders of ₹{o.min} or more</small>
    <p>{o.detail} {o.rule}</p>
    <div className="offerBottom"><code>{o.code}</code><button disabled={busy||!eligible&&!chosen} onClick={()=>apply(chosen?'REMOVE':o.code)}>{chosen?'Remove':guest?'Sign up to redeem':eligible?'Apply':'Unavailable'}</button></div>
   </article>
 })}</div>
}
function AdminReport(){
 const [secret,setSecret]=useState(''),[rows,setRows]=useState(null),[error,setError]=useState(''),[busy,setBusy]=useState(false);
 async function load(e){e.preventDefault();setBusy(true);setError('');try{
 const response=await fetch('/api/admin/offers',{headers:{'X-Admin-Token':secret}});
 if(!response.ok)throw Error('Admin access is not configured or the credential is incorrect.');
 setRows((await response.json()).promotions);setSecret('');
 }catch(e){setRows(null);setError(e.message)}finally{setBusy(false)}}
 return <div className="listView"><h2>Promotion performance</h2><p>Simulated redemptions and totals, excluding cancelled orders. Authorized administrators only.</p>
 <form className="adminForm" onSubmit={load}><label>Admin access token<input type="password" autoComplete="off" required value={secret} onChange={e=>setSecret(e.target.value)}/></label><button className="primary" disabled={busy}>View report</button></form>
 {error&&<p role="alert">{error}</p>}{rows&&<div className="menuGrid">{rows.length?rows.map(r=><div className="dish" key={r.code}><strong>{r.code}</strong><small>{r.redemptions} orders</small><small>Customer savings ₹{r.savings}</small><small>Simulated net sales ₹{r.net_total}</small></div>):<p>No redemptions yet.</p>}</div>}
 </div>
}
function CheckoutMap({cart,profile,openRestaurant}){
 const [restaurant,setRestaurant]=useState(null),[error,setError]=useState('');
 const rid=cart.items[0]?.restaurant_id;
 useEffect(()=>{if(!rid)return;const c=new AbortController();setRestaurant(null);setError('');api('discovery/restaurants/'+rid,null,'GET',c.signal).then(r=>setRestaurant(r.restaurant)).catch(e=>{if(e.name!=='AbortError')setError(e.message)});return()=>c.abort()},[rid,profile?.lat,profile?.lng]);
 return <details className="checkoutOffers"><summary><FiMapPin/> Delivery estimate map</summary>{restaurant?<><CatalogueMap rows={[restaurant]} profile={profile} onOpen={openRestaurant}/><small>{restaurant.distance_km} km approximate straight-line distance · {cart.eta_minutes} min estimated delivery.</small></>:<p role={error?'alert':'status'}>{error||'Loading delivery coordinates…'}</p>}</details>;
}
function DeliveryPicker({form,set}){
 const [centerLat,centerLng]=centres[form.city]||centres.Bengaluru;
 const lat=Number(form.lat??centerLat),lng=Number(form.lng??centerLng),span=.10;
 const pinLat=Number.isFinite(lat)&&form.lat!==''?lat:centerLat,pinLng=Number.isFinite(lng)&&form.lng!==''?lng:centerLng;
 function pick(e){const rect=e.currentTarget.getBoundingClientRect();set(old=>({...old,lat:Number((centerLat+span*(.5-(e.clientY-rect.top)/rect.height)).toFixed(5)),lng:Number((centerLng+span*((e.clientX-rect.left)/rect.width-.5)).toFixed(5))}));}
 return <div className="deliveryPicker"><strong>Delivery pin for ETA</strong><div className="mapCanvas pickerMap" role="group" aria-label="Approximate delivery coordinate picker" onClick={pick}><span className="mapCityLabel">{form.city} centre</span><span className="mapYou" style={{left:Math.max(2,Math.min(98,50+100*(pinLng-centerLng)/span))+'%',top:Math.max(2,Math.min(98,50-100*(pinLat-centerLat)/span))+'%'}}><FiMapPin/></span></div><small>Illustrative coordinate grid, not a street map. Click to move the pin or use the coordinate fields below.</small><div className="fields">{['lat','lng'].map((k,i)=><label key={k}>{i?'Longitude':'Latitude'}<input type="number" step="any" value={form[k]??''} onChange={e=>set(old=>({...old,[k]:e.target.value}))}/></label>)}</div><button type="button" className="link" onClick={()=>set(old=>({...old,lat:centerLat,lng:centerLng}))}>Reset pin to city centre</button></div>;
}
function Profile({profile,initialMode,close,save,logout,editPreferences,changeMode,onMemory}){
 const [mode,setMode]=useState(initialMode);
 const [form,set]=useState({...initial,...profile});
 const [error,fail]=useState('');
 const [saving,busy]=useState(false);
 const field=(key,value)=>set(old=>({...old,[key]:value,...(key==='city'?{lat:'',lng:'',address:''}:{})}));
 const bind=key=>({value:form[key]??'',onChange:e=>field(key,e.target.value)});
 async function submit(e){
  e.preventDefault();if(saving)return;busy(true);fail('');
  try{
   const body={...form,budget:Number(form.budget)};
   for(const k of ['lat','lng'])if(body[k]===''||body[k]==null)delete body[k];else body[k]=Number(body[k]);
   const result=await api(mode,mode==='login'?{email:body.email,password:body.password}:body,mode==='profile'?'PUT':'POST');
   await save(result.token,result.notice);
  }catch(e){
   if(mode==='signup'&&e.code==='EMAIL_EXISTS'){
     setMode('login');
     set(old=>({...old,password:''}));
   }
   fail(e.message)
  }finally{busy(false)}
 }
 return <div className={mode==="profile"?"overlay":"overlay authPage"}><form className="modal" onSubmit={submit}>
 <button className="backAuth" type="button" onClick={close}><FiArrowLeft/> Back</button>
 <div className="authBrand">✦ Twiggy Genie</div><h2>{mode==='profile'?'Delivery profile':mode==='signup'?'Create your account':'Sign in to Twiggy'}</h2>
 <p>{mode==='signup'?'Create your account to save preferences, baskets and orders.':mode==='login'?'Use your existing account to continue.':'Manage delivery details.'}</p>
 {mode!=='profile'&&<><label>Email<input required autoComplete="username" maxLength={180} type="email" {...bind('email')}/></label>
 <label>Password<input type="password" autoComplete={mode==='signup'?'new-password':'current-password'} minLength="8" required {...bind('password')}/></label></>}
 {mode==='signup'&&<label>Delivery address<input maxLength={250} {...bind('address')} placeholder="House, street and locality"/></label>}
 {mode==='profile'&&<>
 <div className="fields"><label>City<select {...bind('city')}>{['Bengaluru','Mumbai','Delhi','Chennai','Hyderabad','Pune'].map(c=><option key={c}>{c}</option>)}</select></label>
</div>
 <label>Delivery address<input maxLength={250} {...bind('address')} placeholder="Defaults to city centre"/></label><button type="button" className="link" onClick={()=>locateCity(v=>{set(old=>({...old,...v}));fail("")},fail)}><FiMapPin/> Use my location</button>
 <DeliveryPicker form={form} set={set}/>
 <label>Maximum per order (₹)<input type="number" min="1" max="100000" required {...bind('budget')}/></label>
 <button type="button" className="link" onClick={editPreferences}>Change diet and allergies in chat</button>
 <label style={{display:'flex',alignItems:'center',gap:10}}><input type="checkbox" style={{width:'auto'}} checked={!!form.memory_enabled} disabled={saving} onChange={async e=>{const enabled=e.target.checked;busy(true);fail('');try{const v=await api('preferences/memory',{enabled},'PUT');field('memory_enabled',v.memory_enabled);onMemory(v.memory_enabled)}catch(ex){fail(ex.message)}finally{busy(false)}}}/> Personalize food suggestions</label>
 <small>Optional: use your delivered orders to rank safe suggestions. Turning off stops personalization; order history remains. Changes save immediately.</small></>}
 {error&&<p role="alert">{error}</p>}
 {mode==='profile'&&<small>Saving your preferences clears your basket and pending preview.</small>}
 <button className="primary" disabled={saving}>{mode==='profile'?'Save profile':mode==='signup'?'Create account':'Sign in'}</button>
 <button className="link" type="button" disabled={saving} onClick={mode==='profile'?logout:()=>{fail('');changeMode(mode==='signup'?'login':'signup')}}>{mode==='profile'?'Sign out':mode==='signup'?'Already have an account? Sign in':'New here? Create an account'}</button>
 </form></div>
}
function Receipt({order}){
 const index=['PLACED','ACCEPTED','PREPARING','OUT_FOR_DELIVERY','DELIVERED'].indexOf(order.status);
 const labels=['Placed','Accepted','Preparing','On the way','Delivered'];
 return <div className="receipt" aria-live="polite">
 <div className="receiptTop"><b>#{order.order_id.slice(0,6)} · {labels[index]||'Cancelled'}</b><strong>₹{order.total}</strong></div>
 <small>{order.items[0]?.restaurant} · {new Date(order.created).toLocaleString('en-IN',{dateStyle:'medium',timeStyle:'short'})}</small>
 {order.items.map(d=><div key={d.id}>{d.quantity} × {d.name}</div>)}
 {index>=0&&<ol className="steps">{labels.map((label,i)=><li key={label} className={i<=index?'reached':''}>{label}</li>)}</ol>}
 <small><FiMapPin/> {order.address} · Simulated delivery</small></div>
}
function Orders({active,send}){
 const [rows,set]=useState(null),[warning,error]=useState('');
 useEffect(()=>{let alive=true;
  function reload(){api('orders').then(list=>{if(alive){set(list);error('')}}).catch(e=>{if(alive)error(e.message)})}
  reload();const timer=setInterval(reload,5000);
  return ()=>{alive=false;clearInterval(timer)};
 },[active?.order_id,active?.status]);
 return <div className="listView"><h2>My orders</h2><p>Latest 25 orders · Simulated deliveries take about 90 seconds.</p>
 {warning&&<p role="alert">{warning}</p>}
 {rows===null&&!warning&&<p>Loading orders…</p>}
 {rows?.length===0&&<p>No orders yet. Ask Genie for a meal or browse the menu.</p>}
 {rows?.length>0&&<div className="pills"><button onClick={()=>send('Where is my order?')}>Track latest</button>
 {rows[0].items.length===1&&rows[0].status!=='CANCELLED'&&<button onClick={()=>send('My usual')}>Preview last meal</button>}</div>}
 {rows?.map(o=><Receipt key={o.order_id} order={o}/>)}<Bookings api={api}/></div>
}
const cities=['Bengaluru','Mumbai','Delhi','Chennai','Hyderabad','Pune'];
const centres={Bengaluru:[12.9716,77.5946],Mumbai:[19.076,72.8777],Delhi:[28.6139,77.209],Chennai:[13.0827,80.2707],Hyderabad:[17.385,78.4867],Pune:[18.5204,73.8567]};
function locateCity(done,failed){
 if(!navigator.geolocation){failed('Location is not available in this browser. Choose a supported city.');return}
 navigator.geolocation.getCurrentPosition(({coords})=>{
  const {latitude:lat,longitude:lng}=coords;
  const best=Object.entries(centres).sort((a,b)=>Math.hypot(a[1][0]-lat,a[1][1]-lng)-Math.hypot(b[1][0]-lat,b[1][1]-lng))[0];
  if(!best||Math.hypot(best[1][0]-lat,best[1][1]-lng)>.45){failed('You are outside the six dataset cities. Choose a city to preview.');return}
  done({city:best[0],lat,lng,address:best[0]+' · GPS location'});
 },()=>failed('Could not access location. Choose a city manually.'),{timeout:9000,maximumAge:30000});
}
const allergies=['peanut','tree_nut','egg','gluten','soy','dairy','shellfish'];
function Preferences({profile,save,cancel,busy}){
 const [form,set]=useState({...initial,...profile}),[confirmed,confirm]=useState(!!profile?.preferences_confirmed),[locationError,setLocationError]=useState("");
 const patch=(k,v)=>{set(old=>({...old,[k]:v,...(k==='city'?{lat:undefined,lng:undefined,address:''}:{})}));confirm(false)};
 return <form className="preferenceCard" onSubmit={e=>{e.preventDefault();if(confirmed&&!busy)save(form)}}>
 <h3><FiShield/> Food preferences</h3><p>Before adding a dish, tell me your diet and any ingredients you need to avoid. The catalogue lists seven allergen categories; it cannot verify cross-contact.</p>
 <div className="fields"><label>City<select value={form.city} onChange={e=>patch('city',e.target.value)}>{cities.map(c=><option key={c}>{c}</option>)}</select></label>
 <label>Diet<select value={form.diet} onChange={e=>patch('diet',e.target.value)}>{Object.entries({veg:'Vegetarian',nonveg:'Non-veg',jain:'Jain',eggetarian:'Eggetarian'}).map(([k,v])=><option key={k} value={k}>{v}</option>)}</select></label></div>
 <button type="button" className="link" onClick={()=>locateCity(v=>{set(old=>({...old,...v}));confirm(false);setLocationError("")},setLocationError)}><FiMapPin/> Use my location</button>{locationError&&<small role="alert">{locationError}</small>}<label>Budget (₹)<input type="number" min="1" max="100000" value={form.budget} required onChange={e=>patch('budget',Number(e.target.value))}/></label>
 <div className="pills allergenChoices">{allergies.map(a=><button key={a} type="button" aria-pressed={form.allergens.includes(a)} onClick={()=>patch('allergens',form.allergens.includes(a)?form.allergens.filter(x=>x!==a):[...form.allergens,a])}>{form.allergens.includes(a)&&<FiCheck/>}{a.replace('_',' ')}</button>)}</div>
 <label className="checkConsent"><input type="checkbox" checked={confirmed} onChange={e=>confirm(e.target.checked)}/>{form.allergens.length?'I confirm these listed ingredients to avoid.':'I have no restrictions among these listed allergens.'}</label>
 <small>Your saved confirmation stays checked when reopened. Editing any field requires reconfirmation; saving changes clears the current basket and preview for safety.</small>
 <div className="pills"><button type="submit" className="primary" disabled={!confirmed||busy}>Save preferences</button><button type="button" onClick={cancel}>Back</button></div>
 </form>
}
function FoodPhoto({name='',cuisine=''}){
 const n=name.toLowerCase(),c=cuisine.toLowerCase();
 if(/fruit custard|peanut chikki|rasmalai/.test(n))return <div className="foodPhoto neutralFood" role="img" aria-label={name+" — photo unavailable"}><span>✦</span></div>;
 let tile=8;
 {
  if(/dosa|idli|vada|uttapam|sambar/.test(n))tile=0;
  else if(/biryani|pulao/.test(n))tile=2;
  else if(/jamun|jalebi|rasmalai|kheer|halwa|ice cream|dessert/.test(n))tile=6;
  else if(/noodle|manchurian|momo|fried rice/.test(n))tile=3;
  else if(/pizza|pasta/.test(n))tile=4;
  else if(/chaat|pav bhaji|pani puri|samosa|bhel/.test(n))tile=5;
  else if(/salad|smoothie|healthy/.test(n))tile=7;
  else if(/paneer|dal|naan|paratha|roti|thali|curry/.test(n))tile=1;
 }
 if(tile===8)tile=({'south indian':0,'north indian':1,biryani:2,chinese:3,'street food':5,desserts:6,healthy:7,seafood:7})[c]??7;
 return <div className="foodPhoto" role="img" aria-label='Illustrative food photo' style={{backgroundPosition:(tile%3)*50+'% '+Math.floor(tile/3)*50+'%'}}/>;
}
const cuisines=['South Indian','North Indian','Biryani','Chinese','Street Food','Desserts','Healthy','Seafood'];
function RestaurantPhoto({cuisine='',id='',large=false}){
 const tile=({'South Indian':0,'North Indian':1,Biryani:2,Chinese:3,'Street Food':4,Desserts:5,Healthy:5,Seafood:3})[cuisine]??0;
 return <div role="img" aria-label="Illustrative restaurant exterior or dining interior" className={'restaurantPhoto '+(large?'largeRestaurantPhoto':'')} style={{backgroundPosition:(tile%3)*50+'% '+(Math.floor(tile/3)?(large?80:85):(large?20:15))+'%'}}/>;
}
function restaurantPromos(r){
 return promos.filter(o=>o.code==='PARTNER75'&&r.partner_offer||o.code==='VALUE40'&&r.value_offer||o.code==='TOP80'&&r.top_offer);
}
function Explore({cart,add,busy,profile,restaurantMode=false,restaurantId,openMenu,backToRestaurants,favorites,toggleFavorite,offer,openOffers}){
 const [term,setTerm]=useState(''),[cuisine,select]=useState(''),[matches,set]=useState(null),[warning,error]=useState('');
 const [spicy,heat]=useState(false),[fast,setFast]=useState(false),[top,setTop]=useState(false),[price,setPrice]=useState(''),[sort,setSort]=useState('recommended'),[deals,setDeals]=useState(false),[saved,setSaved]=useState(false);
 const [restaurant,setRestaurant]=useState(null);
 const restaurants=restaurantMode&&!restaurantId;
 useEffect(()=>{setTerm('');select('');heat(false);setFast(false);setTop(false);setPrice('');setSort('recommended');setDeals(false);setSaved(false);set(null);setRestaurant(null)},[restaurantId]);
 useEffect(()=>{
  if(!profile)return;
  const controller=new AbortController();
  const timer=setTimeout(()=>{
    const query={query:term.trim(),cuisine,limit:100,...(spicy?{min_spice:4}:{}),...(fast?{max_eta:30}:{}),...(top?{min_rating:4}:{}),...(price?{max_price:Number(price)}:{}),...(restaurantId?{restaurant_id:restaurantId}:{})};
    api('tools/'+(restaurantId?'get_menu':'search_restaurants'),query,'POST',controller.signal).then(r=>{set(r);error('');if(restaurantId&&r.restaurants?.length)setRestaurant(r.restaurants[0])}).catch(e=>{if(e.name!=='AbortError')error(e.message)})
  },180);
  return ()=>{clearTimeout(timer);controller.abort()};
 },[term,cuisine,spicy,fast,top,price,cart.revision,restaurantId,profile?.city,profile?.diet,profile?.budget,profile?.allergens?.join(','),profile?.lat,profile?.lng]);
 const rows=(restaurants?matches?.restaurants:matches?.dishes)||[];
 const filtered=rows.filter(r=>!restaurants||(!deals||restaurantPromos(r).length)&&(!saved||favorites.includes(r.id)));
 const sorted=[...filtered].sort((a,b)=>sort==='fast'?a.eta_minutes-b.eta_minutes:sort==='rating'?b.rating-a.rating:sort==='price'?(a.price??a.min_price??0)-(b.price??b.min_price??0):0);
 const inCart=cart.items?.[0]?.restaurant_id===restaurantId;
 function clear(){setTerm('');select('');heat(false);setFast(false);setTop(false);setPrice('');setDeals(false);setSaved(false);setSort('recommended')}
 return <div className="listView storefront">
 {restaurantId&&restaurant?<div className="restaurantHero"><RestaurantPhoto cuisine={restaurant.cuisine} id={restaurantId} large/><div className="restaurantInfo"><div className="browseHeading"><div><h2>{restaurant.name}</h2><p>{restaurant.cuisine} · {profile?.city}</p></div><button aria-pressed={favorites.includes(restaurantId)} onClick={()=>toggleFavorite(restaurantId)}><FiHeart/> {favorites.includes(restaurantId)?'Saved':'Save'}</button></div><div className="restaurantFacts"><span><FiStar/> {restaurant.rating}</span><span><FiClock/> about {restaurant.eta_minutes} min</span><span>Open now</span></div><small>Illustrative restaurant image · Delivery time varies by item.</small></div></div>:<div className="browseHeading"><div><h2>{restaurantId?'Restaurant menu':restaurants?'Restaurants in '+(profile?.city||'your city'):'Explore dishes'}</h2><p>{restaurants?'Find a kitchen, browse its menu and see available savings.':'Choose dishes that match your food preferences.'}</p></div>{restaurantId&&<button onClick={backToRestaurants}><FiArrowLeft/> All restaurants</button>}</div>}
 {restaurantId&&restaurant&&restaurantPromos(restaurant).length>0&&<section className="menuPromotions"><h3>Offers from this restaurant</h3><div className="restaurantDeals">{restaurantPromos(restaurant).map(o=><article key={o.code}><FiTag/><strong>₹{o.amount} off</strong><small>Min. ₹{o.min} · {o.code}</small><button disabled={busy} onClick={()=>inCart?offer(o.code):openOffers()}>{inCart?'Apply offer':'View terms'}</button></article>)}</div></section>}
 {!profile?.preferences_confirmed&&<p className="notice">Confirm your diet and allergies in chat before adding food.</p>}
 {!restaurantId&&<div className="categoryStrip" aria-label="Cuisines">{cuisines.map(c=><button key={c} className={cuisine===c?'selectedCategory':''} onClick={()=>select(cuisine===c?'':c)}><FoodPhoto cuisine={c}/><span>{c}</span></button>)}</div>}
 <div className="browseSearch"><FiSearch/><input type="search" aria-label="Search dishes or restaurants" placeholder={restaurantId?'Search this menu':'Search food or restaurants'} value={term} onChange={e=>setTerm(e.target.value)}/><select aria-label="Sort results" value={sort} onChange={e=>setSort(e.target.value)}><option value="recommended">Recommended</option><option value="fast">Fastest delivery</option><option value="rating">Top rated</option><option value="price">Lowest price</option></select></div>
 <div className="quickFilters"><button aria-pressed={fast} onClick={()=>setFast(!fast)}><FiClock/> 30 min or less</button><button aria-pressed={top} onClick={()=>setTop(!top)}><FiStar/> Rated 4+</button><button aria-pressed={spicy} onClick={()=>heat(!spicy)}>Spicy 4+</button>{restaurants&&<><button aria-pressed={deals} onClick={()=>setDeals(!deals)}><FiTag/> Offers</button><button aria-pressed={saved} onClick={()=>setSaved(!saved)}><FiHeart/> Saved</button></>}<select aria-label="Price per dish" value={price} onChange={e=>setPrice(e.target.value)}><option value="">Any price</option><option value="150">Under ₹150</option><option value="250">Under ₹250</option><option value="350">Under ₹350</option></select><button onClick={clear}>Reset</button></div>
 {warning&&<p role="alert">{warning}</p>}{!matches&&!warning&&<p>Loading catalogue.</p>}
 {matches&&<div className="resultsCaption">{sorted.length} {restaurants?'restaurants':'dishes'} · Illustrative photos</div>}
 {matches&&sorted.length===0&&<p>{matches.no_match_reason||"No matching results. Try changing your filters."}</p>}
 <div className="menuGrid">{restaurants?sorted.map(r=><article className="dish restaurantCard" key={r.id}>
 <div className="restaurantImageWrap"><button className="restaurantOpen" aria-label={'View '+r.name+' menu'} onClick={()=>openMenu(r.id)}><RestaurantPhoto cuisine={r.cuisine} id={r.id}/></button><button className="favoriteButton" aria-label={favorites.includes(r.id)?'Remove from saved':'Save restaurant'} aria-pressed={favorites.includes(r.id)} onClick={()=>toggleFavorite(r.id)}><FiHeart/></button></div>
 <div className="restaurantTitle"><strong>{r.name}</strong><span><FiStar/> {r.rating}</span></div><small>{r.cuisine} · {r.eta_minutes} min · From ₹{r.min_price??r.best_match?.price}</small>
 <div className="restaurantDealTags">{restaurantPromos(r).map(o=><span className="partnerTag" key={o.code}><FiTag/> ₹{o.amount} off</span>)}</div><button onClick={()=>openMenu(r.id)}>View menu <FiChevronRight/></button></article>):
 sorted.map(d=><article className="dish" key={d.id}><FoodPhoto name={d.name} cuisine={d.cuisine}/><small>{d.restaurant} · ★ {d.rating}</small><strong>{d.name}</strong><small>{d.veg_type} · Spice {d.spice_level}/5 · {d.eta_minutes} min</small><small>Allergens: {d.allergens.join(', ')||'None listed'}</small><button disabled={busy} onClick={()=>add(d)}><FiPlus/> Add · ₹{d.price}</button></article>)}</div></div>
}
function Connection(){
 const [report,set]=useState(null),[checking,check]=useState(true);
 useEffect(()=>{
  if(!checking)return;
  const controller=new AbortController();
  api('connection',null,'GET',controller.signal).then(data=>{
   if(!controller.signal.aborted){set(data);check(false)}
  }).catch(()=>{if(!controller.signal.aborted){set({connected:false});check(false)}});
  return ()=>controller.abort();
 },[checking]);
 const ready=report?.connected;
 return <details className="connection">
  <summary><FiActivity/> {checking?'Checking MCP…':ready?'MCP connected · '+report.tools.length+' tools':'MCP unavailable'}</summary>
  {!checking&&<><small>{ready?(report.model_configured?'Model key configured. The trace shows when the model responds.':'Local planner · No model key configured.'):'Could not verify tool discovery and cart access. Check the server and sign-in.'}</small>
  {ready&&<ul>{report.tools.map(name=><li key={name}>{name}</li>)}</ul>}
  <button className="link" onClick={()=>check(true)}>Check again</button></>}
 </details>
}
function App(){
 const [profile,setProfile]=useState(null),[cart,setCart]=useState(empty);
 const [favorites,setFavorites]=useState([]);
 async function toggleFavorite(id){if(!profile)return;try{setFavorites(await api('discovery/favorites/'+id,{saved:!favorites.includes(id)},'PUT'))}catch(e){fail(e.message)}}
 const [input,setInput]=useState(''),[messages,update]=useState([]),[busy,working]=useState(false);
 const [audio,speak]=useState(false),[recording,listen]=useState(false),[order,track]=useState(null);
 const [whisper,setWhisper]=useState(false),[transcribing,setTranscribing]=useState(false);
 const recorder=useRef(null),voiceTimer=useRef(null);
 useEffect(()=>{let alive=true;setWhisper(false);if(profile)api('voice/status').then(v=>{if(alive)setWhisper(v.whisper)}).catch(()=>{});return ()=>{alive=false}},[profile?.email,profile?.guest,!!profile]);
 useEffect(()=>()=>{clearTimeout(voiceTimer.current);const r=recorder.current;if(r?.stream)r.stream.getTracks().forEach(t=>t.stop());if(window.speechSynthesis)window.speechSynthesis.cancel()},[]);
 const [error,fail]=useState(''),bottom=useRef(), chatBox=useRef(), conversationBox=useRef();
 const [route,setRoute]=useState(readRoute);
 const {tab,restaurantId,menuTab,modal}=route;
 function move(path,replace=false){
   setNotice('');fail('');
   const hash='#'+path;if(location.hash!==hash){const prior=replace?history.state?.twiggyPrevious:location.hash.slice(1)||'/home';history[replace?'replaceState':'pushState']({twiggy:true,twiggyPrevious:prior},'',hash);}
   setRoute(readRoute());
 }
 useEffect(()=>{
   if(!location.hash)history.replaceState({twiggy:true},'','#/home');
   const sync=()=>setRoute(readRoute());
   window.addEventListener('popstate',sync);window.addEventListener('hashchange',sync);
   return ()=>{window.removeEventListener('popstate',sync);window.removeEventListener('hashchange',sync)};
 },[]);
 function go(page){move(paths[page]||paths.Genie)}
 function openRestaurant(id,mode='order'){if(/^R\d{3}$/.test(id))move('/restaurants/'+id+(mode==='order'?'?tab=order':''))}
 function show(mode){
   const base=modal?route.from:restaurantId?route.path:paths[tab]||'/home';
   if(!mode){if(modal){if(history.state?.twiggyPrevious===base)history.back();else move(base,true)}return}
   move(authPaths[mode]+'?from='+encodeURIComponent(base),!!modal);
 }
 function back(){
   if(modal){show(null);return}
   if(history.state?.twiggyPrevious&&history.state.twiggyPrevious!==route.path){history.back();return}
   if(restaurantId){go('Restaurants');return}
   if(tab==='Checkout'){go('Cart');return}
   go('Genie');
 }

 const [prefs,openPrefs]=useState(false),[notice,setNotice]=useState('');
 const followLatest=useRef(true),sending=useRef(false);
 const [awayFromLatest,setAwayFromLatest]=useState(false);
 function jumpLatest(){
   followLatest.current=true;setAwayFromLatest(false);
   const box=chatBox.current;if(box)box.scrollTop=box.scrollHeight;
 }
 function onChatScroll(){
   const box=chatBox.current;if(!box)return;
   const near=box.scrollHeight-box.clientHeight-box.scrollTop<72;
   followLatest.current=near;setAwayFromLatest(!near);
 }
 const deferred=useRef(null);
 const guest=profile?.guest;
 function navigate(page){if(page==='My orders'&&(!profile||guest)){show('login');return}go(page)}
 function requestPrefs(action=null){deferred.current=action;go('Genie');followLatest.current=true;setAwayFromLatest(false);openPrefs(true)}
 async function savePrefs(form){
   working(true);fail('');setNotice('');
   try{const unchanged=profile.preferences_confirmed&&['city','diet','budget','address','lat','lng'].every(k=>form[k]===profile[k])&&[...form.allergens].sort().join(',')===[...profile.allergens].sort().join(',');const next=unchanged?profile:await api('profile',form,'PUT');setProfile(next);
       const nextCart=await api('tools/view_cart',{});setCart(nextCart);openPrefs(false);
       const action=deferred.current;deferred.current=null;
       setNotice('Preferences saved. Your choices will use these restrictions.');
       if(action?.dish){try{setCart(await api('tools/add_to_cart',{dish_id:action.dish.id,quantity:action.quantity||1,revision:nextCart.revision}));setNotice(action.dish.name+' added.');update(old=>[...old,{text:action.dish.name+' added to your cart. Edit the quantity or review when ready.',tools:[]}])}catch(e){fail(e.message);if(messages.some(m=>m.choices?.length))await send('refresh options',{profile:next,afterPrefs:true})}}
       else if(!unchanged&&messages.some(m=>m.choices?.length))await send('refresh options',{profile:next,afterPrefs:true});
   }catch(e){fail(e.message)}finally{working(false)}
 }
 async function offer(code='FIRST100'){
   if(!profile)return;if(guest){show('signup');return}
   if(busy)return;working(true);fail('');setNotice('');
   try{const next=await api('offer',{code});setCart(next);
       setNotice(code==='REMOVE'?'Coupon removed. Review your basket again.':next.discount?code+' applied. You save ₹'+next.discount+'.':code+' selected. Savings apply once all offer conditions are met.');
   }catch(e){fail(e.message)}finally{working(false)}
 }

 async function add(d,quantity=1){
  if(busy||!profile)return {ok:false,error:"Please wait for the session."};if(!profile.preferences_confirmed){requestPrefs({dish:d,quantity});return {ok:false,deferred:true}}working(true);fail('');setNotice('');
  try{
   setCart(await api('tools/add_to_cart',{dish_id:d.id,quantity,revision:cart.revision}));
   update(old=>[...old,{text:d.name+' added. Review your cart before placing the order.',tools:[]}]);setNotice(d.name+' added.');return {ok:true};
  }catch(e){fail(e.message);return {ok:false,error:e.message}}finally{working(false)}
 }
 const p=profile||initial;
 const refresh=()=>api('tools/view_cart',{}).then(next=>setCart(old=>(old.revision??-1)>next.revision?old:next));
 useEffect(()=>{
   if(!profile||busy)return;
   const controller=new AbortController();
   async function sync(){
     if(document.hidden)return;
     try{
       const next=await api('tools/view_cart',{},'POST',controller.signal);
       if(!controller.signal.aborted&&next.revision>cart.revision){setNotice('');setCart(old=>next.revision>old.revision?next:old)}
     }catch(e){if(e.name!=='AbortError')fail(e.message)}
   }
   const timer=setInterval(sync,6000);
   window.addEventListener('focus',sync);
   return ()=>{controller.abort();clearInterval(timer);window.removeEventListener('focus',sync)};
 },[profile,busy,cart.revision]);
 async function auth(next,notice){
   const keep=!!profile?.guest;
   if(next){token=next;sessionStorage.setItem('twiggy',token);setFavorites([])}
   const p=await api('profile');setProfile(p);setCart(await api('tools/view_cart',{}));api('discovery/favorites').then(setFavorites).catch(()=>{});if(next&&!p.guest)show(null);
   if(!keep)update([]);track(null);fail('');setNotice(notice||'');
   if(!p.guest){const orders=await api('orders');if(orders?.length)track(orders[0]);}
 }
 useEffect(()=>{let active=true;(async()=>{
   try{if(token){await auth();return}}
   catch(e){if(e.status!==401){fail(e.message);return}token=null;sessionStorage.removeItem('twiggy')}
   if(!active)return;
   try{const g=await api('guest',initial);if(active)await auth(g.token)}
   catch(e){if(active)fail('Could not start a guest session. '+e.message)}
 })();return ()=>{active=false}},[]);
 useEffect(()=>{const view=conversationBox.current?.querySelector('.listView');if(view)view.scrollTop=0;if(tab!=='Genie')window.scrollTo(0,0);},[tab,restaurantId,menuTab]);
 useLayoutEffect(()=>{if(tab==='Genie'&&followLatest.current&&chatBox.current){chatBox.current.scrollTop=chatBox.current.scrollHeight;}},[messages,order,prefs,tab,busy,error,notice]);
 useEffect(()=>{if(tab!=='Genie'||!chatBox.current||!window.ResizeObserver)return;
   const box=chatBox.current;const observer=new ResizeObserver(()=>{if(followLatest.current)box.scrollTop=box.scrollHeight;});
   observer.observe(box);return ()=>observer.disconnect();
 },[tab]);
 useEffect(()=>{
   if(!order?.order_id||['CANCELLED','DELIVERED'].includes(order.status))return;
   const abort=new AbortController();
   api('orders/'+order.order_id+'/events',null,'GET',abort.signal).then(r=>stream(r,(_,v)=>track(v)))
   .catch(e=>{if(e.name!=='AbortError')fail('Tracking paused. Ask Genie to track your order.')});
   return ()=>abort.abort();
 },[order?.order_id,order?.status==='CANCELLED'||order?.status==='DELIVERED']);
 function last(fn){update(old=>[...old.slice(0,-1),fn(old.at(-1))])}
 async function send(value,opts={}){
  const activeProfile=opts.profile||profile;
  const message=value.trim();if(!message||(!opts.afterPrefs&&busy)||sending.current)return;
  if(prefs&&!opts.afterPrefs){fail('Save your food preferences or choose Back to continue chatting.');return;}
  if(!activeProfile){fail('Waiting for a guest session. Reload if needed.');return}
  if(!activeProfile.preferences_confirmed){const match=message.match(/^(?:pick|add|option) (?:option )?([1-3])$/i);if(match){const choice=messages.findLast(m=>m.choices)?.choices?.[Number(match[1])-1];requestPrefs(choice?{dish:choice,quantity:choice.requested_quantity||1}:null);return;}}
  sending.current=true;followLatest.current=true;setAwayFromLatest(false);go('Genie');working(true);setInput('');fail('');setNotice('');
  update(old=>[...old,{user:message,text:'',tools:[]}]);
  let answer='',destination=null,finished=false,streamFailed=false;
  try{
   await stream(await api('chat',{message}),(kind,data)=>{
    if(kind==='planner')last(m=>({...m,planner:data}));
    if(kind==='model_usage')last(m=>({...m,modelUsage:data}));
    if(kind==='tool')last(m=>({...m,tools:[...m.tools,data]}));
    if(kind==='profile')setProfile(data);
    if(kind==='cart'){
      setCart(data);
      if(data.confirmation_id)last(m=>({...m,previewRevision:data.revision}));
    }
    if(kind==='suggestions')last(m=>({...m,suggestions:data}));
    if(kind==='choices')last(m=>({...m,choices:data.slice(0,3)}));
    if(kind==='order')track(data);
    if(kind==='auth_required')show('login');
    if(kind==='navigate_restaurant'&&/^R\d{3}$/.test(data?.restaurant_id)){destination=data;last(m=>({...m,restaurantDestination:data}));}
    if(kind==='stream_error'){streamFailed=true;last(m=>({...m,text:m.text||String(data)}));}
    if(kind==='done')finished=true;
    if(kind==='delta'){answer+=data;last(m=>({...m,text:m.text+data}))}
   });
   if(!finished)throw Error('The connection was interrupted. Check your cart or orders before retrying.');
   await refresh();
   if(destination){openRestaurant(destination.restaurant_id);return}
   if(!streamFailed&&!activeProfile.preferences_confirmed&&/confirm your dietary preferences and allergens/i.test(answer))requestPrefs();
   if(!streamFailed&&answer&&audio&&window.speechSynthesis){window.speechSynthesis.cancel();const speech=new SpeechSynthesisUtterance(answer);speech.lang=/[\u0900-\u097f]/.test(answer)?'hi-IN':'en-IN';window.speechSynthesis.speak(speech)}
  }catch(e){fail(e.message);last(m=>({...m,text:m.text||e.message}))}finally{sending.current=false;working(false)}
 }
 async function mic(){
   if(transcribing)return;
   if(recorder.current){try{recorder.current.stop()}catch(e){}return}
   fail('');
   if(whisper&&window.MediaRecorder&&navigator.mediaDevices?.getUserMedia){
     if(!window.confirm('Record up to 20 seconds and send the audio to Groq Whisper for transcription? Review the text before sending it to Genie.'))return;
     let media;
     try{
       media=await navigator.mediaDevices.getUserMedia({audio:true});
       const rec=new MediaRecorder(media);recorder.current=rec;const chunks=[];
       rec.ondataavailable=e=>{if(e.data.size)chunks.push(e.data)};
       rec.onerror=()=>{media.getTracks().forEach(t=>t.stop());recorder.current=null;clearTimeout(voiceTimer.current);listen(false);fail('Recording failed. Try typing instead.')};
       rec.onstop=async()=>{clearTimeout(voiceTimer.current);media.getTracks().forEach(t=>t.stop());recorder.current=null;listen(false);setTranscribing(true);
         try{const blob=new Blob(chunks,{type:rec.mimeType||chunks[0]?.type||'audio/webm'});const form=new FormData();form.append('audio',blob,'recording');const response=await fetch('/api/voice/transcribe',{method:'POST',headers:{Authorization:'Bearer '+token},body:form});if(!response.ok)throw Error('Whisper transcription unavailable. Please type or try again.');const data=await response.json();setInput(data.text||'')}catch(e){fail(e.message)}finally{setTranscribing(false)}
       };
       rec.start();listen(true);voiceTimer.current=setTimeout(()=>{if(rec.state==='recording')rec.stop()},20000);return;
     }catch(e){media?.getTracks().forEach(t=>t.stop());recorder.current=null;listen(false);return fail('Could not access the microphone. Check browser permissions.')}
   }
   const Recognition=window.SpeechRecognition||window.webkitSpeechRecognition;
   if(!Recognition)return fail('Voice input needs a supported browser such as Chrome.');
   const rec=new Recognition();rec.lang='en-IN';recorder.current=rec;
   rec.onresult=e=>setInput(e.results[0][0].transcript);
   rec.onend=()=>{recorder.current=null;listen(false)};rec.onerror=()=>fail('Could not hear you. Check microphone access.');
   try{rec.start();listen(true)}catch(e){recorder.current=null;listen(false);fail('Could not start voice input.')}
 }
 async function change(d,quantity){
   if(busy)return;
   working(true);setNotice('');fail('');
   try{
    setCart(await api('tools/add_to_cart',{mode:quantity?'set':'remove',quantity:quantity||1,dish_id:d.id,revision:cart.revision}));
    update(old=>[...old,{tools:[],text:'Cart updated. Review the new total before confirming.'}]);fail('')
   }catch(e){fail(e.message)}finally{working(false)}
 }
 const prompts=['Something spicy under ₹300','Suggest food for right now','Find dinner in 30 minutes','Suggest food for the weather'];
 return <>
 <header><button className="brand brandHome" onClick={()=>go("Genie")} aria-label="Twiggy Genie home"><span>✦</span>Twiggy <em>Genie</em></button>
 <button className="location" disabled={busy} onClick={()=>guest?requestPrefs():show("profile")}><FiMapPin/>{p.city}<FiChevronDown/></button>
 <div className="accountActions">{!profile||guest?<><button className="profile" disabled={busy||!profile} onClick={()=>show('login')}><FiUser/> Sign in</button><button className="profile registerButton" disabled={busy||!profile} onClick={()=>show('signup')}>Register</button></>:<button className="profile" disabled={busy} onClick={()=>show('profile')}><FiUser/> Profile</button>}</div></header>
 <main><section className="conversation" ref={conversationBox}>
 <nav className="views" aria-label="Food ordering">
 {['Genie','Restaurants','Dining out','Explore','Offers','My orders'].map(name=><button key={name} disabled={busy} aria-current={name===tab?'page':undefined} onClick={()=>navigate(name)}>{name}</button>)}
 <button aria-current={tab==='Cart'?'page':undefined} onClick={()=>navigate('Cart')}><FiShoppingBag/> Cart ({cart.items.reduce((n,d)=>n+d.quantity,0)})</button>
 </nav>
 {tab!=='Genie'&&<div className="pageBack"><button onClick={back}><FiArrowLeft/> {labels[history.state?.twiggyPrevious]||(restaurantId?'Restaurants':tab==='Checkout'?'Cart':'Home')}</button><span><FiChevronRight/> {restaurantId?'Menu':tab}</span></div>}
 {tab==='Offers'?<div className="listView"><h2>Available offers</h2><p>One coupon per order. Full basket value must remain within your budget.</p><OfferCards cart={cart} profile={profile} apply={offer} busy={busy}/><p>Simulated offers, subject to eligibility at checkout.</p></div>
 :tab==='Admin'?<AdminReport/>
 :tab==='Cart'||tab==='Checkout'?<div className="listView checkoutView"><h2>{tab==='Checkout'?'Review your order':'Your basket'}</h2>
 {!cart.items.length?<div className="emptyCart"><FiShoppingBag/><h3>Your basket is empty</h3><button className="primary" onClick={()=>go('Restaurants')}>Browse restaurants</button></div>:<>
 <button className="link" disabled={busy} onClick={async()=>{if(!window.confirm("Clear this basket?"))return;working(true);setNotice("");fail("");try{setCart(await api("tools/add_to_cart",{mode:"clear",revision:cart.revision}));setNotice("Basket cleared.")}catch(e){fail(e.message)}finally{working(false)}}}>Clear cart</button><p>{cart.items[0].restaurant} · {cart.eta_minutes} min estimated</p>
 {cart.items.map(d=><div key={d.id} className="checkoutLine"><div><strong>{d.name}</strong><small>₹{d.price} each · {d.veg_type}</small></div><div className="count"><button disabled={busy} onClick={()=>change(d,d.quantity-1)} aria-label={'Decrease '+d.name}><FiMinus/></button>{d.quantity}<button disabled={busy} onClick={()=>change(d,d.quantity+1)} aria-label={'Increase '+d.name}><FiPlus/></button></div><b>₹{d.quantity*d.price}</b></div>)}
 <div className="checkoutPanel"><h3>Bill details</h3><div><span>Food subtotal</span><b>₹{cart.subtotal??cart.total}</b></div>{cart.discount>0&&<div className="saving"><span>{cart.coupon_code} savings</span><b>−₹{cart.discount}</b></div>}<div><span>Delivery (simulation)</span><b>₹0 {cart.free_delivery_eligible?"· Free delivery offer":""}</b></div><small>{cart.free_delivery_eligible?"Free delivery: ₹300+ food subtotal or within 15 km.":"No delivery fee is charged in this demo. Free delivery offer at ₹300+ or within 15 km."}</small><div className="finalBill"><span>Payable total</span><b>₹{cart.total}</b></div><small>Simulated order. No real payment.</small></div>
 <div className="checkoutPanel"><h3><FiMapPin/> Delivery address</h3><p>{cart.address||p.address||p.city}</p>{guest?<><p>Sign in or create an account to save a delivery address and continue checkout. Your basket is kept when you register.</p><button onClick={()=>show('login')}>Sign in</button><button onClick={()=>show('signup')}>Create account</button></>:<button onClick={()=>show('profile')}>Change or confirm address</button>}</div>
 <CheckoutMap cart={cart} profile={profile} openRestaurant={openRestaurant}/><details className="checkoutOffers"><summary><FiTag/> Apply offers & coupons</summary><OfferCards cart={cart} profile={profile} apply={offer} busy={busy} compact/></details>
 <button className="primary" disabled={busy} onClick={()=>tab==='Cart'?go('Checkout'):guest?show('login'):send('Preview order')}>{tab==='Cart'?'Continue to checkout':guest?'Sign in to continue':'Show final order preview'} <FiChevronRight/></button>
 </>}</div>
 :restaurantId?<RestaurantDetail key={restaurantId} api={api} rid={restaurantId} initialTab={menuTab} profile={profile} cart={cart} add={add} busy={busy} openMenu={openRestaurant} back={back} signIn={()=>show('login')} favorites={favorites} toggleFavorite={toggleFavorite} FoodPhoto={FoodPhoto} RestaurantPhoto={RestaurantPhoto} promos={promos} offer={offer} openOffers={()=>go('Offers')}/>:tab==='Restaurants'||tab==='Dining out'?<Directory key={tab} api={api} profile={profile} dining={tab==='Dining out'} openMenu={openRestaurant} changeMode={d=>go(d?'Dining out':'Restaurants')} favorites={favorites} toggleFavorite={toggleFavorite} FoodPhoto={FoodPhoto} RestaurantPhoto={RestaurantPhoto} promos={promos}/>:tab==='Explore'?<Explore favorites={favorites} toggleFavorite={toggleFavorite} offer={offer} openOffers={()=>go("Offers")} key={tab} cart={cart} add={add} busy={busy} profile={profile} restaurantMode={tab==='Restaurants'} restaurantId={restaurantId} openMenu={openRestaurant} backToRestaurants={()=>history.state?.twiggyPrevious==='/restaurants'?history.back():move('/restaurants',true)}/>:tab==='My orders'?(guest?<div className="listView"><h2>My orders</h2><p>Please sign in to see your orders.</p><button className="primary" onClick={()=>show('login')}>Sign in</button></div>:<Orders active={order} send={send}/>):<div className="history" ref={chatBox} onScroll={onChatScroll}>
 {!messages.length?<div className="welcome">
 <div className="welcomeOffer compact"><strong>Save ₹100 on your first order</strong><small>FIRST100 · Min. basket ₹199 · Terms apply</small><button onClick={()=>navigate("Offers")}>View offer</button></div><Bowl/>
 <h1>What are you craving <em>today?</em></h1>
 <p>Tell me your favourites, budget or how soon you want to eat.</p>
 <div className="suggestions">{prompts.map((s,i)=><button key={s} disabled={busy||!profile||prefs} onClick={()=>send(s)}>{[<FiStar/>,<FiShield/>,<FiClock/>,<FiMapPin/>][i]} {s}</button>)}</div>
 </div>:messages.map((m,i)=><article key={i}>
 {m.user&&<div className="question">{m.user}</div>}
 <div className="author"><span>✦</span> Genie</div>
 {m.tools.length>0&&<details className="trace"><summary><FiActivity/> {m.tools.length} tool {m.tools.length===1?'call':'calls'} · {m.tools.reduce((t,x)=>t+x.ms,0)} ms</summary>
 {m.modelUsage&&<small>LLM: {m.modelUsage.model} · {m.modelUsage.status==='ok'?'Model response received; Java validates actions':'Provider unavailable; local fallback'}</small>}{m.planner&&<small>{m.planner}</small>}
 {m.tools.map((t,k)=><div key={k}>{t.ok?'✓':'×'} {t.name} · {t.ms} ms{t.summary&&<small>{t.summary}</small>}</div>)}</details>}
 <div className="answer">{m.text||(busy?'Looking into it…':'')}</div>
 {!busy&&i===messages.length-1&&m.suggestions&&<div className="pills">{m.suggestions.map(x=><button key={x} onClick={()=>send(x)}>{x}</button>)}</div>}
 {m.choices?.map((d,k)=><button className="choice" key={d.id} disabled={busy||i!==messages.length-1} onClick={()=>!profile?.preferences_confirmed?add(d,d.requested_quantity||1):send('pick '+(k+1))}><FoodPhoto name={d.name} cuisine={d.cuisine}/><span>{d.name}{d.requested_quantity>1&&(' × '+d.requested_quantity)}<small>{d.restaurant} · {d.eta_minutes} min · ★ {d.rating}</small><small>{d.veg_type} · Spice {d.spice_level}/5 · Allergens: {d.allergens?.join(', ')||'None listed'}</small></span>₹{d.price*(d.requested_quantity||1)}<FiPlus/></button>)}
 {!busy&&i===messages.length-1&&m.previewRevision!=null&&cart.revision!==m.previewRevision&&/reply yes/i.test(m.text)&&<small>Cart changed. Review your order again.</small>}
 {!busy&&i===messages.length-1&&(m.previewRevision==null||cart.revision===m.previewRevision)&&/reply yes|show other dishes/i.test(m.text)&&<div className="pills"><button onClick={()=>send('yes')}>{m.text.includes('Show other dishes')?'Yes, show options':'Yes, confirm'}</button><button onClick={()=>send('no')}>No thanks</button></div>}
 </article>)}
 {order&&<><Receipt order={order}/><div className="pills"><button disabled={busy} onClick={()=>navigate('My orders')}>View orders</button>
 {['PLACED','ACCEPTED','PREPARING','OUT_FOR_DELIVERY'].includes(order.status)&&<button disabled={busy} onClick={()=>send('Where is my order?')}>Track latest</button>}</div></>}
 {prefs&&profile&&<Preferences profile={profile} save={savePrefs} cancel={()=>{openPrefs(false);deferred.current=null}} busy={busy}/>}
 <div ref={bottom}/></div>}
 <div className={tab==="Genie"?"composer":"composer compactComposer"}>{notice&&<p className="notice" role="status">{notice}</p>}{error&&<div className="connectionError" role="alert"><p>{error}</p>{/server is unreachable|connection was interrupted/i.test(error)&&<button type="button" onClick={()=>location.reload()}>Retry connection</button>}</div>}
 {tab==='Genie'&&awayFromLatest&&<button className="jumpLatest" type="button" onClick={jumpLatest}><FiChevronDown/> Jump to latest</button>}
 {tab==='Genie'&&prefs&&<small className="chatHint">Save preferences or choose Back to continue chatting.</small>}
 {tab==='Genie'&&profile&&!profile.preferences_confirmed&&!prefs&&<small className="chatHint">Browse freely. Confirm diet and allergies before adding food.</small>}
 <form onSubmit={e=>{e.preventDefault();send(input)}}>
 <input aria-label="Message Genie" maxLength="800" value={input} onChange={e=>setInput(e.target.value)} placeholder={recording?'Listening…':transcribing?'Transcribing…':'Ask Genie for food…'}/>
 <button type="button" title="Read replies aloud" aria-label="Speak replies" aria-pressed={audio} onClick={()=>{if(audio)window.speechSynthesis?.cancel();speak(!audio)}}>{audio?<FiVolume2/>:<FiVolumeX/>}</button>
 <button type="button" title={recording?"Stop recording":whisper?"Record up to 20 seconds; audio sent to Groq Whisper":"Dictate using browser speech recognition"} aria-label={recording?"Stop recording":whisper?"Dictate with Groq Whisper (audio sent to Groq)":"Dictate using browser speech recognition"} aria-pressed={recording} disabled={transcribing} onClick={mic}><FiMic/></button>
 <button className="send" aria-label="Send" disabled={busy||prefs||!input.trim()}><FiArrowUp/></button></form>
 <button className="link preferenceLink" disabled={busy||!profile} onClick={()=>requestPrefs()}>Diet & allergies</button><small>Demo orders only. Confirmation required.</small></div>
 </section>
 <aside><h2><FiShoppingBag/> Your cart <b>{cart.items.reduce((v,d)=>v+d.quantity,0)}</b></h2>
 {profile&&!guest&&<Connection/>}
 <div className="prefs"><FiShield/> {!profile?.preferences_confirmed&&<small>Preferences not yet confirmed</small>} {({veg:'Vegetarian',nonveg:'Non-veg',jain:'Jain',eggetarian:'Eggetarian'})[p.diet]} · ₹{p.budget} limit
 {p.allergens.length>0&&<small>Avoiding {p.allergens.join(', ').replaceAll('_',' ')}</small>}</div>
 {!cart.items.length?<div className="empty"><FiShoppingBag/><h3>Your cart is empty</h3><p>Choose a dish in chat or browse the menu.</p><button className="link" onClick={()=>navigate('Explore')}>Explore food</button></div>:
 <><h3>{cart.items[0].restaurant}</h3>{cart.items.map(d=><div className="line" key={d.id}>
 <strong>{d.name}</strong><small>{d.veg_type} · Spice {d.spice_level}/5 · {d.eta_minutes} min</small>
 <small>Allergens: {d.allergens.join(', ')||'None listed'}</small>
 <div className="count"><button disabled={busy} aria-label={d.quantity===1?'Remove '+d.name:'Decrease '+d.name} onClick={()=>change(d,d.quantity-1)}>{d.quantity===1?<FiTrash2/>:<FiMinus/>}</button>{d.quantity}
 <button disabled={busy} aria-label={'Increase '+d.name} onClick={()=>change(d,d.quantity+1)}><FiPlus/></button><strong>₹{d.price*d.quantity}</strong></div></div>)}
 <p><FiMapPin/> {cart.address}</p><button className="link" disabled={busy} onClick={()=>send('Clear my cart')}>Clear cart</button></>}
 <div className="basketOffer"><strong><FiTag/> {cart.coupon_code||'Offers & savings'}</strong><small>{cart.coupon_code?'Coupon selected. Conditions apply.':guest||cart.welcome_eligible?'Save ₹100 on your first eligible order.':'See the latest meal and restaurant offers.'}</small><details className="checkoutOffers"><summary>Apply offers here</summary><OfferCards cart={cart} profile={profile} apply={offer} busy={busy} compact/></details><button className="link" disabled={busy} onClick={()=>go('Offers')}>View all offers <FiChevronRight/></button>{cart.coupon_code&&<button className="link" disabled={busy} onClick={()=>offer('REMOVE')}>Remove coupon</button>}</div>
 {cart.discount>0&&<div className="discountSummary"><span>Subtotal</span><b>₹{cart.subtotal}</b><span>{cart.coupon_code} savings</span><b>−₹{cart.discount}</b></div>}
 <div className="total">Total <strong>₹{cart.total}</strong></div>
 <button className="primary" disabled={!cart.items.length||busy} onClick={()=>go('Checkout')}>Review order <FiArrowUp/></button>
 </aside></main>
 {modal&&<Profile key={modal} initialMode={modal} changeMode={show} profile={profile} onMemory={enabled=>setProfile(old=>({...old,memory_enabled:enabled}))} close={()=>show(null)} save={auth} editPreferences={()=>{show(null);requestPrefs()}} logout={async()=>{try{await api('logout',{})}finally{sessionStorage.removeItem('twiggy');location.reload()}}}/>}
 </>
}
createRoot(document.getElementById('root')).render(<App/>);
