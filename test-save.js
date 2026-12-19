const fs=require('node:fs'), assert=require('node:assert/strict')
const dir=fs.mkdtempSync(require('node:path').join(require('node:os').tmpdir(),'anban-'))
const server=require('./server')(dir)
server.listen(0,'127.0.0.1',async()=>{
 try {
 const origin='http://127.0.0.1:'+server.address().port
 const send=(n,rows,done=false)=>fetch(origin+'/save',{method:'POST',headers:{origin,'content-type':'application/json'},body:JSON.stringify({id:'2026-12-18_'+String(n).repeat(32),rows,done})})
 const rows=[['睡眠','睡得好']]
 assert.equal((await send(1,rows)).status,200)
 const file=fs.readdirSync(dir)[0]
 const read=()=>fs.readFileSync(dir+'/'+file,'utf8')
 assert.match(read(),/睡得好/)
 await send(1,[...rows,['心情','开心']],true)
 assert.match(read(),/已结束[\s\S]*睡得好[\s\S]*开心/)
 await send(2,rows)
 assert.equal(fs.readdirSync(dir).length,2)
 assert.equal((await fetch(origin+'/conversations/'+file)).status,404)
 for(const url of ['/','/app.js','/styles.css']) assert.equal((await fetch(origin+url)).status,200)
 console.log('PASS')
 } finally {server.close()}
})
