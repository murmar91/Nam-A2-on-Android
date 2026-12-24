#!/usr/bin/env python3
"""Preset del «mattfig pack» (DECISIONI §7z53): scrive app/src/main/assets/mattfig/index.json.

    python3 scripts/mattfig_pack.py    riscrive i preset (i profili dell'indice non cambiano)

Regola: il profilo suona com'è stato catturato. Drive e Volume del NAM a 0 dB, Boost e Drive spenti, IR del modello spenta
(la cassa è nella cattura), niente prima dell'ampli tranne il Gate. EQ, compressore e ambiente stanno dopo e servono solo
dove il suono li chiede. L'ingresso generale non è nel preset: resta la taratura dell'utente.

I nomi sono in inglese in ogni lingua dell'app (§7z54).

Per cambiare i preset: si modifica qui, si alza VERSION se quella nell'indice è già uscita in una build, si rilancia. Con
VERSION più alta la versione di prima va in «previous»: serve all'app per rinnovare le copie mai toccate.
"""
import json
import re
from pathlib import Path

VERSION = 2
ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app/src/main/assets/mattfig"
PARAMS_H = ROOT / "app/src/main/cpp/engine/Params.h"
SUFFIX = " - mattfig.nam"
COUNT = 185  # parametri scritti nei preset: 0..184, come nella prima versione

# ---------------------------------------------------------------------------- nomi e valori predefiniti, da Kotlin e C++
engine_kt = next((ROOT / "app/src/main/java").rglob("NativeEngine.kt")).read_text(encoding="utf-8")
ID = {m[1]: int(m[2]) for m in re.finditer(r"const val (\w+) = (\d+)", engine_kt[engine_kt.index("object Param {"):])}
header = PARAMS_H.read_text(encoding="utf-8")
body = header[header.index("kNamedParamDefaults = {") + len("kNamedParamDefaults = {"):]
body = re.sub(r"//.*", "", body[:body.index("};")])
DEFAULTS = [float(x.strip().rstrip("f")) for x in body.split(",") if x.strip()][:COUNT]

# ordine della catena: quello predefinito dell'app, e lo stesso col compressore dopo l'ampli (e dopo l'EQ)
GATE, COMP, BOOST, DRIVE, NAM1, NAM2, EQ, CHORUS, PHASER, DELAY, REVERB, IR, PNAM, TREMOLO, WAH, PITCH, ROTARY, PAD = range(18)
STANDARD = [GATE, PITCH, BOOST, COMP, WAH, DRIVE, PNAM, NAM1, EQ, NAM2, PAD, PHASER, CHORUS, TREMOLO, DELAY, REVERB, ROTARY, IR]
COMP_AFTER = [GATE, PITCH, BOOST, WAH, DRIVE, PNAM, NAM1, EQ, NAM2, COMP, PAD, PHASER, CHORUS, TREMOLO, DELAY, REVERB, ROTARY, IR]

BARE = dict(AMP1_ON=1, AMP1_IN_DB=0, AMP1_OUT_DB=0, AMP1_IR_ON=0, AMP2_ON=0, BOOST_ON=0, DRIVE_ON=0)

DIGITAL, ANALOG, TAPE = 0, 1, 2
QUARTER, DOTTED = 0, 1
ROOM, HALL, PLATE, SPRING, SHIMMER = 0, 1, 2, 3, 4
SINE, TRIANGLE = 0, 1


# ---------------------------------------------------------------------------- blocchi
def gate(threshold, release=80):
    return dict(GATE_ON=1, GATE_THRESHOLD_DB=threshold, GATE_RELEASE_MS=release)


def eq(bass=0, mid=0, mid_hz=800, treble=0):
    return dict(EQ_ON=1, EQ_MODE=0, EQ_BASS_DB=bass, EQ_MID_DB=mid, EQ_MID_HZ=mid_hz, EQ_TREBLE_DB=treble)


def dcomp(sustain, level):
    return dict(COMP_ON=1, COMP_MODE=2, COMP_SUSTAIN=sustain, COMP_LEVEL_DB=level, COMP_MIX=1)


def delay(model, level, repeats, tone=.5, mod=0, ms=None, note=None, bpm=None):
    """Tempo libero (ms) oppure nota e BPM: il tempo si calcola, così la pagina del Delay resta coerente."""
    if bpm:
        ms = round(60000 / bpm * (0.75 if note == DOTTED else 1))
    return dict(DELAY_ON=1, DELAY_MODEL=model, DELAY_TIME_MS=ms, DELAY_FEEDBACK=repeats, DELAY_MIX=level, DELAY_TONE=tone,
                DELAY_MOD=mod, DELAY_SUBDIV=note or 0, DELAY_BPM=bpm or 0)


def reverb(kind, level, size=.5, decay=.5, damp=.5, pre=20):
    return dict(REVERB_ON=1, REVERB_TYPE=kind, REVERB_MIX=level, REVERB_SIZE=size, REVERB_DECAY=decay, REVERB_DAMP=damp,
                REVERB_PREDELAY_MS=pre)


def chorus(rate, depth, mix):
    return dict(CHORUS_ON=1, CHORUS_MODE=0, CHORUS_RATE_HZ=rate, CHORUS_DEPTH=depth, CHORUS_MIX=mix)


def phaser4(rate, depth, feedback, mix):
    return dict(PHASER_ON=1, PHASER_STAGES=0, PHASER_RATE_HZ=rate, PHASER_DEPTH=depth, PHASER_FEEDBACK=feedback, PHASER_MIX=mix)


def tremolo(wave, rate, depth):
    return dict(TREMOLO_ON=1, TREMOLO_MODE=0, TREMOLO_WAVE=wave, TREMOLO_RATE_HZ=rate, TREMOLO_DEPTH=depth)


def master(db):
    return dict(MASTER_DB=db)


# ---------------------------------------------------------------------------- preset: numero, nome, profilo, ordine, blocchi
PRESETS = []


def preset(number, name, folder, profile, *blocks, order=STANDARD):
    values = dict(BARE)
    for b in blocks:
        values.update(b)
    PRESETS.append(dict(id=f"mattfig-{number:02d}", name=name, model=f"{folder}/{profile}{SUFFIX}", order=order, values=values))


preset(1, "Pinky Fluid · solo (HW 412)", "HW", "HW C50 MG 412", gate(-60),
       delay(TAPE, .30, .34, .40, .25, note=QUARTER, bpm=100), reverb(HALL, .22, .6, .6))
preset(2, "Pinky Fluid · clean rhythm", "Sir Hedgie", "Sir Hedgie MG 212", gate(-66, 150), eq(-2, -4, 280, 5), dcomp(.30, 5),
       chorus(.6, .45, .38), delay(TAPE, .28, .30, .50, .20, note=DOTTED, bpm=100), reverb(PLATE, .42, .6, .5, .35, 25),
       order=COMP_AFTER)
preset(3, "JCM800 · classic rock", "RockMonster800", "RMonster MG 212", gate(-56),
       delay(DIGITAL, .16, .08, .55, ms=120), reverb(ROOM, .26, .4, .35))
# prima usava «RMonster MG DI», che non ha la cassa: ora la JCM800 modificata di Lee Jackson, che ce l'ha
preset(4, "JCM800 hot-rod · dirtier hard rock", "Stealth", "Stealth Ch2 MG 412-2", gate(-54),
       delay(TAPE, .14, .06, .55, ms=110), reverb(ROOM, .26, .4, .35))
preset(5, "Wizard 800 · hard rock", "Wiz800", "Wiz800 MG 412.1", gate(-56),
       delay(TAPE, .15, .08, .55, ms=120), reverb(ROOM, .26, .4, .35))
preset(6, "Edge of Pop · chime and dotted delay", "Royalish", "Royalish Ch2 1967 Low Gain 212", gate(-64, 120), eq(-5, -2, 250, 2.5),
       dcomp(.25, 1.5), delay(DIGITAL, .55, .32, .45, .45, note=DOTTED, bpm=120), reverb(HALL, .30, .6, .5, .4, 30),
       order=COMP_AFTER)
preset(7, "Queentarist · solo", "VXThirty", "VXThirty Nrm Nrm Pushed 212", gate(-58),
       delay(ANALOG, .20, .30, .50, .10, ms=380), reverb(ROOM, .26, .45, .4))
preset(8, "San Tana · singing solo", "Dumbell", "Dumbell OD MG 212", gate(-60),
       delay(ANALOG, .22, .35, .40, .15, ms=450), reverb(HALL, .25, .6, .65))
preset(9, "Clean Pop Blues", "Sir Hedgie", "Sir Hedgie MG 212", gate(-64, 120),
       delay(ANALOG, .18, .22, .45, ms=340), reverb(SPRING, .28), master(-5))
preset(10, "Blues · tremolo and spring", "Imperial", "Imperial Ch2 MG 212", gate(-62), tremolo(SINE, 4.5, .35),
       reverb(SPRING, .30, .5, .55), master(-4.5))
preset(11, "Surf · spring and tremolo", "Royalish", "Royalish Ch2 1967 Low Gain 212", gate(-64), tremolo(TRIANGLE, 8, .40),
       reverb(SPRING, .45, .6, .65), master(-5))
preset(12, "'70s Plexi · hard rock", "JMPee", "JMPee MG 412", gate(-56),
       delay(TAPE, .14, .06, .55, ms=110), reverb(ROOM, .22, .4, .35))
preset(13, "'70s hard rock · Plexi", "Healios", "H-Lios 70s Plex MG 412", gate(-60),
       delay(TAPE, .14, .28, .45, note=QUARTER, bpm=100), reverb(ROOM, .26, .45, .4))
preset(14, "'80s · hot-rod with phaser", "Healios", "H-Lios 80s Hot MG 212", gate(-52, 60), phaser4(.4, .7, .2, .40),
       reverb(PLATE, .24, .5, .45), master(-4.5))
preset(15, "Wizard · solo (amp lead boost)", "Wiz", "Wiz LeadBst LG 412", gate(-56),
       delay(DIGITAL, .24, .36, .55, note=DOTTED, bpm=110), reverb(HALL, .20, .55, .55))
preset(16, "Jubilee · rock solo", "2555X", "2555X Ch2 MG 412-2", gate(-56),
       delay(ANALOG, .20, .30, .45, .10, ms=380), reverb(HALL, .18))
preset(17, "Butterslax · hi-gain solo", "Bslx", "Bslx Ch2 HG 412-2", gate(-52),
       delay(DIGITAL, .22, .34, .55, note=DOTTED, bpm=110), reverb(HALL, .18, .55, .55))
preset(18, "CCV · modern metal rhythm", "CCV", "CCV Nrm MG 412", gate(-50, 40))
preset(19, "Dirty Shirley · hard rock crunch", "DShirl", "DShirl L MG 212", gate(-58),
       delay(TAPE, .14, .08, .55, ms=120), reverb(ROOM, .26, .4, .35))
preset(20, "Shiva · lead with sustain", "Sheeva", "Sheeva 2 MG 412", gate(-52),
       delay(DIGITAL, .24, .36, .50, note=DOTTED, bpm=110), reverb(HALL, .22, .6, .6))
preset(21, "6505 · metal rhythm", "SixFive+", "SixFive+ Rtm MG 412-2", gate(-50, 40))
preset(22, "Recto · heavy and nu-metal", "BL Recto", "BL Recto Crush MG 412", gate(-50, 50))
preset(23, "Rockerverb · stoner and heavy", "Rverb", "Rverb Ch2 MG2 412", gate(-52, 60), reverb(ROOM, .22, .45, .4))
preset(24, "Snorkler · hi-gain solo", "Snork Blue", "Snork Blue HG 412", gate(-52),
       delay(DIGITAL, .22, .34, .55, note=DOTTED, bpm=110), reverb(HALL, .20, .55, .55))
preset(25, "JJ100 · modern hi-gain", "V2 JJNR", "V2 JJ'NR BE MG 412", gate(-50, 50),
       delay(DIGITAL, .16, .30, .55, note=DOTTED, bpm=120), reverb(HALL, .18))
preset(26, "Orange OR120 · warm '70s crunch", "OR120", "OR120 Nrm LG 412", gate(-58), reverb(ROOM, .26, .45, .4))
preset(27, "Bass · Orange OR120 rock", "OR120", "OR120 Bass LG 810", gate(-70, 100))
preset(28, "Edge of Pop · pushed AC30 and delay", "Acey30", "Acey30 TB MG 212", gate(-60),
       delay(DIGITAL, .36, .32, .62, .30, note=DOTTED, bpm=120), reverb(HALL, .26, .6, .5, .4, 30))
preset(29, "Pinky Fluid · arpeggios and phaser (HW 212)", "HW", "HW DR Hot 212", gate(-66, 200), eq(treble=6), dcomp(.30, 5.5),
       phaser4(.18, .55, .1, .40), delay(TAPE, .30, .35, .45, .25, note=DOTTED, bpm=100), reverb(HALL, .34, .7, .6, .4, 30),
       order=COMP_AFTER)
# pulitissimo: gate largo, EQ che toglie corpo, compressore leggero e riverbero shimmer (ottava) morbido
preset(30, "Super Clean · shimmer", "Royalish", "Royalish Ch2 1967 Low Gain 212", gate(-68, 200), eq(-3, -3, 350, 2.5),
       dcomp(.22, 2.5), reverb(SHIMMER, .36, .8, .72, .45, 30),
       dict(REVERB_SHIMMER=.4, REVERB_SWELL_MS=300, REVERB_INTERVAL=0, REVERB_MOD=.3), order=COMP_AFTER)


# ---------------------------------------------------------------------------- indice
def full_params(values):
    """Tutti i valori del preset tranne l'ingresso generale (id 0), che è la taratura dell'utente."""
    out = {str(i): DEFAULTS[i] for i in range(1, COUNT)}
    for name, v in values.items():
        out[str(ID[name])] = float(v)
    return out


def changes(params):
    return {k: v for k, v in params.items() if abs(v - DEFAULTS[int(k)]) > 1e-9}


def build(old):
    known = {p["path"] for p in old["profiles"]}
    before = {p["id"]: p for p in old["presets"]}
    presets = []
    for p in PRESETS:
        assert p["model"] in known, p["model"]
        new = dict(id=p["id"], name=p["name"], model=p["model"], order=p["order"], params=full_params(p["values"]))
        was = before.get(p["id"])
        previous = list(was.get("previous", [])) if was else []
        if was and old["version"] < VERSION and (was["name"], was["params"]) != (new["name"], new["params"]):
            previous.insert(0, dict(name=was["name"], values=changes(was["params"])))
        if previous:
            new["previous"] = previous
        presets.append(new)
    assert [p["id"] for p in presets] == sorted({p["id"] for p in presets}), "numeri doppi o fuori posto"
    return dict(version=VERSION, profiles=old["profiles"], presets=presets)


if __name__ == "__main__":
    target = ASSETS / "index.json"
    index = build(json.loads(target.read_text(encoding="utf-8")))
    target.write_text(json.dumps(index, ensure_ascii=False), encoding="utf-8")
    print(f"{target.relative_to(ROOT)}: {len(index['profiles'])} profili, {len(index['presets'])} preset, versione {VERSION}")
