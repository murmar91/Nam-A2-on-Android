"""Il contenuto del tutorial: capitoli, testi nelle due lingue, comandi evidenziati.

capitoli() si valuta con la lingua corrente (testi.lingua). Per ogni pagina:
  titolo, guida (frase prima dei passi), passi (numerati), coda (frase dopo), schermo (HTML), segni (cosa evidenziare).
Un segno: t = comando (data-t), n = numero del passo, g = gesto (tap, tap2, hold, drag), gx/gy = dove poggia il dito (0..1),
at = angolo del numero (tl tr bl br), pad = aria attorno, r = raggio. caldo = toccandolo si va avanti.
"""
from testi import S, L
from kit import *
import schermate as V


def s(t, n=None, g=None, gx=.5, gy=.5, at='tl', pad=6, r=None, caldo=False, solo=False):
    return dict(t=t, n=n, g=g, gx=gx, gy=gy, at=at, pad=pad, r=r, caldo=caldo, solo=solo)


def chiaro(t='dlg', r=28):
    """Una finestra che resta tutta in luce, senza riquadro."""
    return s(t, pad=0, r=r, solo=True)


def pag(titolo, passi=(), guida='', coda='', schermo='', segni=(), sopra='', **k):
    return dict(titolo=titolo, passi=list(passi), guida=guida, coda=coda, schermo=schermo, segni=list(segni), sopra=sopra, **k)


# ------------------------------------------------------------------ disegni dei primi passi

def jack(x, y):
    return f'<g><circle cx="{x}" cy="{y}" r="17" fill="#8D8F8C"/><circle cx="{x}" cy="{y}" r="14" fill="#2B2C2C"/><circle cx="{x}" cy="{y}" r="8.5" fill="#050505"/></g>'


def spina(x, y):
    return f'<rect x="{x-8}" y="{y-6}" width="16" height="20" rx="3" fill="#C9CAC5"/><rect x="{x-13}" y="{y+12}" width="26" height="46" rx="6" fill="#23201A" stroke="#4A4335"/><path d="M{x-13} {y+24}h26M{x-13} {y+32}h26" stroke="#4A4335" stroke-width="2"/>'


def cavo(d, c):
    return f'<path d="{d}" fill="none" stroke="#000" stroke-opacity=".6" stroke-width="11" stroke-linecap="round" transform="translate(2 4)"/><path d="{d}" fill="none" stroke="{c}" stroke-width="9" stroke-linecap="round"/><path d="{d}" fill="none" stroke="{mix(c, "#FFFFFF", .32)}" stroke-width="2" stroke-linecap="round" transform="translate(-2 -1)"/>'


def nastro(x, y, t, w):
    return f'<div class="tape" style="position:absolute;left:{x}px;top:{y}px;width:{w}px;justify-content:center;padding:0 4px;height:28px;font-size:16px">{t}</div>'


def collegamenti():
    """Chitarra e cuffie nella scheda, scheda nel telefono."""
    pad = ''.join(f'<rect x="{150+i%3*31}" y="{98+i//3*31}" width="26" height="26" rx="4" fill="{c}"/>' for i, c in enumerate(('#6F7275', '#9A2F27', '#E07B1A', '#2F7D33', '#CAA24F', '#7DB4DA')))
    svg = (f'<svg width="390" height="620" viewBox="0 0 390 620" style="position:absolute;left:0;top:0" aria-hidden="true">'
           f'{cavo("M195 206 C195 250 195 240 195 292", "#6F7275")}'
           f'<rect x="136" y="46" width="118" height="166" rx="16" fill="#0B0A08" stroke="#8D8F8C" stroke-width="3"/><rect x="142" y="54" width="106" height="150" rx="10" fill="#1F1A12"/><rect x="148" y="66" width="94" height="24" rx="4" fill="#CBA44F"/><circle cx="159" cy="78" r="5" fill="#0C0A07"/><circle cx="159" cy="78" r="3.4" fill="#3A1A17"/><path d="M172 75h34M172 82h20" stroke="#15110A" stroke-width="2.5" stroke-linecap="round"/>{pad}'
           f'<rect x="184" y="210" width="22" height="14" rx="3" fill="#C9CAC5"/><rect x="180" y="222" width="30" height="26" rx="5" fill="#23201A" stroke="#4A4335"/>'
           f'<rect x="28" y="290" width="334" height="126" rx="14" fill="#000" fill-opacity=".55" transform="translate(4 6)"/><rect x="28" y="290" width="334" height="126" rx="14" fill="#35352F" stroke="#000" stroke-width="1.5"/><rect x="34" y="296" width="322" height="114" rx="10" fill="none" stroke="#FFFFFF" stroke-opacity=".08" stroke-width="2"/>'
           f'{cavo("M92 420 C92 500 60 520 60 640", "#A9762F")}{cavo("M298 420 C298 500 330 520 330 640", "#6F7275")}{jack(92, 372)}{jack(298, 372)}{spina(92, 374)}{spina(298, 374)}'
           f'<g fill="#8D8F8C"><circle cx="44" cy="306" r="3.5"/><circle cx="346" cy="306" r="3.5"/><circle cx="44" cy="400" r="3.5"/><circle cx="346" cy="400" r="3.5"/></g></svg>')
    pom = lambda x, a: f'<div style="position:absolute;left:{x}px;top:330px;color:#EFE3C4">{knob(a, 58)}</div>'
    et = lambda x, t, w=80: f'<span class="lbl" style="position:absolute;left:{x}px;top:326px;width:{w}px;text-align:center;opacity:.9">{t}</span>'
    return (f'<div class="tex"></div>{svg}{pom(134, .6)}{pom(198, .7)}{et(52, "IN 1")}{et(258, L("Cuffie", "Phones"))}'
            f'<div class="tn" style="position:absolute;left:0;right:0;top:300px;text-align:center;font-size:17px;color:#CAA24F">{L("Scheda USB", "USB interface")}</div>'
            f'{nastro(37, 456, L("Chitarra", "Guitar"), 92)}{nastro(230, 456, L("Cuffie o casse", "Phones or speakers"), 134 if testi.lingua == "it" else 146)}{nastro(164, 254, "USB", 62)}')


def permesso_usb():
    """Il dialogo di Android per la scheda USB (non è dell'app: colori di sistema)."""
    f = "font-family:Roboto,system-ui,'Atkinson Hyperlegible Next',sans-serif"
    nome = L('Scheda USB', 'USB interface')
    q = L(f'Consentire a NAM A2 on Android di accedere a {nome}?', f'Allow NAM A2 on Android to access {nome}?')
    return (f'<div style="position:absolute;inset:0;background:#0000007A"></div><div style="position:absolute;left:28px;right:28px;top:210px;background:#2D2F33;color:#E6E7EB;border-radius:28px;padding:24px 24px 14px;{f};box-shadow:0 10px 30px #000000A6" data-t="dlg">'
            f'<div style="width:40px;height:40px;border-radius:12px;background:linear-gradient(180deg,#E3C47A,#B48C3C);display:flex;align-items:center;justify-content:center;margin-bottom:16px">{ico("amp", 24, "#15110A")}</div>'
            f'<div style="font-size:20px;line-height:27px;font-weight:500">{q}</div><div style="display:flex;justify-content:flex-end;gap:8px;margin-top:20px;font-size:15px;font-weight:700;color:#A9C7FF"><span style="height:44px;display:flex;align-items:center;padding:0 16px">{L("Annulla", "Cancel")}</span>'
            f'<span style="height:44px;display:flex;align-items:center;padding:0 22px" data-t="ok">OK</span></div></div>')


def lente():
    """Il LED ingrandito: spento e acceso."""
    v = lambda on, t: f'<div class="col" style="align-items:center;gap:9px">{led(on, 46)}<span class="lbl" style="opacity:1;color:#15110A;font-size:14.5px">{t}</span></div>'
    return (f'<div style="position:absolute;z-index:3;left:12px;top:148px;width:236px;background:#EFE3C4;color:#15110A;border-radius:10px;box-shadow:0 0 0 1.5px #15110A,0 10px 28px #000000B3;padding:16px 22px 12px;display:flex;align-items:center;justify-content:space-between">'
            f'<svg width="26" height="14" viewBox="0 0 26 14" style="position:absolute;left:30px;top:-13px" aria-hidden="true"><path d="M0 14L13 0L26 14Z" fill="#EFE3C4" stroke="#15110A" stroke-width="1.5"/><path d="M1 14.6h24" stroke="#EFE3C4" stroke-width="3"/></svg>'
            f'{v(False, S("off"))}<svg width="34" height="20" viewBox="0 0 34 20" aria-hidden="true" style="margin-top:-22px"><path d="M2 10H30M22 3L30 10L22 17" fill="none" stroke="#15110A" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/></svg>{v(True, S("on"))}</div>')


# ------------------------------------------------------------------ disegno dell'ultima pagina

def valvola(x):
    """Una valvola accesa, nella vetrina di grazie()."""
    return (f'<g transform="translate({x} 4)"><ellipse cx="0" cy="138" rx="58" ry="78" fill="url(#alone)" class="scalda"/>'
            f'<path d="M-13 98V186M13 98V186" stroke="#8C7B60" stroke-width="1.6"/><rect x="-11" y="106" width="22" height="66" rx="3" fill="url(#placca)"/>'
            f'<g class="scalda"><rect x="-3" y="110" width="6" height="58" rx="3" fill="url(#filo)"/><ellipse cx="0" cy="180" rx="15" ry="9" fill="url(#brace)"/><ellipse cx="0" cy="101" rx="12" ry="6" fill="url(#brace)"/></g>'
            f'<path d="M-17 105H17M-17 174H17" stroke="#D8CDB0" stroke-opacity=".75" stroke-width="2.4" stroke-linecap="round"/>'
            f'<path d="M-22 190V98C-22 82 -14 74 -5 71.5C-3.5 71 -3.5 63 0 63S3.5 71 5 71.5C14 74 22 82 22 98V190Z" fill="url(#vetro)" stroke="#FFE9C8" stroke-opacity=".5" stroke-width="1.4"/>'
            f'<path d="M-20.5 96C-20 83 -13 76 -5 73C-2 72 2 72 5 73C13 76 20 83 20.5 96C10 90 -10 90 -20.5 96Z" fill="url(#specchio)"/>'
            f'<path d="M-16 104V170" stroke="#FFF6E2" stroke-opacity=".5" stroke-width="2.4" stroke-linecap="round"/>'
            f'<rect x="-19" y="186" width="38" height="20" rx="4" fill="#0D0B08" stroke="#4A4335"/><path d="M-18 190H18" stroke="#8D8F8C" stroke-width="2"/></g>')


def grazie():
    """Il rapporto entra come un jack nell'ampli: le valvole si scaldano e sei manopole salgono a 10 sopra GRAZIE (THANKS)."""
    sfuma = lambda i, *f, k='linear', a='x1="0" y1="0" x2="0" y2="1"': f'<{k}Gradient id="{i}" {a}>' + ''.join(f'<stop offset="{o}" stop-color="{c}" stop-opacity="{q}"/>' for o, c, q in f) + f'</{k}Gradient>'
    tondo = dict(k='radial', a='cx=".5" cy=".5" r=".5"')
    defs = (sfuma('alone', (0, '#FF9A3C', .62), (.45, '#F0761E', .26), (1, '#F0761E', 0), **tondo)
            + sfuma('riverbero', (0, '#F0761E', .3), (1, '#F0761E', 0), **tondo)
            + sfuma('brace', (0, '#FFE3AE', 1), (.4, '#FF9D3F', .75), (1, '#FF7A1A', 0), **tondo)
            + sfuma('filo', (0, '#FF9A3C', 1), (.5, '#FFE9BE', 1), (1, '#FF9A3C', 1))
            + sfuma('placca', (0, '#17130E', 1), (.35, '#584C3D', 1), (.65, '#3A3127', 1), (1, '#120F0B', 1), a='x1="0" y1="0" x2="1" y2="0"')
            + sfuma('vetro', (0, '#FFE9C8', .16), (.3, '#FFE9C8', .03), (1, '#FFB566', .12))
            + sfuma('specchio', (0, '#E4E7E6', .85), (1, '#8D8F8C', .12))
            + sfuma('fondo', (0, '#0A0806', 1), (.55, '#1A0F07', 1), (1, '#4A230B', 1)))
    svg = (f'<svg width="390" height="640" viewBox="0 0 390 640" style="position:absolute;left:0;top:0" aria-hidden="true"><defs>{defs}<clipPath id="vano"><rect x="12" y="46" width="366" height="166" rx="10"/></clipPath></defs>'
           f'<ellipse cx="195" cy="206" rx="230" ry="120" fill="url(#riverbero)" class="scalda"/><rect x="12" y="46" width="366" height="166" rx="10" fill="url(#fondo)"/><g clip-path="url(#vano)">{"".join(valvola(x) for x in (62, 151, 239, 328))}</g>'
           f'<rect x="12.75" y="46.75" width="364.5" height="164.5" rx="9.5" fill="none" stroke="#000" stroke-width="1.5"/><path d="M22 212.5H368" stroke="#FFFFFF" stroke-opacity=".12"/>'
           f'{cavo("M195 448 C195 506 238 520 236 640", "#7DB4DA")}{jack(195, 394)}{spina(195, 396)}</svg>')
    pom = ''.join(f'<div class="col w1 sale" style="align-items:center;gap:1px;--i:{i}">{knob(1, 54, DARK, .9)}<span class="bs" style="font-size:38px;line-height:38px">{x}</span></div>' for i, x in enumerate(L('GRAZIE', 'THANKS')))
    larg = 128 if testi.lingua == 'it' else 108  # il nastro sta a cavallo del cavo, che lì passa da x = 204
    return (f'<div class="tex"></div>{svg}<div class="plate" style="position:absolute;left:12px;right:12px;top:224px;height:118px;display:flex;padding:11px 7px 0">{pom}</div>'
            f'<span class="lbl" style="position:absolute;left:155px;top:354px;width:80px;text-align:center;opacity:.9">Input</span>{nastro(204 - larg // 2, 482, L("Il tuo rapporto", "Your report"), larg)}')


# ------------------------------------------------------------------ capitoli

def capitoli():
    b = lambda x: f'<b>{x}</b>'
    sch = V.schermo
    dbl = L('Doppio tap', 'Double tap')
    giro = ico('loop', 18, DARK, 2.6)
    out = []

    def cap(id, it, en, colore, *pagine):
        c, ink = colore  # smalto e scritte, come sui pedali dell'app
        out.append(dict(id=id, nome=L(it, en), colore=c, ink=ink, pagine=list(pagine)))

    cap('Avvio', 'Primo avvio', 'First start', SMALTI['boost'],
        pag(L('Collega la scheda USB', 'Connect the interface'),
            schermo=collegamenti()),
        pag(L('Accetta i permessi', 'Accept the permissions'),
            schermo=sch(V.board(), on=False) + permesso_usb(), segni=[chiaro(), s('ok', g='tap', gx=.92, gy=.9, pad=2, r=24, caldo=True)]),
        pag(L('Accendi il motore audio', 'Start the audio engine'),
            guida=L(f'Tocca il {b("LED in alto a sinistra")}.', f'Tap the {b("LED at the top left")}.'),
            schermo=sch(V.board()), sopra=lente(), segni=[s('led', g='tap', gx=.92, gy=.96, pad=4, r=26, caldo=True)]))

    cap('Gain', 'Gain staging', 'Gain staging', SMALTI['comp'],
        pag(L('Tocca IN', 'Tap IN'),
            [L(f'Apri {b(S("nav_settings"))}.', f'Open {b(S("nav_settings"))}.'),
             L(f'Tocca la barra {b("IN")}.', f'Tap the {b("IN")} bar.')],
            schermo=sch(V.livelli() + '<div style="height:4px"></div>' + V.imp_ingresso(), 'audio'),
            segni=[s('nav-audio', 1, pad=3, r=28), s('in', 2, 'tap', gx=.8, gy=.95, pad=(10, 4), r=14, at='tr')]),
        pag(S('ig_title'),
            [L(f'{b(S("ig_start"))}: suona forte 5 secondi.', f'{b(S("ig_start"))}: play hard for 5 seconds.'),
             L(f'{b("Applica")}.', f'{b("Apply")}.'),
             L(f'Ripeti fino a {b(S("ig_ok"))}.', f'Repeat until {b(S("ig_ok"))}.')],
            schermo=sch(V.livelli() + '<div style="height:4px"></div>' + V.imp_ingresso(), 'audio') + V.dialogo_ingresso(),
            segni=[chiaro(), s('esito', 3, pad=(10, 3), r=10), s('app', (1, 2), 'tap', gx=.95, gy=.95, pad=(2, 3), r=22, caldo=True)]))

    cap('Preset', 'Preset', 'Presets', SMALTI['nam'],
        pag(L('Cambia suono', 'Change sound'),
            [L(f'{b("◀ ▶")} cambiano preset.', f'{b("◀ ▶")} change preset.'),
             L(f'Tocca il {b("nome")}: apre l’elenco preset.', f'Tap the {b("name")} to see the preset list.')],
            schermo=sch(V.board()), segni=[s('prev', 1, pad=2, r=25), s('next', None, pad=2, r=25), s('nome', 2, 'tap', gx=.55, gy=1.1, pad=(6, 5), r=12, at='bl')]),
        pag(S('global_preset'),
            [L(f'{b("Tocca")}: carica. {b("Tieni premuto")}: sposta.', f'{b("Tap")}: load. {b("Hold")}: move.'),
             L(f'{b("⋮")} rinomina o elimina.', f'{b("⋮")} rename or delete.'),
             L('Salva il suono.', 'Save the sound.')],
            schermo=V.global_preset(), segni=[s('r5', 1, 'tap', gx=.85, gy=.86, pad=0, r=8), s('m2', 2, pad=(-2, -2), r=14, at='bl'), s('salva', 3, pad=(-6, 5), r=30, at='tl')]))

    cap('Setup', 'Setup', 'Setup', (SMALTI['drive'][0], '#FFFFFF'),
        pag(L('I pedali', 'The pedals'),
            [L(f'{b("Tocca")}: acceso o spento.', f'{b("Tap")}: on or off.'),
             L(f'{b(dbl)}: manopole.', f'{b(dbl)}: knobs.'),
             L(f'{b("Tieni premuto")}: sposta.', f'{b("Hold")}: move.')],
            schermo=sch(V.board()), segni=[s('p1', 1, 'tap', gx=.5, gy=.81, pad=3, r=14), s('p2', 2, 'tap2', gx=.5, gy=.81, pad=3, r=14, at='tr'), s('p1+p2', 3, 'sposta', gy=.5, at='mid')]),
        pag(L('Potenziometri', 'Knobs'),
            [L(f'Trascina {b("su o giù")}.', f'Drag {b("up or down")}.'),
             L(f'{b(dbl)}: valore di base.', f'{b(dbl)}: default value.'),
             L(f'{b("Preset")}: suoni già pronti.', f'{b("Preset")}: ready-made sounds.')],
            schermo=sch(V.effetto()), segni=[s('k1', 1, 'drag', gy=.31, pad=(2, 5), r=14, at='bl'), s('k2', 2, 'tap2', gy=.31, pad=(2, 5), r=14, at='bl'), s('fxpreset', 3, pad=4, r=22, at='tr')]),
        pag(S('chain_order'),
            [L(f'{b(S("board_setup"))} apre, {b(S("done"))} chiude.', f'{b(S("board_setup"))} opens, {b(S("done"))} closes.'),
             L(f'{b("Tocca")}: togli o rimetti.', f'{b("Tap")}: remove or restore.'),
             L(f'{b("Tieni premuto")}: sposta.', f'{b("Hold")}: move.')],
            schermo=sch(V.catena()), segni=[s('fatto', 1, pad=4, r=22), s('giu', 2, 'tap', gx=.86, gy=.86, pad=3, r=14), s('sposta', 3, 'hold', gx=.84, gy=.8, pad=3, r=14, at='tr')]),
        pag(L('Cambia ampli', 'Change amp'),
            [L(f'{b(S("load_nam"))}: dal tuo dispositivo.', f'{b(S("load_nam"))}: from your device.'),
             L(f'{b("TONE3000")}: scarica dal sito.', f'{b("TONE3000")}: download from the website.'),
             L(f'{b(S("library"))}: le tue catture.', f'{b(S("library"))}: your captures.')],
            schermo=sch(V.ampli(), 'amp'), segni=[s('nam', 1, pad=4, r=26), s('tone', 2, pad=4, r=26, at='tr'), s('lib', 3, pad=4, r=26, at='bl'), s('nav-amp', None, pad=3, r=28)]))

    cap('Live', 'Live e scene', 'Live and scenes', SMALTI['phaser'],
        pag('Live mode',
            [L(f'Passa tra {b("LIVE MODE")} e {b("SETUP MODE")}.', f'Switch between {b("LIVE MODE")} and {b("SETUP MODE")}.'),
             L(f'{b("◀ ▶")} cambiano preset.', f'{b("◀ ▶")} change preset.')],
            schermo=sch(V.attrezzi() + V.rig_live() + V.striscia(V.nomi_scene()[:3], 1) + V.manopole_live() + V.pedali_live(), 'rig', True, gap=14),
            segni=[s('mode', 1, 'tap', gx=1, gy=.95, pad=5, r=10), s('sprev', 2, pad=4, r=34), s('snext', None, pad=4, r=34)]),
        pag(L('Scene', 'Scenes'),
            [L('Scegli dove vanno le modifiche: una o tutte.', 'Choose where your edits go: one or all.'),
             L(f'{b("Tocca")} una scena per attivarla.', f'{b("Tap")} a scene to activate it.')],
            guida=L('Più suoni in un solo preset.', 'Several sounds in one preset.'),
            schermo=sch(V.scene(), 'scene', True, gap=14), segni=[s('dove', 1, pad=(5, 5), r=24, at='tr'), s('s1', 2, 'tap', gx=.8, gy=.78, pad=3, r=25), s('nav-scene', None, pad=3, r=28)]),
        pag(L('Crea le tue scene', 'Make your scenes'),
            [L(f'{b("Editor")}, poi {b("+")}: copia la scena.', f'{b("Editor")}, then {b("+")}: copies the scene.'),
             L(f'{b("Tocca")}: nome e colore.', f'{b("Tap")}: name and color.'),
             L(f'{b("Trascina")}: ordine o cestino.', f'{b("Drag")}: order or bin.')],
            coda=L('Poi salva il preset.', 'Then save the preset.'),
            schermo=sch(V.scene(True, 2), 'scene', True, gap=11), segni=[s('editor', 1, pad=4, r=20), s('piu', 1, pad=3, r=23, at='tl'), s('s1', 2, 'tap', gx=.8, gy=.78, pad=3, r=25), s('s2', 3, 'hold', gx=.8, gy=.78, pad=3, r=25, at='tr')]))

    cap('Tuner', 'Accordatore', 'Tuner', SMALTI['delay'],
        pag(L('Accorda', 'Tune up'),
            [L(f'{b("Diapason")}: apre e chiude l’accordatore.', f'{b("Tuning fork")}: opens and closes the tuner.')],
            guida=L('Una nota alla volta.', 'One note at a time.'),
            schermo=sch(V.accordatore(), '', gap=16), segni=[s('tuner', 1, 'tap', gx=.1, gy=.95, pad=3, r=24, at='tr')]),
        pag(L('Opzioni', 'Options'),
            [L(f'{b(S("a4_name"))}: 440 Hz di base.', f'{b(S("a4_name"))}: 440 Hz by default.'),
             L(f'{b(S("mute_output"))} mentre accordi.', f'{b(S("mute_output"))} while you tune.')],
            schermo=sch(V.accordatore(), '', su=V.SU_ACCORDATORE, gap=16), segni=[s('la4', 1, pad=(9, 5), r=26, at='tr'), s('mute', 2, pad=(4, 4), r=18, at='tr')]))

    cap('Midi', 'MIDI', 'MIDI', SMALTI['pitch'],
        pag(L('Collega la pedaliera', 'Connect the pedalboard'),
            [L(f'{b(S("search_bluetooth"))}, o cavo USB.', f'{b(S("search_bluetooth"))}, or USB cable.'),
             L('PC 1 = primo preset globale.', 'PC 1 = first global preset.')],
            schermo=sch(V.scheda_midi(), 'audio'), segni=[s('cerca', 1, 'tap', gx=.96, gy=.9, pad=4, r=26), s('pc', 2, pad=(6, 5), r=16, at='tr'), s('nav-audio', None, pad=3, r=28)]),
        pag('MIDI learn',
            [L(f'Tocca {b("MIDI learn")}.', f'Tap {b("MIDI learn")}.'),
             L('Tocca un pedale o una scena.', 'Tap a pedal or a scene.'),
             L('Premi il tasto sulla pedaliera Midi.', 'Press the key on the MIDI pedalboard.')],
            schermo=sch(V.midi_learn(), 'rig', True), segni=[s('learn', 1, pad=4, r=20, at='tr'), s('l2', 2, 'tap', gx=.84, gy=.86, pad=4, r=15, at='tl'), s('pedaliera', 3, pad=4, r=18), s('tasto-b', None, 'tap', gx=.86, gy=.95, pad=0, r=1, solo=True)]),
        pag(L('Altre azioni', 'Other actions'),
            [f'{b(S("add_assignment"))}.',
             L(f'Scegli l’azione, {b(S("gesture_short"))} o {b(S("gesture_long"))}, poi {b(S("listen_controller"))}.', f'Choose the action, {b(S("gesture_short"))} or {b(S("gesture_long"))}, then {b(S("listen_controller"))}.'),
             L('Premi il tasto sul controller Usb.', 'Press the key on the USB controller.')],
            schermo=sch(V.scheda_midi(), 'audio', su=66) + V.dialogo_azione(), segni=[s('agg', 1, pad=2, r=24), chiaro(), s('az', 2, pad=4, r=22, at='tr'), s('gesto', None, pad=5, r=23), s('ascolta', 2, pad=(0, 2), r=22, at='tl')]),
        pag(L('Pedale d’espressione', 'Expression pedal'),
            [L('Seleziona <b>Pedale d’espressione</b>.', 'Select <b>Expression pedal</b>.'),
             L('Scegli la manopola.', 'Choose the knob.'),
             L(f'{b(S("listen_controller"))} e muovi il pedale.', f'{b(S("listen_controller"))}, move the pedal.')],
            schermo=sch(V.scheda_midi(), 'audio') + V.dialogo_espressione(), segni=[chiaro(), s('espr', 1, pad=4, r=22, at='tr'), s('manop', 2, pad=4, r=22, at='tr'), s('ascolta', 3, pad=(0, 2), r=22, at='tl')]),
        pag('Performance',
            [L(f'{b(S("perf_edit"))}, poi un tasto.', f'{b(S("perf_edit"))}, then a key.'),
             L('Scegli cosa fa: breve, lunga, molto lunga.', 'Pick what it does: short, long, very long.')],
            guida=L('La prima volta premi i tasti uno a uno.', 'The first time, press the keys one by one.'),
            schermo=sch(V.performance(), 'midi', True), segni=[s('modifica', 1, pad=4, r=22, at='bl'), s('tasto', 2, 'tap', gx=.8, gy=.8, pad=3, r=25), s('nav-midi', None, pad=3, r=28)]))

    carica, dlg = V.studio_carica()
    cap('Studio', 'Studio', 'Studio', SMALTI['chorus'],
        pag(L('Carica un brano', 'Load a track'),
            [f'{b(S("load"))}.', f'{b(S("audio_track"))}.'],
            coda=L('BPM e tonalità sono rilevati in automatico.', 'BPM and key are detected automatically.'),
            schermo=sch(carica, 'studio') + dlg, segni=[s('carica', 1, pad=4, r=26, at='bl'), chiaro(), s('traccia', 2, 'tap', gx=.86, gy=.9, pad=4, r=26), s('nav-studio', None, pad=3, r=28)]),
        pag(S('tab_tempo'),
            [L(f'{b("− +")} o cursore: la velocità.', f'{b("− +")} or slider: the speed.'),
             L(f'BPM sbagliati? {b("½×")} o {b("2×")}.', f'Wrong BPM? {b("½×")} or {b("2×")}.')],
            schermo=sch(V.studio_tempo(), 'studio'), segni=[s('tempo', 1, pad=(6, 7), r=32, at='tr'), s('fatt', 2, pad=4, r=20, at='tr')]),
        pag(S('key'),
            [L(f'{b("♭ ♯")}: un semitono alla volta.', f'{b("♭ ♯")}: one semitone at a time.'),
             L(f'{b(S("tune_to_440"))}: intona il brano.', f'{b(S("tune_to_440"))}: tunes the track.')],
            schermo=sch(V.studio_tonalita(), 'studio'), segni=[s('tr', 1, pad=(5, 5), r=34, at='tr'), s('p440', 2, pad=4, r=26, at='tl')]),
        pag('Loop',
            [L(f'{b("A")} e {b("B")}: impostano il loop.', f'{b("A")} and {b("B")}: set the loop.'),
             L(f'{b("‹‹ ››")} spostano il loop.', f'{b("‹‹ ››")} move the loop.'),
             L(f'{b("Bars")}: da 1 a 16 battute.', f'{b("Bars")}: from 1 to 16.')],
            schermo=sch(V.studio_loop(), 'studio'), segni=[s('ab', 1, pad=4, r=26), s('sposta', 2, pad=4, r=26, at='tr'), s('bars', 3, pad=(9, 3), r=20, at='br')]),
        pag(L('Registra', 'Record'),
            [L(f'{b("Rec")}: avvia e ferma.', f'{b("Rec")}: starts and stops.'),
             L(f'{b("▶")} riascolti.', f'{b("▶")} listen back.')],
            coda=L(f'{b(S("export"))}: mix o tracce.', f'{b(S("export"))}: mix or tracks.'),
            schermo=sch(V.studio_rec(), 'studio'), segni=[s('rec', 1, 'tap', gx=.84, gy=.9, pad=5, r=38), s('play', 2, pad=5, r=34, at='tr')]))

    cap('Loop', 'Loop station', 'Loop station', (SMALTI['wah'][0], '#FFFFFF'),
        pag(S('loop_station'),
            [L(f'Un tasto: {b("Rec")}, {b("Play")}, {b("Overdub")}.', f'One button: {b("Rec")}, {b("Play")}, {b("Overdub")}.'),
             L(f'{b("■")} ferma.', f'{b("■")} stops.')],
            coda=L(f'Si apre da {b("Studio")} con {giro}', f'Open it from {b("Studio")} with {giro}'),
            schermo=sch(V.loop_station(), 'studio', su=56), segni=[s('grande', 1, 'tap', gx=.86, gy=.86, pad=4, r=36), s('stop', 2, pad=4, r=36, at='tr')]),
        pag(L('Dalla pedaliera', 'From the pedalboard'),
            [L(f'{b("LOOP")} apre, {b("REC/PLAY")} registra.', f'{b("LOOP")} opens, {b("REC/PLAY")} records.'),
             L(f'{b("1 SWITCH")}: gestisci tutto con lo stesso tasto.', f'{b("1 SWITCH")}: control everything with one button.')],
            guida=L(f'{b(S("loop_key_learn"))}, poi premi il tasto.', f'{b(S("loop_key_learn"))}, then press the key.'),
            schermo=sch(V.loop_switch(), 'studio'), segni=[s('sw1', 1, pad=(10, 5), r=14), s('sw2', None, pad=(10, 5), r=14), s('sw4', 2, pad=(10, 5), r=14)]))

    cap('Imp', 'Impostazioni', 'Settings', ('#5F6265', LIGHT),
        pag(L('Avvio e ingresso', 'Start-up and input'),
            [L('Audio acceso all’avvio.', 'Audio on at start-up.'),
             L('Ingresso strumento.', 'Instrument input.')],
            schermo=sch(V.imp_canale(), 'audio'), segni=[s('auto', 1, pad=(4, 7), r=16, at='tl'), s('canale', 2, pad=5, r=24, at='tr')]),
        pag('Buffer',
            [L(f'Lascia {b("Auto")}.', f'Leave it on {b("Auto")}.'), L('Scatti? Alza il buffer.', 'Crackles? Raise the buffer.'),
             L(f'{b(S("minimum_latency"))}: meno ritardo.', f'{b(S("minimum_latency"))}: less delay.')],
            schermo=sch(V.imp_buffer(), 'audio'), segni=[s('auto', 1, pad=4, r=22), s('num', 2, pad=4, r=22, at='tr'), s('lat', 3, pad=4, r=22, at='bl')]))

    # sempre l'ultimo: chiude il tutorial con un grazie
    cap('Errore', 'Segnala un errore', 'Report a problem', SMALTI['reverb'],
        pag(L('Qualcosa non va?', 'Something wrong?'),
            [L(f'Apri {b(S("nav_settings"))} e scorri in fondo.', f'Open {b(S("nav_settings"))} and scroll to the bottom.'),
             L(f'{b(S("save_report"))}: scegli la cartella.', f'{b(S("save_report"))}: pick a folder.'),
             L('Allegalo a una segnalazione su GitHub.', 'Attach it to a GitHub issue.')],
            guida=L('Mandaci un rapporto.', 'Send us a report.'),
            schermo=sch(V.imp_diagnosi(), 'audio', gap=14), segni=[s('nav-audio', 1, pad=3, r=28), chiaro('diag', 22), s('salva', 2, 'tap', gx=.14, gy=.92, pad=4, r=26, at='br')]),
        pag(L('Grazie di cuore!', 'Thank you so much!'),
            guida=L('Il tuo rapporto ci aiuta a correggere gli errori. Se l’app migliora, è anche merito tuo.',
                    'Your report helps us fix bugs. If the app keeps getting better, it’s thanks to you too.'),
            schermo=grazie()))

    return out
