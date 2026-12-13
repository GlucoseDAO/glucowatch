"""Generate Gluco Arc, a set of numerals for a round display. Python 3 + fonttools."""
from pathlib import Path
from math import sqrt,hypot
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.pens.basePen import BasePen
from fontTools.svgLib.path import parse_path
from fontTools.feaLib.builder import addOpenTypeFeaturesFromString
import os
ROOT=Path(__file__).resolve().parent
os.chdir(ROOT)
for d in ['fonts','positions']: Path(d).mkdir(exist_ok=True)
# Original design on a 1000-unit square. Positive y goes down until the final conversion.
def bowl(x,y,w,h,t):
 return f'M{x} {y-h} C{x+w*t} {y-h} {x+w} {y-h*t} {x+w} {y} C{x+w} {y+h*t} {x+w*t} {y+h} {x} {y+h} C{x-w*t} {y+h} {x-w} {y+h*t} {x-w} {y} C{x-w} {y-h*t} {x-w*t} {y-h} {x} {y-h} Z'
def eye(x,y,w,h,slant=0):
 t=.68
 return f'M{x+slant} {y-h} C{x-w*t+slant} {y-h} {x-w} {y-h*t} {x-w} {y} C{x-w} {y+h*t} {x-w*t-slant} {y+h} {x-slant} {y+h} C{x+w*t-slant} {y+h} {x+w} {y+h*t} {x+w} {y} C{x+w} {y-h*t} {x+w*t+slant} {y-h} {x+slant} {y-h} Z'
zero=bowl(500,500,500,500,.681)+eye(500,500,100,418)
one='''M40 423 C20 400 28 344 56 293 L171 79 Q216 0 302 0 H719 Q760 0 760 46 V649 Q760 727 835 727 H916 Q985 727 985 799 V954 Q985 1000 936 1000 H55 Q10 1000 10 954 V802 Q10 727 85 727 H229 Q310 727 310 649 V306 Q310 285 290 304 L181 409 Q88 483 40 423 Z'''
two='''M22 236 C22 69 227 0 502 0 C815 0 1000 94 1000 299 C1000 515 744 557 442 677 Q418 687 452 687 H879 Q998 687 998 773 V949 Q998 1000 946 1000 H60 Q0 1000 0 940 V859 C0 667 225 600 432 442 C533 365 590 284 590 186 Q590 76 493 76 Q405 76 405 197 C405 307 353 371 211 371 C91 371 22 311 22 236 Z'''
three='''M12 193 C12 83 178 0 489 0 C837 0 978 91 978 250 C978 392 849 460 692 474 Q672 477 693 481 C908 512 1000 578 1000 730 C1000 902 831 1000 496 1000 C177 1000 0 912 0 767 C0 684 75 621 198 621 Q400 621 400 790 Q400 924 494 924 Q590 924 590 747 C590 594 531 538 341 538 Q273 538 273 481 Q273 423 339 423 C505 423 568 384 568 230 Q568 77 489 77 Q405 77 405 198 Q405 338 197 338 C70 338 12 282 12 193 Z'''
four='''M34 519 L354 70 Q403 0 486 0 H833 Q881 0 881 52 V564 Q881 594 913 594 H945 Q1000 594 1000 648 V727 Q1000 782 945 782 H914 Q881 782 881 813 V936 Q881 1000 817 1000 H538 Q478 1000 478 937 V815 Q478 782 445 782 H69 Q0 782 0 714 V630 Q0 570 34 519 Z M218 557 Q192 594 234 594 H446 Q478 594 478 561 V249 Q478 209 454 243 Z'''
five='''M39 59 Q39 0 99 0 H918 Q976 0 976 59 V208 Q976 275 908 275 H322 Q290 275 290 307 V387 Q290 408 312 397 C396 357 495 342 596 342 C867 342 1000 450 1000 648 C1000 890 803 1000 497 1000 C183 1000 0 910 0 776 C0 695 68 633 201 633 Q399 633 399 786 Q399 923 491 923 C564 923 592 847 592 683 C592 507 551 448 463 448 C383 448 347 488 311 531 Q273 577 199 577 H94 Q39 577 39 523 Z'''
six='''M0 537 C0 165 205 0 552 0 C805 0 972 86 972 209 Q972 331 785 331 Q617 331 603 185 Q593 76 522 76 C422 76 400 215 396 422 C445 380 531 355 638 355 C872 355 1000 462 1000 654 C1000 878 816 1000 518 1000 C170 1000 0 839 0 537 Z'''+eye(502,684,104,235)
seven='''M0 62 Q0 0 69 0 H932 Q1000 0 1000 69 V197 C1000 339 798 518 760 918 Q753 1000 673 1000 H310 Q224 1000 232 910 C252 696 443 524 694 336 Q729 310 682 310 H65 Q0 310 0 242 Z'''
eight='''M27 259 C27 87 197 0 500 0 C808 0 973 89 973 259 C973 382 887 445 707 483 Q691 486 707 490 C900 522 1000 595 1000 727 C1000 918 817 1000 500 1000 C183 1000 0 918 0 727 C0 595 99 522 293 490 Q309 486 293 483 C113 445 27 382 27 259 Z'''+eye(500,251,90,183)+eye(500,724,102,203)
digits=[zero,one,two,three,four,five,six,seven,eight,six]

# Warp every contour, including the inside of a stroke. Subdivide until the
# transformed Bezier and a TrueType quadratic differ by less than half a unit.
class Warp(BasePen):
 def __init__(self,out,transform):
  super().__init__(None); self.out=out; self.f=transform
 def _moveTo(self,a):
  self.start=a; self.out.moveTo(self.f(a))
 def _closePath(self):
  if self._getCurrentPoint()!=self.start: self._lineTo(self.start)
  self.out.closePath()
 def _lineTo(self,b): self.curve([self._getCurrentPoint(),b])
 def _curveToOne(self,b,c,d): self.curve([self._getCurrentPoint(),b,c,d])
 def _qCurveToOne(self,b,c): self.curve([self._getCurrentPoint(),b,c])
 def curve(self,ps):
  def value(t):
   layer=ps
   while len(layer)>1: layer=[((1-t)*x+t*u,(1-t)*y+t*v) for (x,y),(u,v) in zip(layer,layer[1:])]
   return self.f(layer[0])
  def quad(l,r,a,b):
   mid=(l+r)/2; m=value(mid); c=tuple(2*z-(x+y)/2 for x,y,z in zip(a,b,m))
   for w in (.25,.75):
    u,v=value(l+(r-l)*w)
    k,j=tuple((1-w)**2*x+2*(1-w)*w*y+w*w*z for x,y,z in zip(a,c,b))
    if hypot(u-k,v-j)>.42 and r-l>.002:
     quad(l,mid,a,m);quad(mid,r,m,b);return
   if hypot(c[0]-(a[0]+b[0])/2,c[1]-(a[1]+b[1])/2)<.55: self.out.lineTo(b)
   else: self.out.qCurveTo(c,b)
  quad(0,1,value(0),value(1))

def project(p,n,q,half):
 x,y=p
 if n==9: x,y=1000-x,1000-y
 row,col=divmod(q,2)
 h=0.5 if half else 1
 v=row-1+.021+.958*y/1000
 u=(col if half else col-1)*h+.021+.002*half+(h-.042-.004*half)*x/1000
 # The outside of a square flows onto a circle. Compensate for the two
 # horizontal edges meeting at the corner by giving the rim a little extra air.
 return (u*sqrt(1-.50*v*v)*.985, v*sqrt(1-.50*u*u)*.985)

def make(half=False,single=None):
 family='Gluco Arc'+(' Side' if half else '')+(' '+['NW','NE','SW','SE'][single] if single!=None else '')
 fs=family.replace(' ','')
 upm=1000 if single!=None else 2000
 asc=int(upm*.9); desc=asc-upm
 fb=FontBuilder(upm,isTTF=True)
 glyphs={};metrics={};uni={};order=[]
 def add(name,path,fn,aw,code=None):
  out=TTGlyphPen(None)
  if path:parse_path(path,Warp(out,fn))
  g=out.glyph()
  glyphs[name]=g;order.append(name)
  metrics[name]=(aw,min((p[0] for p in getattr(g,'coordinates',[])),default=0))
  if code!=None:uni[code]=name
 add('.notdef','',None,500);add('space','',None,500,32)
 for n,path in enumerate(digits):
  if single==None:
   def raw(p):
    x,y=p
    if n==9:x,y=1000-x,1000-y
    return (50+x*1.5,1550-1.5*y)
   add('d'+str(n),path,raw,1600,48+n)
  else:
   def fn(p):
    u,v=project(p,n,single,False)
    return ((u+1-single%2)*1000,asc-(v+1-single//2)*1000)
   add('d'+str(n),path,fn,1000,48+n)
 if single==None:
  add('colon',bowl(280,300,155,155,.55)+bowl(280,885,155,155,.55),lambda p:(p[0],1400-p[1]),560,58)
  add('sep','',None,0)
  adv=250 if half else 500
  for q in range(4):
   for n,path in enumerate(digits):
    def fn(p):
     u,v=project(p,n,q,half)
     return ((u+(0 if half else 1))*1000-q*adv,asc-(v+1)*1000)
    add('p%d_%d'%(q,n),path,fn,adv,0xE000+q*10+n)
 fb.setupGlyphOrder(order);fb.setupCharacterMap(uni);fb.setupGlyf(glyphs);fb.setupHorizontalMetrics(metrics)
 fb.setupHorizontalHeader(ascent=asc,descent=desc,lineGap=0)
 fb.setupNameTable(dict(familyName=family,styleName='Regular',uniqueFontIdentifier=fs+'-Regular-1.0',fullName=family,psName=fs+'-Regular',version='Version 1.000',description='Original positional numerals for circular watch displays.'))
 fb.setupOS2(version=4,sTypoAscender=asc,sTypoDescender=desc,sTypoLineGap=0,usWinAscent=asc,usWinDescent=-desc,fsType=0,fsSelection=192)
 fb.setupPost()
 if single==None:
  fea='languagesystem DFLT dflt; languagesystem latn dflt;\n@d=['+' '.join('d%d'%n for n in range(10))+'];\n'
  for q in range(4):fea+='@p%d=['%q+' '.join('p%d_%d'%(q,n) for n in range(10))+'];\n'
  fea+='feature calt {\n'
  for pattern in ['@d @d colon @d @d','@d @d @d @d']:
   syms=pattern.split();i=0
   for k in range(len(syms)):
    rep='sep' if syms[k]=='colon' else '@p%d'%i
    if rep!='sep':i+=1
    fea+='sub '+' '.join(word+("'" if j==k else '') for j,word in enumerate(syms))+' by '+rep+';\n'
    syms[k]=rep
  fea+='} calt;'
  addOpenTypeFeaturesFromString(fb.font,fea)
 fb.font['head'].created=fb.font['head'].modified=3879964800
 fb.font.recalcTimestamp=False
 fb.save(('positions/' if single!=None else 'fonts/')+fs+'.ttf')
if __name__=='__main__':
 make();make(True)
 for q in range(4):make(single=q)
