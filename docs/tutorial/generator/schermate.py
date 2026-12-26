"""Le schermate dell'app mostrate dal tutorial, in verticale. Una funzione per schermata, HTML pronto."""
from kit import *
from testi import S, L
import random

N_PRESET = 30
PRESET = ['Pinky Fluid · solo (HW 412)', 'Pinky Fluid · clean rhythm',
          'JCM800 · classic rock', 'JCM800 hot-rod · dirtier hard rock', 'Wizard 800 · hard rock', 'Edge of Pop · chime and dotted delay',
          'Queentarist · solo', 'San Tana · singing solo', 'Clean Pop Blues']


# ------------------------------------------------------------------ Board

def barra_preset(i=8):
    return (f'<div class="pan row" style="border-radius:22px;padding:8px 10px;gap:8px">{rnd("◀", t="prev")}'
            f'<div class="w1" data-t="nome"><div class="meta el">{S("preset_0_1", i + 1, N_PRESET)}</div><div class="nm el pri" style="font-size:20px;line-height:24px">{PRESET[i]}</div></div>'
            f'{rnd("▶", t="next")}{btn("Preset", t="preset", st="height:40px")}</div>')


def scena_chip(i, nome, attiva=False, t=''):
    c = SCENE[i]
    k = ink_su(c)
    n = f'{i + 1} · {nome}' if nome else f'{i + 1}'
    st = f'background:{c};color:{k};border:2px solid #EFE3C4;' if attiva else ''
    return (f'<span class="chip{"" if attiva else " rz"}" style="{st}min-width:44px;padding:0 12px;font-weight:700"{T(t)}>'
            f'<span style="width:10px;height:10px;border-radius:50%;background:{k if attiva else c}"></span>{n}</span>')


def striscia(nomi=('',), attiva=0):
    out = ''.join(scena_chip(i, n, i == attiva, f'sc{i}') for i, n in enumerate(nomi))
    out += '<span class="chip rz pri" style="min-width:44px;padding:0 12px;font-size:16px;font-weight:700" data-t="sc+">+</span>'
    if len(nomi) > 1:
        out += chip(S('scenes_edit_all'))
    return f'<div class="row" style="gap:8px;padding:2px">{out}</div>'


def schede(sel=0, conti=('3/4', '1/1', '2/4')):
    out = ''
    for i, (n, c) in enumerate(zip(('Pre', 'Amp', 'Post'), conti)):
        on = i == sel
        st = 'background:linear-gradient(180deg,#E3C47A,#CBA44F,#B48C3C);color:#15110A' if on else 'opacity:.72'
        out += (f'<div class="row w1" style="height:44px;border-radius:8px;gap:8px;justify-content:center;{st}" data-t="tab{i}">'
                f'<span class="tn" style="font-size:17px">{n}</span><span style="font-size:12px;font-weight:500;opacity:.85">{c}</span></div>')
    return f'<div class="row" style="gap:4px;padding:4px;border-radius:11px;background:#0D0B08;box-shadow:inset 2px 2px 4px #000000CC" data-t="schede">{out}</div>'


def riga_sezione(nome, dx):
    return f'<div class="row" style="gap:8px;padding:0 4px"><div class="w1 sec">{nome}</div>{dx}</div>'


def board(i=8):
    t = [tile('gate', 'Gate', S('threshold'), '-60 dB', True, t='p1'), tile('boost', 'Boost', 'Clean', '+6 dB', False, t='p2'),
         tile('comp', 'Comp', S('simple'), 'Sustain 50%', True, t='p3'), tile('drive', 'Drive', 'Overdrive', 'Gain 5', True, t='p4')]
    return (barra_preset(i) + striscia() + schede() + riga_sezione('Pre', chip(S('board_setup'), t='setup'))
            + f'<div style="margin-top:0">{griglia(t)}</div>')


def catena():
    """Setup della catena: tocco = tolto o rimesso, tenuto = spostato."""
    def p(n, k, nome, c=True, t='', on=True):
        if not c:
            st = 'background:#EFE3C41A;border:1px solid #EFE3C459;color:#EFE3C4;opacity:.42;box-shadow:none'
        else:
            st = smalto(k, on) + (';border:2px solid #CAA24F' if k == 'nam' else '')
        return (f'<div class="tile w1" style="height:64px;padding:5px 6px;gap:0;justify-content:center;{st}"{T(t)}><span style="font-size:10px;line-height:13px;opacity:.8">{n}</span>'
                f'<span class="tn" style="font-size:16px;line-height:20px;{"" if on or not c else "opacity:.65"}">{nome}</span><span style="font-size:10px;line-height:13px;opacity:.8">mono</span></div>')
    pre = [p(1, 'gate', 'Gate'), p(2, 'pitch', 'Pitch', False, 'giu'), p(3, 'boost', 'Boost', on=False), p(4, 'comp', 'Comp'), p(5, 'wah', 'Wah', False), p(6, 'drive', 'Drive', t='sposta')]
    tit = lambda x: f'<div class="tn" style="font-size:14px;text-align:center;opacity:.8;line-height:18px">{x}</div>'
    linea = '<div style="width:2px;height:16px;background:#CAA24F;margin:0 auto"></div>'
    return (barra_preset() + striscia() + riga_sezione(S('chain_order'), chip(S('done'), True, t='fatto'))
            + swrow(S('split_title'), False)
            + f'<div class="col" style="gap:8px">{tit("Pre")}{griglia(pre, 3, 10)}</div>'
            + f'<div style="margin:-12px 0">{linea}</div>'
            + f'<div class="col" style="gap:8px">{tit("Amp")}{griglia([p(8, "nam", "NAM 1"), p(9, "eq", "EQ"), p(10, "nam", "NAM 2", False)], 3, 10)}</div>')


def effetto():
    """Pagina di un effetto: tipi, manopole nel pannello del colore del pedale (§7z55)."""
    striscia_fx = ''.join(chip(x, x == 'Drive') for x in ('Boost', 'Comp', 'Drive', 'EQ', 'Chorus', 'Delay'))
    tipi = ''.join(chip(x, x == 'Overdrive') for x in ('Overdrive', 'Distortion', 'Fuzz', 'Tube', 'Tape'))
    base = SMALTI['drive'][0]
    pann = f'background:linear-gradient(180deg,{mix(base, "#FFFFFF", .14)} 0,{base} 22%,{base} 60%,{mix(base, "#000000", .18)});color:#FFFFFF;border:1.5px solid #000;border-radius:12px;box-shadow:5px 5px 12px #000000E6'
    ks = [(.5, '50 %', 'Gain', 'k1'), (.5, '50 %', 'Tone', 'k2'), (.667, '+0,0 dB' if testi.lingua == 'it' else '+0.0 dB', 'Level', 'k3'), (1, '100 %', 'Mix', 'k4')]
    man = ''.join(knobc(f, v, n, 72, c='#FFFFFF', t=t) for f, v, n, t in ks)
    return (f'<div class="row" style="gap:10px;margin:0 -14px;padding:0 14px;overflow:hidden">{striscia_fx}</div><div class="pt" style="white-space:nowrap">{S("drive_saturation")}</div>'
            f'<div class="row" style="gap:10px;padding:0 2px">{chip("Preset", t="fxpreset")}<div class="w1"></div><span class="lbl">{S("on")}</span>{sw(True)}</div>'
            f'<div class="row" style="gap:10px;margin:0 -14px;padding:0 14px;overflow:hidden">{tipi}</div>'
            f'<div class="row" style="align-items:flex-start;padding:14px 6px;margin:2px 2px 0;{pann}" data-t="pannello">{man}</div>')


def ampli():
    """Pagina Amp: da dove si carica un ampli."""
    card = (f'<div class="pan col" style="border-radius:22px;padding:16px;gap:10px"><div class="row" style="gap:8px">{ico("amp", 22, GOLD)}<div class="ct w1 el">{S("nam_model_0", 1)}</div><span class="lbl" style="opacity:.75">{S("on")}</span>{sw(True)}</div>'
            f'<div style="font-size:16px;font-weight:600;line-height:21px" class="el">RMonster MG 212 - mattfig</div>'
            f'<div class="row" style="gap:10px">{btn(S("load_nam"), True, t="nam")}{btn("TONE3000", t="tone")}</div>'
            f'<div class="row" style="gap:10px">{btn(S("library"), t="lib")}{btn(S("remove"))}</div>'
            f'<div class="sub" style="margin-top:4px">{S("ir_cabinet")}</div><div class="row" style="gap:10px">{btn(S("load_ir_wav"))}{btn("TONE3000")}</div>'
            f'<div class="row" style="gap:10px">{btn(S("ir_library"))}</div></div>')
    return f'<div class="row" style="gap:10px">{chip("NAM 1", True)}{chip("NAM 2")}</div><div style="margin-top:4px">{card}</div>'


# ------------------------------------------------------------------ Impostazioni

def livelli(acceso=True, db=('−19 dB', '−14 dB'), f=(68, 77), m=74):
    stato = '48 kHz · buffer 192 · ~8 ms · MMAP' if acceso else S('engine_stopped')
    return (f'<div class="col" style="gap:8px;padding:0 2px">{tape(stato, acceso)}<div class="col" style="gap:2px">'
            f'{meter("IN", f[0] if acceso else 0, db[0] if acceso else "−∞", m if acceso else None, t="in")}{meter("OUT", f[1] if acceso else 0, db[1] if acceso else "−∞")}</div></div>')


def tendina(titolo, voce, t=''):
    return (f'<div class="col" style="gap:6px"{T(t)}><div class="sec" style="padding:0 4px">{titolo}</div><div class="rz row" style="height:47px;border-radius:22px;padding:0 16px;font-size:14px;font-weight:600">'
            f'<span class="w1 el">{voce}</span><span style="opacity:.6">▾</span></div></div>')


def _usb():
    return L('Scheda USB', 'USB interface') + ' · USB'


def imp_ingresso():
    return (tendina(S('input'), _usb()) + f'<div style="margin-top:2px">{tendina(S("output"), _usb())}</div>' + swrow(S('auto_start'), False, st='margin-top:4px')
            + f'<div style="padding:0 4px">{chip(S("usb_driver_all"), True)}</div>')


def imp_canale():
    """Da «Uscita» in giù: avvio automatico, canale della chitarra."""
    m = lambda n, f, db: (f'<div class="row" style="gap:8px;height:18px"><span class="lbl" style="width:30px">{n}</span>{bar(f, h=6)}<span style="width:46px;text-align:right;font-size:12px">{db}</span></div>')
    return (tendina(S('input'), _usb()) + tendina(S('output'), _usb()) + swrow(S('auto_start'), True, t='auto', st='margin-top:4px')
            + f'<div style="padding:0 4px">{chip(S("usb_driver_all"), True)}</div>'
            + f'<div class="sec" style="padding:0 4px;margin-top:4px">{S("guitar_channel")}</div><div class="row" style="gap:10px;padding:0 2px"><span class="row" style="gap:10px" data-t="canale">{chip("IN 1", True)}{chip("IN 2")}</span></div>'
            + f'<div class="col" style="gap:4px;padding:0 2px">{m("IN1", 66, "−19 dB")}{m("IN2", 0, "−∞")}</div>')


def imp_buffer():
    r = lambda *c: f'<div class="row" style="gap:10px;padding:0 2px">{"".join(c)}</div>'
    s = lambda k: f'<div class="sec" style="padding:0 4px;margin-top:4px">{S(k)}</div>'
    return (s('mode') + r(chip(S('expert'), True), chip('Live')) + s('sample_rate') + r(chip(S('rate_auto'), True), chip('44,1 kHz'), chip('48 kHz')) + s('output_buffer')
            + f'<div class="row" style="gap:10px;padding:0 2px"><span data-t="auto" style="display:flex">{chip(S("buffer_auto"), True)}</span><span class="row" style="gap:10px" data-t="num">{"".join(chip(x) for x in "1234")}</span></div>'
            + f'<div class="row" style="padding:0 2px">{chip(S("minimum_latency"), t="lat")}</div>')


def imp_diagnosi():
    """In fondo a Impostazioni: le ultime due schede, Motore e Diagnosi."""
    r = lambda x, d=13, o=1: f'<div class="el" style="font-size:{d}px;line-height:{d * 1.35:.1f}px;opacity:{o}">{x}</div>'
    v = ',' if testi.lingua == 'it' else '.'
    motore = (r(f'48000 Hz · buffer 192 (burst 96) · {S("buffer_auto")}') + r(f'{S("exclusive_mmap")} · ~8 ms · xrun 0')
              + r(S('input_bridge_0_1_2', f'2{v}0', '+3', 0), 12, .7) + r('ADPF attivo · CPU 6 %', 12, .7))
    return (f'<div class="well col" style="padding:14px;gap:4px"><div class="ct">{S("engine")}</div>{motore}</div>'
            f'<div class="well col" style="padding:16px;gap:10px" data-t="diag"><div class="ct">{S("diagnostics")}</div>'
            f'<div class="hint" style="opacity:.75">{S("if_problems_send_report")}</div>'
            f'<div class="row" style="gap:10px">{btn(S("send_report"), True, t="invia")}{btn(S("save_report"), t="salva")}</div></div>')


def dialogo_ingresso():
    body = (f'<div class="col" style="gap:14px"><div class="row">{bar(46, h=12)}</div><div class="row"><span style="font-size:16px;line-height:22px" data-t="esito">{S("ig_low")}</span></div><div style="height:26px"></div></div>')
    return dialog(S('ig_title'), body, [(S('close'), '', 0), (S('ig_apply_0', '+8'), 'app', 0)], top=196)


# ------------------------------------------------------------------ Global preset

def global_preset():
    rows = ''
    for i, n in enumerate(PRESET[:12]):
        on = i == 2
        st = 'background:linear-gradient(180deg,#E3C47A,#CBA44F,#B48C3C);border:1.5px solid #F3ECD8;border-radius:8px;color:#15110A;box-shadow:3px 3px 7px #000000E6' if on else 'background:#2A241A;border-radius:8px'
        rows += (f'<div class="row" style="flex:none;height:56px;padding-left:12px;{st}"{T(f"r{i+1}")}>{led(on, 15)}<span class="nm" style="font-size:19px;width:33px;text-align:right;margin:0 11px 0 0;padding-left:7px;color:{"#15110A" if on else SEC}">{i+1}</span>'
                 f'<span class="nm w1" style="font-size:22px;line-height:23px;text-wrap:balance">{n}</span><span style="width:44px;height:56px;display:flex;align-items:center;justify-content:center" data-t="m{i+1}">{ico("more", 22, DARK if on else SEC)}</span></div>')
    return (f'<div class="tex"></div><div style="position:absolute;inset:32px 0 24px;display:flex;flex-direction:column;gap:10px;padding:10px 0"><div class="row" style="gap:10px;padding:0 12px 0 14px"><div class="pt w1" style="font-size:36px;line-height:36px">{S("global_preset")}</div>'
            f'{rnd(ico("close", 20), 44)}</div><div class="col" style="flex:1;min-height:0;overflow:hidden;gap:5px;padding:0 12px">{rows}</div>'
            f'<div class="row" style="gap:10px;padding:0 12px" data-t="salva"><span class="btn rz pri w1" style="height:48px;font-size:15px;padding:0 12px">{S("save_new")}</span><span class="btn rz w1" style="height:48px;font-size:15px;padding:0 12px">{S("update_active")}</span></div></div>')


# ------------------------------------------------------------------ Live

def attrezzo(k, x, on=False, t=''):
    st = 'background:#CAA24F26;border:1px solid #CAA24F73;color:#CAA24F' if on else ''
    return f'<span class="row w1{"" if on else " rz"}" style="height:46px;border-radius:16px;gap:8px;justify-content:center;font-size:14px;font-weight:600;{st}"{T(t)}>{ico(k)}{x}</span>'


def attrezzi(edit=False, learn=False):
    return (f'<div class="row" style="gap:10px;flex:none">{attrezzo("edit", "Editor", edit, "editor")}{attrezzo("midi", "MIDI learn", learn, "learn")}'
            f'<span class="rz" style="width:46px;height:46px;border-radius:16px;display:flex;align-items:center;justify-content:center;flex:none">{ico("up")}</span></div>')


def tile_live(k, n, on, t='', extra=''):
    return tile(k, n, None, None, on, h=132, t=t, st='padding:9px 4px 8px').replace('</div><div style="flex:1"></div>', f'</div>{extra}<div style="flex:1"></div>', 1)


def pedali_live(badge=None, attesa=False):
    b = lambda x, on: f'<span style="position:absolute;right:6px;top:6px;padding:3px 7px;border-radius:8px;font-size:11px;line-height:14px;font-weight:700;background:{"#CAA24F" if on else "#0000008C"};color:{"#15110A" if on else "#FFF"}">{x}</span>'
    q = [('drive', 'Overdrive', True, 'l1'), ('delay', 'Delay', True, 'l2'), ('reverb', 'Reverb', False, 'l3')]
    return griglia([tile_live(k, n, on, t, b(*badge[i]) if badge and badge[i] else '') for i, (k, n, on, t) in enumerate(q)], 3)


def manopole_live():
    v = ('5,0', '5,0', '6,5') if testi.lingua == 'it' else ('5.0', '5.0', '6.5')
    ks = ''.join(knobc(f, x, n, 92, 104, DARK) for f, x, n in ((.5, v[0], S('grit')), (.5, v[1], S('tone')), (.65, v[2], 'Volume')))
    return f'<div class="plate row" style="justify-content:space-evenly;padding:14px 8px" data-t="manopole">{ks}</div>'


def rig_live(i=2):
    return (f'<div class="col" style="align-items:center;gap:4px;padding-top:2px"><div class="ct" style="font-size:20px;color:#CAA24F">{S("choose_sound")}</div><div class="row" style="width:100%;gap:8px">{rnd("◀", 56, "sprev", fs=19)}'
            f'<div class="w1" style="text-align:center"><div class="nm pri" style="font-size:32px;line-height:33px;text-wrap:balance">{PRESET[i]}</div><div style="opacity:.75;line-height:19px;margin-top:2px">{S("sound_0_1", i + 1, N_PRESET)}</div></div>{rnd("▶", 56, "snext", fs=19)}</div></div>')


NOMI = (('Strofa', 'Verse'), ('Ritornello', 'Chorus'), ('Solo', 'Solo'), ('Finale', 'Outro'))


def nomi_scene():
    return [L(*n) for n in NOMI]


def quadro_scena(i, nome, ped, attiva, t='', badge=''):
    c = SCENE[i]
    k = ink_su(c)
    bg = c if attiva else mix(c, '#15120D', .22)
    return (f'<div class="w1 col" style="position:relative;aspect-ratio:1;border-radius:22px;padding:14px;justify-content:space-between;background:{bg};color:{k};{"border:4px solid #EFE3C4;padding:10px" if attiva else ""}"{T(t)}>'
            f'<span class="lbl" style="opacity:.9">{S("scene_0", i + 1)}</span><span class="nm" style="font-size:26px;line-height:28px">{nome}</span><span style="font-size:12px;line-height:16px;min-height:32px;display:flex;align-items:flex-end;opacity:.9">{ped}</span>{badge}</div>')


def scene(edit=False, n=4):
    ped = ('Overdrive', 'Overdrive, Reverb', 'Boost, Overdrive, Delay', 'Reverb')
    q = [quadro_scena(i, nome, ped[i], i == 1, f's{i+1}') for i, nome in enumerate(nomi_scene()[:n])]
    scelta = f'<div class="row" style="gap:10px;padding:0 2px"><span class="row" style="gap:10px" data-t="dove">{chip(S("scenes_edit_this"), True, "solo")}{chip(S("scenes_edit_all"), t="tutte")}</span></div>'
    piu = (f'<div class="rz row pri" style="height:64px;border-radius:20px;justify-content:center;gap:10px;font-weight:600" data-t="piu">{ico("plus")}{S("add_scene")}</div>' if edit else '')
    # nell'Editor la pagina è già scorsa: la scelta «Solo questa scena» resta sopra, sotto gli attrezzi
    return attrezzi(edit) + ('' if edit else scelta) + (f'<div class="hint" style="padding:0 6px">{S("scenes_hint")}</div>' if edit else '') + griglia(q, 2) + piu


def pedaliera():
    """Una pedaliera MIDI qualunque: il tasto si preme lì, non sullo schermo."""
    t = lambda x, on, tt='': f'<div class="col" style="align-items:center;gap:5px"{T(tt)}>{led(on, 10)}<span class="dome" style="width:36px;height:36px"></span></div>'
    return (f'<div class="row" style="margin:14px auto 0;width:250px;height:72px;border-radius:14px;background:linear-gradient(180deg,#45443E,#2C2B27);border:1.5px solid #000;box-shadow:5px 5px 12px #000000E6;justify-content:space-around;padding:2px 14px 0" data-t="pedaliera">'
            f'{t("A", False)}{t("B", True, "tasto-b")}{t("C", False)}</div>')


def midi_learn():
    """Rig in MIDI learn, con la pagina scorsa fino ai pedali."""
    return (attrezzi(False, True) + f'<div class="row" style="gap:10px;padding:0 2px">{chip(S("gesture_short"), True)}{chip(S("gesture_long"))}</div>'
            f'<div style="font-size:13px;line-height:18px;text-align:center;padding:0 6px;opacity:.85">{S("press_controller_key")}</div>'
            + f'<div style="margin-top:6px">{pedali_live([("CC 80", False), ("…", True), None])}</div>' + pedaliera())


# ------------------------------------------------------------------ Performance

def performance():
    n = nomi_scene()
    def q(l, x, lunga='', on=False, t=''):
        st = 'background:#CAA24F38;border:2px solid #CAA24F' if on else ''
        return (f'<div class="w1 col{"" if on else " rz"}" style="aspect-ratio:1.05;border-radius:22px;padding:12px;justify-content:space-between;{st}"{T(t)}><div class="row" style="justify-content:space-between"><span style="font-size:15px;font-weight:700;opacity:.8">{l}</span>{led(on, 12)}</div>'
                f'<div style="font-size:20px;line-height:26px;font-weight:700">{x}</div><div style="font-size:12px;line-height:16px;min-height:16px;opacity:.8">{lunga}</div></div>')
    k = [q('A', n[0], S('perf_long_0', S('tuner')), t='tasto'), q('B', n[1], '', True), q('C', n[2], S('perf_long_0', 'Boost')), q('D', 'Drive', S('perf_long_0', S('perf_preset_plus')))]
    return (f'<div class="row" style="padding:0 4px"><div class="w1"><div class="nm" style="font-size:26px;line-height:31px">{n[1]}</div><div class="meta">{PRESET[2]}</div></div>{chip(S("perf_edit"), True, "modifica")}</div>{griglia(k, 2)}')


# ------------------------------------------------------------------ MIDI

def scheda_midi():
    disp = (f'<div class="row" style="background:#1F1A12;border-radius:14px;padding:8px 12px;gap:10px">{led(True, 14)}<div class="w1"><div style="font-weight:600;line-height:19px">{L('Pedaliera Bluetooth', 'Bluetooth pedalboard')}</div><div style="font-size:11px;line-height:15px;opacity:.65">Bluetooth · {S("ble_tag_in_use")}</div></div></div>')
    return (f'<div class="well col" style="padding:16px;gap:12px"><div class="ct">{S("midi_controllers")}</div>{disp}'
            f'<div class="hint">{S("last_message_0", S("program_change_0_channel_1", 1, 1) + " → " + S("midi_global_preset_0", 1))}</div><div class="row">{btn(S("search_bluetooth"), True, t="cerca")}</div>'
            f'{swrow(S("program_change_global_presets"), True, S("pc_1_first_preset_in"), t="pc", st="padding:4px 2px")}'
            f'<div class="sub">{S("assignments")}</div><div class="hint">{S("none_examples_key_turn_drive")}</div><div class="row">{btn(S("add_assignment"), t="agg")}</div></div>')


def _righe_chip(chips):
    return f'<div style="display:flex;flex-wrap:wrap;gap:8px">{"".join(chips)}</div>'


def dialogo_azione():
    a = [S('toggle_effect'), S('next_preset'), S('tuner')]
    body = (f'<div class="col" style="gap:10px"><div class="sub">{S("action")}</div><div data-t="azioni">{_righe_chip([chip(x, x == S("tuner"), "az" if x == S("tuner") else "") for x in a])}</div>'
            f'<div class="sub">{S("gesture_label")}</div><div class="row" style="gap:10px"><span class="row" style="gap:10px" data-t="gesto">{chip(S("gesture_short"), True)}{chip(S("gesture_long"))}</span></div></div>')
    return dialog(S('new_midi_assignment'), body, [(S('cancel'), '', 0), (S('listen_controller'), 'ascolta', 0)], top=60, st='left:14px;right:14px;padding:22px 20px')


def dialogo_espressione():
    a = [S('toggle_effect'), S('delay_tap_tempo'), S('expression_pedal'), S('next_preset')]
    g = [S('general'), 'Drive', 'Wah', 'Delay']
    k = ["Master", S("input")]
    body = (f'<div class="col" style="gap:10px"><div class="sub">{S("action")}</div>{_righe_chip([chip(x, x == S("expression_pedal"), "espr" if x == S("expression_pedal") else "") for x in a])}'
            f'<div class="sub">{S("knob_control")}</div>{_righe_chip([chip(x, i == 0) for i, x in enumerate(g)])}{_righe_chip([chip(x, i == 0, "manop" if i == 0 else "") for i, x in enumerate(k)])}</div>')
    return dialog(S('new_midi_assignment'), body, [(S('cancel'), '', 0), (S('listen_controller'), 'ascolta', 0)], top=60, st='left:14px;right:14px;padding:22px 20px')


# ------------------------------------------------------------------ Accordatore

SU_ACCORDATORE = 199  # quanto scorre la pagina, fino in fondo


def scala_cent(c):
    """La scala da −50 a +50 cent col suo cursore (CentsMeter): tacche ogni 5, zona intonata ±2 al centro."""
    W, H, px = 330, 72, 22
    x = lambda v: px + (v + 50) / 100 * (W - 2 * px)
    d = ''
    for v in range(-50, 51, 5):
        h = 24 if v == 0 else 14 if v % 10 == 0 else 8
        d += (f'<path d="M{x(v):.1f} {(H-h)/2:.0f}v{h}" stroke="#EFE3C4" stroke-opacity="{.55 if v == 0 else .22}" stroke-width="{2 if v == 0 else 1}" stroke-linecap="round"/>')
    d += f'<rect x="{x(-2):.1f}" y="21" width="{x(2)-x(-2):.1f}" height="30" rx="4" fill="#CAA24F" opacity=".18"/>'
    ok = abs(c) <= 2
    d += (f'<circle cx="{x(c):.1f}" cy="36" r="18" fill="#E0443A" opacity=".28"/><circle cx="{x(c):.1f}" cy="36" r="9" fill="#E0443A"/>' if ok
          else f'<circle cx="{x(c):.1f}" cy="36" r="9" fill="#EFE3C4" opacity=".9"/>')
    return f'<svg width="{W}" height="{H}" viewBox="0 0 {W} {H}" class="sk" style="border:0;border-radius:20px;display:block" aria-hidden="true" data-t="scala">{d}</svg>'


def accordatore():
    """La pagina intera: nota, scala, scarto, stato e frequenza, poi le opzioni e la diagnosi. Si mostra dall'alto o scorsa."""
    lb = lambda x, st='': f'<span class="lbl" style="font-size:13px;{st}">{x}</span>'
    oro = 'color:#CAA24F;'
    a4 = f'{S("a4_name")} 440 Hz'
    pannello = (f'<div class="pan col" style="border-radius:26px;padding:16px;gap:12px;align-items:center">'
                f'<div style="position:relative;font-size:88px;line-height:119px;font-weight:600;{oro}">A<span style="position:absolute;left:100%;bottom:20px;margin-left:4px;font-size:28px;line-height:38px;font-weight:500;color:#EFE3C4;opacity:.7">2</span></div>'
                f'{scala_cent(.3)}'
                f'<div class="row" style="align-self:stretch;padding:0 6px"><span class="w1" style="display:flex">{lb(S("flat"))}</span><span style="font-size:14px;line-height:19px;font-weight:500;{oro}">{S("s_0_cents", "+0,3")}</span><span class="w1" style="display:flex;justify-content:flex-end">{lb(S("sharp"))}</span></div>'
                f'{lb(S("strobe_in_tune"), oro + "opacity:1")}{lb("110,02 Hz", "opacity:.45")}</div>')
    opzioni = (f'<div class="col" style="gap:12px"><div class="sec" style="padding-left:4px">{S("indicator")}</div><div class="row" style="padding:4px 2px"><span class="row" style="gap:10px" data-t="ind">{chip(S("display_led"), True)}{chip(S("display_strobe"))}</span></div>'
               f'<div class="row"><span class="row" style="gap:10px;padding:0 2px" data-t="la4"><span class="lbl">{S("a4_name")}</span>{btn("−", st="height:40px")}<span style="width:64px;text-align:center;font-size:15px;font-weight:600">440 Hz</span>{btn("+", st="height:40px")}</span></div>'
               f'{swrow(S("mute_output"), True, S("guitar_backing_are_not_heard"), t="mute")}</div>')
    diagnosi = (f'<div class="well col" style="padding:14px;gap:8px"><div class="row"><span class="ct w1">{S("diagnostics")}</span><span style="opacity:.6">▴</span></div>'
                f'<div class="hint" style="min-height:32px">{S("level_0_db", "−24")}48,0 kHz · {S("audio_0_s_1_analyses", "0,20", "30", "1,2")}</div><div style="display:flex">{btn(S("record_0_s_input", 10))}</div>'
                f'<div style="font-size:11px;line-height:15px;opacity:.6">Per la diagnosi: suona una corda alla volta. Il file contiene solo il segnale della chitarra che arriva dalla scheda.</div></div>')
    return (f'<div class="row" style="gap:12px"><div class="w1"><div class="pt">{S("tuner")}</div><div class="meta">{S("chromatic")} · {a4}</div></div>{rnd(ico("close", 20), 44)}</div>'
            f'{pannello}{opzioni}{diagnosi}')


# ------------------------------------------------------------------ Studio

def ora(x):
    """Un tempo scritto come lo scrive l'app: virgola in italiano, punto in inglese."""
    return x if testi.lingua == 'it' else x.replace(',', '.')


def onda(w=340, h=118, pos=.42, ab=None, seme=7, rit=(.1, .55), barre=(21, 8)):
    """L'onda del brano: battute, colonne, tratto suonato in oro, A e B, testina."""
    rnd_ = random.Random(seme)
    out = ''
    a0, n = barre
    pw = w / n
    if ab:
        out += f'<rect x="{ab[0]*pw:.1f}" y="0" width="{(ab[1]-ab[0])*pw:.1f}" height="{h}" fill="#CAA24F" fill-opacity=".18"/>'
    griglia_ = ''.join(f'M{i*pw:.1f} 0V{h-12}' for i in range(n + 1))
    out += f'<path d="{griglia_}" stroke="#EFE3C4" stroke-opacity=".26"/>'
    mid, half = (h - 12) / 2 + 2, (h - 12) / 2 - 6
    amp = []
    v = .5
    for i in range(int(w / 2)):
        b = i / (w / 2) * n * 4  # battiti
        attacco = 1 - (b % 1) * .55
        v += (rnd_.random() - .5) * .5
        v = min(1, max(.25, v))
        amp.append(max(.08, min(1, attacco * (.45 + .55 * v))))
    x_pos = pos * w
    for lo, hi, c, op in ((0, x_pos, '#CAA24F', .95), (x_pos, w, '#EFE3C4', .68)):
        d = ''.join(f'M{i*2+1} {mid-a*half:.1f}V{mid+a*half:.1f}' for i, a in enumerate(amp) if lo <= i * 2 < hi)
        out += f'<path d="{d}" stroke="{c}" stroke-opacity="{op}" stroke-width="1.3"/>'
    if ab:
        for x, l, s in ((ab[0] * pw, 'A', 1), (ab[1] * pw, 'B', -1)):
            out += (f'<path d="M{x:.1f} 0V{h-12}" stroke="#CAA24F" stroke-width="2"/><rect x="{x if s > 0 else x-18:.1f}" y="0" width="18" height="17" fill="#15120D" fill-opacity=".85"/>'
                    f'<path d="M{x:.1f} 1.2h{18*s}" stroke="#CAA24F" stroke-width="2.4"/><text x="{x+9*s:.1f}" y="13.5" font-size="11.5" font-weight="700" text-anchor="middle" fill="#CAA24F">{l}</text>')
    out += f'<path d="M{x_pos:.1f} 0V{h-12}" stroke="#EFE3C4" stroke-width="2"/><circle cx="{x_pos:.1f}" cy="{h-12}" r="6" fill="#EFE3C4"/>'
    return f'<svg width="{w}" height="{h}" viewBox="0 0 {w} {h}" aria-hidden="true" style="display:block;overflow:visible" font-family="Atkinson Hyperlegible Next,sans-serif">{out}</svg>'


BRANO = 'Blues in A.mp3'


def studio_testa(nota=None):
    b = lambda x, t='': btn(x, t=t, st='padding:0 15px')
    return (f'<div class="row" style="gap:8px"><div class="w1"><div class="ct el" style="font-size:19px">{S("no_session")}</div><div class="meta el">{nota or S("press_rec_start")}</div></div>'
            f'{b(S("load"), "carica")}{b(S("sessions"))}{rnd(ico("loop", 20), 44, "loopst")}</div>')


def studio_onda(ab=None, pos=.42, tempi=False):
    riga = ''
    if tempi:
        riga = (f'<div class="row" style="gap:6px"><div style="line-height:15px"><div style="font-size:15px;font-weight:600">{ora("0:54,1")}</div><div style="font-size:11px;opacity:.65">24 · 2</div></div><div class="row w1" style="justify-content:center;gap:5px">{mini("−", w=34)}{mini("+", w=34)}{mini(S("wave_all"))}{mini(S("wave_follow"), True)}</div><span style="font-size:15px;font-weight:600;opacity:.6">{ora("−2:48,6")}</span></div>')
    return (f'<div class="well col" style="padding:8px;gap:6px" data-t="onda"><div class="row" style="gap:8px"><span class="w1 el" style="font-size:12px;opacity:.75;padding-left:4px">{S("rec_on_backing", BRANO)}</span>{rnd("✕", 30, fs=12)}</div>'
            f'<div class="sk" style="border:0;border-radius:18px;padding:6px 3px;display:flex;justify-content:center">{onda(ab=ab, pos=pos)}</div>{riga}</div>')


def trasporto(rec=False, play=False):
    return (f'<div class="row" style="justify-content:space-evenly">{btn("−", st="width:64px;padding:0;font-size:22px")}{rnd(ico("restart", 20), 48)}'
            f'{rnd(ico("stop" if rec else "rec", 28), 64, "rec", act=rec)}{rnd(ico("pause" if play else "play", 24), 56, "play", act=play)}{btn("+", st="width:64px;padding:0;font-size:22px")}</div>')


def studio_stato(t0, stato, rosso=False):
    return f'<div class="row" style="padding:0 4px;gap:10px"><span style="font-size:13px;font-weight:600">{t0}</span><span class="w1 el" style="font-size:12px;text-align:right;{"color:#E5484D;font-weight:700" if rosso else "opacity:.75"}">{stato}</span></div>'


def schede_studio(apri=-1, tempo='96 BPM', ton='Am', loop='—', lit=False):
    out = ''
    for i, (v, n) in enumerate(((tempo, S('tab_tempo')), (ton, S('key')), (loop, 'Loop'))):
        on = i == apri
        out += (f'<div class="w1 col {"sk" if on else "rz"}" style="height:66px;border-radius:16px;align-items:center;justify-content:center" data-t="st{i}"><span style="font-size:20px;line-height:26px;font-weight:700;{"color:#CAA24F" if on or (i == 2 and lit) else ""}">{v}</span>'
                f'<span class="row" style="gap:4px"><span class="lbl" style="opacity:.75">{n}</span><span style="font-size:11px;opacity:.6">{"▴" if on else "▾"}</span></span></div>')
    return f'<div class="row" style="gap:8px">{out}</div>'


def passo(meno, piu, v, sotto, tm='', tp='', fs=26):
    b = lambda x, t: btn(x, t=t, st='width:64px;height:56px;border-radius:28px;padding:0;font-size:22px')
    return f'<div class="row" style="gap:10px">{b(meno, tm)}<div class="w1" style="text-align:center"><div style="font-size:{fs}px;line-height:1.25;font-weight:700">{v}</div><div style="font-size:12px;line-height:16px;opacity:.75">{sotto}</div></div>{b(piu, tp)}</div>'


def cursore(f):
    return (f'<div style="position:relative;height:26px;display:flex;align-items:center"><div class="sk w1" style="height:14px;border:0;border-radius:7px;padding:2px"><div style="width:{f*100:.0f}%;height:100%;border-radius:5px;background:linear-gradient(90deg,#8E6F2E,#CAA24F)"></div></div>'
            f'<span class="rz" style="position:absolute;left:calc({f*100:.0f}% - 13px);top:0;width:26px;height:26px;border-radius:50%"></span></div>')


def studio_carica():
    vuoto = f'<div class="well row" style="justify-content:center;padding:14px">{btn(S("load"))}</div>'
    body = f'<div class="col" style="gap:10px">{btn(S("audio_track"), True, "traccia", "width:100%")}{btn("YouTube", st="width:100%")}</div>'
    return (studio_testa() + vuoto + trasporto() + studio_stato(ora('0:00,0'), ''),
            dialog(S('load'), body, [(S('cancel'), '', 0)], top=250))


def studio_tempo():
    v = '0,85×  ·  85 %' if testi.lingua == 'it' else '0.85×  ·  85 %'
    brano = S('track_bpm', '96,0' if testi.lingua == 'it' else '96.0')
    riga = lambda n, x: f'<div class="row" style="gap:10px"><span class="lbl" style="width:80px">{n}</span>{x}</div>'
    pann = (f'<div class="well col" style="padding:14px;gap:12px"><div class="col" style="gap:12px" data-t="tempo">{passo("−", "+", "82 BPM", v)}{cursore(.35)}</div>'
            f'<div class="row" style="gap:10px">{btn(S("original"))}<span class="w1" style="font-size:13px;opacity:.8;text-align:right">{brano}</span></div>'
            + riga(S('tab_tempo'), f'<span class="row" style="gap:4px" data-t="fatt">{mini("½×", w=44)}{mini("1×", True, w=44)}{mini("2×", w=44)}</span>')
            + riga(S('beats_per_bar'), f'<span class="row w1" style="gap:4px">{mini("3/4", w=44)}{mini("4/4", True, w=44)}<span class="w1"></span>{mini(S("downbeat_here"))}</span>') + '</div>')
    return schede_studio(0, '82 BPM', 'Am') + pann


def studio_tonalita():
    k = 'Bm'
    n = S('key_minor', L('Si', 'B'))
    f = '−18 ct' if testi.lingua == 'it' else '−18 ct'
    brano = S('track_tuning', '+18 ct', '444,6' if testi.lingua == 'it' else '444.6')
    pann = (f'<div class="well col" style="padding:14px;gap:12px"><span class="lbl">{S("transpose")}</span><div data-t="tr">{passo("♭", "♯", k, f"{n}  ·  +2 st")}</div><span class="lbl">{S("tuning")}</span>{passo("♭", "♯", f, S("heard_reference", "440,0" if testi.lingua == "it" else "440.0"), fs=24)}'
            f'<div class="row" style="gap:10px"><span class="w1" style="font-size:13px;line-height:18px;opacity:.85">{brano}</span>{btn(S("tune_to_440"), True, "p440")}</div></div>')
    return schede_studio(1, '96 BPM', k) + pann


def segno(a):
    d = 'M4.5 22V4.5H22.5' if a else 'M21.5 22V4.5H3.5'
    return f'<svg width="26" height="26" viewBox="0 0 26 26" aria-hidden="true"><path d="{d}" stroke="#CAA24F" stroke-width="2.2" fill="none" stroke-linecap="square"/><text x="{14.5 if a else 11.5}" y="20.5" font-size="13.5" font-weight="700" text-anchor="middle" fill="#CAA24F" font-family="Atkinson Hyperlegible Next,sans-serif">{"A" if a else "B"}</text></svg>'


def barra_loop():
    m = lambda a: f'<span class="btn rz" style="width:48px;padding:0">{segno(a)}</span>'
    r1 = (f'<div class="row" style="gap:6px"><span class="row" style="gap:6px" data-t="ab">{m(True)}{m(False)}</span>{rnd(ico("loop", 20), 44, act=True)}<span style="width:1px;height:28px;background:#EFE3C429"></span>'
          f'<span class="row w1" style="gap:6px" data-t="sposta"><span class="btn rz w1" style="padding:0;font-size:15px">‹‹</span><span class="btn rz w1" style="padding:0;font-size:15px">››</span></span></div>')
    r2 = (f'<div class="row" style="justify-content:space-between"><span class="row" style="gap:4px" data-t="bars"><span class="lbl" style="padding-right:2px">{S("loop_bars_label")}</span>{"".join(mini(x, x == "4", 30) for x in ("1", "2", "4", "8", "16"))}</span>'
          f'<span class="row" style="gap:4px">{mini(S("loop_rec_one"), True, st="padding:0 8px;")}{mini(S("loop_bar_overdub"), st="padding:0 8px;")}</span></div>')
    r3 = f'<div class="row" style="gap:4px"><span class="lbl" style="padding-right:2px">{S("loop_snap_label")}</span>{"".join(mini(x, i == 0, 38) for i, x in enumerate((S("loop_snap_off"), "1/4", "1/8", "1/16")))}</div>'
    return f'<div class="col" style="gap:8px">{r1}{r2}{r3}</div>'


def studio_loop():
    return studio_onda(ab=(2, 6), pos=.5, tempi=True) + barra_loop() + trasporto(play=True) + schede_studio(2, loop='A–B', lit=True)


def studio_rec():
    liv = f'<div class="col" style="gap:4px;padding:0 4px">{meter("DI", 62, "−23 dB")}{meter(S("gtr"), 78, "−13 dB")}</div>'
    return studio_onda(pos=.62) + trasporto(rec=True) + studio_stato(ora('1:18,4'), L('Registrazione', 'Recording'), True) + liv + schede_studio()


# ------------------------------------------------------------------ Loop station

def anello(f, c, su, sotto, extra):
    import math as m
    r, cx = 97.7, 105
    a = f * 2 * m.pi - m.pi / 2
    x, y = cx + r * m.cos(a), cx + r * m.sin(a)
    tac = ''.join(f'M{cx + (r-14.7)*m.cos(q*m.pi/2):.1f} {cx + (r-14.7)*m.sin(q*m.pi/2):.1f}L{cx + (r+7)*m.cos(q*m.pi/2):.1f} {cx + (r+7)*m.sin(q*m.pi/2):.1f}' for q in range(4))
    return (f'<div style="position:relative;width:210px;height:210px;display:flex;align-items:center;justify-content:center;flex:none"><svg width="210" height="210" viewBox="0 0 210 210" style="position:absolute;inset:0" aria-hidden="true"><circle cx="105" cy="105" r="{r}" fill="none" stroke="#EFE3C41F" stroke-width="14.7"/>'
            f'<path d="M105 {cx-r:.1f}A{r} {r} 0 {1 if f > .5 else 0} 1 {x:.1f} {y:.1f}" fill="none" stroke="{c}" stroke-width="14.7" stroke-linecap="round"/><path d="{tac}" stroke="#EFE3C473" stroke-width="2.6"/></svg>'
            f'<div class="col" style="position:relative;align-items:center;gap:2px;max-width:158px;text-align:center"><span style="font-size:26px;line-height:32px;font-weight:700;color:{c}">{su}</span><span style="font-size:15px;line-height:19px;font-weight:500">{sotto}</span><span style="font-size:12px;line-height:16px;opacity:.75">{extra}</span></div></div>')


def loop_testa():
    return (f'<div class="row" style="padding:0 4px;gap:10px"><div class="w1"><div class="ct">{S("loop_station")}</div><div class="meta">{S("loop_station_gestures")}</div></div>{rnd("✕", 38)}</div>')


def loop_station():
    v = ('0:05,2 / 0:08,0' if testi.lingua == 'it' else '0:05.2 / 0:08.0')
    punti = ''.join(f'<span style="width:{14 if i == 0 else 10}px;height:{14 if i == 0 else 10}px;border-radius:50%;background:{GOLD if i == 2 else "#EFE3C42E"}"></span>' for i in range(4))
    deck = (f'<div class="well col" style="padding:14px;align-items:center;gap:12px">{anello(.65, GOLD, S("loop_state_play"), v, S("loop_bars_0", 4) + " · 120 BPM · " + S("loop_layers_0", 2))}<div class="row" style="gap:10px;height:14px">{punti}</div>'
            f'<div class="row" style="align-self:stretch;gap:10px"><span class="rz row w1" style="height:64px;border-radius:32px;justify-content:center;gap:10px;font-size:18px;font-weight:700;color:#E5484D" data-t="grande"><span style="width:14px;height:14px;border-radius:50%;background:#E5484D"></span>{S("loop_state_overdub").upper()}</span>{rnd(ico("restart", 26), 64, "stop")}</div>'
            f'<div class="row" style="align-self:stretch;gap:10px"><span class="btn rz w1">{S("loop_undo")}</span><span class="btn rz w1">{S("loop_clear")}</span></div></div>')
    return loop_testa() + deck


def loop_switch():
    r = lambda n, v, t, d=False: (f'<div class="row" style="gap:10px"{T(t)}><span style="width:84px;font-weight:700;flex:none">{n}</span><span class="w1" style="font-size:13px;line-height:17px;{"opacity:.55" if d else ""}">{v}</span>{btn(S("loop_key_learn"), st="height:36px;padding:0 14px;font-size:13px")}</div>')
    ch = L('canale 1', 'channel 1')
    righe = (r('LOOP', f'A · CC 20 · {ch}', 'sw1') + r('REC/PLAY', f'B · CC 21 · {ch}', 'sw2') + r('STOP', f'C · CC 22 · {ch}', 'sw3') + r('1 SWITCH', S('loop_key_none'), 'sw4', True))
    return loop_testa() + f'<div class="well col" style="padding:14px;gap:12px"><div class="sub">{S("loop_switches")}</div>{righe}</div>'
