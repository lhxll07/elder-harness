import { createHash } from 'node:crypto'
import { readFileSync, readdirSync, mkdirSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { launch } from './cdp.mjs'
import { serve } from './serve.mjs'
import { captureExpr, decodeDataURL } from './capture.mjs'
import { EDITS } from '../quality/v19/src/fusion-edit.js'
const out=resolve(process.argv[2]??'tmp/quality-v21-contract');mkdirSync(out,{recursive:true})
const shared=resolve('quality/v19/src'),delivered=resolve('out/review/fusion-v19-blender/source')
function files(dir,base=dir){return readdirSync(dir,{withFileTypes:true}).flatMap(e=>e.isDirectory()?files(join(dir,e.name),base):[join(dir,e.name).slice(base.length+1)])}
const sourceDifferences=files(shared).filter(f=>!readFileSync(join(shared,f)).equals(readFileSync(join(delivered,f))))
if(sourceDifferences.length)throw new Error('v19 source changed: '+sourceDifferences.join(','))
function canvasInit(){
 const audit=window.__canvasAudit={hash:2166136261,count:0,reset(){this.hash=2166136261;this.count=0}}
 const add=s=>{s=String(s);for(let i=0;i<s.length;i++){audit.hash^=s.charCodeAt(i);audit.hash=Math.imul(audit.hash,16777619)}audit.count++}
 const normalize=v=>typeof v==='number'||typeof v==='string'||typeof v==='boolean'||v==null?v:v instanceof HTMLImageElement?['image',new URL(v.src,location.href).pathname,v.width,v.height]:v instanceof HTMLCanvasElement?['canvas',v.width,v.height]:Object.prototype.toString.call(v)
 for(const name of ['fillText','strokeText','drawImage','translate','rotate','scale','transform','setTransform','clearRect','beginPath','moveTo','lineTo','quadraticCurveTo','bezierCurveTo','arc','ellipse','roundRect','rect','fillRect','strokeRect','clip','fill','stroke','save','restore']){
  const original=CanvasRenderingContext2D.prototype[name]
  CanvasRenderingContext2D.prototype[name]=function(...args){add(JSON.stringify([name,this.canvas.width,this.canvas.height,this.globalAlpha,name.includes('Text')?[this.font,this.textAlign,this.textBaseline]:null,args.map(normalize)]));return original.apply(this,args)}
 }
}
function snapshot(){
 const stage=window.__stage,cache=window.__geometryAuditCache??=new WeakMap()
 function hash(a){let h=2166136261;const b=new Uint8Array(a.buffer,a.byteOffset,a.byteLength);for(let i=0;i<b.length;i++){h^=b[i];h=Math.imul(h,16777619)}return h>>>0}
 function geometry(g){if(!g)return null;const attributes={};for(const [k,a]of Object.entries(g.attributes)){let item=cache.get(a);if(!item||item.version!==a.version){item={version:a.version,hash:hash(a.array)};cache.set(a,item)}attributes[k]=[a.count,a.itemSize,item.hash]}return [g.type,g.index?[g.index.count,hash(g.index.array)]:null,attributes,g.drawRange,g.groups]}
 function camera(c){return {position:c.position.toArray(),quaternion:c.quaternion.toArray(),scale:c.scale.toArray(),fov:c.fov,zoom:c.zoom,near:c.near,far:c.far,aspect:c.aspect,projection:c.projectionMatrix.toArray(),world:c.matrixWorld.toArray()}}
 const objects=[]
 for(const [rootName,root]of [['scene',stage.scene],['overlay',stage.overlay]])root.traverse(o=>{
  objects.push([rootName,o.type,o.name,o.visible,o.position.toArray(),o.quaternion.toArray(),o.scale.toArray(),o.renderOrder,o.frustumCulled,o.layers.mask,geometry(o.geometry),(Array.isArray(o.material)?o.material:o.material?[o.material]:[]).map(m=>[m.type,m.opacity,m.transparent,m.depthWrite,m.depthTest,m.alphaTest,m.side,m.blending])])
 })
 const state={objects,camera:camera(stage.camera),overlayCamera:camera(stage.overlayCam),focus:stage.bokeh.uniforms.focus.value,aperture:stage.bokeh.uniforms.aperture.value,maxblur:stage.bokeh.uniforms.maxblur.value}
 window.__auditState=state
 return {state:JSON.stringify(state),canvas:[window.__canvasAudit.hash>>>0,window.__canvasAudit.count],objects:objects.length,functions:[window.__renderAt.toString(),window.__setSceneAt.toString()],error:window.__error??''}
}
const server=await serve(),browsers=[]
async function open(entry,port){
 const browser=await launch({width:1920,height:1080,port,extraArgs:['--disable-accelerated-2d-canvas']});browsers.push(browser);const s=browser.session
 const evaluate=async expression=>{const r=await s.send('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw new Error(r.exceptionDetails.exception?.description||r.exceptionDetails.text);return r.result.value}
 await s.send('Page.enable');await s.send('Runtime.enable');await s.send('Page.addScriptToEvaluateOnNewDocument',{source:'('+canvasInit.toString()+')()'})
 await s.send('Page.navigate',{url:server.origin+'/'+entry+'?offline=1&renderScale=1'})
 let ready=false;for(let i=0;i<1200;i++){const e=await evaluate('window.__error||""');if(e)throw new Error(e);if(await evaluate('window.__ready===true')){ready=true;break}await new Promise(r=>setTimeout(r,100))}if(!ready)throw new Error('Not ready')
 return {evaluate}
}
try{
 const baseline=await open('quality/v19/index.html',9823),candidate=await open('quality/v21/index.html',9824)
 const times=[...new Set(EDITS.flatMap(s=>[s.start+1/60,(s.start+s.end)/2,s.end-1/60]))]
 const comparisons=[]
 for(const t of times){
  const expression='window.__canvasAudit.reset();window.__renderAt('+t+');('+snapshot.toString()+')()'
  const [a,b]=await Promise.all([baseline.evaluate(expression),candidate.evaluate(expression)])
  const row={time:t,stateEqual:a.state===b.state,canvasEqual:JSON.stringify(a.canvas)===JSON.stringify(b.canvas),functionIdentity:JSON.stringify(a.functions)===JSON.stringify(b.functions),baselineObjects:a.objects,styledObjects:b.objects}
  comparisons.push(row)
  if(!row.stateEqual||!row.canvasEqual||!row.functionIdentity||a.error||b.error){writeFileSync(join(out,'failure.json'),JSON.stringify({row,baseline:JSON.parse(a.state),candidate:JSON.parse(b.state),canvas:[a.canvas,b.canvas],errors:[a.error,b.error]},null,2));throw new Error('v19 animation state differs at '+t)}
  console.log('Original animation matches '+t.toFixed(4)+'s')
 }
 const pixelChecks=[]
 await candidate.evaluate('window.__visualStyle.setEnabled(false)')
 for(const t of [8.8,20,61.3,81.5,105.5,121.15,153.5,172.4,191.5]){
  const [a,b]=await Promise.all([baseline.evaluate(captureExpr(t,'png',100)),candidate.evaluate(captureExpr(t,'png',100))])
  const bytesA=decodeDataURL(a),bytesB=decodeDataURL(b),equal=bytesA.equals(bytesB)
  writeFileSync(join(out,'baseline-'+Math.round(t*60)+'.png'),bytesA);writeFileSync(join(out,'style-off-'+Math.round(t*60)+'.png'),bytesB)
  pixelChecks.push({time:t,identical:equal,baselineSha256:createHash('sha256').update(bytesA).digest('hex'),styleOffSha256:createHash('sha256').update(bytesB).digest('hex')})
  console.log('Style-off baseline pixels '+t+'s: '+equal)
 }
 const report={passed:comparisons.every(r=>r.stateEqual&&r.canvasEqual&&r.functionIdentity)&&pixelChecks.every(r=>r.identical),version:21,baseline:19,v19SourceFilesUnchanged:files(shared).length,sourceDifferences,sharedOriginalModules:true,comparisons,pixelChecks,duration:196}
 writeFileSync(join(out,'contract.json'),JSON.stringify(report,null,2)+'\n');if(!report.passed)throw new Error('Style-off pixel roundtrip failed');console.log(JSON.stringify({passed:true,comparisons:comparisons.length,pixelChecks:pixelChecks.length,sourceFiles:report.v19SourceFilesUnchanged}))
}finally{for(const b of browsers)await b.close();await server.close()}
