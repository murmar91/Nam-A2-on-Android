#!/usr/bin/env python3
"""Controlli sulle tavole generate: python3 controlla.py [it|en]. Collegamenti, scritte tagliate, comandi coperti, parole."""
import os, re, sys, json
import testi, build
from pagine import capitoli

JS = '''()=>{const app=document.querySelector('.app').getBoundingClientRect(),out={tagli:[],card:null,hl:[],fuori:[]};
const card=document.querySelector('.card');if(card){const r=card.getBoundingClientRect();out.card=[r.x-app.x,r.y-app.y,r.width,r.height];const t=card.querySelector('.tag').getBoundingClientRect();out.tag=[t.x-app.x,t.y-app.y,t.width,t.height]}
document.querySelectorAll('.card *,.cel,.cel *,.via,.tag').forEach(e=>{if(e.className!='ctop'&&e.scrollWidth>e.clientWidth+1&&e.clientWidth>0&&getComputedStyle(e).display!='inline')out.tagli.push((e.className||e.tagName)+': '+e.textContent.trim().slice(0,40)+' '+e.scrollWidth+'>'+e.clientWidth)});
document.querySelectorAll('.mock .btn,.mock .chip,.mock .tn,.mock .key,.mock .wk').forEach(e=>{if(e.scrollWidth>e.clientWidth+2&&e.clientWidth>0)out.tagli.push('mock '+e.textContent.trim().slice(0,40)+' '+e.scrollWidth+'>'+e.clientWidth)});
document.querySelectorAll('.hl').forEach(e=>{const r=e.getBoundingClientRect();out.hl.push([r.x-app.x,r.y-app.y,r.width,r.height])});
document.querySelectorAll('.num').forEach(e=>{const r=e.getBoundingClientRect();out.hl.push([r.x-app.x,r.y-app.y,r.width,r.height,e.textContent])});
document.querySelectorAll('.card li i').forEach(e=>out.fuori.push(e.textContent));
if(document.querySelector('.app').scrollHeight>app.height+1)out.tagli.push('app più alta');
return out}'''


def area(a, b):
    return max(0, min(a[0] + a[2], b[0] + b[2]) - max(a[0], b[0])) * max(0, min(a[1] + a[3], b[1] + b[3]) - max(a[1], b[1]))


def main(lang):
    d = os.path.join(build.QUI, '..', lang)
    order = json.load(open(f'{d}/canvas.json'))['order']
    err, parole, peso = 0, 0, 0
    testi.lingua = lang
    with build.Browser() as br:
        for f in order:
            s = open(f'{d}/{f}', encoding='utf-8').read()
            peso += len(s)
            W, H = map(int, re.search(r'"width":(\d+),"height":(\d+)', s).groups())
            for h in re.findall(r'href="([^"]+\.dc\.html)"', s):
                if not os.path.exists(f'{d}/{h}'):
                    err += 1; print(f, 'collegamento rotto', h)
            if 'data-t=' in s or '{{' in s.split('<script type="text/x-dc"')[0]:
                err += 1; print(f, 'resti di segnaposto')
            br.misura(s, W, H)
            r = br.pg.evaluate(JS)
            for t in r['tagli']:
                err += 1; print(f, 'tagliato →', t)
            if r['card']:
                tag = r['tag']
                for x in r['hl']:
                    c = (area(x, r['card']) + area(x, tag)) / (x[2] * x[3])
                    if c > .04:
                        err += 1; print(f, f'coperto dal riquadro per il {c:.0%}', [round(v) if not isinstance(v, str) else v for v in x])
                sullo = {x[4] for x in r['hl'] if len(x) == 5}
                manca = [n for n in r['fuori'] if n not in sullo]
                if sullo and manca:
                    print(f, 'passi senza numero sullo schermo:', manca)
                if r['card'][3] > 300 or r['card'][1] < 0:
                    print(f, 'riquadro alto', round(r['card'][3]))
            t = re.search(r'<section class="card".*?</section>', s, re.S)
            if t:
                x = re.sub(r'<div class="foot">.*', '', t.group(0), flags=re.S)
                x = re.sub(r'<li><i>\d</i>', ' ', re.sub(r'<div class="tag".*?</div>', ' ', x))
                parole += len(re.findall(r'\w+', re.sub(r'<[^>]+>', ' ', x)))
    # Avanti e Indietro percorrono le pagine nell'ordine
    pag = [f for f in order if f != 'Main.dc.html']
    for i, f in enumerate(pag):
        s = open(f'{d}/{f}', encoding='utf-8').read()
        a = re.search(r'class="next" href="([^"]+)"', s)[1]; b = re.search(r'class="back" href="([^"]+)"', s)[1]
        if a != (pag[i + 1] if i + 1 < len(pag) else 'Main.dc.html') or b != (pag[i - 1] if i else 'Main.dc.html'):
            err += 1; print(f, 'ordine', a, b)
    print(f'{lang}: {len(pag)} pagine + indice, {parole} parole, {peso // 1024} KB, problemi {err}')


for l in sys.argv[1:] or ('it', 'en'):
    main(l)
