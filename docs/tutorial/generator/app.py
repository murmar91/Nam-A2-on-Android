#!/usr/bin/env python3
"""Il tutorial dentro l'app Android: python3 app.py -> app/src/main/assets/tutorial/it.html ed en.html.

Un file per lingua con tutte le pagine (le stesse di build.py) e l'indice; lo apre TutorialScreen.kt in una WebView, senza rete.
Le pagine stanno in <template>: se ne disegna una alla volta. Con lo schermo nello stesso verso della pagina si vede la tavola
com'è, ingrandita; nell'altro verso la schermata si rimpicciolisce e il riquadro le va accanto (o sotto), a grandezza leggibile.
La X dell'indice va a ./chiudi: la prende l'app e chiude. Con ?salta (primo accesso) c'è anche «Salta», nell'indice e in ogni pagina.
"""
import html, os, re
import build, kit, largo, testi
from build import ico
from kit import CSS, CSS_TUT, DARK, INK
from pagine import capitoli

OUT = os.path.join(testi.REPO, 'app/src/main/assets/tutorial')

FONT = ''.join(f"@font-face{{font-family:'{n}';font-weight:100 900;src:url(../fonts/{f})}}\n" for n, f in build.FAM.values())

CSS_APP = '''
html,body{height:100%;overflow:hidden}
body{color:#EFE3C4;-webkit-tap-highlight-color:transparent;-webkit-user-select:none;user-select:none;-webkit-text-size-adjust:none}
[hidden]{display:none!important}
#pag{position:absolute;inset:0}
#foto{position:absolute;overflow:hidden}
#foto>.app{position:absolute;transform-origin:0 0}
#fuori{position:absolute;transform-origin:0 0;font-family:'Atkinson Hyperlegible Next',Verdana,sans-serif;font-size:14px;line-height:1.35}
#fuori *{box-sizing:border-box}#fuori a{color:inherit;text-decoration:none}
#fuori .card{position:relative}
#indice{position:absolute;inset:0;overflow-y:auto;font-family:'Atkinson Hyperlegible Next',Verdana,sans-serif}
#indice a{color:inherit;text-decoration:none}
.in{box-sizing:border-box;min-height:100%;max-width:560px;margin:0 auto;padding:10px 14px 14px;display:flex;flex-direction:column;gap:16px}
.in *{box-sizing:border-box}
.cima{display:flex;align-items:flex-start;gap:12px}
.cima>div{margin-right:auto}.cima .via{display:none}
.cima p{margin:5px 0 0;font-size:15.5px;line-height:21px}
.cima .x{flex:none;width:48px;height:48px;border-radius:50%;display:flex;align-items:center;justify-content:center}
.gruppi{flex:1;display:flex;flex-direction:column;gap:16px}
.gr{flex:1;display:flex;flex-direction:column;gap:8px;max-height:260px}
.gr.due{flex:2;max-height:360px}
.gg{flex:1;display:grid;grid-template-columns:repeat(3,minmax(0,1fr));grid-auto-rows:minmax(84px,1fr);gap:10px}
.cel{border:1.5px solid #000;border-radius:12px;padding:10px 4px 9px 9px;display:flex;flex-direction:column;justify-content:space-between;box-shadow:3px 3px 7px #000000E6,-3px -3px 7px #FFE9B014}
.cel.lar{grid-column:span 2}
.cn{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 36;font-weight:800;font-size:min(17.5px,4.1vw);line-height:20px;letter-spacing:0;text-transform:uppercase}
.cp{font-size:13px;line-height:16px;font-weight:700;white-space:nowrap}
.via{flex:none;height:54px;border-radius:27px;display:flex;align-items:center;justify-content:center;gap:10px;background:linear-gradient(180deg,#E3C47A,#CBA44F,#B48C3C);border:1.5px solid #F3ECD8;color:#15110A!important;font-size:17px;font-weight:800;box-shadow:3px 3px 7px #000000E6}
/* «Salta»: solo al primo accesso (?salta) */
.salta{display:none}
.primo .cima .salta{display:flex;align-items:center;height:48px;padding:0 20px;border-radius:24px;font-size:16px;font-weight:700;white-space:nowrap}
.primo .cima .x{display:none}
.primo .card .salta{display:flex;position:absolute;right:14px;top:-17px;height:32px;align-items:center;padding:0 14px;border-radius:16px;background:#15110A;color:#EFE3C4!important;border:1.5px solid #EFE3C4;font-size:14.5px;line-height:1;font-weight:700}
.primo .card .salta::after{content:"";position:absolute;inset:-9px -10px -5px}
a:active{filter:brightness(1.15)}
a:focus-visible{outline:3px solid #E0443A;outline-offset:2px}
@media (min-width:700px) and (orientation:portrait){.in{max-width:680px;gap:26px;padding-top:26px}.gruppi{gap:26px}.cn{font-size:23px;line-height:26px}.cp{font-size:16px;line-height:20px}.cima p{font-size:19px;line-height:26px}.gr .sub{font-size:21px;line-height:24px}}
@media (orientation:landscape){
.in{max-width:1100px;gap:10px}
.gruppi{flex-direction:row;gap:18px}.gr,.gr.due{max-height:440px}.gr{flex:1 1 0}.gr.due{flex:1.7 1 0}
.gg{grid-template-columns:minmax(0,1fr);grid-auto-rows:minmax(40px,1fr);gap:7px}.cel{padding:5px 9px;flex-direction:row;align-items:center}.cn{font-size:16.5px;line-height:18px}.gr{gap:6px}.gr.due .gg{grid-template-columns:repeat(2,minmax(0,1fr))}
.cel.lar{grid-column:auto}.in>.via{display:none}.cima .via{display:flex;height:48px;padding:0 24px}
}
@media (min-height:600px) and (orientation:landscape){.in{gap:24px;padding:26px 24px}.cel{padding:14px;flex-direction:column;align-items:flex-start}.cn{font-size:24px;line-height:27px}.cp{font-size:16px;line-height:20px}.gr .sub{font-size:21px;line-height:24px}.gr,.gr.due{max-height:none}}
'''

JS = '''
if(location.search==='?salta')document.documentElement.classList.add('primo');
const $=i=>document.getElementById(i),pag=$('pag'),foto=$('foto'),fuori=$('fuori'),indice=$('indice'),largoCss=$('largo');
let ora='Main',card=null,stile='';
function apri(id){
  const t=$('t-'+id);
  ora=t?id:'Main';
  foto.textContent='';fuori.textContent='';card=null;
  indice.hidden=!!t;pag.hidden=!t;
  if(!t)return;
  foto.appendChild(t.content.cloneNode(true));
  largoCss.disabled=t.dataset.w==='390';
  card=foto.querySelector('.card');stile=card.getAttribute('style');
  posa();
}
function posa(){
  if(!card)return;
  const t=$('t-'+ora),w=+t.dataset.w,h=+t.dataset.h,W=innerWidth,H=innerHeight,app=foto.querySelector('.app');
  // le tavole in verticale hanno in cima e in fondo il posto delle barre di Android, che qui non serve
  const su=h>w?22:0;let alta=h>w?h-su-14:h;
  const metti=(k,x,y)=>{foto.style.cssText=`left:${x}px;top:${y}px;width:${w*k}px;height:${alta*k}px`;app.style.transform=`scale(${k}) translateY(${-su}px)`};
  if((w>h)===(W>H)){
    if(card.parentNode!==app)app.appendChild(card);
    card.setAttribute('style',stile);
    const k=Math.min(W/w,H/alta);
    metti(k,(W-w*k)/2,(H-alta*k)/2);
    return;
  }
  // schermo nell'altro verso: riquadro fuori dalla schermata
  fuori.appendChild(card);
  const lar=w>h?390:350,kc=(W>H?Math.min(1.35,Math.max(1,H/620)):Math.min(1.6,Math.max(1,W/480)));
  if(W>H){
    // si taglia la parte sotto l'ultimo comando evidenziato: la schermata viene più grande
    let giu=540;
    foto.style.cssText='left:0;top:0';app.style.transform='none';
    foto.querySelectorAll('.hl,.num,.fin').forEach(e=>giu=Math.max(giu,e.offsetTop+e.offsetHeight+16));
    const taglio=giu<700;alta=taglio?giu-su:alta;
    const lc=Math.min(lar,(W-32)*.5/kc),k=Math.min(H/alta,(W-lc*kc-48)/w,1.25);
    card.setAttribute('style',`width:${lc}px`);
    const tot=w*k+24+lc*kc,x=(W-tot)/2;
    metti(k,x,(H-alta*k)/2);
    if(taglio)foto.style.cssText+=';-webkit-mask-image:linear-gradient(#000 93%,transparent)';
    const s=Math.min(kc,(H-24)/(card.offsetHeight+16));
    fuori.style.cssText=`left:${x+w*k+24}px;top:${(H-card.offsetHeight*s)/2+6}px;transform:scale(${s})`;
  }else{
    const k=W/w,lc=Math.min(W/kc-24,460);
    card.setAttribute('style',`width:${lc}px`);
    const hc=card.offsetHeight*kc,tot=alta*k+36+hc,y=Math.max(0,(H-tot)/2);
    metti(k,0,y);
    fuori.style.cssText=`left:${(W-lc*kc)/2}px;top:${y+alta*k+36}px;transform:scale(${kc})`;
  }
}
// Indietro di Android: dalle pagine all'indice; false = si era già lì, l'app chiude
function indietro(){if(ora==='Main')return false;apri('Main');return true}
document.addEventListener('click',e=>{
  const a=e.target.closest('a'),v=a&&a.getAttribute('href');
  if(!v||v[0]!=='#')return;
  e.preventDefault();apri(v.slice(1));
});
addEventListener('resize',posa);
document.fonts.ready.then(posa);
'''


def salta(cl=''):
    return f'<a class="salta{cl}" href="chiudi" aria-label="{testi.L("Salta il tutorial", "Skip the tutorial")}">{testi.L("Salta", "Skip")}</a>'


def rif(x):
    return re.sub(r'href="([\w-]+)\.dc\.html"', r'href="#\1"', x)


def indice(caps):
    L = testi.L
    gruppi = [(L('Per iniziare', 'Get started'), caps[:3]), (L('Per suonare', 'Play'), caps[3:6]), (L('Quando ti serve', 'When you need it'), caps[6:])]
    out = ''
    for nome, cc in gruppi:
        celle = ''
        for c in cc:
            col = c['colore']
            grad = f'linear-gradient(180deg,{kit.mix(col, "#FFFFFF", .14)},{col} 30%,{col} 60%,{kit.mix(col, "#000000", .14)})'
            celle += (f'<a class="cel{" lar" if c["largo"] else ""}" href="#{c["id"]}-1" style="background:{grad};color:{c["ink"]}"><span class="cn">{c["nome"]}</span>'
                      f'<span class="cp">{len(c["pagine"])} {L("passi", "steps")}</span></a>')
        out += f'<div class="gr{" due" if len(cc) > 3 else ""}"><div class="sub">{nome}</div><div class="gg">{celle}</div></div>'
    via = f'<a class="via" href="#{caps[0]["id"]}-1">{L("Inizia", "Start")} {ico("next", 15, DARK)}</a>'
    return (f'<div class="in"><div class="cima"><div><div class="pt">Tutorial</div><p>{L("Scegli cosa vedere.", "Pick what to see.")}</p></div>{via}'
            f'<a class="x rz" href="chiudi" aria-label="{build.AVANTI[testi.lingua][3]}">{ico("close", 22, INK, 2.4)}</a>{salta(" rz")}</div>'
            f'<div class="gruppi">{out}</div>{via}</div>')


def scrivi(lang, br):
    testi.lingua = lang
    caps = capitoli()
    tpl = ''
    for c, i, p, w, h, _, sotto, card in build.pagine(caps, br):
        tpl += (f'<template id="t-{c["id"]}-{i}" data-w="{w}" data-h="{h}"><div class="app" style="width:{w}px;height:{h}px">{rif(sotto)}{rif(card).replace('</section>', salta() + '</section>')}</div></template>\n')
    os.makedirs(OUT, exist_ok=True)
    doc = f'''<!doctype html>
<!-- Generato da docs/tutorial/generator/app.py: non modificare a mano -->
<html lang="{lang}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<title>Tutorial</title>
<style>{FONT}{CSS}{CSS_TUT}{CSS_APP}</style>
<style id="largo">{largo.CSS_LARGO}{build.CSS_CARD_LARGO}</style>
</head>
<body>
<div class="tex"></div>
<main id="indice">{indice(caps)}</main>
<div id="pag" hidden><div id="foto"></div><div id="fuori"></div></div>
{tpl}<script>{JS}</script>
</body>
</html>
'''
    doc = '\n'.join(r.rstrip() for r in doc.split('\n'))
    open(f'{OUT}/{lang}.html', 'w', encoding='utf-8').write(doc)
    print(lang, tpl.count('<template'), 'pagine,', len(doc.encode()) // 1024, 'KB')


if __name__ == '__main__':
    with build.Browser() as br:
        for l in ('it', 'en'):
            scrivi(l, br)
