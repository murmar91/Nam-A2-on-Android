#!/usr/bin/env python3
"""Legge la scatola nera (DECISIONI §7z46) da un rapporto di diagnosi, o da un file di una sola sessione.

    python3 scripts/scatola_usb.py rapporto.txt            tutte le sessioni, dalla più recente
    python3 scripts/scatola_usb.py rapporto.txt -s 2       solo la seconda, con tutti gli eventi
    python3 scripts/scatola_usb.py rapporto.txt -s 2 -o s.txt   la scrive da sola in un file (per tests/host/usb_replay)

Per ogni sessione: cosa fa la scheda dell'audio che nessuno legge, i numeri del minuto, le interruzioni con quello che succedeva
in quel momento, da cosa dipendono le pause del telefono. Il formato delle righe è in usbaudio/Trace.h ed engine/BlackBox.h.
"""
import argparse
import collections
import datetime
import re
import sys

NEAR_MS = 1000.0  # «in quel momento»: da tanto prima della pausa
LONG_MS = 4.0     # pause da spiegare


class Session:
    def __init__(self, name, lines):
        self.name, self.raw = name, lines
        self.ev = []  # (ms, lettera, resto)
        self.title, self.start = "", None
        heads = 0
        for l in lines:
            if l.startswith("#"):
                heads += 1
                m = re.search(r"(\d\d)/(\d\d)/(\d{4}) (\d\d):(\d\d):(\d\d) · avvio ([\d.]+) s prima", l)
                if m:
                    d = [int(x) for x in m.groups()[:6]]
                    self.start = datetime.datetime(d[2], d[1], d[0], *d[3:]) - datetime.timedelta(seconds=float(m.group(7)))
                elif heads == 2:
                    self.title = l[1:].strip()
                continue
            m = re.match(r"(-?[\d.]+) (\w) ?(.*)$", l)
            if m:
                self.ev.append((float(m.group(1)), m.group(2), m.group(3)))
        self.ev.sort(key=lambda e: e[0])

    def kind(self, letters):
        return [e for e in self.ev if e[1] in letters]

    def clock(self, ms):
        return (self.start + datetime.timedelta(milliseconds=ms)).strftime("%H:%M:%S.%f")[:-3] if self.start else f"{ms / 1000:.1f}s"

    def pauses(self):
        """(ms, durata, fase, core prima, core dopo, attesa di un core o None, ritardo dell'URB)"""
        out = []
        for t, _, r in self.kind("P"):
            m = re.match(r"([\d.]+) (\w) (-?\d+)>(-?\d+) w(-|[\d.]+) r([\d.]+)", r)
            if m:
                w = None if m.group(5) == "-" else float(m.group(5))
                out.append((t, float(m.group(1)), m.group(2), int(m.group(3)), int(m.group(4)), w, float(m.group(6))))
        return out


def sessions(text):
    lines = text.splitlines()
    out, name, cur = [], None, []
    for l in lines:
        m = re.match(r"--- sessione (\S+) ---$", l)
        if m or (name and l.startswith("== ")):
            if name:
                out.append(Session(name, cur))
            name, cur = (m.group(1), []) if m else (None, [])
        elif name:
            cur.append(l)
        elif l.startswith("# scatola nera"):  # file di una sessione sola
            name, cur = "file", [l]
    if name:
        out.append(Session(name, cur))
    return out


CAUSE = {"core": "pronto ma senza un core", "a": "URB consegnati in ritardo (interrupt o sveglia)", "i": "nell'invio degli URB", "e": "nella callback (motore)"}


def cause(p):
    return "core" if p[5] is not None and p[5] >= 0.6 * p[1] else p[2]


def show(s, full):
    end = s.ev[-1][0] if s.ev else 0
    app = next((m.group(1) for e in s.kind("e") if (m := re.search(r", app (.+)$", e[2]))), None)
    print(f"\n=== {s.name} · {s.title} · {int(end / 60000)}:{int(end / 1000) % 60:02d}" + (f" · app {app}" if app else ""))
    for t, _, r in s.kind("T"):
        hole, kept = re.match(r"b([\d.]+) a(\S+)", r).groups()
        left = [float(x[2].split(" a")[1]) for x in s.kind("R")[:1]]
        what = "non ha mandato audio" if kept == "-" else f"{kept} ms di audio arretrato: " + ("lo CONSERVA, un'interruzione le allunga la latenza" if float(kept) >= 0.5 else "non lo conserva")
        print(f"scheda: dopo {hole} ms senza letture {what}" + (f"; dopo la riattivazione {left[0]} ms" if left else ""))
    for t, _, r in s.kind("A"):
        print(f"  {s.clock(t)} dopo un'interruzione a flussi non riattivati: {r} ms di audio arretrato")
    holes = [e for e in s.kind("I")]
    drains = [e for e in s.kind("S") if not e[2].startswith("a")]
    back = s.kind("R")
    ps = s.pauses()
    print(f"pause scritte {len(ps)} (da {LONG_MS:.0f} ms in su {sum(p[1] >= LONG_MS for p in ps)}), interruzioni {len(holes)}, riallineamenti {len(drains)}")
    if back:
        d = sorted(float(e[2].split()[0]) for e in back)
        print(f"riattivazioni: {len(d)}, silenzio {d[0]:.0f}-{d[-1]:.0f} ms")
    for t, _, r in s.kind("F"):
        print(f"fine {s.clock(t)}: " + {"0": "arresto chiesto", "1": "scheda sparita dal bus"}.get(r, "altro motivo") +
              "".join(f" · {x[2]}" for x in s.kind("d") if "Flusso interrotto" in x[2]))

    mins = s.kind("m")
    if mins:
        print("\n  ora        " + "cpu  lat (max)  coda  pause 2/4/8/16+  senza core  int rial buchi persi  liv  calore")
        env = s.kind("e")
        for t, _, r in mins:
            g = lambda k, d="?": (re.search(rf"(?:^| ){k} (\S+)", r) or [0, d])[1]
            heat = [x for x in env if x[0] <= t and x[2].startswith("ambiente")]
            heat = re.search(r"calore (\S+) \((\S+)\).* a (\S+) gradi", heat[-1][2]) if heat else None
            lat, top = (g("lat", "?/?").split("/") + ["?"])[:2]
            print(f"  {s.clock(t)[:8]}  {g('cpu'):>6}  {lat:>5} ({top})  {g('coda'):>4}  {g('pause'):>15}  {g('senzacore'):>10}  {g('int'):>3} {g('rial'):>4} {g('buchi'):>5} {g('persi'):>5}  {g('liv'):>3}  " +
                  (f"{heat.group(1)} ({heat.group(2)}) {heat.group(3)}°" if heat else ""))

    long = [p for p in ps if p[1] >= LONG_MS]
    if long:
        print("\n  da cosa dipendono le pause lunghe:")
        for k, n in collections.Counter(cause(p) for p in long).most_common():
            print(f"    {n:4d}  {CAUSE[k]}")
        # succedono più spesso dopo un messaggio MIDI o un tocco di quanto farebbe il caso?
        for label, marks in (("un messaggio MIDI", [e[0] for e in s.kind("e") if e[2].startswith("midi")]), ("un tocco", [e[0] for e in s.kind("e") if e[2] == "tocco"]),
                             ("un cambio di blocco o preset", [e[0] for e in s.ev if e[1] == "b" or (e[1] == "e" and e[2].startswith("preset"))])):
            if not marks or end <= 0:
                continue
            covered, last = 0.0, -1e18
            for m in sorted(marks):
                covered += min(NEAR_MS, max(0.0, m + NEAR_MS - max(last, m)))
                last = max(last, m + NEAR_MS)
            near = sum(any(0 <= p[0] - m <= NEAR_MS + p[1] for m in marks) for p in long)
            print(f"    {near} su {len(long)} entro {NEAR_MS / 1000:.0f} s da {label} (per caso sarebbero {len(long) * min(1.0, covered / end):.2f})")

    marks = holes + [e for e in drains] if not full else s.ev
    if not full and holes:
        print("\n  interruzioni:")
        seen = -1e18
        for t, _, r in holes:
            if t - seen < 50:
                continue  # l'altro verso, stesso momento
            seen = t
            p = min(ps, key=lambda p: abs(p[0] - t), default=None)
            why = f"pausa di {p[1]:.1f} ms, {CAUSE[cause(p)]}, core {p[3]}>{p[4]}" if p and abs(p[0] - t) < 100 else "pausa non scritta"
            around = [f"{(x[0] - t) / 1000:+.2f}s {x[2][:60]}" for x in s.ev if x[1] in "eb" and -1500 <= x[0] - t <= 200 and not x[2].startswith("ambiente")]
            print(f"    {s.clock(t)} bus fermo {r.split()[1]} ms · {why}" + (" · " + "; ".join(around[-4:]) if around else ""))
    elif full:
        print()
        for t, k, r in marks:
            print(f"  {s.clock(t)} {k} {r}")


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("file")
    a.add_argument("-s", type=int, default=0, help="solo questa sessione (1 = la più recente), con tutti gli eventi")
    a.add_argument("-o", help="scrive la sessione scelta con -s in questo file")
    o = a.parse_args()
    all_ = sessions(open(o.file, encoding="utf-8", errors="replace").read())
    if not all_:
        print("nessuna scatola nera in questo file")
        return 1
    if o.s and o.s > len(all_):
        print(f"ci sono {len(all_)} sessioni")
        return 1
    if o.o:
        open(o.o, "w", encoding="utf-8").write("\n".join(all_[(o.s or 1) - 1].raw) + "\n")
    for i, s in enumerate(all_):
        if not o.s or i == o.s - 1:
            show(s, full=bool(o.s))
    return 0


if __name__ == "__main__":
    sys.exit(main())
