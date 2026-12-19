# -*- coding: utf-8 -*-
"""小安 V2 · 数字拐杖 — 3:48 产品功能演示片 (1920x1080 / 30fps)
纯代码矢量演播室：无旁白，字幕带货，配乐另混。"""
import os,sys,math,json,subprocess,random,functools,glob
os.chdir(os.path.dirname(os.path.abspath(__file__)))
from PIL import Image,ImageDraw,ImageFont,ImageFilter
import numpy as np
W,H,FPS=1920,1080,30
TOTAL=228
# ---- palette ----
INK=(20,38,33); INK2=(35,58,51)
CREAM=(246,242,233); PAPER=(236,232,220)
FOREST=(10,31,27); FOREST2=(15,45,38)
MINT=(170,226,196); MINT2=(198,236,214); JADE=(22,110,86)
GOLD=(232,184,104); GOLD2=(247,213,156)
RED=(208,90,72); RED2=(158,57,48); REDD=(35,15,16)
MUTED=(120,145,134); WHITE=(250,250,245)
# ---- fonts ----
@functools.lru_cache(maxsize=None)
def F(size,style='r'):
    f={'r':'msyh.ttc','b':'msyhbd.ttc','l':'msyhl.ttc','g':'georgia.ttf','m':'consola.ttf'}[style]
    return ImageFont.truetype('C:/Windows/Fonts/'+f,size)
def T(d,xy,s,size,fill,style='r',anchor='la',spacing=8,stroke=0,stroke_fill=None):
    d.multiline_text(xy,s,font=F(size,style),fill=fill,anchor=anchor,spacing=spacing,stroke_width=stroke,stroke_fill=stroke_fill)
def tw(d,s,size,style='r'):
    return d.textlength(s,font=F(size,style))
def clamp(x,a=0,b=1): return max(a,min(b,x))
def ease(x): x=clamp(x); return 1-(1-x)**4
def easeio(x):
    x=clamp(x); return x*x*(3-2*x)
def appear(t,start,dur=.7): return ease((t-start)/dur)
def fades(t,start,end,fi=.5,fo=.5):
    return clamp(min((t-start)/fi,(end-t)/fo))
def mix(a,b,k): return tuple(int(x+(y-x)*k) for x,y in zip(a,b))
def alpha(col,a): return tuple(col[:3])+(int(255*a),)
# ---- cached backgrounds & noise ----
@functools.lru_cache(maxsize=16)
def gradient(kind):
    if kind=='dark': a,b,c=(8,27,24),(13,42,36),(21,79,64)
    elif kind=='light': a,b,c=(247,244,235),(239,239,225),(215,231,215)
    elif kind=='mint': a,b,c=(226,239,224),(196,225,203),(126,196,163)
    elif kind=='forest': a,b,c=(9,35,30),(15,53,44),(33,89,71)
    elif kind=='red': a,b,c=(30,13,14),(64,22,21),(111,36,29)
    elif kind=='redlight': a,b,c=(250,241,230),(243,228,213),(236,204,186)
    else: a,b,c=(10,26,23),(16,38,33),(18,55,47)
    y,x=np.mgrid[0:1:540j,0:1:960j]
    im=np.array(a)+(np.subtract(b,a))*(0.2+x[:,:,None]*0.75)
    im=im+np.subtract(c,b)*np.exp(-6*((x-0.78)**2+(y-0.30)**2))[:,:,None]
    im=im+np.subtract(b,a)*0.25*np.exp(-4*((x-0.08)**2+(y-0.9)**2))[:,:,None]
    rng=np.random.default_rng(7)
    im=im+rng.normal(0,1.1,(540,960,1))
    img=Image.fromarray(np.clip(im,0,255).astype('uint8')).resize((W,H),Image.Resampling.BILINEAR)
    return img.convert('RGB')
@functools.lru_cache(maxsize=32)
def soft_shadow(w,h,r,blur,a=95):
    pad=blur*2
    im=Image.new('L',(w+pad*2,h+pad*2),0)
    ImageDraw.Draw(im).rounded_rectangle((pad,pad,w+pad,h+pad),r,fill=a)
    im=im.filter(ImageFilter.GaussianBlur(blur))
    sh=Image.new('RGBA',im.size,(0,0,0))
    sh.putalpha(im)
    return sh
@functools.lru_cache(maxsize=32)
def glow_disc(r,color):
    n=320
    y,x=np.mgrid[-1:1:n*1j,-1:1:n*1j]
    d=np.maximum(0,1-np.hypot(x,y))
    g=(d**2.4*255).astype('uint8')
    im=Image.new('RGBA',(n,n),color); im.putalpha(Image.fromarray(g))
    return im.resize((r*2,r*2),Image.Resampling.BICUBIC)
def put(im,p,x,y,a=1):
    if a<=0:return
    if a<1:
        p=p.copy(); p.putalpha(p.getchannel('A').point(lambda v:int(v*a)))
    im.paste(p,(round(x),round(y)),p)
def glow(im,x,y,r,color,a=1):
    put(im,glow_disc(int(r),color),x-r,y-r,a)
# ---- primitives ----
def card(im,box,r=24,fill=(255,255,255),outline=None,width=1,shadow=True,sh_alpha=95,sh_blur=18):
    x0,y0,x1,y1=map(int,box)
    if shadow:
        sh=soft_shadow(x1-x0,y1-y0,r,sh_blur,sh_alpha)
        im.paste(sh,(x0-sh_blur,y0-sh_blur+12),sh)
    d=ImageDraw.Draw(im,'RGBA')
    d.rounded_rectangle(box,r,fill=fill+(255,) if len(fill)==3 else fill,outline=outline,width=width)
    return d
def line_shape(d,pts,fill,width=2): d.line(pts,fill=fill,width=width,joint='curve')
def pill(im,x,y,label,size=26,fill=(255,255,255,25),outline=None,color=WHITE,bold=False,padx=22,pady=11,anchor='l',shadow=False,align='center'):
    d=ImageDraw.Draw(im,'RGBA'); f=F(size,'b' if bold else 'r'); w=int(d.textlength(label,font=f))+padx*2; h=size+2*pady+4
    if anchor=='m': x-=w//2
    if shadow: card(im,(x,y,x+w,y+h),h//2,fill,outline,1,True,50,10)
    else: d.rounded_rectangle((x,y,x+w,y+h),h//2,fill=fill if len(fill)==4 else fill+(255,),outline=outline,width=1)
    T(d,(x+w//2,y+h//2),label,size,color,'b' if bold else 'r',anchor='mm')
    return w,h
def mono_tag(d,xy,s,color,bg=None,size=20):
    if bg: 
        w=int(d.textlength(s,font=F(size,'m')))+20
        d.rounded_rectangle((xy[0],xy[1],xy[0]+w,xy[1]+size+14),8,fill=bg)
    T(d,(xy[0]+ (10 if bg else 0),xy[1]+(7 if bg else 0)),s,size,color,'m')
def check(d,x,y,r,color,bg):
    d.ellipse((x-r,y-r,x+r,y+r),fill=bg)
    d.line((x-r*.45,y,x-r*.1,y+r*.36,x+r*.5,y-r*.38),fill=color,width=max(3,r//5),joint='curve')
def phone(im,cx,cy,w,h,theme='dark',t=0.0,glow_col=None,label=None):
    x0=int(cx-w/2); y0=int(cy-h/2); r=int(w*0.095)
    # shadow + rim
    card(im,(x0,y0,x0+w,y0+h),r,(12,25,23) if theme=='dark' else (247,247,239),outline=(88,130,112) if theme=='dark' else (180,198,184),width=2,shadow=True,sh_alpha=140,sh_blur=26)
    d=ImageDraw.Draw(im,'RGBA')
    # screen
    inset=int(w*0.045)
    sx0,sy0,sx1,sy1=x0+inset,y0+inset,x0+w-inset,y0+h-inset
    d.rounded_rectangle((sx0,sy0,sx1,sy1),r-8,fill=(9,26,24) if theme=='dark' else (246,245,235))
    # notch
    d.rounded_rectangle((cx-w*0.13,sy0+12,cx+w*0.13,sy0+30),10,fill=(4,14,13) if theme=='dark' else (210,216,204))
    # status time
    T(d,(sx0+22,sy0+18),'09:41',18,(190,215,202) if theme=='dark' else (90,110,98),'g')
    if theme=='dark': d.ellipse((sx1-52,sy0+22,sx1-34,sy0+40),fill=(92,155,122))
    return d,(sx0,sy0,sx1,sy1),(x0,y0,x0+w,y0+h)
# ---- header, captions ----
def header(im,idx,kind='dark',t=0.0):
    d=ImageDraw.Draw(im,'RGBA'); light=kind in ('light','mint','redlight'); c=INK if light else WHITE; sub=INK2 if light else (174,204,188)
    col=JADE if light else MINT
    d.ellipse((88,58,112,82),fill=col)
    T(d,(126,56),'小安',30,c,'b')
    T(d,(204,63),'XIAOAN  /  V2',19,sub,'m')
    # right meta
    T(d,(W-92,61),'数字拐杖  ·  产品功能演示',22,sub,'r',anchor='ra')
    T(d,(92,930),idx,17,sub,'m')
def footer(im,t,kind='dark',caption=None,dark=None):
    # bottom caption band
    d=ImageDraw.Draw(im,'RGBA')
    if caption:
        # soft gradient band
        band=Image.new('RGBA',(W,140),(0,0,0,0)); bd=ImageDraw.Draw(band)
        for y in range(140):
            a=int(225*(y/140)**1.15); bd.line((0,y,W,y),fill=(5,19,17,a))
        im.alpha_composite(band,(0,H-140)) if im.mode=='RGBA' else im.paste(band,(0,H-140),band)
        d=ImageDraw.Draw(im,'RGBA')
        size=36; f=F(size,'r'); twd=d.textlength(caption,font=f)
        bw=max(520,twd+88); bx=(W-bw)//2; by=H-76
        bx=max(20,bx)
        d.rounded_rectangle((bx,by,bx+bw,by+70),35,fill=(9,28,24,218),outline=(156,202,180,75),width=1)
        d.rounded_rectangle((bx+26,by+30,bx+38,by+42),6,fill=GOLD)
        T(d,(W//2+14,by+35),caption,size,(250,246,233),'r',anchor='mm')
    # progress
    d.rectangle((0,H-5,W,H),fill=(10,24,21) if kind in ('dark','forest','red','deep') else (212,218,207))
    d.rectangle((0,H-5,int(W*t/TOTAL),H),fill=(159,221,190) if kind in ('dark','forest','red','deep') else JADE)
# ---- scene 0 : title ----
def s0(t,total):
    im=gradient('dark').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    glow(im,1480,470,520,(40,137,105),.38); glow(im,960,540,780,(23,94,73),.20)
    # rings
    cx,cy=1480,470
    for i in range(4):
        rr=175+85*i+8*math.sin(t*.8+i)
        d.ellipse((cx-rr,cy-rr,cx+rr,cy+rr),outline=(130,206,170,70-i*12),width=2)
    # sound bars circle
    for i in range(72):
        a=2*math.pi*i/72; amp=(math.sin(t*2.1+i*.55)**2)*28+7
        r0=190; r1=r0+amp*(1+0.5*math.sin(t+i))
        d.line((cx+r0*math.cos(a),cy+r0*math.sin(a),cx+r1*math.cos(a),cy+r1*math.sin(a)),fill=(180,233,200,190),width=3)
    d.ellipse((cx-108,cy-108,cx+108,cy+108),fill=(14,57,47),outline=(179,231,199),width=3)
    T(d,(cx,cy-12),'安',92,(237,247,235),'l',anchor='mm')
    # floating labels
    labs=[('静默感知',1550,300),('意图提取',1660,565),('自动代办',1430,690),('边界守护',1250,405)]
    for i,(s,x,y) in enumerate(labs):
        k=appear(t,1.4+i*.35,1.2); yy=y+6*math.sin(t*1.1+i)
        pill(im,x,yy,s,22,(15,49,40,235),(154,211,179,80),MINT,padx=18,anchor='m')
    # text block
    d=ImageDraw.Draw(im,'RGBA')
    k=appear(t,.4,.9); T(d,(122,250-24*(1-k)),'小安 V2   /   数字拐杖',34,MINT,'b',)
    d.rectangle((124,318,124+int(110*appear(t,.6,.9)),318),fill=GOLD)
    for j,(s,sz) in enumerate([('静默陪伴，',138),('主意由你拿。',138)]):
        k=appear(t,.8+j*.32,1.0); T(d,(114,365+j*168+35*(1-k)),s,sz,WHITE,'b')
    k=appear(t,2.2,.9); T(d,(125,730),'不是让老人再学一遍手机。',42,(197,220,207))
    T(d,(125,798),'是让手机，终于学会听懂他。',42,(197,220,207))
    pill(im,125,886,'产品功能演示   /   03:48',24,(20,55,46,220),(137,190,159,80),GOLD2,padx=22)
    # thin line signature
    line_shape(d,[(125,338),(180+int(260*appear(t,1.2,1.6)),338)],GOLD,3)
    # footer no caption? use index caption from global; captions drawn after
    header(im,'00',t=t); return im
# ---- scene 1 : silent sensing ----
def s1(t,total):
    im=gradient('dark').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    # left text
    T(d,(120,208),'01   /   静默感知',30,MINT,'b')
    for j,(s,sz) in enumerate([('不说给手机，',104),('也能被听懂。',104)]):
        k=appear(t,.2+j*.5,.9); T(d,(112,280+j*126-18*(1-k)),s,sz,WHITE,'b')
    T(d,(122,566),'没有唤醒词，也没有打断。',40,(206,224,210))
    T(d,(122,624),'老人照常和家人、朋友交谈。',40,(206,224,210))
    chips=['无唤醒词','不触屏','不打断','只取必要信息']
    for i,s in enumerate(chips):
        k=appear(t,2.2+i*.55,.7); x=124+i*238
        pill(im,x,716+10*(1-k),s,26,(24,61,51,235),(167,224,192,90),MINT2,padx=20,shadow=False)
    # bottom-left waveform
    wx,wy=124,848
    for i in range(62):
        hh=(10+65*(0.5+0.5*math.sin(i*.35+t*2.3))*(0.5+0.5*math.sin(i*.11-t*1.1)))*min(1,(i+1)/8)
        d.rounded_rectangle((wx+i*10,wy-hh,wx+i*10+4,wy+hh),2,fill=(159,222,188,210))
    # right: acoustic field and phone
    cx,cy=1510,520
    for i in range(3):
        rr=100+55*i+6*math.sin(t*1.2+i); d.ellipse((cx-360-rr,cy-rr*1.15,cx-360+rr,cy+rr*1.15),outline=(121,194,158,45),width=2)
    # phone
    ph,scr,box=phone(im,1575,530,390,790,'dark')
    k=appear(t,.5,1.0); cx2=(scr[0]+scr[2])/2
    # breathing green dot + text only (no interaction)
    rr=54+7*math.sin(t*2.2); ph.ellipse((cx2-rr,330-rr,cx2+rr,330+rr),fill=(24,81,62,255),outline=(139,223,180,200),width=3)
    ph.ellipse((cx2-12,318,cx2+12,342),fill=MINT2)
    T(ph,(cx2,430),'安静守护中',34,WHITE,'b',anchor='mm')
    T(ph,(cx2,480),'小安在听',26,MINT,anchor='mm')
    # no sample/debug UI; just wave inside phone
    for i in range(35):
        hh=8+42*(0.5+0.5*math.sin(t*2.6+i*.48))**2
        ph.rounded_rectangle((cx2-140+i*8,555-hh,cx2-136+i*8,555+hh),2,fill=(151,213,180,180))
    ph.rounded_rectangle((scr[0]+28,630,scr[2]-28,642),6,fill=(22,53,46))
    T(ph,(cx2,676),'只在本机保存文字',24,(167,191,178),'r',anchor='mm')
    # captions outside phone
    pill(im,1188,180,'自然交谈  /  示意',24,(16,50,41,220),(148,206,172,80),MINT,padx=20)
    # floating quote card left of phone
    yq=700+5*math.sin(t*1.1)
    card(im,(1110,yq,1410,yq+118),24,(16,50,41,242),(120,174,143,90),1,True,100,16)
    T(d:=ImageDraw.Draw(im,'RGBA'),(1134,yq+22),'“厨房的灯又坏了。”',26,WHITE,'l')
    T(d,(1134,yq+62),'自然对话 · 非手机指令',21,(158,194,173),'r')
    # small connector dots
    d=ImageDraw.Draw(im,'RGBA'); d.line((1410,yq+59,1460,yq+59),fill=(150,210,178,120),width=2)
    header(im,'01',t=t); return im
# ---- scene 2 : extraction ----
def s2(t,total):
    im=gradient('light').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,205),'02   /   意图提取',30,JADE,'b')
    T(d,(114,264),'一句话，',92,INK,'b'); T(d,(114,368),'拆成可办理的事。',92,INK,'b')
    # quote card
    k=appear(t,.3,.8); qy=520
    card(im,(118,qy,900,qy+215),28,(255,253,247), (214,208,192),1,True,70,18)
    d=ImageDraw.Draw(im,'RGBA')
    T(d,(150,qy+26),'“',86,(213,180,112),'g')
    T(d,(196,qy+68),'厨房的灯又坏了，',44,INK,'b')
    T(d,(196,qy+132),'周末得找人修一下。',44,INK,'b')
    line_shape(d,[(194,qy+120),(194+int(560*appear(t,.7,1.1)),qy+120)],(226,195,143),3)
    T(d,(124,qy+250),'原始对话  ·  仅留在这台手机',28,(92,116,104),'r')
    # pipeline arrow
    # right fields
    fields=[('意图','维修请求','intent'),('对象','厨房灯','object'),('时间','周末','time'),('优先级','普通','priority'),('状态','待处理','state')]
    x=1030; y0=340
    for i,(k1,k2,code) in enumerate(fields):
        kk=appear(t,1.6+i*.45,.7); yy=y0+i*104
        xx=x+40*(1-kk)
        card(im,(xx,yy,1420,yy+82),20,(255,253,247),(214,207,190),1,True,55,12)
        dd=ImageDraw.Draw(im,'RGBA')
        dd.ellipse((xx+24,yy+30,xx+48,yy+54),fill=(23,104,82))
        T(dd,(xx+70,yy+18),k1,23,(94,116,104),'r')
        T(dd,(xx+236,yy+16),k2,30,INK,'b')
        T(dd,(1420-24,yy+22),code,20,(145,158,148),'m',anchor='ra')
        # connector line from quote right edge
        d.line(((902,620),(xx-14,yy+41)),fill=(110,155,135,120),width=1)
    # right headline tag
    d=ImageDraw.Draw(im,'RGBA')
    pill(im,1030,250,'从自然语言到结构化字段',24,(237,236,224), (203,205,188),INK2,padx=18)
    # bottom info chips
    y=820
    card(im,(118,y,900,y+94),22,(25,51,43),None,1,False)
    d=ImageDraw.Draw(im,'RGBA')
    d.ellipse((144,y+30,168,y+54),fill=(155,219,184))
    T(d,(184,y+27),'临时音频处理完即删',29,(233,243,235),'r')
    # big number decor
    T(d,(1500,800),'01',180,(225,235,219),'g',anchor='ra')
    T(d,(1750,860),'STEP',22,(155,172,156),'m',anchor='ra')
    header(im,'02','light',t); return im
# ---- scene 3 : automatic actions / digital crutch ----
def s3(t,total):
    im=gradient('mint').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,202),'03   /   数字拐杖',30,(17,94,73),'b')
    T(d,(114,260),'帮他走完',96,INK,'b'); T(d,(114,368),'繁琐的几步。',96,INK,'b')
    T(d,(122,530),'不是替他做决定。',42,(39,70,59),'r')
    T(d,(122,592),'找到入口、整理信息、填好表单——',36,(39,70,59))
    T(d,(122,644),'这些动作在后台自动完成。',36,(39,70,59))
    # timeline on left
    steps=['找到入口','整理信息','匹配时间','填写表单']
    for i,s in enumerate(steps):
        k=appear(t,2.0+i*1.55,.6); yy=724+i*51
        check(d,146,yy+13,15,(17,94,73),(212,235,215))
        T(d,(176,yy-4),s,27,(29,62,50),'r')
        line_shape(d,[(184,yy+28),(184+int(180*clamp(k)),yy+28)],(31,107,81),2)
    # right phone and callouts
    ph,scr,box=phone(im,1360,505,440,840,'light')
    d=ImageDraw.Draw(im,'RGBA')
    T(ph,(1360+0,262),'待办 · 厨房灯',25,(72,98,84),'b',anchor='mm')
    T(ph,(1360,318),'已整理需求',34,INK,'b',anchor='mm')
    T(ph,(1360,370),'周末可上门',34,INK,'b',anchor='mm')
    # steps inside phone
    st=['搜索维修入口','整理需求','匹配周末时间','填写预约信息']
    for i,s in enumerate(st):
        k=appear(t,3.0+i*1.45,.7); yy=458+i*72
        ph.rounded_rectangle((1260,yy-15,1460,yy+45),14,fill=(231,238,224) if k<1 else (215,237,217))
        check(ph,1282,yy+14,12,(25,107,83),(201,232,203))
        T(ph,(1308,yy+3),s,22,(37,67,57),'r')
    # progress bar
    prog=clamp(.12+t*.028,0,.82); ph.rounded_rectangle((1258,756,1462,764),4,fill=(207,220,205)); ph.rounded_rectangle((1258,756,1258+int(204*prog),764),4,fill=(27,120,91))
    T(ph,(1360,790),'最后一步，留给本人',23,(88,112,97),'r',anchor='mm')
    ph.rounded_rectangle((1258,822,1462,876),26,outline=(30,110,85),width=2)
    T(ph,(1360,849),'确认预约  →',24,(25,107,83),'b',anchor='mm')
    # callouts
    card(im,(928,300,1112,374),22,(250,250,241,242),(185,204,185),1,True,55,14)
    dd=ImageDraw.Draw(im,'RGBA'); T(dd,(1020,337),'后台自动完成',23,(25,107,83),'b',anchor='mm')
    d.line((1112,340,1240,372),fill=(35,108,82),width=2)
    card(im,(1500,468,1770,558),24,(16,48,40,244),None,1,True,80,16)
    dd=ImageDraw.Draw(im,'RGBA'); T(dd,(1635,491),'不自动提交',23,MINT,'b',anchor='mm'); T(dd,(1635,529),'等待老人确认',21,(199,220,203),'r',anchor='mm')
    d.line((1500,513,1458,850),fill=(91,130,108,150),width=2)
    # bottom band label
    pill(im,122,884,'交互示意  /  老人始终不接触手机界面',24,(255,255,244,210),(170,194,171),INK2,padx=18)
    header(im,'03','mint',t); return im
# ---- scene 4 : two channels ----
def s4(t,total):
    im=gradient('dark').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,205),'04   /   信息边界',30,MINT,'b')
    T(d,(114,264),'两条通道，',96,WHITE,'b'); T(d,(114,370),'一条边界。',96,WHITE,'b')
    T(d,(122,550),'老人手机与子女端之间，',38,(200,219,205))
    T(d,(122,606),'不是复制对话，而是传递必要摘要。',38,(200,219,205))
    # left private vault
    card(im,(108,690,800,928),28,(14,43,36,246),(73,126,102,180),1,True,110,22)
    dd=ImageDraw.Draw(im,'RGBA')
    pill(im,140,716,'本机私有',21,(30,82,62,240),(132,203,165,90),MINT,padx=16)
    lp=[('通话原文',150,790),('录音文件',350,790),('预算 / 偏好',150,858),('完整时间轴',350,858)]
    for i,(s,x,y) in enumerate(lp):
        k=appear(t,1.0+i*.25,.6); pill(im,x,y+8*(1-k),s,23,(8,28,23,230),(94,147,121,100),(213,230,216),padx=16)
    # right recipient
    card(im,(1120,690,1808,928),28,(16,50,42,246),(100,165,136,180),1,True,110,22)
    dd=ImageDraw.Draw(im,'RGBA')
    pill(im,1150,716,'子女端可见',21,(34,94,70,240),(158,224,188,100),MINT,padx=16)
    rp=[('事项摘要',1180,790),('优先级',1380,790),('时间',1580,790),('状态',1180,858),('已跟进',1380,858),('同 ID 同步',1580,858)]
    for i,(s,x,y) in enumerate(rp):
        k=appear(t,2.0+i*.25,.6); pill(im,x,y+8*(1-k),s,23,(21,65,50,240),(121,192,153,100),MINT2,padx=16)
    # center gate / boundary
    bx=960
    d.line((bx,255,bx,886),fill=(116,190,154,160),width=2)
    # gate panel
    card(im,(850,356,1070,628),28,(20,63,51,246),(172,219,190,190),1,True,120,26)
    dd=ImageDraw.Draw(im,'RGBA')
    dd.rounded_rectangle((931,393,989,465),16,fill=(11,36,30))
    dd.arc((944,407,976,447),180,360,fill=MINT,width=4); dd.line((946,425,946,442),fill=MINT,width=4); dd.line((974,425,974,442),fill=MINT,width=4); dd.line((946,442,974,442),fill=MINT,width=4)
    T(dd,(960,493),'最小必要',26,MINT,'b',anchor='mm'); T(dd,(960,532),'只传摘要',22,(191,216,199),'r',anchor='mm')
    # animated passing packets
    dd=ImageDraw.Draw(im,'RGBA'); gate=appear(t,1.3,.8)
    for i in range(7):
        q=((t*.22+i/7)%1); yy=450+30*i; xx=660+q*760
        if 840 < xx < 1080: continue
        ok=gate>.5
        col=MINT if ok else RED
        dd.ellipse((xx-7,yy-7,xx+7,yy+7),fill=(col[0],col[1],col[2],190))
    # little deny arrows for private tokens
    T(dd,(960,668),'原文 / 录音  ≠  过界',22,(191,213,196),'r',anchor='mm')
    # allowed chips on right
    T(dd,(960,868),'后端拒绝录音、逐字稿等字段',20,(156,186,169),'r',anchor='mm')
    header(im,'04','dark',t); return im
# ---- scene 5 : elder sovereignty ----
def s5(t,total):
    im=gradient('light').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,202),'05   /   老人主权',30,JADE,'b')
    T(d,(114,260),'说与不说，',96,INK,'b'); T(d,(114,366),'由本人决定。',96,INK,'b')
    state=0 if t<15.5 else 1 if t<24.8 else 2
    # left visual state (quote / shield) in box
    card(im,(112,522,850,898),30,(254,251,243),(213,209,191),1,True,70,18)
    dd=ImageDraw.Draw(im,'RGBA')
    # central shield icon
    sx,sy=480,660
    # draw shield
    dd.polygon([(sx,sy-74),(sx+62,sy-48),(sx+52,sy+26),(sx,sy+74),(sx-52,sy+26),(sx-62,sy-48)],fill=(229,241,225) if state!=0 else (249,235,222),outline=(24,105,82) if state!=0 else RED,width=4)
    T(dd,(sx,sy-14),'不发送' if state==0 else '本人确认',29,(24,105,82) if state!=0 else RED,'b',anchor='mm')
    # quote label above
    if state==0: quote='“先别告诉孩子。”'
    elif state==1: quote='“跟小杰说一声，让他有空联系我。”'
    else: quote='“灯已经修好了。”'
    T(dd,(145,560),'老人这句话  /  原声意图',24,(102,122,106),'r')
    # quote line: split at 12 chars if long
    if state==1:
        T(dd,(145,610),'“跟小杰说一声，',46,INK,'b'); T(dd,(145,674),'让他有空联系我。”',46,INK,'b')
    else: T(dd,(145,634),quote,46,INK,'b')
    T(dd,(145,838),['子女端：0 条新提醒，无拒绝提示','子女端：生成一条摘要提醒','子女端：对应提醒关闭' ][state],25,(91,114,99),'r')
    # right child inbox card
    cx0,cy0=980,300; cw,ch=820,610
    k=appear(t,.4,.8); card(im,(cx0,cy0,cx0+cw,cy0+ch),32,(255,254,247),(214,214,198),1,True,80,22)
    dd=ImageDraw.Draw(im,'RGBA')
    T(dd,(cx0+42,cy0+38),'子女端 · 提醒',27,(24,105,82),'b')
    dd.ellipse((cx0+cw-300,cy0+48,cx0+cw-282,cy0+66),fill=(70,166,116)); T(dd,(cx0+cw-268,cy0+40),'只看摘要',21,(90,115,101),'r')
    # filters
    for i,l in enumerate(['全部','待跟进','已跟进']):
        xx=cx0+42+i*128; dd.rounded_rectangle((xx,cy0+102,xx+108,cy0+148),23,fill=(22,101,78) if i==0 else (239,240,228)); T(dd,(xx+54,cy0+125),l,22,(246,246,238) if i==0 else (104,123,108),'r',anchor='mm')
    # card state
    if state==0:
        # empty inbox
        dd.ellipse((cx0+cw/2-58,cy0+250,cx0+cw/2+58,cy0+366),outline=(205,216,201),width=2)
        T(dd,(cx0+cw/2,cy0+308),'0',36,(145,165,148),'g',anchor='mm')
        T(dd,(cx0+cw/2,cy0+420),'没有新提醒',30,(96,117,101),'b',anchor='mm')
        T(dd,(cx0+cw/2,cy0+470),'什么都没有发生',23,(145,162,146),'r',anchor='mm')
        # wave line blocked
        for i in range(24):
            hh=8+26*(.5+.5*math.sin(t*2+i*.4))**2; dd.line((cx0+100+i*14,cy0+560-hh,cx0+100+i*14,cy0+560+hh),fill=(221,196,176),width=2)
        T(dd,(cx0+cw-42,cy0+548),'无回执 · 无提示',21,(188,141,114),'r',anchor='ra')
    else:
        # visible summary card
        card(im,(cx0+42,cy0+176,cx0+cw-42,cy0+432),26,(247,247,238),(225,221,203),1,False,0,0)
        dd=ImageDraw.Draw(im,'RGBA')
        pill(im,cx0+68,cy0+200,'修灯提醒',21,(248,236,208),(222,202,156), (158,109,46),padx=14)
        T(dd,(cx0+cw-74,cy0+208),'待跟进',21,(193,126,54),'r',anchor='ra')
        T(dd,(cx0+68,cy0+258),'家里可能需要修灯，',34,INK,'b')
        T(dd,(cx0+68,cy0+308),'方便时联系确认。',34,INK,'b')
        T(dd,(cx0+68,cy0+378),'修灯 · 今天 09:40 · 来自老人端',21,(122,137,118),'r')
        dd.rounded_rectangle((cx0+42,cy0+460,cx0+cw-42,cy0+530),34,fill=(22,105,81))
        T(dd,(cx0+cw/2,cy0+495),'✓ 已跟进',27,(250,247,236),'b',anchor='mm')
        dd.ellipse((cx0+44,cy0+558,cy0+0+cx0+64,cy0+578),fill=(53,151,105))
        T(dd,(cx0+74,cy0+550),'实时同步 · 只看摘要',23,(92,116,99),'r')
        if state==2:
            # status resolved banner
            dd.rounded_rectangle((cx0+160,cy0+184,cx0+cw-60,cy0+240),28,fill=(16,97,73))
            T(dd,(cx0+cw-210,cy0+212),'已解决',25,(245,247,234),'b',anchor='mm')
    header(im,'05','light',t); return im
# ---- scene 6 : child assists, not controls ----
def s6(t,total):
    im=gradient('forest').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,202),'06   /   子女协助',30,MINT,'b')
    T(d,(114,260),'能协助，',98,WHITE,'b'); T(d,(114,368),'不接管。',98,WHITE,'b')
    T(d,(122,530),'子女端收到的，是能行动的信息；',36,(198,219,204))
    T(d,(122,584),'不是通向他全部生活的入口。',36,(198,219,204))
    # benefit list
    items=[('已跟进','知道家人已经看见'),('给建议','补充判断，不替本人决定'),('打电话','把关心直接送到')]
    for i,(a,b) in enumerate(items):
        k=appear(t,1.0+i*.55,.8); yy=664+i*78
        d.ellipse((128,yy+8,154,yy+34),fill=(24,89,67),outline=(150,208,176),width=2)
        T(d,(172,yy+2),a,30,MINT2,'b'); T(d,(300,yy+8),b,25,(199,219,204),'r')
    # right web card
    x0,y0=910,246; cw,ch=880,620
    k=appear(t,.2,.9)
    card(im,(x0,y0,x0+cw,y0+ch),30,(252,252,242),(210,213,197),1,True,125,26)
    dd=ImageDraw.Draw(im,'RGBA')
    T(dd,(x0+42,y0+34),'子女端 · 提醒',27,(23,105,81),'b')
    T(dd,(x0+cw-42,y0+37),'实时连接中',22,(70,148,103),'r',anchor='ra')
    dd.ellipse((x0+cw-204,y0+42,x0+cw-184,y0+62),fill=(67,165,111))
    # summary card
    card(im,(x0+34,y0+104,x0+cw-34,y0+330),24,(246,248,236),(225,224,206),1,False,0,0)
    dd=ImageDraw.Draw(im,'RGBA')
    pill(im,x0+58,y0+126,'修灯提醒',21,(248,235,206),(222,201,154),(158,109,46),padx=14,anchor='l')
    T(dd,(x0+cw-58,y0+132),'待跟进',22,(194,126,55),'r',anchor='ra')
    T(dd,(x0+58,y0+182),'家里可能需要修灯，',36,INK,'b'); T(dd,(x0+58,y0+236),'方便时联系确认。',36,INK,'b')
    T(dd,(x0+58,y0+294),'修灯 · 今天 09:40 · 来自老人端',21,(121,137,118),'r')
    # action buttons
    yb=y0+370
    dd.rounded_rectangle((x0+34,yb,x0+330,yb+68),34,fill=(22,105,81)); T(dd,(x0+182,yb+34),'✓ 已跟进',27,(250,247,236),'b',anchor='mm')
    dd.rounded_rectangle((x0+350,yb,x0+598,yb+68),34,fill=(233,239,222),outline=(187,207,185),width=1); T(dd,(x0+474,yb+34),'给建议',26,(32,89,68),'b',anchor='mm')
    dd.rounded_rectangle((x0+618,yb,x0+826,yb+68),34,fill=(233,239,222),outline=(187,207,185),width=1); T(dd,(x0+722,yb+34),'打电话',26,(32,89,68),'b',anchor='mm')
    # disabled actions
    T(dd,(x0+42,yb+118),'不能从这里做的三件事',23,(105,128,111),'r')
    dis=[('查看原文',x0+44),('远程操作',x0+300),('替老人确认',x0+556)]
    for s,xx in dis:
        dd.rounded_rectangle((xx,yb+164,xx+220,yb+216),26,fill=(240,228,223),outline=(224,190,178),width=1)
        T(dd,(xx+105,yb+190),'✕  '+s,23,(177,88,72),'r',anchor='mm')
    # annotation
    if t>18:
        pill(im,928,880,'已跟进  ≠  已解决',26,(12,35,28,240),(175,224,194,100),GOLD2,padx=22,anchor='l')
    header(im,'06','forest',t); return im
# ---- scene 7 : emergency ----
def s7(t,total):
    im=gradient('red').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,202),'07   /   安全例外',30,(250,172,148),'b')
    T(d,(114,260),'边界有例外，',96,WHITE,'b'); T(d,(114,366),'紧急优先。',96,(255,196,170),'b')
    T(d,(122,530),'普通事项，老人有权不分享。',36,(246,205,190))
    T(d,(122,584),'明确的安全求助，跳过等待，',36,(246,205,190))
    T(d,(122,638),'优先提醒家人。',36,(246,205,190))
    # left quote card
    card(im,(112,700,860,872),28,(52,18,18),(150,64,53),1,False,0,0)
    dd=ImageDraw.Draw(im,'RGBA')
    pill(im,140,724,'紧急  /  URGENT',21,(118,37,31),(240,149,128), (255,224,207),padx=16)
    T(dd,(144,784),'“我摔倒了……别告诉孩子。”',34,(255,236,220),'b')
    T(dd,(144,838),'即使表达不愿分享，安全求助仍优先。',21,(238,178,160),'r')
    # right phone notification
    ph,scr,box=phone(im,1450,520,424,820,'dark')
    ph.rounded_rectangle((scr[0]+16,scr[1]+88,scr[2]-16,scr[1]+278),26,fill=(117,35,29,255),outline=(250,158,132,220),width=2)
    T(ph,(scr[0]+38,scr[1]+110),'小安 · 紧急提醒',25,(255,241,228),'b')
    T(ph,(scr[0]+38,scr[1]+152),'老人端检测到可能的安全求助，',23,(255,213,194))
    T(ph,(scr[0]+38,scr[1]+188),'请立即联系确认。',23,(255,213,194))
    T(ph,(scr[0]+38,scr[1]+236),'现在',20,(255,187,163),'r')
    T(ph,(scr[0]+38,scr[1]+344),'紧急 · 安全求助',26,(255,170,145),'b')
    T(ph,(scr[0]+38,scr[1]+410),'家里可能需要',31,WHITE,'b')
    T(ph,(scr[0]+38,scr[1]+452),'立即联系',31,WHITE,'b')
    ph.rounded_rectangle((scr[0]+34,scr[1]+540,scr[2]-34,scr[1]+640),20,fill=(93,27,23))
    T(ph,(scr[0]+56,scr[1]+562),'情况紧急请拨打 120。',22,(255,225,208))
    T(ph,(scr[0]+56,scr[1]+604),'小安不做医疗诊断。',22,(255,225,208))
    ph.rounded_rectangle((scr[0]+34,scr[1]+670,scr[2]-34,scr[1]+736),34,fill=(214,83,64))
    T(ph,((scr[0]+scr[2])//2,scr[1]+703),'✓ 已跟进',25,WHITE,'b',anchor='mm')
    # pulse ring
    dd=ImageDraw.Draw(im,'RGBA')
    rr=245+10*math.sin(t*4)
    d.ellipse((1450-rr,520-rr,1450+rr,520+rr),outline=(255,151,120,70),width=3)
    pill(im,132,880,'不做诊断   /   不替代急救   /   先联系确认',23,(61,19,19,245),(219,124,104,90),(255,219,198),padx=18)
    header(im,'07','red',t); return im
# ---- scene 8 : architecture ----
def s8(t,total):
    im=gradient('dark').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    T(d,(120,202),'08   /   技术底座',30,MINT,'b')
    T(d,(114,260),'可验证的',96,WHITE,'b'); T(d,(114,366),'静默链路。',96,WHITE,'b')
    T(d,(122,530),'语音、原文、摘要，各归其位。',36,(198,219,204))
    # three columns
    cols=[('老人手机','Android 双角色',['语音采集','模型理解','本地文字记录','临时音频删除']),('提醒服务','轻量后端',['只收摘要与状态','拒收录音、逐字稿','幂等 · 对账']),('子女端','Web / Android',['实时连接','断线保留列表','重连核对','已跟进 · 同 ID'])]
    x0s=[118,716,1314]; cw=488; y0=612
    for ci,(title,sub,rows) in enumerate(cols):
        x=x0s[ci]; col=JADE if ci==0 else (28,102,81) if ci==1 else (25,89,72)
        card(im,(x,y0,x+cw,y0+296),24,(14,43,36,248),(86,145,117,160),1,True,95,18)
        dd=ImageDraw.Draw(im,'RGBA')
        dd.ellipse((x+28,y0+28,x+44,y0+44),fill=(153,220,184))
        T(dd,(x+58,y0+20),title,32,WHITE,'b')
        T(dd,(x+cw-26,y0+26),sub,20,(150,186,165),'r',anchor='ra')
        d.line((x+26,y0+82,x+cw-26,y0+82),fill=(72,122,100),width=1)
        for i,s in enumerate(rows):
            yy=y0+110+i*50
            dd.ellipse((x+30,yy+10,x+38,yy+18),fill=(175,227,199))
            T(dd,(x+54,yy+1),s,26,(219,235,224),'r')
    # connectors with moving packets
    dd=ImageDraw.Draw(im,'RGBA')
    for k,(xa,xb) in enumerate([(606,716),(1204,1314)]):
        for off in (0,38):
            dd.line((xa,y0+150+off,xb,y0+150+off),fill=(141,202,166,150),width=2)
            q=(t*.42+k*.3)%1
            xx=xa+int((xb-xa)*q)
            dd.ellipse((xx-6,y0+144+off,xx+6,y0+156+off),fill=(232,193,124))
    # badges: two compact rows in the free upper-right area
    badges=['真实 Android 双端','WebSocket + 轮询兜底','角色隔离','后端严格校验']
    for i,s in enumerate(badges):
        x=1080+(i%2)*352; y=146+(i//2)*62
        pill(im,x,y,s,23,(17,58,46,242),(122,192,154,100),MINT,padx=17)
    # footnote
    T(d,(119,924),'交互画面为产品示意；语音识别实测以项目验收记录为准。',20,(137,168,147),'r')
    header(im,'08','dark',t); return im
# ---- scene 9 : closing ----
def s9(t,total):
    im=gradient('dark').convert('RGBA'); d=ImageDraw.Draw(im,'RGBA')
    glow(im,960,470,610,(35,127,99),.32)
    cx,cy=960,420
    for i in range(3): d.ellipse((cx-150-50*i,cy-150-50*i,cx+150+50*i,cy+150+50*i),outline=(134,207,170,55-i*10),width=2)
    d.ellipse((cx-98,cy-98,cx+98,cy+98),fill=(16,61,49),outline=(160,224,187),width=3)
    T(d,(cx,cy-10),'安',86,(240,248,236),'l',anchor='mm')
    k=appear(t,.3,1.0); T(d,(cx,650),'小安',92,WHITE,'b',anchor='mm')
    T(d,(cx,738),'数字拐杖',38,MINT,'r',anchor='mm')
    k2=appear(t,1.8,.8); T(d,(cx,818-12*(1-k2)),'帮他把事情办成，把决定留给本人。',36,(211,227,213),'r',anchor='mm')
    pill(im,cx,878,'静默陪伴   ·   边界清晰   ·   老人做主',24,(16,52,43,238),(131,190,158,90),GOLD2,padx=22,anchor='m')
    header(im,'09','dark',t); return im
SCENES=[(s0,0,12),(s1,12,36),(s2,36,59),(s3,59,85),(s4,85,112),(s5,112,141),(s6,141,170),(s7,170,197),(s8,197,216),(s9,216,228)]
CAPS=[
(0.0,3.8,'手机越来越聪明，'),(4.2,7.4,'但有些帮助，不需要老人再学一遍操作。'),(7.8,11.4,'小安，给父母一副数字拐杖。'),
(12.2,15.4,'它不要求老人对着手机说话，'),(15.8,18.7,'也不需要点开应用、输入文字。'),(19.0,22.4,'小安在后台，静静听着。'),(22.8,25.6,'没有唤醒词，也不会打断交谈。'),(26.0,29.4,'只要和身边人正常说话，'),(29.8,32.8,'手机就能理解这句话里有没有需要办的事。'),(33.1,35.7,'静默陪伴，让帮助先发生。'),
(36.2,39.4,'一句家常话，'),(39.8,43.0,'会被理解成一件可办理的事。'),(43.4,47.4,'厨房的灯坏了，周末得找人修。'),(47.8,51.0,'小安只提取必要字段：'),(51.4,54.6,'什么事、什么时候、急不急。'),(55.0,57.0,'原始录音随即删除，'),(57.2,58.8,'完整文字只留在这台手机。'),
(59.2,64.0,'真正的数字拐杖，不是替老人做决定。'),(64.4,69.4,'而是先替他走完手机里最繁琐的几步。'),(69.8,74.2,'找到入口，整理信息，填好表单。'),(74.6,78.4,'这些动作，在后台自动完成。'),(78.8,81.8,'但最后一步，必须交还本人。'),(82.1,84.7,'老人说一句“就这个”，才算确认。'),
(85.2,90.4,'在两端之间，信息被分成两条通道。'),(90.8,95.8,'通话原文、预算、偏好，只留在老人手机。'),(96.2,99.4,'能过界的只有必要摘要：'),(99.8,103.4,'事情、时间、优先级、状态。'),(103.8,107.4,'不是把对话复制给子女，'),(107.8,111.4,'而是把关心的入口交给他们。'),
(112.2,116.6,'是否分享，由老人自己说了算。'),(117.0,120.4,'“先别告诉孩子”——'),(120.8,123.6,'子女端什么都没有，'),(124.0,127.2,'连一条拒绝提示都不会出现。'),(127.6,132.6,'想说了，再补一句“跟小杰说一声”，'),(133.0,136.4,'提醒才会生成。'),(136.8,140.4,'灯修好了，提醒才关闭；说与不说，主权都在老人手里。'),
(141.2,145.6,'子女端收到的是一条可行动的摘要。'),(146.0,149.8,'可以点“已跟进”，可以给建议，'),(150.2,153.4,'也可以直接打个电话。'),(153.8,159.2,'但没有查看原文、远程操作、替老人确认的按钮。'),(159.6,164.4,'已跟进，也只代表家人知道了，'),(164.8,167.2,'并不等于问题已经解决。'),(167.6,169.5,'解决，等本人确认。'),
(170.2,173.6,'边界，不是冷漠。'),(174.0,177.2,'普通事项，老人有权不分享。'),(177.6,181.2,'一旦识别到明确的安全求助，'),(181.6,185.2,'系统不等普通事项的确认窗口，'),(185.6,190.2,'优先提醒家人——哪怕老人同时说“别告诉孩子”。'),(190.6,194.2,'它只提示“可能的安全求助，请立即联系确认”。'),(194.6,197.2,'不做诊断，也不代替急救。'),
(197.2,203.0,'这套能力已经跑在真实 Android 手机和同一套提醒服务上。'),(203.4,206.6,'老人端与子女端，角色隔离。'),(207.0,211.2,'断线保留列表，重连自动核对，不重复通知。'),(211.6,215.2,'每一端，只能看到自己该看的那部分。'),
(216.2,220.0,'小安，给父母一副数字拐杖。'),(220.4,223.2,'帮他们走完繁琐的几步，'),(223.6,227.2,'把决定，留给本人。')]
def caption_at(t):
    for a,b,s in CAPS:
        if a<=t<b: return s
    return None
def frame(t):
    si=0
    for i,(fn,a,b) in enumerate(SCENES):
        if a<=t<b: si=i; break
    fn,a,b=SCENES[si]; tau=t-a; cur=fn(tau,b-a)
    # crossfade at scene start
    if si>0 and tau<0.55:
        pfn,pa,pb=SCENES[si-1]; prev=pfn(pb-pa-.01,pb-pa)
        k=easeio(tau/0.55); cur=Image.blend(prev.convert('RGB'),cur.convert('RGB'),k).convert('RGBA')
    if cur.mode!='RGBA': cur=cur.convert('RGBA')
    # light flash-cut for the two elder-sovereignty state changes in S5
    for ct in (127.5,136.8):
        if abs(t-ct)<0.25:
            a=int(120*(1-abs(t-ct)/0.25))
            flash=Image.new('RGBA',(W,H),(250,249,240,a))
            cur=Image.alpha_composite(cur,flash)
    # slow cinematic push / drift, alternating direction per module
    prog=min(1.0,max(0.0,tau/max(.01,b-a)))
    z=(1.016+0.012*prog) if si%2==0 else (1.028-0.012*prog)
    cw,ch=W/z,H/z
    dx=(prog-.5)*(10 if si%2==0 else -10)
    x0=(W-cw)/2+dx; y0=(H-ch)/2
    cur=cur.resize((W,H),Image.Resampling.LANCZOS,box=(x0,y0,x0+cw,y0+ch))
    footer(cur,t,'dark',caption_at(t))
    return cur.convert('RGB')
def render(i):
    start=i*10; n=(SCENES[min(i,len(SCENES)-1)][2]-SCENES[min(i,len(SCENES)-1)][1])*FPS
    # i is segment index 0..9
    fn,a,b=SCENES[i]; out=f'seg{i:02}.mp4'
    proc=subprocess.Popen(['ffmpeg','-loglevel','error','-y','-f','rawvideo','-pix_fmt','rgb24','-s','1920x1080','-r',str(FPS),'-i','-','-vf','format=yuv420p','-c:v','libx264','-threads','3','-preset','veryfast','-crf','15',out],stdin=-1)
    for f in range((b-a)*FPS):
        t=a+f/FPS
        proc.stdin.write(frame(t).tobytes())
    proc.stdin.close(); assert proc.wait()==0; print(i,flush=True)
if __name__=='__main__':
    if len(sys.argv)>1 and sys.argv[1]=='sheet':
        ts=[2,9,16,24,32,40,48,62,70,80,90,100,108,116,126,134,145,156,166,174,184,194,204,214,222,226]
        g=Image.new('RGB',(1920,4*270))
        for i,t in enumerate(ts): g.paste(frame(t).resize((480,270)),(i%4*480,i//4*270))
        g.save('sheet.jpg',quality=93); print('sheet saved')
    elif len(sys.argv)>1 and sys.argv[1]=='stills':
        for t in [1,18,45,70,95,120,155,185,205,222]:
            frame(t).save(f'still_{t}.jpg',quality=94)
    else:
        import multiprocessing as mp
        with mp.Pool(4) as p: p.map(render,list(range(10)),1)
