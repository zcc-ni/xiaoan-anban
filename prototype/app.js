const questions = [
  ['睡眠','昨晚睡得怎么样？','睡得好','一般','没睡好'],
  ['用药','今天的药吃了吗？','吃了','还没吃','不用吃药'],
  ['饮食','今天吃饭怎么样？','胃口好','一般','没胃口'],
  ['心情','今天心情怎么样？','挺开心','还好','有点低落'],
  ['身体','今天身体感觉怎么样？','挺舒服','有些不舒服'],
  ['外出','今天有出门的打算吗？','已出门','准备出门','在家休息'],
  ['留言','有什么想和家人说的吗？','今天没有']
]
const app = document.querySelector('#app')
const $ = selector => app.querySelector(selector)
const modes = {
  daily: ['每日问候', questions],
  memo: ['帮我记住', [['记事','想记住什么事？'],['时间','什么时候要用到？','暂时没定']]],
  family: ['给家人留言', [['留言','想和家人说点什么？','我今天挺好，别惦记。','有空给我打个电话吧。']]]
}
let rows, id, mode, steps
function home(){
  const date = new Date().toLocaleDateString('zh-CN',{month:'long',day:'numeric',weekday:'long'})
  app.innerHTML = `<header><img src="icon.svg" width="46" alt="">安伴<small>${date}</small></header>
  <main class="hero"><svg viewBox="0 0 500 152" width="100%" aria-hidden="true">
  <circle cx="348" cy="71" r="48" fill="#efa76d"/>
  <path fill="#b6cbb1" d="M0 68 Q95 20 245 97 T500 48V152H0Z"/>
  <path fill="#81a590" d="M0 120 Q100 154 269 94 T500 80V152H0Z"/>
  <path fill="#376954" d="M0 84 Q75 53 255 121 T500 106V152H0Z"/>
  <path d="M167 38q9 -2 14 6q4 -10 13 -10M210 22q7 -1 10 4q3 -7 10 -7" fill="none" stroke="#376954" stroke-width="3" stroke-linecap="round"/></svg>
  <article><h1>您好，我是小安</h1><p>今天过得怎么样？一起聊几句吧。</p>
  <button data-mode="daily">和小安聊聊今天</button>
  <button class="plain" data-mode="memo">帮我记住一件事</button>
  <button class="plain" data-mode="family">给家人留言</button>
  <div id="memory"></div>
  <footer>回答会以明文保存在本机，不会自动发给家人。</footer></article></main>`
  for(const b of app.querySelectorAll('[data-mode]')) b.onclick=()=>{
    mode=b.dataset.mode
    steps=modes[mode][1]
    rows=[]
    id=new Date().toLocaleDateString('sv-SE')+'_'+crypto.randomUUID().replaceAll('-','')
    ask()
  }
  let memory
  try {memory=localStorage.getItem('anban.memo')} catch {}
  if(memory){
    $('#memory').innerHTML='<details><summary>上次记下的事</summary><p></p><button class="plain">从首页移除（保留文档）</button></details>'
    $('details p').textContent=memory
    $('details button').onclick=()=>{localStorage.removeItem('anban.memo');home()}
  }
}
function ask(){
  const [,q,...choices]=steps[rows.length]
  app.innerHTML=`<header>${modes[mode][0]}<small>第 ${rows.length+1} / ${steps.length} 题</small></header>
  <progress max="${steps.length}" value="${rows.length+1}"></progress>
  <main><h1>${q}</h1><button class="read">听小安读题</button><div></div>
  <form><input placeholder="写下您的回答" aria-label="您的回答" required maxlength="1000"><button>${rows.length+1===steps.length?'保存':'下一步'}</button></form>
  <button class="plain">${rows.length?'结束对话':'返回首页'}</button><footer role="status"></footer></main>`
  const status=$('footer')
  $('.read').hidden=!window.speechSynthesis
  $('.read').onclick=()=>{
    const voice=new SpeechSynthesisUtterance(q)
    voice.lang='zh-CN'
    voice.rate=.85
    voice.onerror=()=>status.textContent='朗读不可用，请查看文字。'
    speechSynthesis.cancel()
    speechSynthesis.speak(voice)
  }
  for(const choice of choices){
    const b=document.createElement('button')
    b.textContent=choice
    b.onclick=()=>save(choice)
    $('div').append(b)
  }
  const input=$('input')
  $('form').onsubmit=e=>{e.preventDefault();if(input.value.trim()) save(input.value.trim())}
  $('.plain').onclick=()=>rows.length ? save(null) : home()
  status.textContent=rows.length?'前面的回答已保存到本机':''
  async function save(answer){
    window.speechSynthesis?.cancel()
    const next=answer===null?rows:[...rows,[q,answer]]
    const done=answer===null || next.length===steps.length
    const controls=app.querySelectorAll('button,input')
    controls.forEach(el=>el.disabled=true)
    status.textContent='正在保存…'
    try {
      const response=await fetch('/save',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id,rows:next,done})})
      if(!response.ok || await response.text()!=='ok') throw Error()
    } catch {
      controls.forEach(el=>el.disabled=false)
      status.textContent='保存失败，请检查本地服务后重试。'
      return
    }
    rows=next
    if(done) review()
    else ask()
  }
}
function review(){
  app.innerHTML=`<header>安伴 · 已保存到本机</header><main><h1>想给家人看哪些内容？</h1>
  <p>只勾选您愿意分享的内容。也可以直接返回。</p><section></section>
  <div id="preview" hidden><h2>家人简报预览</h2><p></p><button>复制简报</button></div>
  <footer role="status"></footer><button class="plain">返回首页</button></main>`
  const lines=rows.map(([,a],i)=>steps[i][0]+'：'+a)
  const status=$('footer')
  for(const line of lines){
    const label=document.createElement('label')
    label.innerHTML='<input type="checkbox">'
    label.append(line)
    $('section').append(label)
  }
  $('section').onchange=()=>{
    const selected=lines.filter((_,i)=>app.querySelectorAll('input')[i].checked)
    $('#preview').hidden=!selected.length
    $('#preview p').textContent=id.slice(0,10)+' · 安伴\n'+selected.join('\n')
    status.textContent=''
  }
  $('#preview button').onclick=async()=>{
    try {await navigator.clipboard.writeText($('#preview p').textContent);status.textContent='已复制，请自行粘贴给家人。'}
    catch {status.textContent='请选中预览文字手动复制。'}
  }
  if(mode==='memo'){
    const pin=document.createElement('button')
    pin.textContent='在首页记住这件事'
    pin.onclick=()=>{
      try {localStorage.setItem('anban.memo',lines.join('\n'));home()}
      catch {status.textContent='无法在首页显示，文档仍保存在本机。'}
    }
    $('main').prepend(pin)
  }
  $('.plain').onclick=home
}
home()
