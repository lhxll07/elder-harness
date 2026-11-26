#!/usr/bin/env python3
"""Generate matching Markdown and HTML instructions from one content file."""
from pathlib import Path
import json,html
HERE=Path(__file__).resolve().parent
BASE=HERE.parent
PREFIX='AIC-2026-86471901_能工智人_算法创新赛_AI+软件创新'
OTHER=BASE/'提交-省赛'/PREFIX/(PREFIX+'_其他材料')
data=json.loads((HERE/'content.json').read_text())
e=lambda s:html.escape(str(s))
md=['# '+data['title'],'',f'版本 {data["version"]} · Android 8.0 及以上 · 更新于 {data["date"]}','']
fragments=[]
for i,page in enumerate(data['pages'],1):
 md+=['## '+page['section']+'｜'+page['title'],'',page['intro'],'']
 blocks=[]
 for b in page['blocks']:
  cls=b['type']
  md+=['### '+b['title'],'']
  if b.get('text'):md +=[b['text'],'']
  heading=f'<h2>{e(b["title"])}</h2>'
  if 'number' in b:heading=f'<span class="step-number">{e(b["number"])}</span>'+heading
  body=f'<div class="block-heading">{heading}</div>'
  if b.get('text'):body+=f'<p>{e(b["text"])}</p>'
  if 'rows'in b:
   md+=['| 项目 | 内容 |','|---|---|']+[f'| {k} | {v} |'for k,v in b['rows']]+['']
   body+='<dl>'+''.join(f'<div><dt>{e(k)}</dt><dd>{e(v)}</dd></div>'for k,v in b['rows'])+'</dl>'
  if 'items'in b:
   md +=[f'{n}. **{k}**：{v}'for n,(k,v)in enumerate(b['items'],1)]+['']
   body+='<ol>'+''.join(f'<li><strong>{e(k)}</strong><span>{e(v)}</span></li>'for k,v in b['items'])+'</ol>'
  if 'code'in b:
   md+=['```'+b.get('language',''),b['code'],'```','']
   body+='<pre><code>'+e(b['code'])+'</code></pre>'
  if 'links'in b:
   md +=[ ' · '.join(f'[{k}]({v})'for k,v in b['links']),'']
   body+='<p class="links">'+''.join(f'<a href="{e(v)}">{e(k)} ↗</a>'for k,v in b['links'])+'</p>'
  if b.get('note'):
   md +=[b['note'],''];body+=f'<p class="note">{e(b["note"])}</p>'
  blocks.append(f'<section class="block {cls}">{body}</section>')
 fragments.append(f'''<article class="sheet page-{i}" aria-label="第{i}页">
 <div class="page-decoration" aria-hidden="true"></div>
 <header><span>银龄智办</span><span>2026 AIC / AI+软件创新</span></header>
 <div class="kicker"><span>{i:02}</span>{e(page['section'])}</div>
 <h1>{e(page['title'])}</h1>
 <p class="intro">{e(page['intro'])}</p>
 <main>{''.join(blocks)}</main>
 <footer><span>能工智人 · AIC-2026-86471901</span><span>使用与操作说明 <b>{i:02}</b><i>/</i>03</span></footer>
 </article>''')
(HERE/'guide.html').write_text(f'''<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>{e(data['title'])}</title><link rel="stylesheet" href="guide.css"></head><body>{''.join(fragments)}</body></html>''')
OTHER.mkdir(parents=True,exist_ok=True)
(OTHER/(PREFIX+'_评审使用与操作说明.md')).write_text('\n'.join(md).rstrip()+'\n')
print('Generated matching HTML and Markdown:',len(data['pages']),'pages')
