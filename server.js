const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')
const assets = {'/planner.js':'text/javascript','/index.html':'text/html','/app.js':'text/javascript','/styles.css':'text/css','/icon.svg':'image/svg+xml','/manifest.webmanifest':'application/manifest+json','/sw.js':'text/javascript'}
function createServer(dir = path.join(__dirname,'conversations'), care = require('./care')(dir)) {
  return http.createServer(async (req,res) => {
    res.setHeader('Cache-Control','no-store')
    const fail = code => { res.writeHead(code); res.end() }
    const host = '127.0.0.1:' + req.socket.localPort
    if (req.headers.host !== host) return fail(403)
    const url = req.url === '/' ? '/index.html' : req.url
    if (req.method === 'GET' && Object.hasOwn(assets,url)) {
      res.setHeader('Content-Type',assets[url]+'; charset=utf-8')
      return fs.createReadStream(path.join(__dirname,'prototype',url)).on('error',()=>fail(404)).pipe(res)
    }
    if (!['/save','/care'].includes(url) || req.method !== 'POST') return fail(404)
    if (req.headers.origin !== 'http://'+host || req.headers['content-type'] !== 'application/json') return fail(403)
    try {
      let body = ''
      req.setEncoding('utf8')
      for await (const part of req) {
        body += part
        if (body.length > 64000) return fail(413)
      }
      if (url === '/care') return await care.handle(JSON.parse(body),res)
      const {id,rows,done} = JSON.parse(body)
      if (typeof id !== 'string' || !/^\d{4}-\d\d-\d\d_[a-f0-9]{32}$/.test(id) ||
        !Array.isArray(rows) || !rows.length || rows.length > 20 ||
        !rows.every(row => Array.isArray(row) && row.length === 2 && row.every(s => typeof s === 'string' && s.length <= 2000))) return fail(400)
      const quote = s => s.replace(/\r\n?/g,'\n').split('\n').map(line=>'    '+line).join('\n')
      const md = '# 安伴 · '+id.slice(0,10)+'\n\n状态：'+(done?'已结束':'进行中')+
        '\n\n更新时间：'+new Date().toISOString()+'\n\n'+rows.map(([q,a])=>'### 小安\n\n'+quote(q)+'\n\n### 我\n\n'+quote(a)).join('\n\n')+'\n'
      fs.mkdirSync(dir,{recursive:true})
      const file = path.join(dir,id+'.md')
      fs.writeFileSync(file+'.tmp',md,{encoding:'utf8',flush:true})
      fs.renameSync(file+'.tmp',file)
      res.end('ok')
    } catch(e) { fail(e instanceof SyntaxError ? 400 : 500) }
  })
}
module.exports = createServer
if (require.main === module) {
  const dir=path.join(__dirname,'conversations')
  const care=require('./care')(dir)
  care.family.listen(8767,'127.0.0.1')
  createServer(dir,care).listen(8766,'127.0.0.1',()=>console.log('http://127.0.0.1:8766'))
}
