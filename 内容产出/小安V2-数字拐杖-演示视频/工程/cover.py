# -*- coding: utf-8 -*-
import sys, math, functools, os
BASE=os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, BASE)
from PIL import Image, ImageDraw, ImageFilter
import film2 as f
from film2 import (W,H,INK2,CREAM,MINT,MINT2,GOLD,GOLD2,WHITE,FOREST,FOREST2,gradient,glow,
                   T,card,pill,phone,check,F,alpha)

im=gradient('dark').convert('RGBA')
# warm/cool light fields
glow(im,1560,420,650,(32,132,103),.42)
glow(im,1340,810,430,(196,148,78),.16)
glow(im,120,1020,420,(20,95,77),.30)

d=ImageDraw.Draw(im,'RGBA')
# top brand
d.rounded_rectangle((122,96,162,136),12,fill=MINT)
T(d,(142,116),'安',23,(12,51,41),'b',anchor='mm')
T(d,(180,98),'小安',38,WHITE,'b')
T(d,(270,106),'数字拐杖 2.0',24,(170,204,186),'r')
pill(im,122,190,'产品功能演示 · 03:48',25,(22,63,51,235),(120,190,152,100),MINT,padx=20)

# headline
T(d,(116,276),'静默陪伴',150,WHITE,'b')
T(d,(116,466),'主意由你拿',150,MINT,'b')
d.rounded_rectangle((126,662,570,670),4,fill=GOLD)
T(d,(126,704),'不学操作，不打断交谈。',44,(222,235,222),'l')
T(d,(126,772),'帮父母走完繁琐的几步，把决定留给本人。',33,(171,201,184),'r')
# three chips
x=122
for label in ['静默感知','自动代办','信息边界','安全例外']:
    w,h=pill(im,x,872,label,26,(16,52,43,238),(112,181,147,100),GOLD2,padx=22)
    x+=w+14
T(d,(124,1002),'真实 Android 双端   /   本机存原文   /   子女只看摘要',23,(136,169,150),'r')

# right visual: tilted phone cluster
ph=Image.new('RGBA',(620,1030),(0,0,0,0))
pd,ps,po=phone(ph,310,515,430,880,'dark',0.0)
sx0,sy0,sx1,sy1=ps
# mini elder card
pd.rounded_rectangle((sx0+26,sy0+86,sx1-26,sy0+430),34,fill=(18,86,68))
pd.ellipse((sx0+50,sy0+112,sx0+62,sy0+124),fill=(140,225,176))
T(pd,(sx0+72,sy0+106),'安静守护中',22,(202,236,214),'r')
T(pd,(sx0+46,sy0+170),'小安在听',44,WHITE,'b')
# waveform
for i in range(18):
    hgt=12+int(48*(0.5+0.5*math.sin(i*1.37+0.6)))
    pd.rounded_rectangle((sx0+50+i*16,sy0+300-hgt//2,sx0+56+i*16,sy0+300+hgt//2),4,fill=(161,224,190))
T(pd,(sx0+48,sy0+350),'您说，小安记着。',23,(185,220,201),'r')
# mini reminder card inside phone
pd.rounded_rectangle((sx0+20,sy0+470,sx1-20,sy0+724),26,fill=(246,245,236),outline=(220,226,213),width=2)
pd.rounded_rectangle((sx0+42,sy0+494,sx0+142,sy0+528),17,fill=(247,233,201))
T(pd,(sx0+92,sy0+511),'修灯提醒',19,(158,105,42),'b',anchor='mm')
T(pd,(sx0+42,sy0+552),'家里可能需要修灯，',26,(34,54,47),'b')
T(pd,(sx0+42,sy0+590),'方便时联系确认。',26,(34,54,47),'b')
pd.rounded_rectangle((sx0+40,sy0+648,sx1-40,sy0+702),27,fill=(21,107,84))
T(pd,(sx0+92,sy0+675),'已跟进',22,WHITE,'b',anchor='mm')
# paste with slight shadow and rotation
ph=ph.resize((430,715),Image.Resampling.LANCZOS)
rot=ph.rotate(-3.2,resample=Image.Resampling.BICUBIC,expand=True)
sh=Image.new('RGBA',rot.size,(0,0,0,0)); sh.putalpha(rot.getchannel('A').point(lambda v:int(v*.55)))
sh=sh.filter(ImageFilter.GaussianBlur(28))
im.alpha_composite(sh,(1288,182))
im.alpha_composite(rot,(1284,158))

# top-right small product lockup
pill(im,1392,86,'数字拐杖 · 静默语音守护',23,(10,34,28,235),(128,198,162,90),GOLD2,padx=20)
im=im.convert('RGB')
im.save(os.path.join(BASE,'cover.png'))
print('cover ok',im.size)
