"""From the project root, pass the Check251 ATLAS_OUTPUT directory and the HTML output file."""
import base64
import csv
import json
from pathlib import Path
import sys

source, output = map(Path, sys.argv[1:3])
resources = Path('app/src/main/res/drawable-nodpi')
images, tracks = [], []
for mode, layer in [('ocean', 'current'), ('galaxy', 'sidus')]:
    texture = (resources / f'ob_{layer}.webp').read_bytes()
    images.append('data:image/webp;base64,' + base64.b64encode(texture).decode())
    data = [[round(float(p), 6) for p in row] for row in csv.reader((source / f'{mode}.csv').read_text().splitlines())]
    assert len(data) == 120 and all(len(row) == 44 and all(0 <= p <= 1 for p in row) for row in data)
    tracks.append(data)
html = '''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover"><meta name="color-scheme" content="dark"><title>来信 · 记忆图动效预览</title>
<style>
*{box-sizing:border-box}body{margin:0;background:radial-gradient(ellipse at top,#112438,#060a15 75%);color:#f4f6ff;min-height:100svh;font:15px/1.6 system-ui,sans-serif;display:grid;place-items:center}main{width:min(100%,610px);padding:20px 16px 36px}header,nav,.toolbar,footer{display:flex;align-items:center;justify-content:space-between;gap:8px}header{padding:0 4px 14px}header strong{font-size:21px;font-weight:550;letter-spacing:.06em}small,footer{font-size:12px;color:#afbdd7}button{cursor:pointer;color:inherit;min-height:42px;font:inherit;border:0;background:transparent;padding:6px 13px;border-radius:22px}nav{padding:4px;background:#f7fdff0a;border:1px solid #f7fdff18;border-radius:28px;margin:0 0 16px}nav button{flex:1}button[aria-pressed=true]{background:#d8f9fc;color:#132330}body.space button[aria-pressed=true]{background:#e4dafc}#stage{position:relative;border-radius:29px;overflow:hidden;aspect-ratio:1.06;isolation:isolate;box-shadow:0 20px 45px #0003;background:#0b1d30}#stage img,canvas,.shade{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}.shade{background:linear-gradient(#0307205f,#00072010,#020b1d24,#050c23b0)}.toolbar{position:absolute;inset:10px 14px auto 20px;font-size:13px}.toolbar span{font-size:11px;letter-spacing:3px}.toolbar button{background:#04101f44}.caption{position:absolute;bottom:16px;left:20px;pointer-events:none;font-size:13px;color:#e2ebff}.caption strong{display:block;font-size:clamp(21px,5vw,29px);font-weight:450;color:white}.caption span{font-size:12px}canvas{cursor:crosshair}footer{padding:14px 5px 0;flex-wrap:wrap}#names{margin-top:10px;display:flex;flex-wrap:wrap;gap:6px}#names button{font-size:13px;background:#e3eaff10;border-radius:14px;min-height:36px}#names button[aria-pressed=true]{color:#ffebaf;background:#5f4b2870}#names button:focus-visible{outline:2px solid white}p{font-size:12px;color:#a1aec7;margin:18px 5px 0}
</style><main><header><strong>来信　外置记忆</strong><small>2.5.1　/　动效示意</small></header>
<nav><button aria-pressed="true">记忆海洋</button><button aria-pressed="false">记忆银河</button></nav>
<div id="stage"><img id="bg" alt=""><div class="shade"></div><canvas width="1060" height="1000" aria-label="记忆概念关系示例，可在下方选择节点"></canvas><div class="toolbar"><span>TIDAL</span><button id="motion">静止</button></div><div class="caption" aria-live="polite"><strong>记忆海洋</strong><span>22 个概念 · 21 条关联 · 点亮一个节点</span></div></div>
<footer><span>概念列表</span><span>模拟数据 · 离线预览</span></footer><div id="names"></div><p>使用来信的原图和两组 120 帧布局坐标。网页重绘了光效和控件，实际画面以 Android 应用为准。此页无需登录，不连接 OB。</p></main>
<script>
const images=__IMAGES__,tracks=__TRACKS__,names='夏天 海边 旅行 晚风 潮汐 贝壳 日落 车站 旧相机 地图 夜航 萤火虫 温柔 玻璃瓶 回音 白帆 浪花 风铃 灯塔 照片 初见 明信片'.split(' ');
const $=s=>document.querySelector(s),canvas=$('canvas'),ctx=canvas.getContext('2d'),tabs=[...document.querySelectorAll('nav button')],tau=2*Math.PI;
let mode=0,focus=-1,phase=.16,live=!matchMedia('(prefers-reduced-motion: reduce)').matches,last=0,points=[];
const particles=Array.from({length:142},(_,i)=>[i*.754877666%1,(i+.1)*.56984029%1,(i*.61803398875)%1,i*1.67]);
const parent=i=>Math.floor((i-1)/3);
function select(i){focus=i;$('.caption strong').textContent=i<0?tabs[mode].textContent:names[i];$('.caption span').textContent=i<0?'22 个概念 · 21 条关联 · 点亮一个节点':`与 ${names.filter((_,j)=>j===parent(i)||parent(j)===i).join('、')} 关联`;[...$('#names').children].forEach((b,k)=>b.setAttribute('aria-pressed',String(k===i)));draw()}
function change(k){mode=k;document.body.classList.toggle('space',!!k);tabs.forEach((b,i)=>b.setAttribute('aria-pressed',String(i===k)));$('#bg').src=images[k];$('.toolbar span').textContent=k?'SIDEREAL':'TIDAL';select(focus)}
names.forEach((name,i)=>{const b=document.createElement('button');b.textContent=name;b.onclick=()=>select(i===focus?-1:i);$('#names').append(b)});tabs.forEach((b,i)=>b.onclick=()=>change(i));
canvas.onclick=ev=>{let b=canvas.getBoundingClientRect(),x=(ev.clientX-b.left)*1060/b.width,y=(ev.clientY-b.top)*1000/b.height,nearest=-1,d=70;points.forEach(([a,b],i)=>{let r=Math.hypot(x-a,y-b);if(r<d){d=r;nearest=i}});select(nearest===focus?-1:nearest)};
function dot(x,y,r,c,a){ctx.globalAlpha=a;ctx.fillStyle=c;ctx.beginPath();ctx.arc(x,y,r,0,tau);ctx.fill()}
function line(x,y,a,b,c,w,alpha){ctx.globalAlpha=alpha;ctx.strokeStyle=c;ctx.lineWidth=w;ctx.beginPath();ctx.moveTo(x,y);ctx.lineTo(a,b);ctx.stroke()}
function draw(){const t=phase*tau,v=phase*120,lo=Math.floor(v)%120,p=tracks[mode][lo],q=tracks[mode][(lo+1)%120],k=v%1;const at=i=>p[i]*(1-k)+q[i]*k;
points=names.map((_,i)=>[1060*at(i*2),1000*at(i*2+1)]);const pal=mode?['#ffcf99','#b1cdff','#e3bdff','#ffc5df']:['#62f5e0','#88d7ff','#acaeff','#79f4ff'];ctx.clearRect(0,0,1060,1000);
$('#bg').style.transform=`translate(${1.6*Math.cos(t)}%,${1.4*Math.sin(t)}%) scale(${1.07+.016*Math.sin(t)}) rotate(${mode?1.6*Math.sin(t):0}deg)`;
if(!mode)for(let i=0;i<14;i++){const h=690+9*i;ctx.beginPath();ctx.moveTo(-106,h+70*Math.sin(t+.08*i));ctx.bezierCurveTo(403,450+70*Math.cos(t+i*.08),625,970-13*i,1166,h-80*Math.cos(t+i*.12));ctx.lineWidth=1.7;ctx.globalAlpha=.048+.032*Math.cos(2*t+i*.25);ctx.strokeStyle='#96f6f5';ctx.stroke()}
particles.slice(0,mode?142:79).forEach(([x,y,r,f])=>{const j=mode?y:(y+1-phase)%1;dot(1060*(x+.018*Math.sin(t+f)),1000*j,1+3.2*r*r,mode?'white':'#91fafa',(.48+.4*Math.sin(t*4+f))*(mode?1:Math.sin(Math.PI*j)))});
for(let i=1;i<22;i++){const j=parent(i),[x,y]=points[i],[a,b]=points[j],on=focus===i||focus===j,u=(x+a)/2+(mode?0:(y-b)*.09),w=(y+b)/2+(mode?0:(a-x)*.09);ctx.beginPath();ctx.moveTo(x,y);ctx.quadraticCurveTo(u,w,a,b);ctx.strokeStyle=on?'#ffefbc':mode?'#dbceff':'#83f6ff';ctx.globalAlpha=on?.9:focus<0?.32:.075;ctx.lineWidth=on?4:1.85;ctx.stroke();if(on||(focus<0&&i%6===1)){const f=(phase*3+i*.287)%1,g=1-f;dot(g*g*x+2*g*f*u+f*f*a,g*g*y+2*g*f*w+f*f*b,4,'white',on?.9:.5)}}
points.forEach(([x,y],i)=>{const on=i===focus,active=focus<0||on||parent(i)===focus||i===parent(focus),alpha=active?1:.3,c=on||!i?'#ffdf99':pal[i%4],r=(on?1.55:1)*Math.min(8,3.2+1.05*Math.log(201-i))*2.6,glow=4.3*r*(.85+.15*Math.sin(3*t+i)),gr=ctx.createRadialGradient(x,y,0,x,y,glow);gr.addColorStop(0,c+'ca');gr.addColorStop(.5,c+'32');gr.addColorStop(1,c+'00');dot(x,y,glow,gr,.8*alpha);dot(x,y,r,c,alpha);dot(x,y,.56*r,'white',alpha);if(!mode||on){ctx.globalAlpha=.52*alpha;ctx.beginPath();ctx.arc(x,y,r*1.6,0,tau);ctx.lineWidth=2;ctx.strokeStyle=c;ctx.stroke()}if(on||(mode&&i%4===0)||!i){line(x,y-r*2.5,x,y+r*2.5,'white',1.9,alpha*.8);line(x-r*1.9,y,x+r*1.9,y,'white',1.9,alpha*.8)}})}
function frame(ts){if(live){phase=(phase+Math.min(100,ts-(last||ts))/(mode?36000:24000))%1;draw();last=ts;requestAnimationFrame(frame)}}
$('#motion').onclick=()=>{live=!live;$('#motion').textContent=live?'静止':'流动';last=0;if(live)requestAnimationFrame(frame)};$('#motion').textContent=live?'静止':'流动';change(0);if(live)requestAnimationFrame(frame);
</script></html>'''
output.write_text(html.replace('__IMAGES__',json.dumps(images)).replace('__TRACKS__',json.dumps(tracks,separators=(',',':'))))
