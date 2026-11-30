"""Writes the emoji names Feather Keyboard searches and suggests by, from Unicode's CLDR
annotations (github.com/unicode-org/cldr-json, Unicode License v3), for just the emoji in
Emojis.kt. Usage: names.py <Emojis.kt> <cldr folder with <lang>-ann.json and <lang>-derived.json> <assets folder>
<blocked.hashes> en he

Each line of <assets>/emoji/<lang>.tsv: an emoji, a tab, its name, then its keywords, split by |."""
import json, os, re, sys, unicodedata

source, cldr, assets, BLOCKED, *langs = sys.argv[1:]

# Keywords that are blocked words (blocked.hashes, see Blocklist.kt) are left out: the same
# folding and hash as Blocklist.kt.
FIN, REG = "ךםןףץ", "כמנפצ"
J = set("'-’\"״׳")
def fold(c):
    c = c.lower()
    if c in FIN: return REG[FIN.index(c)]
    d = unicodedata.normalize('NFD', c)[0]
    return d
def key(w): return ''.join(fold(c) for c in w if c not in J)
M = (1 << 64) - 1
def h(k, a, b):
    x = (-0x340d631b7bdddcdb) & M
    for c in "feather-keyboard:": x = ((x ^ ord(c)) * 0x100000001b3) & M
    for c in k[a:b]: x = ((x ^ ord(c)) * 0x100000001b3) & M
    return x
words, starts, cont = set(), {}, {}
for line in open(BLOCKED):
    p = line.split()
    if len(p) == 2 and p[0] == 'w': words.add(int(p[1], 16))
    elif len(p) == 3 and p[0] == 's': starts.setdefault(int(p[1]), set()).add(int(p[2], 16))
    elif len(p) == 3 and p[0] == 'c': cont.setdefault(int(p[1]), set()).add(int(p[2], 16))
def m(k):
    if h(k, 0, len(k)) in words: return True
    for n, s in starts.items():
        if len(k) >= n and h(k, 0, n) in s: return True
    for n, s in cont.items():
        for i in range(0, len(k) - n + 1):
            if h(k, i, i + n) in s: return True
    return False
def blocked(w):
    k = key(w)
    if m(k): return True
    i = 0
    while i < 3 and i < len(k) - 1 and k[i] in "והבכלמש":
        i += 1
        if m(k[i:]): return True
    return False

text = open(source, encoding='utf-8').read()
offered = []
for block in re.findall(r'list\("""(.*?)"""\)', text, re.S):
    offered += block.split()

def bare(e):
    """An emoji without the variation selector (U+FE0F), as CLDR lists it."""
    return e.replace('\ufe0f', '')

os.makedirs(os.path.join(assets, 'emoji'), exist_ok=True)
for lang in langs:
    names = {}
    for kind in ('derived', 'ann'):
        path = os.path.join(cldr, f'{lang}-{kind}.json')
        data = json.load(open(path, encoding='utf-8'))
        top = data.get('annotationsDerived') or data.get('annotations')
        for e, a in top['annotations'].items():
            names[bare(e)] = a
    out = []
    for e in offered:
        a = names.get(bare(e))
        if not a: continue
        clean = lambda phrase: not any(blocked(w) for w in phrase.split())
        name = (a.get('tts') or [''])[0]
        if not clean(name): continue
        keywords = [w for w in a.get('default', []) if w != name and clean(w)]
        out.append(e + '\t' + '|'.join([name] + keywords))
    with open(os.path.join(assets, 'emoji', f'{lang}.tsv'), 'w', encoding='utf-8') as f:
        f.write('\n'.join(out) + '\n')
    print(lang, len(out), 'of', len(offered))
