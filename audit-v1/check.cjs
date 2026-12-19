const {JSDOM}=require('../V1/tests/e2e/node_modules/jsdom'),fs=require('fs');
const tick=()=>new Promise(r=>setImmediate(r));
async function check(role){
 const path=__dirname+'/../V1/web/'+role+'/';
 const w=new JSDOM(fs.readFileSync(path+'index.html','utf8'),{runScripts:'outside-only',url:'http://localhost/'}).window;
 const q=s=>w.document.querySelector(s);
 let settings={analysisEnabled:true,shareRepair:true,version:1,recipient:'小杰'},fail,poll,n=0;
 w.setInterval=f=>(poll=f,1);
 w.fetch=async(url,o)=>{
 let data={ok:true,mode:'fixture',apiVersion:'v1'};
 if(url.endsWith('settings')){
 if(o.method==='PUT')settings={...settings,shareRepair:false,version:2};
 data=settings;
 }
 if(url.endsWith('events'))return new Promise((_,reject)=>fail=reject);
 if(url.endsWith('inbox')){
 if(++n>1)return new Promise(()=>{});
 data={items:[{id:'n_001',category:'REPAIR',summary:'sample',status:'OPEN',createdAt:'2026-12-18T09:00:00Z'}]};
 }
 return {ok:true,status:200,json:async()=>data};
 };
 w.eval(fs.readFileSync(path+(role==='elder'?'app':'family')+'.js','utf8'));await tick();
 q('#token-input').value='demo';q('form').dispatchEvent(new w.Event('submit',{cancelable:true}));await tick();
 if(role==='elder'){
 q('.sample-btn').click();await tick();q('#stop-share-btn').click();await tick();fail(Error());await tick();
 q('#refresh-btn').click();await tick();
 console.log(role,settings.version,'sample disabled',q('.sample-btn').disabled,'retry disabled',q('#retry-btn').disabled,q('#retry-text').textContent);
 }else{
 for(let i=0;i<10;i++){poll();await tick()}
 console.log(role,n,q('#family-panel').dataset.online,q('#inbox-list').textContent.includes('sample'));
 }
 w.close();
}
check('elder').then(()=>check('family'));
