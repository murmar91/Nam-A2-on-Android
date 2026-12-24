"""Le schermate in orizzontale (§7z56), telefono 780 × 360, con le misure dell'interfaccia larga."""
from kit import *
from testi import S, L
import testi
from schermate import PRESET, N_PRESET, nomi_scene

CSS_LARGO = '''
.win{position:absolute;inset:0;display:flex;gap:8px;padding:8px 10px 8px 32px;font-size:15px;line-height:1.3}
.win .rz{box-shadow:2px 2px 5px #000000E6,-2px -2px 5px #FFE9B012}
.cam{position:absolute;left:6px;top:170px;width:20px;height:20px;border-radius:50%;background:#000;box-shadow:0 0 0 1.5px #FFFFFF14}
.navp{flex:none;width:80px;border-radius:22px;padding:6px 0;gap:2px;display:flex;flex-direction:column;align-items:center}
.nv{width:78px;height:53px;border-radius:15px;border:1px solid transparent;gap:3px;display:flex;flex-direction:column;align-items:center;justify-content:center;color:#C9BEA2}
.nv span{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:13px;line-height:14px;text-transform:uppercase;color:#EFE3C4;white-space:nowrap}
.nv.on{background:#CAA24F26;border-color:#CAA24F73;color:#CAA24F}
.wpl{position:relative;flex:none;display:flex;align-items:center;height:48px;border-radius:13px;padding:0 10px 0 3px;gap:2px}
.pb{flex:none;width:42px;height:44px;display:flex;align-items:center;justify-content:center}
.pst{height:42px;border-radius:11px;background:#0000001A;box-shadow:inset 0 0 0 1px #00000024;display:flex;align-items:center}
.wk{flex:none;height:38px;padding:0 10px;display:flex;align-items:center;justify-content:center;border:1.5px solid #15110A;border-radius:8px;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:15px;letter-spacing:.07em;text-transform:uppercase;white-space:nowrap}
.trk{background:#0D0B08;box-shadow:inset 2px 2px 4px #000000CC,inset -2px -2px 4px #FFFFFF10;border-radius:12px}
.tb2{flex:1;display:flex;align-items:center;justify-content:center;gap:7px;border-radius:9px;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 36;font-weight:800;font-size:19px;letter-spacing:.04em;text-transform:uppercase}
.tb2 small{font-family:'Atkinson Hyperlegible Next',Verdana,sans-serif;font-size:14px;font-weight:600;letter-spacing:0;opacity:.85}
.ped{position:relative;flex:none;border:1.5px solid #000;border-radius:12px;box-shadow:2px 2px 5px #000000E6}
.st{display:inline-flex;align-items:center;gap:6px;height:24px;padding:0 9px 0 5px;border-radius:12px;background:#14110C;color:#F3ECD8;font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:14px;letter-spacing:.05em}
.st span:last-child{min-width:22px;text-align:center}
.win .tn{font-size:24px;line-height:26px;letter-spacing:.035em}
.mp{flex:none;width:55px;height:46px;border-radius:9px;border:1.5px solid #000;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:3px}
.mp span:last-child{font-family:'Big Shoulders','Arial Narrow',sans-serif;font-variation-settings:"opsz" 14;font-weight:800;font-size:15.5px;line-height:17px;letter-spacing:.01em;text-transform:uppercase;white-space:nowrap}
.mp.cur{box-shadow:0 0 0 2px #15120D,0 0 0 4.5px #EFE3C4}
'''


def colori(k, on):
    """Smalto dei riquadri larghi (panelColors): acceso il colore pieno, spento molto scurito con le scritte crema."""
    base, fg = SMALTI[k]
    if not on:
        b = mix(base, '#000000', .58)
        return f'background:linear-gradient(180deg,{mix(b, "#FFFFFF", .07)},{b} 22%,{b} 55%,{mix(b, "#000000", .18)});color:#F7F1E0'
    scuro = fg == DARK
    return f'background:linear-gradient(180deg,{mix(base, "#FFFFFF", .14)},{base} 22%,{base} 55%,{mix(base, "#000000", .1 if scuro else .18)});color:{DARK if scuro else "#FFFFFF"}'


def menu(sel, live):
    voci = ([('rig', 'Rig'), ('scene', 'Scene'), ('midi', 'Performance'), ('tuner', S('tuner')), ('studio', 'Studio'), ('audio', S('nav_settings'))]
            if live else [('rig', 'Board'), ('amp', 'Amp'), ('studio', 'Studio'), ('audio', S('nav_settings'))])
    return '<div class="navp pan">' + ''.join(f'<div class="nv{" on" if k == sel else ""}" data-t="nav-{k}">{ico(k)}<span>{n}</span></div>' for k, n in voci) + '</div>'


def freccia(d, w=42, h=44):
    return f'<span class="pb" style="width:{w}px;height:{h}px">{ico(d, 17, DARK)}</span>'


def targa(i):
    return (f'<div class="wpl plate"><span class="pb" data-t="led">{led(True, 22)}</span><span class="pb" data-t="tuner">{ico("tuner", 24, DARK)}</span>'
            f'<div class="pst w1" style="margin:0 8px 0 6px">{freccia("prev")}<div class="w1 row" style="justify-content:center;gap:10px"><span class="nm el" style="font-size:26px;line-height:30px">{PRESET[i]}</span><span style="flex:none;font-size:14px;font-weight:600">{S("place_0_1", i + 1, N_PRESET)}</span></div>{freccia("next")}</div>'
            f'<span class="wk" data-t="mode">{S("mode_live")}</span><div class="col" style="align-items:flex-end;margin-left:8px"><span class="lbl" style="font-size:13px;line-height:14px">CPU</span><b style="font-size:16px;line-height:18px;font-weight:600">9 %</b></div></div>')


def stato(on):
    return f'<span class="st">{led(on, 14)}<span>{"ON" if on else "OFF"}</span></span>'


def pedale(k, n, tipo, val, on, t='', st=''):
    return (f'<div class="ped" style="width:96px;height:180px;{colori(k, on)};{st}"{T(t)}><div class="col" style="position:absolute;inset:0;align-items:center;padding:9px 3px 0;gap:1px">{stato(on)}<span class="tn" style="margin-top:4px">{n}</span>'
            f'<span style="font-size:14px;line-height:17px;font-weight:600">{tipo}</span><span style="font-size:15px;line-height:17px;font-weight:700;text-align:center">{val}</span></div>'
            f'<div style="position:absolute;left:0;right:0;bottom:0;height:58px;display:flex;align-items:center;justify-content:center"><span class="dome" style="width:44px;height:44px"{T(t + "-foot" if t else "")}></span></div></div>')


def board():
    n = nomi_scene()
    ch = lambda x, st='': f'<span class="chip rz" style="height:40px;border-radius:20px;font-size:15px;padding:0 13px;{st}">{x}</span>'
    sc = ''
    for i, x in enumerate(n):
        k = ink_su(SCENE[i])
        a = i == 1
        sc += ch(f'<span style="width:11px;height:11px;border-radius:50%;background:{k if a else SCENE[i]}"></span>{i+1} · {x}', f'gap:8px;' + (f'background:{SCENE[i]};color:{k};border:2px solid #EFE3C4;font-weight:700' if a else ''))
    tabs = ''.join(f'<span class="tb2" style="{"background:linear-gradient(180deg,#E3C47A,#CBA44F 50%,#B48C3C);color:#15110A" if i == 0 else ""}">{a}<small>{c}</small></span>' for i, (a, c) in enumerate((('Pre', '2/4'), ('Amp', '1/1'), ('Post', '2/4'))))
    pre = (pedale('gate', 'Gate', S('threshold'), '-60 dB', True, 'w1') + pedale('boost', 'Boost', 'Clean', '+6 dB', False, 'w2')
           + pedale('comp', 'Comp', S('simple'), 'Sustain 50%', False, 'w3') + pedale('drive', 'Drive', 'Overdrive', 'Gain 5', True, 'w4'))
    amp = pedale('nam', 'NAM 1', 'A2-Full', 'RMonster MG', True)
    post = pedale('eq', 'EQ', '3 bands', S('mids_0f_db').replace('%+.0f', '+2'), True)
    sez = lambda x: f'<div class="trk row" style="flex:none;height:192px;padding:0 6px;gap:8px">{x}</div>'
    corpo = (f'<div class="row" style="justify-content:space-between;height:40px">{sc}{ch(ico("plus", 18, GOLD), "width:40px;padding:0")}{ch(S("scenes_edit_all"))}</div>'
             f'<div class="row" style="height:42px;margin-top:7px;gap:8px"><div class="trk w1" style="height:42px;display:flex;gap:4px;padding:3px">{tabs}</div>{ch(S("board_setup"))}</div>'
             f'<div class="row" style="position:absolute;left:0;right:0;top:96px;gap:8px;overflow:hidden;padding:2px 0">{sez(pre)}{sez(amp)}{sez(post)}</div>')
    return (f'<div class="tex"></div><div class="win"><i class="cam"></i>{menu("rig", False)}<div class="w1 col" style="gap:8px">{targa(5)}<div class="w1" style="position:relative;min-height:0">{corpo}</div></div></div>')


def controlli():
    c = [[('gate', 'Gate', True), ('boost', 'Boost', False), ('comp', 'Comp', False), ('drive', 'Drive', True)], [('nam', 'NAM 1', True)],
         [('eq', 'EQ', True), ('chorus', 'Chorus', False), ('delay', 'Delay', True), ('reverb', 'Reverb', True)]]
    mp = lambda k, n, on: f'<div class="mp{" cur" if n == "Delay" else ""}" style="{colori(k, on)}" data-t="mp-{k}">{led(on, 11)}<span>{n}</span></div>'
    catena = ''.join('<div class="row" style="gap:4px">' + ''.join(mp(*x) for x in g) + '</div>' for g in c)
    it = testi.lingua == 'it'
    ks = [[(.52, '380 ms', S('time')), (.37, '35 %', S('repeats')), (.3, '30 %', S('level')), (.5, S('center'), 'Mix'), (.5, '50 %', S('tone'))],
          [(.2, '20 %', S('modulation')), (0, '0 %', 'Shimmer'), (.5, '50 %', S('ducking')), (.16, '400 ms', S('duck_recovery'))]]
    riga = lambda r: '<div class="row" style="justify-content:space-evenly">' + ''.join(
        f'<div class="col" style="align-items:center;{"width:68px" if len(r) == 5 else "min-width:66px"}">{knob(f, 58, DARK, .9)}<span style="font-size:15px;line-height:17px;font-weight:600;white-space:nowrap">{v}</span><span class="lbl" style="font-size:12.5px;line-height:15px;letter-spacing:.02em;opacity:1">{n}</span></div>' for f, v, n in r) + '</div>'
    pann = (f'<div class="col" style="flex:none;width:350px;justify-content:space-evenly;border:1.5px solid #000;border-radius:12px;background:linear-gradient(180deg,#F4EBD3,#F2E8CC 22%,#F2E8CC 60%,#DAD1B8);color:#15110A" data-t="manopole">{riga(ks[0])}{riga(ks[1])}</div>')
    tipi = ''.join(f'<span class="chip {"sk on" if x == S("analog") else "rz"}" style="flex:1 1 auto;padding:0 4px;font-size:14px">{x}</span>' for x in (S('digital'), S('analog'), S('tape'), 'Reverse'))
    sx = (f'<div class="w1 col" style="gap:7px;padding:1px 9px 0 1px"><div class="row" style="height:36px;gap:8px"><span class="pt w1" style="font-size:32px;line-height:32px">Delay</span>{chip("Preset", st="font-size:15px;padding:0 12px")}{sw(True)}</div><div class="row" style="gap:4px">{tipi}</div></div>')
    corpo = (f'<div class="row" style="height:46px;gap:8px"><span class="rz" style="width:40px;height:40px;border-radius:13px;flex:none;display:flex;align-items:center;justify-content:center" data-t="giu">{ico("down")}</span><div class="row w1" style="justify-content:space-between;gap:8px">{catena}</div></div>'
             f'<div class="pan" style="position:absolute;left:0;right:0;top:58px;bottom:0;border-radius:16px;display:flex;padding:7px 7px 7px 12px;gap:10px">{sx}{pann}</div>')
    return (f'<div class="tex"></div><div class="win"><i class="cam"></i>{menu("rig", False)}<div class="w1 col" style="gap:8px">{targa(5)}<div class="w1" style="position:relative;min-height:0">{corpo}</div></div></div>')


def live():
    n = nomi_scene()
    it = testi.lingua == 'it'
    sc = ''
    for i, x in enumerate(n):
        k = ink_su(SCENE[i])
        a = i == 1
        sc += (f'<span class="w1{"" if a else " rz"}" style="height:44px;border-radius:22px;display:flex;align-items:center;justify-content:center;gap:9px;font-size:17px;font-weight:700;{f"background:{SCENE[i]};color:{k};border:2.5px solid #EFE3C4" if a else ""}"><span style="width:12px;height:12px;border-radius:50%;background:{k if a else SCENE[i]}"></span>{i+1} · {x}</span>')
    sc += f'<span class="rz" style="flex:none;width:44px;height:44px;border-radius:22px;display:flex;align-items:center;justify-content:center">{ico("plus", 20, GOLD)}</span>'
    d = ',' if it else '.'
    ks = ''.join(f'<div class="row" style="gap:3px">{knob(f, 58, DARK, .9)}<div class="col"><span style="font-size:19px;font-weight:700;line-height:21px">{v}</span><span class="lbl" style="font-size:13.5px;line-height:15px;letter-spacing:.02em">{x}</span></div></div>'
                 for f, v, x in ((.55, f'5{d}5', S('grit')), (.6, f'6{d}0', S('tone')), (.67, f'6{d}7', 'Volume')))
    amp = f'<div class="plate col" style="flex:1;border-radius:11px;padding:7px 10px 6px 11px;justify-content:space-between"><span class="tn el" style="font-size:20px;line-height:22px">NAM 1 · RMonster MG 212</span><div class="row" style="justify-content:space-between;margin-left:-4px">{ks}</div></div>'
    bp = lambda k, x, on, t='': (f'<div class="col" style="border:2px solid #000;border-radius:12px;padding:7px 2px 8px;align-items:center;justify-content:space-between;{colori(k, on)}"{T(t)}>{stato(on)}<span class="tn" style="font-size:{21.5 if len(x) > 8 else 24}px;letter-spacing:.02em">{x}</span><span class="dome"></span></div>')
    ped = ''.join((bp('boost', 'Boost', False), bp('comp', 'Comp', False), bp('drive', 'Overdrive', True, 'b3'), bp('phaser', 'Chorus', False), bp('delay', 'Delay', True), bp('reverb', 'Reverb', True)))
    corpo = (f'<div class="row" style="height:44px;gap:7px">{sc}</div><div style="position:absolute;left:0;right:0;top:52px;bottom:0;display:flex;gap:8px"><div class="col" style="flex:none;width:316px;gap:8px">{amp}{amp.replace("NAM 1 · RMonster MG 212", "NAM 2 · HW DR Hot 212")}</div>'
             f'<div class="w1" style="display:grid;grid-template-columns:repeat(3,minmax(0,1fr));grid-template-rows:repeat(2,minmax(0,1fr));gap:8px">{ped}</div></div>')
    tg = (f'<div class="wpl plate" style="height:60px"><span class="pb" style="width:46px;height:54px">{led(True, 24)}</span><div class="pst w1" style="height:52px;margin:0 8px 0 2px;border-radius:12px">{freccia("prev", 54, 52)}<div class="w1 col" style="align-items:center"><span class="nm el" style="font-size:31px;line-height:31px">{PRESET[5]}</span><span style="font-size:14px;line-height:16px;font-weight:600">{S("sound_0_1", 6, N_PRESET)}</span></div>{freccia("next", 54, 52)}</div>'
          f'<div class="row" style="gap:7px"><span class="wk" style="width:44px;height:44px;padding:0" data-t="punti"><svg width="22" height="22" viewBox="0 0 24 24" aria-hidden="true" fill="#15110A"><circle cx="5" cy="12" r="2.1"/><circle cx="12" cy="12" r="2.1"/><circle cx="19" cy="12" r="2.1"/></svg></span><span class="wk" style="height:44px">{S("mode_setup")}</span></div><div class="col" style="align-items:flex-end;margin-left:8px"><span class="lbl" style="font-size:13px;line-height:14px">CPU</span><b style="font-size:16px;line-height:18px;font-weight:600">9 %</b></div></div>')
    return (f'<div class="tex"></div><div class="win"><i class="cam"></i>{menu("rig", True)}<div class="w1 col" style="gap:8px">{tg}<div class="w1" style="position:relative;min-height:0">{corpo}</div></div></div>')


def pagine(pag, s, b):
    return (
        pag('Board',
            [L(f'{b("Tocca")}: manopole.', f'{b("Tap")}: knobs.'),
             L(f'{b("Pulsante cromato")}: acceso o spento.', f'{b("Chrome button")}: on or off.'),
             L(f'{b("Tieni premuto")}: sposta.', f'{b("Hold")}: move.')],
            guida=L('Gira il telefono: cambiano i gesti.', 'Turn the phone: gestures change.'),
            schermo=board(), dove='dx', segni=[s('w1', 1, 'tap', gx=.86, gy=.6, pad=1, r=13), s('w2-foot', 2, 'tap', gx=.8, gy=.8, pad=4, r=30, at='tl'), s('w3', 3, 'hold', gx=.86, gy=.72, pad=1, r=13)]),
        pag(L('Le manopole', 'The knobs'),
            [L(f'{ico("down", 17, DARK, 3)} torna alla Board.', f'{ico("down", 17, DARK, 3)} goes back to the Board.'),
             L('Altro pedale, altre manopole.', 'Another pedal, other knobs.')],
            coda=L('Sul tablet stanno sotto i pedali.', 'On a tablet they sit below the pedals.'),
            schermo=controlli(), dove='sx', segni=[s('giu', 1, pad=3, r=16, at='bl'), s('mp-drive', 2, 'tap', gx=.8, gy=1, pad=3, r=12, at='tr'), s('manopole', None, pad=0, r=13)]),
        pag('Live',
            [L(f'{b("⋯")} Editor e MIDI learn.', f'{b("⋯")} Editor and MIDI learn.'),
             L(f'{b("Tocca")}: acceso o spento.', f'{b("Tap")}: on or off.')],
            schermo=live(), dove='sx', segni=[s('punti', 1, 'tap', gx=.8, gy=1.0, pad=4, r=12, at='bl'), s('b3', 2, 'tap', gx=.78, gy=.86, pad=2, r=13, at='tl')]),
    )
