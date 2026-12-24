"""Testi dell'app, uno per lingua, presi da res/values*/strings.xml.

S('chiave') restituisce la scritta esatta che si legge sullo schermo: nelle schermate del tutorial non si inventa niente.
Dentro il repo (o con la variabile NAMA2_REPO) legge gli XML; senza, usa testi.json, salvato all'ultima generazione.
"""
import json, os, re, xml.etree.ElementTree as ET

QUI = os.path.dirname(os.path.abspath(__file__))
REPO = os.environ.get('NAMA2_REPO') or os.path.normpath(os.path.join(QUI, '..', '..', '..'))  # docs/tutorial/generator nel repo
RES = os.path.join(REPO, 'app/src/main/res')
COPIA = os.path.join(QUI, 'testi.json')

lingua = 'it'
usate = set()


def _xml(p):
    out = {}
    for e in ET.parse(p).getroot():
        if e.tag == 'string':
            s = ''.join(e.itertext()).strip()
            if len(s) > 1 and s[0] == s[-1] == '"':
                s = s[1:-1]
            out[e.get('name')] = s.replace("\\'", "'").replace('\\"', '"').replace('\\n', '\n')
    return out


if os.path.isdir(RES):
    T = {'it': _xml(f'{RES}/values-it/strings.xml'), 'en': _xml(f'{RES}/values/strings.xml')}
else:
    T = json.load(open(COPIA, encoding='utf-8'))


def S(k, *a):
    """La scritta [k] dell'app nella lingua corrente, con i suoi %1$s riempiti."""
    s = T[lingua].get(k, T['en'].get(k))
    if s is None:
        raise KeyError(k)
    usate.add(k)
    for i, v in enumerate(a, 1):
        s = re.sub(rf'%{i}\$[sd]', str(v), s)
    return s.replace('%%', '%').replace("'", '’')


def L(it, en):
    """Un testo del tutorial nelle due lingue."""
    return (it if lingua == 'it' else en).replace("'", '’')


def salva():
    """Copia delle sole scritte usate, per rigenerare senza il repo."""
    json.dump({l: {k: T[l][k] for k in sorted(usate) if k in T[l]} for l in ('it', 'en')},
              open(COPIA, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
