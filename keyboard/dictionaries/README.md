# Word lists

The keyboard's words, one file per language. The build packs them into `dict/<language>.dict`,
and the next-word counts into `dict/<language>.ngrams` (see `DictionaryCompiler` and `Ngrams` in
the typing module). Each line is a word, a tab, and how common it is
(0 to 254). Files for the same language are merged: `en.tsv.gz` and `en-extra.tsv` both go into
English.

| File | Source | License |
| --- | --- | --- |
| `en.tsv.gz` | Traditional T9's English list (github.com/sspanak/tt9, `app/languages/dictionaries/en-utf8.csv`), built from SCOWL (wordlist.aspell.net) with frequencies from OpenBoard's dictionaries | SCOWL: permissive, see wordlist.aspell.net; TT9: Apache-2.0 |
| `he.tsv.gz` | Traditional T9's Hebrew list (`he-utf8.csv`), from eyaler/hebrew_wordlists, which is built on Hspell | AGPL-3.0 |
| `yi.tsv.gz` | Word counts from the Leipzig Corpora Collection (wortschatz.uni-leipzig.de): `ydd_community_2017` (Yiddish websites) and, at half weight, `yid_wikipedia_2021_30K`. Built with `yiddish.py`, which spells words as they're typed on a Hebrew keyboard: no nikud, and װ ײ ױ written out as וו יי וי | CC BY 4.0: credit the Leipzig Corpora Collection |
| `en.ngrams.gz`, `he.ngrams.gz` | Which words come after which, for next-word suggestions and for picking the word that fits the sentence. Counted by `ngrams.py` from sentence lists of the Leipzig Corpora Collection (wortschatz.uni-leipzig.de): English `eng_news_2023_1M` and `eng-com_web-public_2018_1M`; Hebrew `heb_wikipedia_2021_1M` and part of `heb_news_2020_1M`. The everyday phrases in `en-chat.txt` and `he-chat.txt` count many times over, so texting outweighs news writing | CC BY 4.0: credit the Leipzig Corpora Collection |
| `en-chat.txt`, `he-chat.txt` | Written for Feather: everyday texting phrases | Feather's license |
| `en-extra.tsv`, `he-extra.tsv` | Written for Feather: one-letter words, contractions, apps, companies and Jewish words the lists above don't have | Feather's license |

`blocked.hashes` keeps curses, sexual words and the like out of the keyboard: they're taken out
of the lists above, and the keyboard never learns or suggests them. It holds only scrambled forms
of the words (see `Blocklist` in the typing module). The readable list is kept privately in
`setup/blocked-words.txt`, beside the release key. After changing it, run
`./gradlew :keyboard:updateBlockedWords`, which updates `blocked.hashes` and takes the words out
of these lists.

The Hebrew list is AGPL-3.0, so it can't be relicensed with the rest of Feather. If Feather's
license ever changes, replace it or offer it as a separate download.

To count the next words again (after changing a chat file, say): download the Leipzig sentence
lists named above, take the `*-sentences.txt` file out of each, and run, for English,
`python3 ngrams.py en.ngrams.gz en.tsv.gz en-extra.tsv -- <sentences files> --chat en-chat.txt`
(Hebrew the same with the `he` files). It takes a minute or two and a few GB of memory.
