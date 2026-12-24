#!/usr/bin/env python3
"""Genera il tutorial: python3 build.py [it|en|tutte] -> ../it e ../en (tavole .dc.html e canvas.json).

Ogni pagina si disegna due volte: la prima misura nel browser dove stanno i comandi (data-t), la seconda ci mette attorno velo,
riquadro, numero e gesto. Così i segni cadono giusti in tutte e due le lingue, anche quando le scritte cambiano larghezza.
Serve Playwright con Chromium. I caratteri arrivano da Google Fonts, o da FONT_DIR se c'è una copia dei .ttf.
"""
import json, os, re, sys, html
from playwright.sync_api import sync_playwright
import testi, kit, largo
from kit import CSS, CSS_TUT, DARK, ico
from pagine import capitoli

QUI = os.path.dirname(os.path.abspath(__file__))
FONT_DIR = os.environ.get('FONT_DIR') or os.path.join(testi.REPO, 'app/src/main/assets/fonts')  # scripts/fetch_fonts.sh
FAM = {'bs': ('Big Shoulders', 'BigShoulders-Variable.ttf'), 'bss': ('Big Shoulders Stencil', 'BigShouldersStencil-Variable.ttf'), 'ah': ('Atkinson Hyperlegible Next', 'AtkinsonHyperlegibleNext-Variable.ttf')}
LINK = ''.join(f'<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family={f}&amp;display=swap">' for f in
               ('Atkinson+Hyperlegible+Next:wght@400..800', 'Big+Shoulders:opsz,wght@10..72,600..900', 'Big+Shoulders+Stencil:opsz,wght@10..72,800..900'))

VELO = .5
AVANTI = {'it': ('Avanti', 'Indietro', 'Fine', 'Chiudi il tutorial', 'passo %d di %d'), 'en': ('Next', 'Back', 'Finish', 'Close the tutorial', 'step %d of %d')}


def tavola(titolo, w, h, corpo, css):
    lang = testi.lingua
    return f'''<!doctype html>
<html lang="{lang}">
<head>
<meta charset="utf-8">
<title>{html.escape(titolo)}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
{LINK}
<style>{css}</style>
</helmet>
<div class="app" style="width:{w}px;height:{h}px">{corpo}</div>
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{{"$preview":{{"width":{w},"height":{h}}}}}'>
class Component extends DCLogic {{
  renderVals() {{ return {{}}; }}
}}
</script>
</body>
</html>
'''


# ------------------------------------------------------------------ segni

def _rr(x, y, w, h, r):
    r = max(0, min(r, w / 2, h / 2))
    f = lambda v: f'{v:.1f}'.rstrip('0').rstrip('.')
    return (f'M{f(x+r)} {f(y)}h{f(w-2*r)}a{f(r)} {f(r)} 0 0 1 {f(r)} {f(r)}v{f(h-2*r)}a{f(r)} {f(r)} 0 0 1 {f(-r)} {f(r)}h{f(-(w-2*r))}'
            f'a{f(r)} {f(r)} 0 0 1 {f(-r)} {f(-r)}v{f(-(h-2*r))}a{f(r)} {f(r)} 0 0 1 {f(r)} {f(-r)}z')


def dito(g, x, y):
    if g == 'tap2':
        dentro = '<b></b><u></u>'
    elif g == 'drag':
        dentro = '<svg width="22" height="84" viewBox="0 0 22 84" style="margin:-42px 0 0 -11px" aria-hidden="true"><g fill="none" stroke-linecap="round" stroke-linejoin="round"><path d="M4 11L11 4L18 11M4 73L11 80L18 73" stroke="#15110A" stroke-width="7"/><path d="M4 11L11 4L18 11M4 73L11 80L18 73" stroke="#FFF9EB" stroke-width="3.4"/></g></svg>'
    elif g == 'sposta':
        dentro = '<b></b><svg width="84" height="22" viewBox="0 0 84 22" style="margin:-11px 0 0 20px" aria-hidden="true"><g fill="none" stroke-linecap="round" stroke-linejoin="round"><path d="M8 11H72M64 4L72 11L64 18" stroke="#15110A" stroke-width="8"/><path d="M8 11H72M64 4L72 11L64 18" stroke="#FFF9EB" stroke-width="3.6"/></g></svg>'
    else:
        dentro = '<b></b>'
    return f'<div class="fin {"hold" if g == "sposta" else g}" style="left:{x:.0f}px;top:{y:.0f}px" aria-hidden="true">{dentro}<i></i></div>'


def segni(pag, pos, W, H, avanti):
    """Velo con i fori, riquadri, numeri, dita."""
    fori, sopra = '', ''
    gia = []  # fori già fatti: uno dentro l'altro si richiuderebbe (evenodd)
    for m in pag['segni']:
        chi = m['t'].split('+')
        if any(c not in pos for c in chi):
            raise SystemExit(f'{pag["titolo"]}: comando {m["t"]} non trovato ({sorted(pos)})')
        px, py = m['pad'] if isinstance(m['pad'], (tuple, list)) else (m['pad'], m['pad'])
        if len(chi) == 2:  # fra due comandi: solo numero e gesto, nel mezzo
            a, z = pos[chi[0]], pos[chi[1]]
            cx = (a[0] + a[2] + z[0]) / 2
            cy = a[1] + a[3] * m['gy']
            sopra += dito(m['g'], cx - 30, cy) + (f'<span class="num" style="left:{cx-30-14:.0f}px;top:{cy-52:.0f}px">{m["n"]}</span>' if m['n'] else '')
            continue
        x, y, w, h = pos[m['t']]
        x, y, w, h = x - px, y - py, w + 2 * px, h + 2 * py
        # il riquadro resta dentro lo schermo
        x2, y2 = min(x + w, W - 3), min(y + h, H - 3)
        x, y = max(x, 3), max(y, 3)
        w, h = x2 - x, y2 - y
        r = m['r'] if m['r'] is not None else 12
        r = min(r, w / 2, h / 2)
        if not any(a <= x + 1 and b <= y + 1 and a + c >= x + w - 1 and b + d >= y + h - 1 for a, b, c, d in gia):
            fori += _rr(x, y, w, h, r)
            gia.append((x, y, w, h))
        if m['solo']:
            sopra += dito(m['g'], x + w * m['gx'], y + h * m['gy']) if m['g'] else ''
            continue
        q = f'left:{x:.1f}px;top:{y:.1f}px;width:{w:.1f}px;height:{h:.1f}px;border-radius:{r:.1f}px'
        sopra += f'<div class="hl" style="{q}"></div>'
        if m['caldo']:
            sopra += f'<a class="hot" href="{avanti}" style="{q}" aria-label="{testi.L("Prova: tocca qui", "Try it: tap here")}"></a>'
        if m['n']:
            nx = x - 12 if 'l' in m['at'] else x + w - 16
            ny = y - 14 if 't' in m['at'] else y + h - 14
            nx, ny = min(max(nx, 4), W - 32), min(max(ny, 4), H - 32)
            for k, n in enumerate(m['n'] if isinstance(m['n'], tuple) else (m['n'],)):  # due passi sullo stesso comando
                sopra += f'<span class="num" style="left:{nx + 25*k:.0f}px;top:{ny:.0f}px">{n}</span>'
        if m['g']:
            sopra += dito(m['g'], x + w * m['gx'], y + h * m['gy'])
    if not pag['segni']:
        return ''
    return (f'<svg class="veil" width="{W}" height="{H}" viewBox="0 0 {W} {H}" aria-hidden="true"><path fill-rule="evenodd" fill="#0A0805" fill-opacity="{VELO}" d="M0 0H{W}V{H}H0z{fori}"/></svg>{sopra}')


def riquadro(cap, i, n, pag, indietro, avanti, dopo):
    av, ind, fine, chiudi, passo = AVANTI[testi.lingua]
    c = cap['colore']
    ink = cap['ink']
    corpo = f'<p>{pag["guida"]}</p>' if pag['guida'] else ''
    if len(pag['passi']) == 1 and not pag['guida']:
        corpo += f'<p>{pag["passi"][0]}</p>'
    elif pag['passi']:
        corpo += '<ol>' + ''.join(f'<li><i>{k}</i><span>{x}</span></li>' for k, x in enumerate(pag['passi'], 1)) + '</ol>'
    if pag['coda']:
        corpo += f'<p>{pag["coda"]}</p>'
    dots = ''.join(f'<i{" class=on" if k == i else ""}></i>' for k in range(1, n + 1)) if n > 1 else ''
    ultimo = i == n
    prossimo = f'{dopo}<span aria-hidden="true">›</span>' if ultimo and dopo else (fine if ultimo else av)
    if cap['largo']:
        dx = pag.get('dove') == 'dx'
        st = f'{"right:10px" if dx else "left:122px"};bottom:12px;width:{318 if dx else 286}px'
    else:
        st = 'left:12px;right:12px;bottom:112px'
    return (f'<section class="card" style="{st}" aria-label="{html.escape(cap["nome"])}, {passo % (i, n)}"><div class="tag" style="background:{c};color:{ink}">{cap["nome"]} <span>{i}/{n}</span></div>'
            f'<div class="ctop"><h1>{pag["titolo"]}</h1><a class="esc" href="Main.dc.html" aria-label="{chiudi}">{ico("close", 22, DARK, 2.4)}</a></div>{corpo}'
            f'<div class="foot"><div class="dots" aria-hidden="true">{dots}</div><a class="back" href="{indietro}">{ind}</a><a class="next" href="{avanti}">{prossimo}</a></div></section>')


# ------------------------------------------------------------------ indice

def indice(caps):
    L, S = testi.L, testi.S
    gruppi = [(L('Per iniziare', 'Get started'), caps[:3]), (L('Per suonare', 'Play'), caps[3:6]), (L('Quando ti serve', 'When you need it'), caps[6:])]
    out = ''
    for g, (nome, cc) in enumerate(gruppi):
        celle = ''
        for c in cc:
            ink = c['ink']
            grad = f'linear-gradient(180deg,{kit.mix(c["colore"], "#FFFFFF", .14)},{c["colore"]} 30%,{c["colore"]} 60%,{kit.mix(c["colore"], "#000000", .14)})'
            n = len(c['pagine'])
            largo_ = 'grid-column:span 2;' if c['largo'] else ''
            celle += (f'<a class="cel" href="{c["id"]}-1.dc.html" style="{largo_}background:{grad};color:{ink}"><span class="cn">{c["nome"]}</span><span class="cp">{n} {L("passi", "steps")}</span></a>')
        out += f'<div class="gr"><div class="sub">{nome}</div><div class="gg">{celle}</div></div>'
    css = '''
.idx{position:absolute;inset:32px 0 24px;display:flex;flex-direction:column;gap:16px;padding:14px 12px 12px}
.gr{display:flex;flex-direction:column;gap:9px}.gr .sub{padding-left:4px}
.gg{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px}
.cel{height:98px;border:1.5px solid #000;border-radius:12px;padding:10px 9px 9px 10px;display:flex;flex-direction:column;justify-content:space-between;box-shadow:3px 3px 7px #000000E6,-3px -3px 7px #FFE9B014}
.cn{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 36;font-weight:800;font-size:17px;line-height:20px;letter-spacing:.01em;text-transform:uppercase}
.cp{font-size:13px;line-height:16px;font-weight:700}
.via{flex:none;height:54px;border-radius:27px;display:flex;align-items:center;justify-content:center;gap:10px;background:linear-gradient(180deg,#E3C47A,#CBA44F,#B48C3C);border:1.5px solid #F3ECD8;color:#15110A!important;font-size:17px;font-weight:800;box-shadow:3px 3px 7px #000000E6}
'''
    corpo = (f'<div class="tex"></div><div class="idx">{kit.plate(False, True)}<div style="padding:0 4px"><div class="pt">Tutorial</div><div style="font-size:15px;line-height:21px;margin-top:5px;opacity:.9">{L("Fai i primi tre, poi scegli quello che ti serve.", "Do the first three, then pick what you need.")}</div></div>'
             f'<div class="col" style="flex:1;gap:16px;min-height:0">{out}</div><a class="via" href="{caps[0]["id"]}-1.dc.html">{L("Inizia", "Start")} {ico("next", 15, DARK)}</a></div>')
    return corpo, css


# ------------------------------------------------------------------ browser

class Browser:
    def __enter__(self):
        self.p = sync_playwright().start()
        self.b = self.p.chromium.launch()
        self.pg = self.b.new_context(viewport={'width': 390, 'height': 844}).new_page()
        self.doc = ''
        css = ''.join(f"@font-face{{font-family:'{n}';font-weight:100 900;src:url(http://t.local/f/{k}.ttf)}}" for k, (n, _) in FAM.items())

        def via(r):
            u = r.request.url
            if 'fonts.googleapis.com' in u or 'fonts.gstatic.com' in u:
                if not all(os.path.exists(f'{FONT_DIR}/{f}') for _, f in FAM.values()):
                    return r.continue_()  # senza copie locali i caratteri arrivano da Google
                return r.fulfill(status=200, content_type='text/css', headers={'access-control-allow-origin': '*'}, body=css)
            m = re.match(r'http://t\.local/f/(\w+)\.ttf', u)
            if m:
                return r.fulfill(status=200, content_type='font/ttf', headers={'access-control-allow-origin': '*'}, body=open(f'{FONT_DIR}/{FAM[m[1]][1]}', 'rb').read())
            if u.endswith('/x'):
                return r.fulfill(status=200, content_type='text/html; charset=utf-8', body=self.doc)
            return r.fulfill(status=200, body='')
        self.pg.route('**/*', via)
        return self

    def __exit__(self, *a):
        self.b.close()
        self.p.stop()

    def misura(self, doc, w, h):
        self.doc = doc
        self.pg.set_viewport_size({'width': w, 'height': h})
        self.pg.goto('http://t.local/x')
        self.pg.evaluate('document.fonts.ready')
        self.pg.wait_for_timeout(40)
        return self.pg.evaluate('''()=>{const o={};const a=document.querySelector('.app').getBoundingClientRect();
          document.querySelectorAll('[data-t]').forEach(e=>{const r=e.getBoundingClientRect();if(!(e.dataset.t in o)&&r.width)o[e.dataset.t]=[r.x-a.x,r.y-a.y,r.width,r.height]});return o}''')


def pulisci(x):
    return re.sub(r' data-t="[^"]*"', '', x)


def genera(lang, br, out):
    testi.lingua = lang
    caps = capitoli()
    os.makedirs(out, exist_ok=True)
    for f in os.listdir(out):
        if f.endswith('.dc.html') or f == 'canvas.json':
            os.remove(f'{out}/{f}')
    corpo, css = indice(caps)
    open(f'{out}/Main.dc.html', 'w', encoding='utf-8').write(tavola('Tutorial', 390, 844, pulisci(corpo), CSS + css + '.app a:focus-visible{outline:3px solid #E0443A;outline-offset:2px}\n'))
    for c, i, p, W, H, css, sotto, r in pagine(caps, br):
        open(f'{out}/{c["id"]}-{i}.dc.html', 'w', encoding='utf-8').write(tavola(f'{c["nome"]} {i} · {re.sub("<[^>]+>", "", p["titolo"])}', W, H, sotto + r, css))
    layout(caps, lang, out)
    return caps


CSS_CARD_LARGO = '.card h1{font-size:27px;line-height:28px}.card p,.card li{font-size:15px;line-height:20px}.card li>i{width:20px;height:20px;font-size:13px}.back,.next{height:44px}\n'


def pagine(caps, br):
    """Ogni pagina finita: capitolo, numero, pagina, misure, stile, schermata con i segni, riquadro."""
    fila = [(c, i, p) for c in caps for i, p in enumerate(c['pagine'], 1)]
    nome = lambda k: f'{fila[k][0]["id"]}-{fila[k][1]}.dc.html' if 0 <= k < len(fila) else 'Main.dc.html'
    for k, (c, i, p) in enumerate(fila):
        W, H = (780, 360) if c['largo'] else (390, 844)
        css = CSS + (largo.CSS_LARGO if c['largo'] else '') + CSS_TUT + (CSS_CARD_LARGO if c['largo'] else '')
        pos = br.misura(tavola('x', W, H, p['schermo'], css), W, H)
        cc = next((caps[j + 1]['nome'] for j, x in enumerate(caps[:-1]) if x is c), None)
        velo = segni(p, pos, W, H, nome(k + 1)) if p['segni'] else ''
        r = riquadro(c, i, len(c['pagine']), p, nome(k - 1), nome(k + 1), cc)
        yield c, i, p, W, H, css, f'<div class="mock" aria-hidden="true">{pulisci(p["schermo"])}</div>' + velo + p['sopra'], r


def layout(caps, lang, out):
    L = testi.L
    boards = {'Main.dc.html': dict(x=0, y=0, w=390, h=844, is_interactive=True, title=L('Indice', 'Index'))}
    note = {'legenda': dict(x=470, y=0, w=320, size='m', fill='orange', text=L(
        'Ogni riga è un capitolo. In Play «Avanti» scorre i passi, la X torna all’indice. I numeri sullo schermo sono quelli dei passi.',
        'Each row is a chapter. In Play, “Next” goes through the steps, the X returns to the index. Numbers on screen match the steps.'))}
    y = 1244
    for r, c in enumerate(caps, 1):
        w, h = (780, 360) if c['largo'] else (390, 844)
        for i, p in enumerate(c['pagine'], 1):
            boards[f'{c["id"]}-{i}.dc.html'] = dict(x=(i - 1) * (w + 80), y=y, w=w, h=h, is_interactive=True, title=re.sub('<[^>]+>', '', p['titolo']))
        note[f't{r}'] = dict(x=0, y=y - 300, text=f'{r} · {c["nome"]}', kind='title1', maxW=max(1330, len(c['pagine']) * (w + 80) - 80))
        y += h + 400
    json.dump({'v': 3, 'createdOnFiles': {'v': 1, 'at': '2026-11-19T12:00:00Z'}, 'title': 'Tutorial NAM A2 on Android', 'launch': {'view': 'canvas'},
               'pages': [], 'boards': boards, 'order': list(boards), 'notes': note, 'designSystems': []}, open(f'{out}/canvas.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)


if __name__ == '__main__':
    quali = sys.argv[1] if len(sys.argv) > 1 else 'tutte'
    with Browser() as br:
        for l in ('it', 'en') if quali == 'tutte' else (quali,):
            c = genera(l, br, os.path.join(QUI, '..', l))
            print(l, sum(len(x['pagine']) for x in c), 'pagine')
    if quali == 'tutte' and os.path.isdir(testi.RES):
        testi.salva()
