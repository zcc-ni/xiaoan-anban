from PIL import Image,ImageDraw,ImageFont
from functools import lru_cache
import subprocess as sp,sys,math,os
from math import sin,cos,pi
W,H,F=2560,640,24
from pathlib import Path
import shutil
root=Path(__file__).resolve().parent
os.chdir(root)
ff=os.getenv('FFMPEG') or next((str(p) for p in [root/'ffmpeg.exe',Path(r'D:\luping\EVCapture\ffmpeg.exe')] if p.is_file()),None) or shutil.which('ffmpeg')
outdir=root/'output'
white='#fff8e9';green='#93e1c5';gold='#ffca7f';gray='#afbfbb'
def e(a):
 a=max(0,min(1,a));return a*a*(3-2*a)
def fade(t,start,d=.6):return e((t-start)/d)
@lru_cache(None)
def font(s,f):
 return ImageFont.truetype('C:/Windows/Fonts/'+['msyh.ttc','msyhbd.ttc','Dengl.ttf','bahnschrift.ttf'][f],s)
@lru_cache(500)
def glyph(txt,s,c,f):
 ft=font(s,f);l,u,r,b=ft.getbbox(txt)
 a=Image.new('RGBA',(r-l+10,b-u+10))
 ImageDraw.Draw(a).text((5-l,5-u),txt,font=ft,fill=c)
 return a
def put(a,x,y,p=1):
 if p<=0:return
 m=a.getchannel(3)
 if p<1:m=m.point(lambda i:i*p)
 im.paste(a,(round(x-a.width/2),round(y-a.height/2)),m)
def txt(x,y,v,s=50,c=white,p=1,f=0):
 if p>0:put(glyph(v,s,c,f),x,y+22*(1-p),p)
def dot(x,y,r,c):d.ellipse((x-r,y-r,x+r,y+r),fill=c)
def bar(x,y,w,h,c,r=12):d.rounded_rectangle((x-w/2,y-h/2,x+w/2,y+h/2),r,fill=c)
def wave(x,y,a,w=12,col=green):
 for j in range(-17,18):
  k=6+64*(1-abs(j)/18)*abs(sin(j*.45-a*4)*cos(j*.3+a*2))
  bar(x+w*j,y,w*.46,k,col,4)
pics=[]
for file in ['homes.png','ending.png']:
 src=Image.open(file).convert('RGB')
 for i in range(3):pics.append(src.crop((512*i+5,0,512*i+507,1024)).resize((310,632),1))
seed=Image.open('mascot.png').convert('RGBA')
@lru_cache(96)
def logo(w):return seed.resize((w,w),1)
def door(i,x,p,light=1):
 a=pics[i];x=int(x-155)
 d.rectangle((x-2,2,x+311,637),outline='#433c32',width=2)
 n=int(310*p)
 if n:
  z=a.crop((0,0,n,632))
  if light<1:z=z.point(lambda v:v*light)
  im.paste(z,(x,4))
 if n<310:
  l=x+n;v=int(p*44)
  d.polygon([(l,4+v),(x+310,4),(x+310,636),(l,636-v)],fill='#0d1213',outline='#373c39')
  if n<288:dot(l+(310-n)*.12,335,6*(1-p),gold)
quotes=[('“妈，膝盖还疼吗？”','“没事，你忙你的。”'),('“想买双软底鞋。”','“这么多款，怎么选？”'),('“我摔了一跤。”','“手机……够不着。”')]
def frame(t):
 global im,d
 im=Image.new('RGB',(W,H));d=ImageDraw.Draw(im)
 a=1280
 if t<4:
  txt(a,315,'共   振',108,white,fade(t,.15,1),2)
  for i in range(3):dot(a+(i-1)*32,449,5*fade(t,.5+i*.45),green)
  out=fade(t,3.35,.65)
 elif t<12:
  txt(a,87,'2025 年 6 月     /     中国互联网',32,gray,fade(t,4))
  for i,(num,unit) in enumerate([('11.23','亿网民'),('79.7%','全国互联网普及率'),('52.0%','60 岁及以上人群互联网普及率')]):
   x=455+i*825;p=fade(t,4.05+i*1.95,.65)
   txt(x,284,num,144,gold if i==2 else white,p,3)
   txt(x,423,unit,36,white,p)
  txt(a,577,'来源：中国互联网络信息中心（CNNIC）第 56 次《中国互联网络发展状况统计报告》',23,gray,fade(t,5))
  out=fade(t,11.4)
 elif t<16:
  txt(a,314,'世界，越来越快。',84,white,fade(t,12),2)
  out=fade(t,15.4)
 elif t<22:
  txt(a,313,'可每个人，都跟上了吗？',80,white,fade(t,16,.8),2)
  out=fade(t,19.55,.85)
 elif t<42:
  n=min(2,int((t-22)/6.5));u=t-22-n*6.5
  for i in range(3):
   x=320+i*820
   door(i,x,fade(t,22+i*6.5,1.1),1 if n==i else .32)
   if i<=n:
    txt(x+390,299,quotes[i][0],36,white,fade(t,22.8+i*6.5))
    txt(x+390,374,quotes[i][1],35,gold,fade(t,25.1+i*6.5))
    txt(x+390,205,['01   /   黄昏','02   /   清晨','03   /   深夜'][i],26,gray,fade(t,22.6+i*6.5))
  out=fade(t,41.1,.9)
 elif t<46.5:
  p=fade(t,42,.95)
  for i in range(2):
   q=(t*.65+i*.5)%1;r=150+q*150;v=int(70*(1-q))
   d.ellipse((a-r,255-r,a+r,255+r),outline=(v//2,v,v*4//5),width=2)
  put(logo(336),a,255+7*sin(t*3),p)
  txt(a,519,'你好，我是小安。',60,white,fade(t,42.85))
  out=fade(t,46,.5)
 elif t<70.5:
  k=int((t-46.5)/8);u=t-46.5-8*k
  product(k,u)
  out=fade(u,7.62,.38)
 elif t<82:
  for j in range(3):
   x=425+j*855;u=t-70.5-j*1.88
   door(j+3,x,fade(u,0,1))
  for j,(x,st) in enumerate([(853,'“妈，周末陪你去看看。”'),(1708,'“走，去公园试试新鞋。”')]):
   txt(x,316,st,36,white,fade(t,71.5+j*2)*(1-fade(t,76.3)))
  for j,(x,st) in enumerate([(853,'有些事，自己拿主意。'),(1708,'有些事，家人一起扛。')]):
   txt(x,318,st,40,gold,fade(t,76.95+j*.6))
  out=fade(t,81.05,.95)
 else:
  put(logo(248),1280,185,fade(t,82,.65))
  txt(a,378,'小 安',76,white,fade(t,82.45),1)
  txt(a,518,'让每一代人，都能与世界共振。',49,green,fade(t,83.25,.8))
  out=fade(t,88.65,1.35)
 if out>0:im=im.point(lambda i:i*(1-out))
 return im
def phone(x,u,who,head,lines,btn,col,active):
 dark='#15312e'
 bar(x,320,307,594,'#a2aaa8',47);bar(x,320,301,588,'#101517',45)
 bar(x,320,283,570,'#f5f4ed',39);bar(x,57,76,17,'#171d1d')
 txt(x,108,who,21,'#506660')
 if not active:
  put(logo(118),x,257)
  txt(x,375,'小安',32,dark,1,1)
  return
 txt(x,171,head,31,dark,1,1)
 bar(x,321,255,211,'#ffffff',20)
 for j,v in enumerate(lines):txt(x,272+j*49,v,23,dark,fade(u,.2+j*.24,.38),int(j==0))
 bar(x,518,241,62,col,30)
 txt(x,518,btn,24,'#ffffff')
def product(k,u):
 title=['静默守护','主动服务','紧急求助'][k]
 q=['“小安，跟闺女说一声，膝盖又疼了。”','“小安，帮我挑双软底鞋，一百五以内。”','“小安，快帮我叫家人！”'][k]
 answer=['只分享她同意的那件事。','“这双轻，软底，139 元。您看呢？”','把求助消息，送到家人手中。'][k]
 left=[('妈妈的手机','分享给女儿',['膝盖不舒服','想让女儿来看看','仅分享这条提醒'],'同意分享'),('爷爷的手机','帮我选鞋',['散步穿','轻便、软底','150 元以内'],'请小安帮忙'),('奶奶的手机','语音求助',['我摔倒了','需要帮助','通知家人'],'紧急求助')][k]
 right=[('女儿的手机','家里的事',['妈妈膝盖不舒服','希望你来看看','待跟进'],'联系妈妈'),('爷爷的手机','选购建议',['轻便健步鞋','软底   /   红色','139 元'],'就选这双'),('儿子的手机','家人求助',['妈妈说她摔倒了','请尽快联系她','紧急提醒'],'立即联系')][k]
 col='#b0432f' if k==2 else '#106859'
 p=fade(u,0,.55);z=fade(u,2.85,1.15)
 x=520-120*(1-p);y=2040+120*(1-p)
 phone(x,u,*left,col,True);phone(y,u-4,*right,col,z>.99)
 txt(1280,116,title,62,white,p,1)
 put(logo(107),1280,246+4*sin(u*4),p)
 wave(1280,354,u,11,gold if k==2 else green)
 for i in (0,1):
  l,r=[(x+175,1054),(1506,y-175)][i]
  d.line((l,354,r,354),'#32433e',3)
  s=fade(u,1.35+1.5*i,1.15)
  if 0<s<1:
   d.line((l,354,l+(r-l)*s,354),green,4);dot(l+(r-l)*s,354,10,gold)
 txt(1280,490,q,47,white,fade(u,.35)*(1-fade(u,3.74,.32)))
 txt(1280,490,answer,49,gold,fade(u,4.06,.45))
 if not k:txt(1280,568,'通话原文不会自动分享给家人',28,gray,fade(u,4.6))
 if k==1:txt(1280,568,'最后，由自己决定',28,gray,fade(u,4.6))
 if k==2:txt(1280,568,'提前开启守护后，主动说出求助',28,gray,fade(u,4.6))
if __name__=='__main__':
 outdir.mkdir(exist_ok=True)
 os.chdir(outdir)
 if 'preview' in sys.argv:
  sheet=Image.new('RGB',(1280,8*160))
  for i,t in enumerate([2,10,14,18,26,33,40,45,48,52,56,60,69,76,80,85]):
   sheet.paste(frame(t).resize((640,160)),(640*(i%2),160*(i//2)))
  sheet.save('check.jpg',quality=93);quit()
 audio='[1:a]asplit=2[p][q];[p]atrim=end=16,asetpts=PTS-STARTPTS,afade=t=out:st=15.5:d=0.5,adelay=4000|4000[p1];[q]atrim=start=16,asetpts=PTS-STARTPTS,afade=t=in:d=0.3[q1];anullsrc=r=48000:cl=stereo,atrim=duration=2[s];[p1][s][q1]concat=n=3:v=0:a=1,apad[a]'
 if not ff:sys.exit('FFmpeg missing. See README.md')
 proc=sp.Popen([ff,'-loglevel','error','-y','-f','rawvideo','-pix_fmt','rgb24','-s','2560x640','-r',str(F),'-i','pipe:0','-i',str(root/'music.mp3'),'-filter_complex',audio,'-map','0:v','-map','[a]','-t','90','-c:v','libx264','-crf','16','-preset','veryfast','-pix_fmt','yuv420p','-c:a','aac','-b:a','224k','-movflags','+faststart','film.mp4'],stdin=sp.PIPE)
 for idx in range(90*F):
  proc.stdin.write(frame(idx/F).tobytes())
  if idx%240==0:print(idx//F,flush=True)
 proc.stdin.close();sys.exit(proc.wait())
