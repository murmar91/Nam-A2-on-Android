"""Pezzi dell'interfaccia di NAM A2 (skin Classic M), con le misure del codice Kotlin.

Ogni funzione restituisce HTML. t='nome' marca un comando: build.py ne misura il posto e ci mette attorno il riquadro.
"""
import math
from testi import S, L
import testi

INK, DARK, LIGHT = '#EFE3C4', '#15110A', '#F3ECD8'
GOLD, SEC = '#CAA24F', '#CDBF9D'

SMALTI = {  # nome -> (smalto, scritte)
    'gate': ('#6F7275', LIGHT), 'comp': ('#E07B1A', DARK), 'boost': ('#9A2F27', LIGHT), 'drive': ('#2F7D33', LIGHT),
    'nam': ('#CAA24F', DARK), 'eq': ('#B9B6AB', DARK), 'chorus': ('#2A9D8F', DARK), 'phaser': ('#6B3F9E', LIGHT),
    'delay': ('#F2E8CC', DARK), 'reverb': ('#7DB4DA', DARK), 'tremolo': ('#8C5A2B', LIGHT), 'wah': ('#C9302C', LIGHT),
    'pitch': ('#2B5FA8', LIGHT), 'rotary': ('#4E3424', LIGHT),
}
SCENE = ['#E5484D', '#F08C3A', '#E8C547', '#4CAF6E', '#3BB3B0', '#4C7DE0', '#9068D8', '#D85A9A']


def _rgb(h):
    return [int(h[i:i + 2], 16) for i in (1, 3, 5)]


def mix(a, b, t):
    return '#%02X%02X%02X' % tuple(round(x + (y - x) * t) for x, y in zip(_rgb(a), _rgb(b)))


def ink_su(h):
    """Inchiostro leggibile sul colore di una scena (sceneInk)."""
    r, g, b = [(c / 255 / 12.92 if c / 255 <= .04045 else ((c / 255 + .055) / 1.055) ** 2.4) for c in _rgb(h)]
    return DARK if .2126 * r + .7152 * g + .0722 * b > .35 else '#FFFFFF'


CSS = '''
body{margin:0;background:#15120D}
.app,.app *{box-sizing:border-box}
.app{position:relative;overflow:hidden;background:#15120D;color:#EFE3C4;font-family:'Atkinson Hyperlegible Next',Verdana,sans-serif;font-size:14px;line-height:1.35;font-variant-numeric:tabular-nums;-webkit-font-smoothing:antialiased}
.app a{color:inherit;text-decoration:none}
.app a:hover{color:inherit}
.mock{position:absolute;inset:0}
.tex{position:absolute;inset:0;pointer-events:none;background-image:radial-gradient(rgba(0,0,0,.5) .8px,transparent 1.1px),radial-gradient(rgba(255,255,255,.055) .7px,transparent 1px);background-size:4px 4px,4px 4px;background-position:2px 2px,0 0}
.scr{position:absolute;inset:32px 0 24px;display:flex;flex-direction:column;gap:14px;padding:14px 12px 12px}
.cnt{flex:1;min-height:0;position:relative;overflow:hidden;margin:-4px -12px 0;padding:4px 14px 0}
.col{display:flex;flex-direction:column}
.row{display:flex;align-items:center}
.el{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.bs{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 72;font-weight:800;text-transform:uppercase}
.pt{font-family:'Big Shoulders Stencil','Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 72;font-weight:900;font-size:40px;line-height:38px;letter-spacing:.02em;text-transform:uppercase;color:#CAA24F}
.sec{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 72;font-weight:800;font-size:25px;line-height:26px;letter-spacing:.035em;text-transform:uppercase;color:#CAA24F;white-space:nowrap}
.ct{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 72;font-weight:800;font-size:21px;line-height:23px;letter-spacing:.035em;text-transform:uppercase}
.sub{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 36;font-weight:700;font-size:16px;line-height:18px;letter-spacing:.06em;text-transform:uppercase;color:#CDBF9D}
.lbl{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:700;font-size:13.5px;line-height:16px;letter-spacing:.05em;text-transform:uppercase;opacity:.82;white-space:nowrap}
.nm{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 36;font-weight:800;letter-spacing:.02em}
.tn{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 36;font-weight:800;font-size:21px;line-height:22px;letter-spacing:.04em;text-transform:uppercase;white-space:nowrap}
.meta{font-weight:500;font-size:12.5px;line-height:16px;opacity:.75}
.hint{font-size:12px;line-height:16px;opacity:.72}
.rz{background:linear-gradient(135deg,#2E281F,#1A1611);border:1px solid #3B3427;box-shadow:3px 3px 7px #000000E6,-3px -3px 7px #FFE9B014}
.sk{background:#15120D;border:1px solid transparent;box-shadow:inset 2px 2px 4px #000000CC,inset -2px -2px 4px #FFFFFF10}
.pan{background:#1F1A12;box-shadow:5px 5px 12px #000000E6,-5px -5px 12px #FFE9B014}
.well{background:#2A241A;border-radius:22px}
.plate{background:linear-gradient(180deg,#E3C47A,#CBA44F,#B48C3C);border:1.5px solid #F3ECD8;border-radius:8px;box-shadow:3px 3px 7px #000000E6,-3px -3px 7px #FFE9B014;color:#15110A}
.key{height:30px;display:inline-flex;align-items:center;padding:0 12px;border:1px solid rgba(21,17,10,.6);border-radius:6px;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:13.5px;line-height:1;letter-spacing:.1em;white-space:nowrap}
.c44{width:44px;height:44px;display:flex;align-items:center;justify-content:center;flex:none}
.chip{display:inline-flex;flex:none;align-items:center;justify-content:center;gap:6px;height:36px;padding:0 14px;border-radius:18px;font-size:13px;font-weight:600;white-space:nowrap}
.chip.on,.btn.on{color:#CAA24F;font-weight:700}
.btn{display:inline-flex;flex:none;align-items:center;justify-content:center;gap:8px;height:44px;padding:0 20px;border-radius:22px;font-size:14px;font-weight:700;white-space:nowrap}
.pri{color:#CAA24F}
.rnd{display:flex;align-items:center;justify-content:center;flex:none;border-radius:50%;font-weight:600}
.sw{position:relative;flex:none;width:54px;height:30px;border-radius:15px}
.sw i{position:absolute;top:2px;left:2px;width:24px;height:24px;border-radius:50%;background:linear-gradient(135deg,#2E281F,#1A1611);box-shadow:2px 2px 5px #000000E6}
.sw.on i{left:26px;background:linear-gradient(135deg,#E0443A,#CAA24F)}
.bar{height:10px;border-radius:6px;padding:2px;position:relative}
.bar b{display:block;height:100%;border-radius:4px;background:linear-gradient(90deg,#CAA24F,#E0443A)}
.bar u{position:absolute;top:1px;bottom:1px;width:2px;background:#EFE3C4}
.led{display:block;position:relative;flex:none;width:var(--d);height:var(--d);border-radius:50%;background:#0C0A07;box-shadow:inset 0 0 0 calc(var(--d)*.07) #8D8F8C}
.led::after{content:"";position:absolute;inset:16%;border-radius:50%;background:radial-gradient(circle at 36% 32%,#6A3B36,#3A1A17 45%,#1C0B09)}
.led.on::after{background:radial-gradient(circle at 36% 32%,#FFC2B6,#E0443A 45%,#7E1610);box-shadow:0 0 10px #E0443A8C}
.dome{display:block;flex:none;width:34px;height:34px;border-radius:50%;border:2px solid #1A1712;background:radial-gradient(circle at 36% 27%,#FFFFFF,#D4D4CE 30%,#7D7F7C 60%,#3D3E3C 92%)}
.tile{position:relative;border-radius:12px;border:1.5px solid #000;display:flex;flex-direction:column;align-items:center;gap:2px;padding:9px 6px 8px;box-shadow:3px 3px 7px #000000E6,-3px -3px 7px #FFE9B014}
.tape{align-self:flex-start;display:inline-flex;align-items:center;gap:8px;height:24px;padding:0 9px 0 7px;border-radius:2px;background:#EFE3C4;color:#15110A;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:14px;letter-spacing:.04em;white-space:nowrap}
.kn{position:relative;flex:none;width:var(--s);height:var(--s)}
.kn svg{position:absolute;left:0;top:0;width:100%;height:100%;overflow:visible}
.kn i{position:absolute;inset:calc(20% - 2px);border-radius:50%;border:2px solid #000;background:radial-gradient(circle at 35% 30%,#54493B,#1D1913 44%,#080808 89%)}
.kn i::before{content:"";position:absolute;inset:0;border-radius:50%;background:linear-gradient(#F3ECD8,#F3ECD8) 50% 3px/3px 25% no-repeat;transform:rotate(var(--a))}
.kn i::after{content:"";position:absolute;inset:26.6%;border-radius:50%;background:conic-gradient(from 90deg,#ECD08A,#A98233 25%,#ECD08A 50%,#A98233 75%,#ECD08A);box-shadow:inset 0 0 0 1px #00000059}
.nav{flex:none;margin:0 4px;border-radius:30px;display:flex;align-items:center;justify-content:space-between;padding:8px}
.ni{flex:none;display:flex;align-items:center;justify-content:center;gap:8px;min-width:48px;height:48px;border-radius:24px;color:#EFE3C499}
.ni.on{padding:0 16px;background:#CAA24F26;border:1px solid #CAA24F40;color:#CAA24F}
.ni.on.ico{padding:0;width:48px}
.ni span{color:#EFE3C4;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:15px;letter-spacing:.06em;text-transform:uppercase;white-space:nowrap}
.dim{position:absolute;inset:0;background:#00000052}
.dlg{position:absolute;left:30px;right:30px;background:#2A241A;border-radius:28px;padding:24px;box-shadow:0 8px 24px #00000080}
.dlg .pt{font-size:32px;line-height:32px}
.tb{display:inline-flex;align-items:center;min-height:40px;padding:0 12px;font-size:14px;font-weight:700;color:#CAA24F;white-space:nowrap}
.fld{position:relative;height:56px;border:1px solid #CDBF9D80;border-radius:6px;display:flex;align-items:center;padding:0 16px;font-size:16px}
.fld em{position:absolute;left:12px;top:-8px;padding:0 4px;background:#2A241A;font-style:normal;font-size:12px;line-height:16px;color:#CDBF9D}
.dis{opacity:.42}
.app .w1{flex:1 1 0;min-width:0}
'''

# ------------------------------------------------------------------ comandi del tutorial (nastro, riquadri, gesti)

CSS_TUT = '''
.veil{position:absolute;inset:0;pointer-events:none}
.hl{position:absolute;pointer-events:none;border:2.5px solid #FFF3D0;box-shadow:0 0 0 2px #000000B3,0 0 18px 2px #FFDE8A73}
.num{position:absolute;z-index:3;width:28px;height:28px;border-radius:50%;background:#EFE3C4;color:#15110A;border:2px solid #15110A;display:flex;align-items:center;justify-content:center;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:900;font-size:16px;line-height:1;pointer-events:none}
.fin{position:absolute;z-index:2;width:48px;height:48px;margin:-24px 0 0 -24px;pointer-events:none}
.fin i{position:absolute;left:13px;top:13px;width:22px;height:22px;border-radius:50%;background:#FFF9EBE6;border:2px solid #15110ACC;box-shadow:0 1px 6px #00000099}
.fin b,.fin u{position:absolute;inset:5px;border-radius:50%;border:2.5px solid #FFF9EB;box-shadow:0 0 0 1.5px #00000080,inset 0 0 0 1.5px #00000059}
.fin u{inset:-1px;opacity:.8}
.fin.hold b{border-width:4px;border-color:#FFF9EB #FFF9EB #FFF9EB transparent;transform:rotate(45deg)}
.fin svg{position:absolute;left:50%;top:50%;overflow:visible}
@keyframes tap{0%,100%{transform:scale(1)}12%{transform:scale(.78)}26%{transform:scale(1)}}
@keyframes tap2{0%,100%{transform:scale(1)}8%{transform:scale(.78)}17%{transform:scale(1)}26%{transform:scale(.78)}36%{transform:scale(1)}}
@keyframes hold{0%,100%{transform:scale(1)}14%,72%{transform:scale(.78)}86%{transform:scale(1)}}
@keyframes ring{0%{transform:scale(.55);opacity:1}45%{transform:scale(1.25);opacity:0}46%,72%{transform:scale(1);opacity:0}100%{transform:scale(1);opacity:1}}
@keyframes updn{0%,100%{transform:translateY(0)}25%{transform:translateY(-13px)}75%{transform:translateY(13px)}}
.fin.tap i{animation:tap 2.4s ease-out 1s infinite}.fin.tap b{animation:ring 2.4s ease-out 1.2s infinite}
.fin.tap2 i{animation:tap2 2.4s ease-out 1s infinite}
.fin.hold i{animation:hold 2.8s ease-in-out 1s infinite}
.fin.drag i{animation:updn 2.6s ease-in-out 1s infinite}
.card{position:absolute;z-index:4;background:#EFE3C4;color:#15110A;border-radius:10px;padding:15px 14px 12px 16px;box-shadow:0 0 0 1.5px #15110A,0 10px 28px #000000B3}
.tag{position:absolute;left:14px;top:-13px;display:inline-flex;align-items:center;gap:8px;height:26px;padding:0 10px;border-radius:5px;border:1.5px solid #15110A;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:15px;line-height:1;letter-spacing:.06em;text-transform:uppercase;white-space:nowrap}
.tag span{opacity:.85;letter-spacing:.02em}
.ctop{display:flex;align-items:flex-start;gap:8px}
.esc{margin:-9px -8px -4px auto;width:44px;height:44px;border-radius:50%;display:flex;align-items:center;justify-content:center;flex:none}
.card h1{margin:0 0 7px;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 72;font-weight:800;font-size:31px;line-height:32px;letter-spacing:.01em}
.card p{margin:0;font-size:16px;line-height:22px;font-weight:500}
.card p+ol,.card ol+p{margin-top:7px}
.card ol{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:7px}
.card li{display:flex;gap:10px;font-size:16px;line-height:22px;font-weight:500}
.card li>i{flex:none;width:22px;height:22px;border-radius:50%;background:#15110A;color:#EFE3C4;display:flex;align-items:center;justify-content:center;font-style:normal;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:900;font-size:14px;line-height:1}
.card b{font-weight:800}
.card p svg,.card li svg{vertical-align:-3px}
.foot{display:flex;align-items:center;gap:4px;margin-top:12px}
.dots{display:flex;gap:5px;align-items:center;margin-right:auto}
.dots i{width:7px;height:7px;border-radius:4px;background:#15110A47}
.dots i.on{width:22px;background:#15110A}
.back,.next{height:46px;display:flex;gap:7px;align-items:center;justify-content:center;border-radius:23px;font-weight:700;font-size:15.5px;white-space:nowrap}
.back{padding:0 14px}
.next{padding:0 20px;background:#15110A;color:#EFE3C4!important}
.hot{position:absolute;z-index:3;display:block}
.app a:focus-visible{outline:3px solid #E0443A;outline-offset:2px}
/* ultima pagina: le valvole si scaldano e le manopole salgono, una volta sola */
@keyframes scalda{from{opacity:.1}}
@keyframes sale{from{transform:rotate(-135deg)}}
.scalda{animation:scalda 1.8s ease-out .3s backwards}
.sale .kn i::before{animation:sale 1.1s cubic-bezier(.25,.8,.35,1) calc(.4s + var(--i)*.11s) backwards}
@media (prefers-reduced-motion:reduce){.fin i,.fin b,.scalda,.sale .kn i::before{animation:none!important}}
'''


def T(t):
    return f' data-t="{t}"' if t else ''


# ------------------------------------------------------------------ icone (griglia 24, tratto 2: le stesse di NavIcon)

ICONE = {
    'rig': '<rect x="3" y="3" width="7.5" height="7.5" rx="2"/><rect x="13.5" y="3" width="7.5" height="7.5" rx="2"/><rect x="3" y="13.5" width="7.5" height="7.5" rx="2"/><rect x="13.5" y="13.5" width="7.5" height="7.5" rx="2"/>',
    'amp': '<rect x="3" y="5" width="18" height="14" rx="3"/><circle cx="9" cy="12" r="3"/><path d="M15 10H18M15 14H18"/>',
    'studio': '<path d="M3 10V14M7 7V17M11 4V20M15 8V16"/><circle cx="19" cy="18" r="3.4" fill="#E5484D" stroke="none"/>',
    'audio': '<path d="M4 9.5H8L13.5 5V19L8 14.5H4Z"/><path d="M18.57 8.94A4 4 0 0 1 18.57 15.06M20.59 5.45A8 8 0 0 1 20.59 18.55"/>',
    'scene': '<rect x="7.5" y="3" width="13.5" height="13.5" rx="2.5"/><rect x="3" y="7.5" width="13.5" height="13.5" rx="2.5"/>',
    'midi': '<circle cx="12" cy="12" r="9.6"/><g fill="currentColor" stroke="none"><circle cx="6.7" cy="13" r="1.2"/><circle cx="8.25" cy="9.25" r="1.2"/><circle cx="12" cy="7.7" r="1.2"/><circle cx="15.75" cy="9.25" r="1.2"/><circle cx="17.3" cy="13" r="1.2"/></g>',
    'tuner': '<path d="M8 3V11M16 3V11M16 11A4 4 0 0 1 8 11M12 15V21"/>',
    'loop': '<path d="M4.48 9.26A8 8 0 1 1 12 20M18.5 4.5L19.6 9.2L15 9.8"/>',
    'edit': '<path d="M5.3 18.7L17.8 6.2" stroke-width="4.5"/><path d="M4.3 21.6H12"/>',
    'trash': '<path d="M4 6.5H20M9.5 3.5H14.5M10 10.5V16.5M14 10.5V16.5"/><rect x="6" y="6.5" width="12" height="14" rx="2"/>',
    'plus': '<path d="M12 5V19M5 12H19"/>', 'check': '<path d="M4.5 12.5L9.5 17.5L19.5 6.5"/>', 'close': '<path d="M6 6L18 18M18 6L6 18"/>',
    'up': '<path d="M5.3 15L12 8.5L18.7 15"/>', 'down': '<path d="M5.3 9L12 15.5L18.7 9"/>',
    'more': '<g fill="currentColor" stroke="none"><circle cx="12" cy="5" r="2.1"/><circle cx="12" cy="12" r="2.1"/><circle cx="12" cy="19" r="2.1"/></g>',
    'play': '<path d="M7 4.5L19 12L7 19.5Z" fill="currentColor" stroke="none"/>',
    'pause': '<g fill="currentColor" stroke="none"><rect x="6" y="5" width="4.2" height="14" rx="1.2"/><rect x="13.8" y="5" width="4.2" height="14" rx="1.2"/></g>',
    'rec': '<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="5" fill="#E5484D" stroke="none"/>',
    'stop': '<rect x="6" y="6" width="12" height="12" rx="2" fill="#E5484D" stroke="none"/>',
    'restart': '<rect x="6" y="6" width="12" height="12" rx="2" fill="currentColor" stroke="none"/>',
    'prev': '<path d="M18 3.4V20.6L4 12Z" fill="currentColor" stroke="none"/>', 'next': '<path d="M6 3.4V20.6L20 12Z" fill="currentColor" stroke="none"/>',
    'snapshot': '<rect x="3" y="7" width="18" height="12.5" rx="2.5"/><path d="M8.5 7L10 4.5H14L15.5 7"/><circle cx="12" cy="13.2" r="3.4"/>',
    'search': '<circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L21 21"/>',
}


def ico(k, d=22, c='currentColor', sw=2):
    return (f'<svg width="{d}" height="{d}" viewBox="0 0 24 24" fill="none" stroke="{c}" stroke-width="{sw}" stroke-linecap="round" '
            f'stroke-linejoin="round" aria-hidden="true" style="flex:none;color:{c}">{ICONE[k]}</svg>')


# ------------------------------------------------------------------ pezzi piccoli

def led(on=True, d=18, t=''):
    return f'<span class="led{" on" if on else ""}" style="--d:{d}px"{T(t)}></span>'


def chip(x, on=False, t='', st=''):
    return f'<span class="chip {"sk on" if on else "rz"}"{T(t)}{f" style={chr(34)}{st}{chr(34)}" if st else ""}>{x}</span>'


def mini(x, on=False, w=0, t='', st=''):
    s = f'height:32px;font-size:12px;font-weight:{700 if on else 500};border-radius:16px;padding:0 {0 if w else 10}px;' + (f'width:{w}px;' if w else '') + st
    return f'<span class="chip {"sk on" if on else "rz"}" style="{s}"{T(t)}>{x}</span>'


def btn(x, pri=False, t='', st='', on=False):
    return f'<span class="btn {"sk on" if on else "rz"}{" pri" if pri else ""}"{T(t)}{f" style={chr(34)}{st}{chr(34)}" if st else ""}>{x}</span>'


def rnd(x, d=38, t='', act=False, fs=15, st=''):
    return f'<span class="rnd {"sk pri" if act else "rz"}" style="width:{d}px;height:{d}px;font-size:{fs}px;{st}"{T(t)}>{x}</span>'


def sw(on=True, t=''):
    return f'<span class="sw sk{" on" if on else ""}"{T(t)}><i></i></span>'


def swrow(x, on=True, cap='', t='', st=''):
    c = f'<div class="hint" style="margin-top:2px">{cap}</div>' if cap else ''
    return f'<div class="row" style="gap:12px;padding:2px 4px;{st}"{T(t)}><div class="w1"><div style="font-size:14px;font-weight:600;line-height:19px">{x}</div>{c}</div>{sw(on)}</div>'


def bar(f, marker=None, h=10, color=''):
    m = f'<u style="left:{marker}%"></u>' if marker is not None else ''
    b = f'<b style="width:{f}%{";background:" + color if color else ""}"></b>'
    return f'<div class="bar sk w1" style="height:{h}px;border:0">{b if f else ""}{m}</div>'


def meter(n, f, db, marker=None, clip=False, t='', color=''):
    dot = '<span style="width:8px;height:8px;border-radius:50%;background:#EFE3C42E;flex:none"></span>' if n == 'IN' else ''
    return (f'<div class="row" style="gap:8px;height:20px"{T(t)}><span class="lbl" style="width:30px">{n}</span>{bar(f, marker, color=color)}{dot}'
            f'<span style="width:46px;text-align:right;font-size:12px">{db}</span></div>')


def tape(x, on=True, t=''):
    return f'<div class="tape"{T(t)}>{led(on, 10)}<span>{x}</span></div>'


def knob(f, size=92, c=INK, op=.85):
    """Manopola: scala 0-10, pomello scuro, indice crema, cappuccio d'oro. [f] = posizione 0..1."""
    o = size / 2 - 1
    d = ''
    for i in range(11):
        a = math.radians(-135 + 27 * i - 90)
        r = o - (7 if i % 5 == 0 else 5)
        d += f'M{size/2 + r*math.cos(a):.1f} {size/2 + r*math.sin(a):.1f}L{size/2 + o*math.cos(a):.1f} {size/2 + o*math.sin(a):.1f}'
    return (f'<div class="kn" style="--s:{size}px;--a:{-135 + 270*f:.0f}deg"><svg viewBox="0 0 {size} {size}" aria-hidden="true">'
            f'<path d="{d}" fill="none" stroke="{c}" stroke-opacity="{op}" stroke-width="1.7" stroke-linecap="round"/></svg><i></i></div>')


def knobc(f, val, name, size=92, w=0, c=INK, t='', vs=15):
    return (f'<div class="col" style="align-items:center;gap:4px;{f"width:{w}px" if w else "flex:1"}"{T(t)}>{knob(f, size, c)}'
            f'<span style="font-size:{vs}px;line-height:1.3;font-weight:600;white-space:nowrap">{val}</span><span class="lbl" style="margin-top:-2px">{name}</span></div>')


def smalto(k, on=True):
    base = SMALTI[k][0]
    b = base if on else mix(base, '#000000', .28)
    return f'background:linear-gradient(180deg,{mix(b, "#FFFFFF", .14)},{b},{mix(b, "#000000", .18)});color:{SMALTI[k][1]}'


def tile(k, name, kind, val, on=True, h=148, t='', st=''):
    """Riquadro della Board: spia, nome, tipo, valore, cupola cromata."""
    mid = ''
    if kind is not None:
        mid = (f'<div class="el" style="max-width:100%;font-size:11px;line-height:15px;font-weight:600;opacity:.85">{kind}</div>'
               f'<div class="el" style="max-width:100%;font-size:13px;line-height:18px;font-weight:700">{val}</div>')
    return (f'<div class="tile w1" style="height:{h}px;{smalto(k, on)};{st}"{T(t)}><div class="row" style="gap:7px">{led(on, 14)}'
            f'<span class="lbl" style="opacity:.92;min-width:25px">{"ON" if on else "OFF"}</span></div><div class="tn">{name}</div>{mid}'
            f'<div style="flex:1"></div><span class="dome" style="margin-bottom:4px"></span></div>')


def griglia(tiles, cols=2, gap=12):
    rows = [tiles[i:i + cols] for i in range(0, len(tiles), cols)]
    out = ''
    for r in rows:
        out += f'<div style="display:flex;gap:{gap}px">' + ''.join(r) + '<div class="w1"></div>' * (cols - len(r)) + '</div>'
    return f'<div class="col" style="gap:{gap}px">{out}</div>'


def dialog(titolo, body, bottoni, top=150, st=''):
    b = ''.join(f'<span class="tb"{T(tt)}{" style=color:#CDBF9D" if k == 2 else ""}>{x}</span>' for x, tt, k in bottoni)
    return (f'<div class="dim"></div><div class="dlg" style="top:{top}px;{st}" data-t="dlg"><div class="pt" style="margin-bottom:16px">{titolo}</div>{body}'
            f'<div class="row" style="justify-content:flex-end;gap:4px;margin:18px -10px -12px 0">{b}</div></div>')


# ------------------------------------------------------------------ cornice: targa, menu

def plate(live=False, on=True, cpu='6 %', tuner=True):
    tn = f'<div class="c44" data-t="tuner">{ico("tuner", 22, DARK)}</div>' if tuner else ''
    return (f'<div class="plate row" style="flex:none;gap:10px;padding:10px 12px" data-t="plate"><div class="c44" data-t="led">{led(on, 18)}</div>'
            f'<div class="w1"><div class="el" style="font-weight:700;font-size:14px;line-height:19px">NAM A2 on Android</div>'
            f'<span class="key" style="margin-top:6px" data-t="mode">{"SETUP MODE" if live else "LIVE MODE"}</span></div>{tn}'
            f'<div class="col" style="align-items:flex-end;gap:2px;flex:none"><span class="lbl">CPU</span><span style="font-size:16px;line-height:21px;font-weight:500;white-space:nowrap">{cpu if on else "—"}</span></div></div>')


def nav(sel, live=False):
    voci = ([('rig', 'Rig'), ('scene', 'Scene'), ('midi', 'Performance'), ('tuner', S('tuner')), ('studio', 'Studio'), ('audio', S('nav_settings'))]
            if live else [('rig', 'Board'), ('amp', 'Amp'), ('studio', 'Studio'), ('audio', S('nav_settings'))])
    out = ''
    for k, n in voci:
        on = k == sel
        etichetta = on and not (live and len(n) > 5)  # come navLabelFits: con sei voci entrano solo i nomi corti
        out += f'<div class="ni{" on" if on else ""}{"" if etichetta or not on else " ico"}" data-t="nav-{k}">{ico(k)}{f"<span>{n}</span>" if etichetta else ""}</div>'
    return f'<div class="nav pan">{out}</div>'


def schermo(body, sel='rig', live=False, on=True, su=0, targa=True, menu=True, gap=12):
    """Una pagina dell'app in verticale. [su] = quanto è già scorsa."""
    m = f'margin-top:-{su}px;' if su else ''
    return (f'<div class="tex"></div><div class="scr">{plate(live, on) if targa else ""}<div class="cnt"><div class="col" style="gap:{gap}px;{m}">{body}</div></div>'
            f'{nav(sel, live) if menu else ""}</div>')
