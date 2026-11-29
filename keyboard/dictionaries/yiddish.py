"""Builds Feather's Yiddish word list from Leipzig's Yiddish word counts (CC BY 4.0).
Spelling is made the way people type Yiddish on a Hebrew keyboard: no nikud, and the joined
letters written out (װ → וו, ײ → יי, ױ → וי). Usage: make.py <community words.txt> <wikipedia words.txt> <out .tsv.gz>"""
import gzip, math, re, sys

NIKUD = re.compile('[֑-ׇ]')
LIG = {'װ': 'וו', 'ױ': 'וי', 'ײ': 'יי', 'ײַ': 'יי', 'אַ': 'א', 'אָ': 'א', 'פֿ': 'פ', 'בֿ': 'ב', 'וֹ': 'ו', 'יִ': 'י', 'פּ': 'פ', 'כּ': 'כ', 'וּ': 'ו', 'שׂ': 'ש', 'שׁ': 'ש', 'שּ': 'ש'}
WORD = re.compile('^[א-ת](?:[א-ת\'"״׳-]*[א-ת])?$')

def norm(w):
    w = ''.join(LIG.get(c, c) for c in w)
    return NIKUD.sub('', w).replace('׳', "'").replace('״', '"')

counts = {}
for path, weight in ((sys.argv[1], 1.0), (sys.argv[2], 0.5)):
    for line in open(path, encoding='utf-8'):
        p = line.rstrip('\n').split('\t')
        if len(p) < 3: continue
        w = norm(p[1])
        if not WORD.match(w): continue
        counts[w] = counts.get(w, 0) + int(p[-1]) * weight
top = max(counts.values())
rows = []
for w, c in counts.items():
    f = round(20 + 190 * math.log(max(c, 1)) / math.log(top))
    rows.append((w, max(1, min(254, f))))
rows.sort(key=lambda r: -r[1])
with gzip.open(sys.argv[3], 'wt', encoding='utf-8') as out:
    for w, f in rows: out.write(f'{w}\t{f}\n')
print(len(rows), 'words; top:', ' '.join(w for w, _ in rows[:25]))
