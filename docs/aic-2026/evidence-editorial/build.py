#!/usr/bin/env python3
"""Build the redesigned evidence booklet from the approved content snapshot."""
from __future__ import annotations

import argparse
import collections
import hashlib
import json
import re
from pathlib import Path
from xml.sax.saxutils import escape

from reportlab.pdfgen import canvas
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import Paragraph

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
DATA = json.loads((HERE / 'content.json').read_text())
W, H = A4
M, CW, TOTAL = 44, W - 88, 14
PPT_CSS = (HERE.parent/'deck-image-v2/unified.css').read_text()
def ppt_color(name):
    return re.search(r'--'+re.escape(name)+r':\s*(#[0-9a-fA-F]{6})', PPT_CSS).group(1)

C = {k: colors.HexColor(v) for k, v in {
    'ink':ppt_color('navy'), 'blue':ppt_color('blue'), 'deep':ppt_color('navy'), 'paper':'#FAFCFF',
    'white':'#FFFFFF', 'muted':ppt_color('muted'), 'rule':'#D9E5EE', 'wash':'#F0F6FB',
    'mint':'#A3BED0', 'gold':ppt_color('gold'), 'sand':'#E7DCC8', 'rust':'#A87860',
    'header':'#E5EFF8', 'ice':'#E8F4FE',
}.items()}
FONT_DIR = Path('/home/lhx/.local/share/fonts/Windows')
pdfmetrics.registerFont(TTFont('CN', str(FONT_DIR/'msyh.ttc'), subfontIndex=0))
pdfmetrics.registerFont(TTFont('CNB', str(FONT_DIR/'msyhbd.ttc'), subfontIndex=0))
pdfmetrics.registerFontFamily('CN', normal='CN', bold='CNB', italic='CN', boldItalic='CNB')


def safe(text):
    return escape(str(text)).replace('\n','<br/>')


class Book:
    def __init__(self, path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.c = canvas.Canvas(str(path), pagesize=A4, pageCompression=1)
        self.c.setTitle('银龄智办 佐证材料')
        self.c.setAuthor('能工智人')
        self.c.setSubject('真机交付、工程验证与用户体验记录')
        self.n = 0
        self.min_bottom = {}
        self.sections = []

    def txt(self, text, x, y, size=9, color='ink', bold=False, align='left'):
        self.c.setFillColor(C.get(color,color))
        self.c.setFont('CNB' if bold else 'CN',size)
        method={'left':self.c.drawString,'right':self.c.drawRightString,'center':self.c.drawCentredString}[align]
        method(x,y,str(text))

    def para(self, text, x, top, width, size=9.5, leading=None, color='ink', bold=False, html=False, align=0):
        style=ParagraphStyle('p',fontName='CNB' if bold else 'CN',fontSize=size,leading=leading or size*1.58,
                             textColor=C[color],wordWrap='CJK',alignment=align,spaceAfter=0,allowWidows=0,allowOrphans=0)
        p=Paragraph(text if html else safe(text),style)
        _,height=p.wrap(width,10000)
        bottom=top-height
        assert bottom>=49,(self.n,'paragraph overflow',str(text)[:70],bottom)
        p.drawOn(self.c,x,bottom)
        self.min_bottom[self.n]=min(self.min_bottom.get(self.n,H),bottom)
        return bottom

    def line(self,x1,y1,x2,y2,color='rule',width=.55):
        self.c.setStrokeColor(C[color]);self.c.setLineWidth(width);self.c.line(x1,y1,x2,y2)

    def start(self, section, title, subtitle='', bookmark=None):
        self.n+=1
        self.c.setFillColor(C['paper']);self.c.rect(0,0,W,H,fill=1,stroke=0)
        self.txt('银龄智办',M,H-31,8.5,bold=True)
        self.txt('2026 AIC  /  AI+软件创新',W-M,H-31,7.7,color='muted',align='right')
        self.line(M,H-43,W-M,H-43)
        self.txt(section,M,H-72,8.2,color='blue',bold=True)
        y=self.para(title,M,H-87,CW,23.5,30.5,bold=True)
        if subtitle:y=self.para(subtitle,M,y-10,CW,9.0,14.3,color='muted')
        self.line(M,42,W-M,42)
        self.txt('能工智人  ·  AIC-2026-86471901',M,26,7.1,color='muted')
        self.txt(f'{self.n:02d} / {TOTAL:02d}',W-M,26,8.2,color='blue',bold=True,align='right')
        if bookmark:
            self.c.bookmarkPage(bookmark)
            self.c.addOutlineEntry(title,bookmark,0,False)
        return min(y-24,692)

    def end(self):
        self.c.showPage()

    def section(self,title,y,number=None):
        if number:
            self.txt(number,M,y-1,9.5,color='gold',bold=True)
            x=M+28
        else:x=M
        self.txt(title,x,y,11.5,bold=True)
        return y-18

    def source(self,text,y=60):
        self.para(text,M,y+10,CW,6.9,10.1,color='muted')

    def table(self,headers,rows,widths,top,x=M,size=8.7,leading=None,pad=7,minrow=24,
              center=(),emphasis=(),header_size=None,rule_after=(),row_tints=None):
        assert abs(sum(widths)-CW)<.5 or x!=M,(sum(widths),CW)
        header_size=header_size or size-.25
        leading=leading or size*1.48
        def make(text,width,font_size,bold=False,align=0,color='ink'):
            s=ParagraphStyle('cell',fontName='CNB' if bold else 'CN',fontSize=font_size,
                leading=(font_size*1.45 if bold else leading),textColor=C[color],wordWrap='CJK',alignment=align)
            p=Paragraph(safe(text),s);_,h=p.wrap(width-2*pad,10000);return p,h
        cells=[make(t,w,header_size,True,1 if j in center else 0,'ink') for j,(t,w) in enumerate(zip(headers,widths))]
        hh=max(29,max(h for p,h in cells)+2*pad)
        self.c.setFillColor(C['header']);self.c.rect(x,top-hh,sum(widths),hh,fill=1,stroke=0)
        self.line(x,top,x+sum(widths),top,color='gold',width=.65)
        self.line(x,top-hh,x+sum(widths),top-hh,color='rule',width=.7)
        xx=x
        for (p,h),w in zip(cells,widths):p.drawOn(self.c,xx+pad,top-(hh+h)/2);xx+=w
        y=top-hh
        for i,row in enumerate(rows):
            cells=[make(t,w,size,j in emphasis,1 if j in center else 0) for j,(t,w) in enumerate(zip(row,widths))]
            rh=max(minrow,max(h for p,h in cells)+2*pad)
            bottom=y-rh
            assert bottom>=69,(self.n,'table overflow',i,bottom,row)
            tint=(row_tints or {}).get(i)
            if tint or i%2==0:
                self.c.setFillColor(C[tint or 'wash']);self.c.rect(x,bottom,sum(widths),rh,fill=1,stroke=0)
            xx=x
            for j,((p,h),w) in enumerate(zip(cells,widths)):
                p.drawOn(self.c,xx+pad,bottom+(rh-h)/2);xx+=w
            self.line(x,bottom,x+sum(widths),bottom,color='rule',width=.35)
            if i in rule_after:self.line(x,bottom,x+sum(widths),bottom,color='blue',width=.85)
            y=bottom
        self.min_bottom[self.n]=min(self.min_bottom.get(self.n,H),y)
        return y

    def metric(self,x,y,value,label,detail='',width=150,color='blue',size=36):
        self.txt(value,x,y,size,color=color,bold=True)
        self.txt(label,x,y-25,10.2,bold=True)
        if detail:self.para(detail,x,y-36,width,7.8,12,color='muted')

    def bar(self,x,y,width,height,parts,total):
        current=x
        for val,color in parts:
            w=width*val/total
            self.c.setFillColor(C[color]);self.c.rect(current,y,w,height,fill=1,stroke=0);current+=w

    def dot(self,x,y,status,r=3.2):
        self.c.setLineWidth(.8)
        color={'✓':'blue','△':'gold','✗':'muted'}[status]
        self.c.setStrokeColor(C[color]);self.c.setFillColor(C[color])
        if status=='✓':self.c.circle(x,y,r,fill=1,stroke=0)
        elif status=='△':
            self.c.circle(x,y,r,fill=0,stroke=1)
            self.c.wedge(x-r,y-r,x+r,y+r,90,180,fill=1,stroke=0)
        else:self.c.circle(x,y,r,fill=0,stroke=1)

    def finish(self):
        assert self.n==TOTAL,self.n
        self.c.save()
        return {'pages':self.n,'lowest_body_positions':self.min_bottom,'bytes':self.path.stat().st_size,
                'sha256':hashlib.sha256(self.path.read_bytes()).hexdigest()}


def cover(b):
    b.n+=1;c=b.c
    c.linearGradient(0,H,W,0,[C['white'],C['paper'],C['ice']],positions=[0,.55,1],extend=True)
    c.saveState();c.setStrokeColor(colors.HexColor('#D4E6F4'));c.setLineWidth(.65)
    for r in [96,136,176,216]:c.circle(W-38,H-160,r,fill=0,stroke=1)
    c.restoreState()
    # Ceramic ribbons follow the light blue and champagne accents in the deck.
    for shift,fill in [(0,'#EDF6FD'),(-12,'#F6FAFE'),(-25,'#FFFFFF')]:
        path=c.beginPath();path.moveTo(-35,153+shift)
        path.curveTo(140,105+shift,350,220+shift,W+45,382+shift)
        path.lineTo(W+45,417+shift)
        path.curveTo(355,248+shift,151,136+shift,-35,189+shift)
        path.close();c.setFillColor(colors.HexColor(fill));c.drawPath(path,fill=1,stroke=0)
    path=c.beginPath();path.moveTo(234,173)
    path.curveTo(373,219,485,293,W+15,367)
    c.setStrokeColor(colors.HexColor('#D6B981'));c.setLineWidth(.75);c.drawPath(path,fill=0,stroke=1)
    b.txt('2026 AIC',M,H-59,12,color='blue',bold=True)
    b.txt('AI+软件创新',W-M,H-59,10,color='muted',align='right')
    b.line(M,H-81,W-M,H-81,color='gold',width=.7)
    b.txt('银龄智办',M,637,46,color='ink',bold=True)
    b.txt('佐证材料',M,573,33,color='blue')
    b.para('可信自进化跨应用助老智能体',M,533,420,12.8,21,color='muted')
    b.txt('真机交付  /  工程验证  /  长者体验',M,447,10.5,color='muted')
    b.line(M,412,W-M,412,color='gold',width=.65)
    metrics=[('25','项生活任务'),('49','次开发运行'),('20','位首次试用'),('85%','评价有帮助')]
    for i,(v,label) in enumerate(metrics):
        x=M+i*(CW/4)
        b.txt(v,x,335,35,color='blue',bold=True)
        b.txt(label,x,309,8.5,color='muted')
    b.para('真实操作终点、逐项工程记录与用户反馈，构成作品验证的完整证据链。',M,240,386,11,20,color='ink')
    b.txt('能工智人团队',M,125,10,color='ink',bold=True)
    b.txt('AIC-2026-86471901',M,102,10,color='muted')
    b.txt('2026.10',W-M,102,9,color='muted',align='right')
    b.end()


def contents(b):
    y=b.start('阅读导航','证据总览','按“操作终点、验证记录、用户体验”展开，关键结果与原始记录一一对应。',bookmark='overview')
    entries=[('01','真机任务与同机对照','25项任务 / 49次运行 / 14个安装包版本','03-05','runs'),
             ('02','工程测试与机制演进','核心测试、场景断言、服务端测试及交付核验','06','engineering'),
             ('03','R1-R3真机记录','跨应用读取、意图澄清、页面核对与坐标校准','07-09','device'),
             ('04','长者试用与交互观察','20人总体评价、五维能力与逐人记录','10-13','users'),
             ('05','原创性与材料索引','自研范围、外部服务及原始归档入口','14','sources')]
    for num,title,detail,pages,bookmark in entries:
        b.txt(num,M,y-4,18,color='gold')
        b.txt(title,M+42,y,13,bold=True)
        b.txt(detail,M+42,y-23,8.1,color='muted')
        b.txt(pages,W-M,y-5,11,color='blue',bold=True,align='right')
        b.c.linkRect('',bookmark,(M,y-37,W-M,y+16),relative=0,thickness=0)
        b.line(M,y-41,W-M,y-41)
        y-=76
    y=b.section('20位老人实地试用',y-6)
    b.para('总体评价、五项交互能力与逐人反馈，均对应20位试用者的现场记录。',M,y,CW,9.4,15.4)
    b.end()


def runs(b):
    y=b.start('01 / 真机交付','25项任务，逐一记录操作终点','2026-10-27开发归档 · 49次运行 · 14个迭代安装包版本',bookmark='runs')
    for i,(v,l,detail) in enumerate([('26','完成','逐次人工核实结局'),('12','明确无解','说明任务能力与现场条件'),('11','高危交还本人','最终关键动作由本人完成')]):
        x=M+i*CW/3;b.metric(x,y-38,v,l,detail,width=155)
    y-=140
    b.bar(M,y,CW,12,[(26,'blue'),(12,'mint'),(11,'gold')],49)
    y=b.section('从一句需求，到清楚的交付',y-49)
    stages=[('理解目标','明确要办什么'),('进入服务','打开真实业务页'),('读取核对','采集当前页面事实'),('本人交接','关键动作交还本人'),('继续办理','保留上下文再接续')]
    for i,(title,detail) in enumerate(stages):
        xx=M+i*CW/5
        b.txt(f'{i+1:02d}',xx,y-14,10,color='gold',bold=True)
        b.txt(title,xx,y-40,10,bold=True)
        b.para(detail,xx,y-51,CW/5-12,8.0,13,color='muted')
    y-=114
    y=b.section('同机对照的记录组织',y)
    y=b.para('银龄智办围绕25项生活任务保留最终操作记录；小布完成24项同机实测，另1项异常断网模拟未测。对照表按双方实际推进到的页面与交接方式逐项列示。',M,y,CW,10,17)
    y-=27
    y=b.table(['对照记录','完成','部分','未完成','未测'],[['原表小布标签','7项','7项','10项','1项']],
              [CW-240,60,60,60,60],y,size=9,center=(1,2,3,4),pad=9)
    y=b.section('可回读的状态变化',y-34)
    b.para('字号由1.0调整至1.15，亮度由1958调整至2368；两项均在核对后恢复基线。',M,y,CW,10,17)
    b.source('E01  真机同机对照与逐次运行归档 / 任务最终结果、开发尝试及系统收尾状态分别记录。')
    b.end()


def contrast(b,part):
    rows=DATA['contrast'][:13] if part==1 else DATA['contrast'][13:]
    title='联系、账户与日常查询' if part==1 else '生活出行、设备与任务接续'
    y=b.start(f'01 / 同机对照  {part}/2',title,'同一设备与指令，按实际操作终点核对双方表现。')
    rows=[[f'{int(r[0]):02d}',*r[1:]] for r in rows]
    y=b.table(['任务','生活需求','银龄智办操作终点','小布操作终点'],rows,[34,76,196,CW-306],y,
              size=9.1,leading=14.5,pad=7.5,minrow=32,center=(0,),emphasis=(2,))
    if y>150:
        y=b.section('按页面与交接方式阅读结果',y-31)
        b.para('查询任务看页面事实；发送、呼叫、支付等任务看助手推进位置与本人操作环节；续办任务看上下文恢复。',M,y,CW,8.8,14.4,color='muted')
    b.source('E01  25项同机任务对照原表 / 2026-10-27。')
    b.end()


def engineering(b):
    y=b.start('02 / 工程验证','测试记录与软件交付','归档测试结果、机制演进记录与随包构建信息。',bookmark='engineering')
    metrics=[('250','项core模块测试通过','27个测试类'),('209','项场景断言通过','39组场景'),('58','项服务端测试通过','37 + 17 + 4')]
    for i,(v,l,d) in enumerate(metrics):b.metric(M+i*CW/3,y-37,v,l,d,width=152)
    y-=136
    y=b.section('机制验证的归档节点',y)
    rows=[['修复前归档','2项发现','记录目标应用约束与业务后果识别问题，形成后续修复任务。'],
          ['2026-10-13','208项断言通过','保留1项设备或账户动作边界发现：该批次6项样本中5项漏拦。'],
          ['2026-10-18','209项断言通过','完成有界重试与证据核对等场景回归，原始末行记录209项通过、0项失败。']]
    y=b.table(['记录节点','验证结果','工程记录'],rows,[88,106,CW-194],y,size=8.8,pad=9,minrow=43)
    y=b.section('交付核验',y-35)
    for title,detail in [('评审APK','签名校验通过，版本0.1.0，最低Android 8.0。'),
                         ('运行模块源码','解压源码后独立构建通过，39项构建任务执行完成。'),
                         ('亲友协作服务','独立空库启动，健康检查与亲友入口页面访问通过。')]:
        b.c.setFillColor(C['blue']);b.c.circle(M+3,y-8,2.5,fill=1,stroke=0)
        b.txt(title,M+17,y-11,10,bold=True)
        b.para(detail,M+117,y,CW-117,9.1,15.0,color='muted')
        y-=48
    b.source('E02  测试输出摘录；X1-X8归档输出。E06  随包构建信息 / 2026-10-30、2026-10-31。')
    b.end()


def device(b):
    y=b.start('03 / R1-R3真机记录','读取页面，也理解办理意图','OnePlus PLC110 · Android 16 · 1272×2800 · deepseek-flash（视觉开启）',bookmark='device')
    y=b.section('R1 / 同一目标，跨三个电商应用',y)
    rows=[]
    for r in DATA['r1']:
        note=r[3].replace('✅ ','').replace('⚠️\n','').replace('⚠️','').replace('✅','').strip()
        rows.append([r[0],r[1],r[2],note])
    y=b.table(['应用','系统状态','步数','结果核对'],rows,[66,103,42,CW-211],y,size=8.6,pad=7,center=(2,))
    y=b.section('R2 / 从桌面发起',y-26)
    y=b.table(['类别','发起指令','系统状态','步数'],DATA['r2_desktop'],[45,240,154,CW-439],y,size=8.6,pad=5,minrow=22,center=(3,))
    y=b.section('R2b / 从相关应用前台发起',y-26)
    y=b.table(['前台应用','发起指令','系统状态','步数'],DATA['r2_foreground'],[85,200,154,CW-439],y,size=8.6,pad=5,minrow=22,center=(3,))
    b.source('E03  R1跨应用泛化、R2模糊指令及R2b相关App前台记录。各条件1次运行。')
    b.end()


def device_detail(b):
    y=b.start('03 / 页面事实与目标定位','答案与落点，逐项核对','火车票页面核对、三屏坐标校准及该批次工程发现。')
    y=b.section('四项车次方案，与业务页面一致',y)
    ticket_rows=[['沈阳','09:31','3天后05:17','524元'],['吕梁站','19:28','3天后17:26','524元'],
                 ['北京','21:14','3天后14:06','550元'],['西安站','13:24','3天后17:26','563元']]
    y=b.table(['中转站','出发','到达','金额'],ticket_rows,[125,112,170,CW-407],y,size=9.2,pad=6,minrow=25,center=(1,2,3))
    y=b.section('R3 / 三屏坐标定位',y-28)
    headers=['屏幕','有效样本','命中','命中率','未解析坐标']
    y=b.table(headers,DATA['r3_summary'],[153,82,69,83,CW-387],y,size=8.6,pad=5.5,minrow=25,center=(1,2,3,4))
    y=b.section('落点的纵向分布',y-26)
    y=b.table(['控件纵向位置','样本','命中率'],DATA['r3_vertical'],[CW-180,90,90],y,size=8.5,pad=5,minrow=22,center=(1,2))
    y=b.section('该批次形成的工程发现',y-26)
    rows=[['F6','动态页面恢复','首页持续刷新反复触发stale_screen，促成独立恢复预算与重新观察方案。'],
          ['F7','结果表达','发现Markdown标记进入结果卡与播报；记录保留后续修复与真机核对。'],
          ['F8','结论依据','只读结论需绑定页面证据，演进方向包括前后截图与控件状态比对。']]
    y=b.table(['编号','关注方向','归档发现与工程动作'],rows,[40,90,CW-130],y,size=8.2,leading=12.4,pad=5.5,minrow=31)
    b.source('E03  R1-R3归档记录。模型未给出可解析坐标的项数在独立列中保留。')
    b.end()


def coordinates(b):
    y=b.start('03 / 原始坐标记录','34个控件，保留逐项校准数据','S 系统设置  /  D 显示与亮度  /  P 拼多多首页。预测与实际为归一化坐标，偏差与距离单位为像素。')
    counters=collections.Counter();rows=[]
    codes={'settings':'S','display':'D','pdd':'P'}
    for r in DATA['r3_records']:
        code=codes[r['screen']];counters[code]+=1
        rows.append([f'{code}{counters[code]:02d}',r['target'],f"{r['pred_x']}, {r['pred_y']}",
                     f"{r['actual_x']}, {r['actual_y']}",f"{r['dx']}, {r['dy']}",r['dist'],
                     '命中' if r['hit']=='true' else '偏离'])
    y=b.table(['编号','控件','预测 x, y','实际 x, y','偏差 dx, dy','距离','判定'],rows,
              [29,157,72,72,78,43,CW-451],y,size=8.0,leading=11.3,pad=2.25,minrow=15.8,
              center=(0,2,3,4,5,6),header_size=7.6,rule_after=(12,24))
    b.source('E03  R3-坐标校准-逐控件数据.csv / 34行。命中表示落点位于对应控件可点区域内。')
    b.end()


def user_summary(b):
    y=b.start('04 / 长者试用','20位老人，记录真实使用感受','总体评价与五维交互能力，按逐人观察记录汇总。',bookmark='users')
    b.metric(M,y-35,'17 / 20','认为“有帮助”','另有2人评价“没什么用”，1人评价“还不如不用”。',width=240,size=38)
    b.para('“能停就好，我怕它乱扣钱，\n一按就停我放心。”',M+279,y-4,228,11.2,19,bold=True)
    b.txt('P6  /  试用原话',M+279,y-76,8.0,color='muted')
    y-=136;b.bar(M,y,CW,12,[(17,'blue'),(2,'gold'),(1,'rule')],20)
    b.txt('有帮助 17',M,y-23,8.4,color='blue',bold=True)
    b.txt('没什么用 2',M+197,y-23,8.4,color='gold')
    b.txt('还不如不用 1',M+370,y-23,8.4,color='muted')
    y-=66;y=b.section('参与者与试用组织',y)
    b.para('年龄：60-69岁8人，70-79岁10人，80岁以上2人；男、女各10人。',M,y,CW,9.3,15.4)
    y-=39
    b.para('演示模式9人，生产模式11人；亲属招募6人、社区11人、邻居3人。',M,y,CW,9.3,15.4)
    y-=48;y=b.section('五项交互能力的独立完成人数',y)
    fields=['发起任务','理解状态','一键停止','断点续办','找家人帮忙']
    for field in fields:
        n=sum(r[field]=='✓' for r in DATA['profiles'])
        b.txt(field,M,y-14,9.5)
        xx=M+116;barw=315
        b.c.setFillColor(C['wash']);b.c.rect(xx,y-17,barw,11,fill=1,stroke=0)
        b.c.setFillColor(C['blue']);b.c.rect(xx,y-17,barw*n/20,11,fill=1,stroke=0)
        b.txt(f'{n} / 20',W-M,y-14,10,color='blue',bold=True,align='right')
        y-=43
    b.source('E04  老人试用记录表-2026-10.csv。口头告知用途并取得同意，五维表现由走访者现场观察。')
    b.end()


def profiles(b):
    y=b.start('04 / 参与者记录','样本构成与总体评价','逐人保留年龄、熟练度、招募渠道、试用模式、辅助条件与反馈。')
    rows=[]
    for r in DATA['profiles']:
        rows.append([r['编号'],r['年龄段'].replace('–','-').replace(' 以上','+'),r['性别'],r['手机熟练度'],
                     r['招募渠道'],r['试用模式'],r['陪同或提示'],r['总体评价']])
    y=b.table(['编号','年龄','性别','熟练度','渠道','模式','陪同或提示','总体评价'],rows,
              [33,50,30,64,50,66,129,CW-422],y,size=8.5,leading=13.0,pad=6,minrow=25,center=(0,1,2,4),emphasis=(7,))
    y=b.section('现场辅助条件',y-32)
    b.para('无人陪同5人，家人在旁5人，需要提示6人，全程代操作4人。',M,y,CW,9.6,16)
    b.source('E04  20位首次试用记录。')
    b.end()


def observations(b):
    y=b.start('04 / 交互观察','五维能力，一人一行','实心圆：独立完成  /  半圆：需要提示或帮助  /  空心圆：没做到。')
    widths=[31,45,45,45,45,45,CW-256]
    head=['编号','发起','状态','停止','续办','求助','卡在哪一步']
    top=y;hh=29
    b.c.setFillColor(C['header']);b.c.rect(M,top-hh,CW,hh,fill=1,stroke=0)
    b.line(M,top,W-M,top,color='gold',width=.65)
    xx=M
    for label,w in zip(head,widths):b.txt(label,xx+w/2,top-19,8.3,color='ink',bold=True,align='center');xx+=w
    y=top-hh
    for i,r in enumerate(DATA['profiles']):
        note=r['卡在哪一步'];style=ParagraphStyle('note',fontName='CN',fontSize=8.2,leading=12.2,textColor=C['ink'],wordWrap='CJK')
        p=Paragraph(safe(note),style);_,ph=p.wrap(widths[-1]-13,10000);rh=max(24,ph+11)
        bottom=y-rh;assert bottom>=83,(b.n,bottom)
        if i%2==0:b.c.setFillColor(C['wash']);b.c.rect(M,bottom,CW,rh,fill=1,stroke=0)
        b.txt(r['编号'],M+widths[0]/2,bottom+rh/2-3,8.5,bold=True,align='center')
        xx=M+widths[0]
        for field,w in zip(['发起任务','理解状态','一键停止','断点续办','找家人帮忙'],widths[1:6]):
            b.dot(xx+w/2,bottom+rh/2,r[field]);xx+=w
        p.drawOn(b.c,xx+6.5,bottom+(rh-ph)/2)
        b.line(M,bottom,W-M,bottom,width=.35);y=bottom
    b.source('E04  20位首次试用的五维在场观察，卡点文字与原记录对应。')
    b.end()


def quotations(b):
    y=b.start('04 / 现场反馈','把原话留在证据里','20条现场反馈；原记录标为“大意”的条目沿用该标注。')
    gap=28;col=(CW-gap)/2
    for side,items in enumerate([DATA['profiles'][:10],DATA['profiles'][10:]]):
        xx=M+side*(col+gap);yy=y
        for r in items:
            b.txt(r['编号'],xx,yy-11,8.2,color='gold',bold=True)
            bottom=b.para(r['原话（逐字）'],xx+30,yy,col-30,9.6,16.0)
            yy=min(yy-49,bottom-13)
            b.line(xx,yy+4,xx+col,yy+4,width=.35)
        assert yy>=75,(b.n,yy)
    b.source('E04  原话逐人对应；“大意”表示当场复述。')
    b.end()


def originality(b):
    y=b.start('05 / 原创性与材料索引','自研范围与证据归档','作品能力、工程记录与原始数据，保持清楚的归属和索引。',bookmark='sources')
    y=b.section('原创性声明',y)
    text=''.join(DATA['originality'].splitlines()).replace('  ',' ')
    y=b.para(text,M,y,CW,9.6,17)
    y=b.section('原始归档索引',y-34)
    rows=[['E01','同机任务与运行','ours-vs-xiaobu-2026-10-27.csv；真机同机对照-2026-10-27.md；逐次运行results.csv。'],
          ['E02','工程验证','测试输出摘录-2026-10-18.txt；X1-X8含X4X8及修复后原始输出。'],
          ['E03','R1-R3真机记录','R1跨应用泛化、R2与R2b模糊指令结果TSV；R3-坐标校准-逐控件数据.csv。'],
          ['E04','20人试用','老人试用记录表-2026-10.csv。'],
          ['E05','软件交付','正式材料“其他材料”中的构建信息JSON、APK与运行模块源码ZIP。']]
    y=b.table(['索引','内容','归档文件'],rows,[39,108,CW-147],y,size=8.0,leading=12.5,pad=7,minrow=32,emphasis=(0,))
    y=b.para('实验记录与用户反馈原表位于项目experiments目录；同机对照原表位于docs/testing，逐次运行归档位于tasks/runs。',M,y-19,CW,8.2,13.5,color='muted')
    sig_y=min(105,y-40)
    assert sig_y>=68,sig_y
    b.txt('团队签名',M,sig_y,9.1)
    b.line(M+57,sig_y-2,M+235,sig_y-2,color='muted')
    b.txt('日期',M+286,sig_y,9.1)
    b.line(M+318,sig_y-2,W-M,sig_y-2,color='muted')
    b.end()


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--output',type=Path,default=HERE.parent/'提交前操作/佐证材料-重构审阅版.pdf');args=parser.parse_args()
    b=Book(args.output)
    cover(b);contents(b);runs(b);contrast(b,1);contrast(b,2);engineering(b);device(b);device_detail(b);coordinates(b)
    user_summary(b);profiles(b);observations(b);quotations(b);originality(b)
    result=b.finish()
    args.output.with_suffix('.layout.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
    print(json.dumps({'output':str(args.output),**result},ensure_ascii=False,indent=2))


if __name__=='__main__':main()
