"""Original texture layers for 来信. Run from the Android project root with numpy and Pillow."""
from pathlib import Path
import numpy as np
from PIL import Image, ImageFilter, ImageDraw
rng=np.random.default_rng(129024)
n=1080
path=Path('app/src/main/res/drawable-nodpi')
y,x=np.mgrid[-1:1:complex(n),-1:1:complex(n)].astype(np.float32)
def noise(k,h=None):
    a=rng.random((h or k,k),dtype=np.float32)
    return np.asarray(Image.fromarray(a).resize((n,n),Image.Resampling.BICUBIC))-.5
def layer(c,t): return t[...,None]*np.array(c,np.float32)
def finish(color):
    return Image.fromarray(np.uint8(np.clip(color+noise(n)[...,None]*2,0,255)))
def dust(img,xy,count,warm=False):
    sparks=Image.new('RGB',img.size); d=ImageDraw.Draw(sparks)
    for i,(xx,yy) in enumerate(xy[:count]):
        xx=int(n*(xx+1)*.5); yy=int(n*(yy+1)*.5)
        if not (0<=xx<n and 0<=yy<n): continue
        lum=(rng.random()**6)*.82+.12
        c=[(155,210,255),(255,216,171),(215,190,255),(255,245,233)][i%4] if warm else [(110,251,241),(86,177,245),(172,255,251)][i%3]
        col=tuple(int(u*lum) for u in c)
        if i%97==3:
            d.ellipse((xx-1,yy-1,xx+1,yy+1),fill=col)
            if i%485==3:
                for j in range(1,12):
                    t=tuple(int(u*.63*(1-j/12)**2) for u in col)
                    for sign in [-1,1]:
                        d.point((xx+sign*j,yy),fill=t);d.point((xx,yy+sign*j),fill=t)
        else:d.point((xx,yy),fill=col)
    a=np.array(img,np.float32)
    for r,m in [(0,.78),(1.1,.64),(3.2,1.48),(11,1.8)]:
        a+=np.array(sparks.filter(ImageFilter.GaussianBlur(r)) if r else sparks,np.float32)*m
    return Image.fromarray(np.uint8(a.clip(0,255)))

def ocean():
    v=(y+1)*.5; u=x-.27; sx=u/(v+.16)
    caustic=noise(18,64)*.5+noise(55,150)*.18+noise(5,28)*.7+noise(125,320)*.08
    ray=0.
    for i in range(6):
        angle=sx*(4.4*2**i)+rng.random()*200
        ray+=np.maximum(0,np.sin(angle+.35*np.cos(angle*2.6)))**5/(1.6**i)
    beams=np.exp(-v*3.55)*np.exp(-.32*sx**2)*(1.15+ray)
    a=layer((3,13,32),np.ones_like(v))+layer((10,90,109),np.exp(-v*3.8))
    a+=layer((14,66,64),beams)+layer((71,67,68),np.exp(-v*8.-u*u*4))
    ripples=np.exp(-np.abs(caustic)*12)*np.exp(-v*15)*(.56+beams*.33)
    a+=layer((79,104,98),ripples)+layer((10,47,56),caustic*np.exp(-v*6))
    mist=noise(5)+noise(14)*.46+noise(36)*.15
    a+=layer((3,39,50),(.7+mist*.3)*np.exp(-3*((x+.8)**2+(y-.5)**2)))
    a+=layer((43,24,82),np.exp(-3*((x-.94)**2+(y-.62)**2))*(.8+mist*.45))
    for idx in range(2):
        wave=.57+.15*np.cos(3.3*x+idx*1.8)+.08*np.sin(5*x+1.2*idx)
        a+=layer((4,27,34),np.exp(-((y-wave)*8)**2))
    img=finish(a)
    # silky filaments in two crossing underwater currents
    for k in range(2):
        film=Image.new('RGB',img.size);d=ImageDraw.Draw(film)
        for i in range(90):
            f=i/90; t=np.linspace(-1,1,500)
            v=.57+.15*np.cos(3.3*t+k*1.8+f*.6)+.08*np.sin(5*t+k*1.2)+f*.15*np.cos(4.8*t-f)
            lum=rng.random()**3*.42+.05
            col=(67,216,255) if not k else (121,143,255)
            pts=[(int((a+1)*n/2),int((b+1)*n/2)) for a,b in zip(t,v)]
            d.line(pts,tuple(int(c*lum) for c in col),1)
        pixels=np.array(img,np.float32)+np.array(film,np.float32)*.48+np.array(film.filter(ImageFilter.GaussianBlur(4)),np.float32)*.75
        img=Image.fromarray(np.uint8(pixels.clip(0,255)))
    img=dust(img,rng.uniform(-1,1,(2600,2)),2600)
    img.save(path/'ob_current.webp',quality=94,method=5)

def galaxy():
    # Warped logarithmic arms and emission clouds, in a tilted plane
    angle=-.56; c=np.cos(angle); s=np.sin(angle)
    xx=x*c+y*s; yy=(y*c-x*s)*2.36
    r=np.hypot(xx,yy); phi=np.arctan2(yy,xx)
    cloud=noise(5)*.6+noise(13)*.45+noise(25)*.38+noise(60)*.21+noise(160)*.12+noise(520)*.10
    t=phi-3.2*np.log1p(r*2.35)+.42*cloud
    arm=(.5+.5*np.cos(3*t))**5
    haze=(.5+.5*np.cos(3*t-.76))**6
    radial=np.exp(-r*r*1.75)
    a=layer((7,8,27),np.ones_like(r))+layer((25,16,50),np.exp(-r*r*.43))
    a+=layer((55,57,119),radial*(.54+1.32*arm)*np.exp(1.7*cloud))
    a+=layer((81,36,84),radial*np.maximum(0,.35+cloud)*(.26+haze))
    a+=layer((16,33,51),np.exp(-((x+.78)**2+(y-.4)**2)*3.3)*(.68+cloud))
    a+=layer((127,84,50),np.exp(-r*r*18)*(.92+cloud*.35))+layer((121,126,128),np.exp(-r*r*142))
    a*=1-(haze*radial*np.maximum(0,-cloud+.26)*.56)[...,None]
    stars=rng.uniform(-1,1,(5900,2)); radius=rng.weibull(1.5,26000)*.62
    theta=3.2*np.log1p(radius*2.35)+rng.choice([0,2*np.pi/3,-2*np.pi/3],len(radius))+rng.normal(0,.23,len(radius))
    u=np.cos(theta)*radius; v=np.sin(theta)*radius/2.36+rng.normal(0,.018,len(radius))
    field=np.array([u*c-v*s,u*s+v*c]).T
    img=dust(finish(a),np.vstack([stars,field]),len(stars)+len(field),True)
    img.save(path/'ob_sidus.webp',quality=94,method=5)
if __name__=='__main__': ocean();galaxy()
