"""Counts which words come after which, for the keyboard's next-word suggestions.

Reads sentences (Leipzig Corpora Collection sentence files: a number, a tab, the sentence), and
optionally Feather's own everyday phrases (<language>-chat.txt, one sentence per line, counted
many times so texting phrases outweigh news writing). Writes <language>.ngrams.gz: lines of
context, tab, next word, tab, count. A context is one or two words before (small letters), or
<s> for the start of a sentence. Only next words that are in the language's word lists are kept.

Usage: ngrams.py <out .ngrams.gz> <word list .tsv/.tsv.gz>... -- <sentences.txt>... [--chat <chat.txt>]
"""
import collections, gzip, re, sys

args = sys.argv[1:]
out_path = args.pop(0)
split = args.index('--')
word_lists, rest = args[:split], args[split + 1:]
chat = None
if '--chat' in rest:
    i = rest.index('--chat')
    chat = rest[i + 1]
    rest = rest[:i] + rest[i + 2:]
sentence_files = rest

NIKUD = re.compile('[֑-ׇ]')
TOKEN = re.compile(r"[^\W\d_]+(?:['’\-][^\W\d_]+)*|[.!?]+|\S", re.UNICODE)

def open_text(path):
    return gzip.open(path, 'rt', encoding='utf-8') if path.endswith('.gz') else open(path, encoding='utf-8')

# Words that may be suggested, by their small-letter form, as the word lists spell them.
known = {}
for path in word_lists:
    with open_text(path) as f:
        for line in f:
            if not line.strip() or line.startswith('#'): continue
            w = line.split('\t')[0].strip()
            low = w.lower()
            # A word in small letters wins over a capitalized one ("may" over "May").
            if low not in known or w == low: known[low] = w

bi = collections.Counter()
bi_total = collections.Counter()
tri = collections.Counter()
tri_total = collections.Counter()
tri_contexts = None

def runs(sentence):
    """The runs of words in a sentence, each starting with <s> at a sentence start or None after a break."""
    sentence = NIKUD.sub('', sentence).replace('’', "'")
    words = ['<s>']
    for t in TOKEN.findall(sentence):
        if t[0] in '.!?':
            if len(words) > 1: yield words
            words = ['<s>']
        elif t[0].isalpha():
            words.append(t)
        elif t in ',;:':
            continue
        else:
            # Quotes, brackets, numbers and the like break the run of words.
            if len(words) > 1: yield words
            words = [words[0]] if len(words) == 1 else [None]
    if len(words) > 1: yield words

def low(w):
    return w if w == '<s>' else w.lower()

def count(words, weight):
    for i in range(1, len(words)):
        a = words[i - 1]
        if a is None: continue
        form = known.get(words[i].lower())
        if tri_contexts is None:
            bi_total[low(a)] += weight
            if form is not None: bi[(low(a), form)] += weight
        elif i >= 2 and words[i - 2] is not None:
            context = low(words[i - 2]) + ' ' + low(a)
            if context in tri_contexts:
                tri_total[context] += weight
                if form is not None: tri[(context, form)] += weight

def read_all():
    for path in sentence_files:
        with open_text(path) as f:
            for line in f:
                for run in runs(line.rstrip('\n').split('\t')[-1]): count(run, 1)
        print(path, 'read', file=sys.stderr)
    if chat:
        with open_text(chat) as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith('#'):
                    for run in runs(line): count(run, CHAT_WEIGHT)

MIN_CONTEXT = 30
# How many times each everyday phrase counts, against a few million sentences of news and the web.
CHAT_WEIGHT = 250
read_all()
# Two-word contexts worth counting: pairs seen often enough.
tri_contexts = set()
for (a, w), c in bi.items():
    if c >= MIN_CONTEXT: tri_contexts.add(a + ' ' + w.lower())
read_all()

def best(table, totals, keep):
    by = collections.defaultdict(list)
    for (context, w), c in table.items():
        if c >= 3 and totals[context] >= MIN_CONTEXT: by[context].append((c, w))
    for context, items in by.items():
        items.sort(reverse=True)
        yield context, totals[context], items[:keep]

written = 0
with gzip.open(out_path, 'wt', encoding='utf-8') as out:
    for table, totals, keep in ((bi, bi_total, 24), (tri, tri_total, 12)):
        for context, total, items in best(table, totals, keep):
            # The total first, with no word: how many times anything came after the context.
            out.write(f'{context}\t\t{int(round(total))}\n')
            for c, w in items:
                out.write(f'{context}\t{w}\t{int(round(c))}\n')
                written += 1
print(written, 'next words;', len(tri_contexts), 'two-word contexts', file=sys.stderr)
