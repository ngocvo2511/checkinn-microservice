# Phase 10 step 1: static inventory of every regular expression in ai-agent-service/src/main (read-only scan).
# One row per definition (Pattern.compile, a String constant used as a pattern, a word list used as a pattern) and per
# inline use (RegexCache.*, the parsers' match(...) helper, String.matches/replaceAll/replaceFirst/split with a regex).
# Uses of an already-defined Pattern constant (X.matcher(...)) are not separate rows.
#
# The regex text is resolved where the argument is built only from string literals and String constants of the same
# class (or VietnameseNumbers.WORD / ExtractionValidator.ACCOMMODATION); otherwise it is marked dynamic. The resolved text
# is what Phase10RegexCountTest compiles (java.util.regex) to count matches; Pattern fields are counted by reflection.
#
# Usage (from checkinn/): python Docs/ai-agent/phase10-nlu-audit/regex_inventory.py <out.tsv>
import os, re, sys, json

ROOT = "ai-agent-service/src/main/java/com/example/aiagent"
OUT = sys.argv[1]

STRING = r'"(?:[^"\\]|\\.)*"'
CALL = re.compile(r'(Pattern\.compile|RegexCache\.(?:matcher|matches|replaceFirst|replaceAll|split|pattern)|(?<![\w.])match|(?<![\w.])replace(?=\(text, )|\.matches|\.replaceAll|\.replaceFirst|\.split)\(')
FIELD = re.compile(r'^\s*(?:(?:private|public|protected|static|final)\s+)+[\w<>\[\], ?]+\s+(\w+)\s*=')
METHOD = re.compile(r'^\s*(?:(?:private|public|protected|static|final|synchronized)\s+)+[\w<>\[\], ?.]+\s+(\w+)\s*\([^;]*$')
RECORD_OR_CLASS = re.compile(r'^\s*(?:(?:private|public|protected|static|final)\s+)*(?:class|record|enum|interface)\s+(\w+)')

def java_unescape(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == '\\' and i + 1 < len(s):
            n = s[i + 1]
            if n == 'u' and re.match(r'[0-9a-fA-F]{4}', s[i + 2:i + 6]):
                out.append(chr(int(s[i + 2:i + 6], 16))); i += 6; continue
            out.append({'n': '\n', 't': '\t', 'r': '\r', '"': '"', "'": "'", '\\': '\\'}.get(n, '\\' + n)); i += 2; continue
        out.append(c); i += 1
    return ''.join(out)

def argument(text, start):
    """Source text of the first call argument starting at index start (just after '(')."""
    depth, i, in_str = 0, start, False
    while i < len(text):
        c = text[i]
        if in_str:
            if c == '\\': i += 2; continue
            if c == '"': in_str = False
        elif c == '"': in_str = True
        elif c in '([{': depth += 1
        elif c in ')]}':
            if depth == 0: return text[start:i]
            depth -= 1
        elif c == ',' and depth == 0: return text[start:i]
        i += 1
    return text[start:]

def constants(source):
    """static final String NAME = <literal (+ NAME)* ...>; (joined across lines)."""
    consts = {}
    for m in re.finditer(r'static final String (\w+)\s*=\s*(.*?);\s*(?://[^\n]*)?\n', source, re.S):
        consts[m.group(1)] = m.group(2)
    return consts

def resolve(expr, consts, external, depth=0):
    if depth > 6: return None
    parts, out = re.split(r'\s*\+\s*(?=(?:[^"]*"[^"]*")*[^"]*$)', expr.strip()), []
    for p in parts:
        p = p.strip()
        if re.fullmatch(STRING, p): out.append(java_unescape(p[1:-1]))
        elif p in consts:
            r = resolve(consts[p], consts, external, depth + 1)
            if r is None: return None
            out.append(r)
        elif p in external: out.append(external[p])
        elif re.fullmatch(r'\w+\.pattern\(\)', p) and p[:-10] in external: out.append(external[p[:-10]])
        else: return None
    return ''.join(out)

files = []
for d, _, names in os.walk(ROOT):
    for n in sorted(names):
        if n.endswith('.java'): files.append(os.path.join(d, n).replace('\\', '/'))
files.sort()

# Constants referenced across classes.
external = {}
all_consts = {}
for f in files:
    src = open(f, encoding='utf-8').read()
    cls = os.path.basename(f)[:-5]
    for k, v in constants(src).items(): all_consts[cls + '.' + k] = (v, constants(src))
for key in ('VietnameseNumbers.WORD', 'ExtractionValidator.ACCOMMODATION', 'PersonalState.CONFIRMATION_PATTERN', 'PersonalBookings.UUID_PATTERN'):
    if key in all_consts:
        v, c = all_consts[key]; r = resolve(v, c, {})
        if r is not None: external[key] = r; external[key.split('.')[1]] = r

rows = []
# Calls that are not a regex site: Matcher/List/Map methods with the same name, the helpers' own declarations.
NOT_A_SITE = re.compile(r'(?:\.matcher\([^()]*(?:\([^()]*\))?[^()]*\)|\b(?:dates|retain|loading|cards|destinations|labels)|reviewedDefaults\(\)|pendingClarification\(\)|\bpending)\s*$')
DECL = re.compile(r'(?:private|public|static)[^=;{]*\b(?:match|replace)\(String')
for f in files:
    if f.endswith('/RegexCache.java'): continue  # the cache itself (compile/split/replace on behalf of the callers)
    src = open(f, encoding='utf-8').read()
    lines = src.split('\n')
    consts = constants(src)
    rel = f[len('ai-agent-service/src/main/java/com/example/aiagent/'):]
    cls = os.path.basename(f)[:-5]
    # Pattern fields of this class, for X.pattern() inside another expression.
    local = dict(external)
    for m in re.finditer(r'static final Pattern (\w+)\s*=\s*Pattern\.compile\((.*?)\);', src, re.S):
        r = resolve(m.group(2), consts, local)
        if r is not None: local[m.group(1)] = r
    # Strings and comments masked so calls inside them are ignored; offsets kept.
    masked = re.sub(STRING, lambda m: 'S' * len(m.group(0)), src)
    masked = re.sub(r'/\*.*?\*/', lambda m: re.sub(r'[^\n]', ' ', m.group(0)), masked, flags=re.S)
    masked = re.sub(r'//[^\n]*', lambda m: ' ' * len(m.group(0)), masked)
    offsets = [0]
    for line in lines: offsets.append(offsets[-1] + len(line) + 1)
    def line_of(pos):
        lo, hi = 0, len(offsets) - 1
        while lo < hi:
            mid = (lo + hi + 1) // 2
            if offsets[mid] <= pos: lo = mid
            else: hi = mid - 1
        return lo + 1
    def member_at(no):
        for k in range(no - 1, -1, -1):
            line = masked.split('\n')[k] if False else lines[k]
            code = re.sub(STRING, '""', line)
            fm = re.match(r'^\s*(?:(?:private|public|protected|static|final)\s+)+[\w<>\[\], ?.]+\s+(\w+)\s*=', code)
            mm = re.match(r'^\s*(?:(?:private|public|protected|static|final|synchronized)\s+)+[\w<>\[\], ?.]+\s+(\w+)\s*\(', code)
            if fm and (not mm or code.index('=') < code.index('(')): return fm.group(1)
            if mm: return mm.group(1) + '()'
        return ''
    for m in CALL.finditer(masked):
        call = m.group(1)
        before = masked[max(0, m.start() - 160):m.start() + (1 if call.startswith('.') else 0)]
        if call.startswith('.') and NOT_A_SITE.search(masked[max(0, m.start() - 160):m.start()]): continue
        line_start = masked.rfind('\n', 0, m.start()) + 1
        if DECL.search(masked[line_start:m.end()]): continue
        if call == 'match' and re.search(r'Matcher\s+$', masked[line_start:m.start()]): continue
        arg_start = m.end()
        if call == 'replace':
            first = argument(src, arg_start)
            arg = argument(src, arg_start + len(first) + 1).strip()
        elif call.startswith('RegexCache.') and call not in ('RegexCache.matcher', 'RegexCache.pattern'):
            first = argument(src, arg_start)
            arg = argument(src, arg_start + len(first) + 1).strip()
        if call not in ('replace',) and not (call.startswith('RegexCache.') and call not in ('RegexCache.matcher', 'RegexCache.pattern')):
            arg = argument(src, arg_start).strip()
        if call in ('.matches', '.replaceAll', '.replaceFirst', '.split') and (not arg or '->' in arg): continue
        regex = resolve(arg, consts, local)
        kind = {'Pattern.compile': 'Pattern.compile', 'match': 'match() → RegexCache', 'replace': 'replace() → Pattern.compile'}.get(call, call.lstrip('.'))
        if kind in ('matches', 'replaceAll', 'replaceFirst', 'split'): kind = 'String.' + kind
        no = line_of(m.start())
        name = member_at(no)
        rows.append({'file': rel, 'line': no, 'class': cls, 'member': name, 'kind': kind,
                     'source': re.sub(r'\s+', ' ', arg)[:200], 'regex': regex})

# Word lists that act as patterns (vocabulary in code), added by name.
WORD_LISTS = [
    ('nlu/VietnameseParser.java', 'FILLERS', 'Set<String> of words the grammar drops as carrying no constraint'),
    ('nlu/ExtractionValidator.java', 'PII_WORDS', 'Set<String> of words around a masked phone/e-mail'),
    ('nlu/DestinationLabels.java', 'reviewedDefaults', '8 reviewed destination labels, each compiled to a boundary pattern'),
    ('nlu/PriceExpressions.java', 'PREFIXES', 'price direction prefixes read before a span'),
    ('nlu/VietnameseNumbers.java', 'DIGITS', 'number words → digits'),
]
for path, name, purpose in WORD_LISTS:
    if name is None: continue
    f = ROOT + '/' + path
    # Batch 3d: the destination list lives in nlu/vietnamese-vocabulary-v1.json; the method alone is not a word list.
    if name == 'reviewedDefaults' and 'List.of("' not in open(f, encoding='utf-8').read(): continue
    for no, line in enumerate(open(f, encoding='utf-8').read().split('\n'), 1):
        if re.search(r'\b' + name + r'\b\s*(=|\()', line) and ('Set.of' in line or 'List.of' in line or 'Map.of' in line or 'reviewedDefaults()' in line):
            rows.append({'file': path, 'line': no, 'class': os.path.basename(path)[:-5], 'member': name, 'kind': 'word list',
                         'source': purpose, 'regex': None}); break


# ---------------------------------------------------------------- classification (hand-written, reviewed per member)
# group: A format | B safety | C phrasing/intent/context | D vocabulary | E per-case validator rule | I infrastructure
# input: sentence (normalized user sentence) | raw (lowercase NFC sentence, accents kept) | span (a model span / clause
#        fragment / value) | internal (an intermediate string of the grammar) | nonuser (ids, keys, config, provider text)
# modes: DET+FP = DETERMINISTIC and the HYBRID fast path (same grammar, public CONTEXT path) | VAL = HYBRID validator /
#        model post-processing | ALL = every mode | OFF = internal offline extraction path (not public)
# proposal: keep | delete | merge | model | data | invariant;  batch: the removal step it belongs to (3a..3d, final)
RULES = [
 # (class, member regex, regex substring or None, group, input, modes, proposal, batch, purpose)
 ('RegexCache|VietnameseNumbers', 'pattern|replace', None, 'I', 'internal', 'ALL', 'keep', '-', 'helper that compiles the caller pattern (not a pattern itself)'),
 ('PiiRedactor', '.*', None, 'B', 'raw', 'ALL', 'keep', '-', 'mask e-mail / phone before the model, history and logs'),
 ('VietnameseSecurityPreflight', '.*', None, 'B', 'sentence', 'ALL', 'keep', '-', 'refuse WRITE, injection, links and secrets before any NLU'),
 ('VietnameseParser', 'extract', 'dat (?:phong|luon', 'B', 'sentence', 'DET+FP', 'merge', '3c', 'WRITE / injection words (duplicate of the preflight list)'),
 ('VietnameseParser', 'extract', 'thoi tiet', 'B', 'sentence', 'DET+FP', 'keep', '-', 'claims the agent cannot verify (weather, promotions) → UNVERIFIED_CLAIM'),
 ('VietnameseParser', 'extract', 'ma tien nghi', 'B', 'sentence', 'DET+FP', 'delete', '3c', 'typed amenity-code syntax (input check)'),
 ('VietnameseParser', 'extract', '[a-z][a-z0-9_]{0,63}', 'B', 'internal', 'DET+FP', 'delete', '3c', 'amenity code shape check'),
 ('DestinationLabels', 'validateQuery', None, 'B', 'span', 'ALL', 'keep', '-', 'destination text shape before an A06 lookup'),
 ('DestinationLabels', 'canonicalLabel', None, 'A', 'span', 'DET+FP', 'keep', '-', 'whitespace / token split for reviewed label spelling'),
 ('DestinationLabels', 'reviewedDefaults', None, 'D', 'sentence', 'DET+FP', 'data', '3d', 'the 8 reviewed destination labels (word list)'),
 ('VietnameseParser', 'extract', r'=\s+', 'A', 'internal', 'DET+FP', 'keep', '-', 'whitespace in a quoted label'),
 ('DestinationLabels', 'pattern', None, 'D', 'sentence', 'DET+FP', 'data', '3d', 'boundary pattern per reviewed destination label'),
 ('NluVocabulary', 'wholePhrase', None, 'D', 'sentence', 'DET+FP + VAL', 'data', '3d', 'shared boundary pattern over the phrases of the vocabulary file'),
 ('VietnameseParser', 'normalize', None, 'A', 'internal', 'ALL', 'keep', '-', 'accent / whitespace normalization'),
 ('VietnameseParser', 'DATE_WORDS', None, 'C', 'sentence', 'DET+FP', 'model', '3c', 'relative date words the grammar refuses to read (ask)'),
 ('VietnameseParser', 'extract', '^(?:minh|toi|tui) muon OR ^(?:kiem|tim) giup OR ^chi xem danh sach OR ^cho (?:toi|minh|tui) xem OR ^co cho nao OR (?:cho nghi|noi luu tru) OR hong ban OR ^chua biet ngay', 'C', 'internal', 'DET+FP', 'model', '3c', 'polite / discovery preambles rewritten to "tim khach san"'),
 ('VietnameseParser', 'extract', 'gioi han (gia|so sao)', 'C', 'internal', 'DET+FP', 'model', '3c', 'removal clause "bỏ giới hạn giá/sao"'),
 ('VietnameseParser', 'extract', 'diem den sang OR thay vi', 'C', 'internal', 'DET+FP', 'model', '3c', 'destination replacement phrasing'),
 ('VietnameseParser', 'extract', '(?:giu|loc)(?: lai)?', 'C', 'internal', 'DET+FP', 'model', '3c', '"chỉ giữ N sao" keep-filter phrasing'),
 ('VietnameseParser', 'extract', 'doi sang|doi tu|doi thanh', 'C', 'sentence', 'DET+FP', 'model', '3c', 'intent REFINE trigger words'),
 ('VietnameseParser', 'extract', 'kham pha|cho minh xem', 'C', 'sentence', 'DET+FP', 'model', '3c', 'intent BROWSE trigger words'),
 ('VietnameseParser', 'extract', 'tim |khach san|di da lat', 'C', 'sentence', 'DET+FP', 'model', '3c', 'intent SEARCH trigger words'),
 ('VietnameseParser', 'extract', '[0-9]+ (?:nguoi lon|tre em|phong)|khong OR phong)\\b|khong OR (?:1|moi) dem', 'C', 'internal', 'DET+FP', 'keep', '-', 'consumed-words remover before the leftover check'),
 ('VietnameseParser', 'extract', 'gan bien|ho boi', 'D', 'sentence', 'DET+FP', 'data', '3d', 'unsupported-constraint vocabulary (ask)'),
 ('VietnameseParser', 'extract', 'khong (?:can|phai) OR =khong (?:can|muon) OR khong can (?:bo loc', 'C', 'sentence', 'DET+FP', 'model', '3c', 'negation / removal phrasing'),
 ('VietnameseParser', 'extract', '(?:bo|xoa|khong can) (?:bo loc )?', 'C', 'sentence', 'DET+FP', 'model', '3c', 'clear a criterion by name'),
 ('VietnameseParser', 'extract', r'=\bmot\b OR =\bhai\b OR =\bba\b', 'A', 'internal', 'DET+FP', 'merge', '3c', 'number words 1-3 → digits (VietnameseNumbers already does this)'),
 ('VietnameseParser', 'extract', 'them [0-9]+', 'C', 'internal', 'DET+FP', 'model', '3b', 'relative "thêm N" refused in the whole-sentence grammar'),
 ('VietnameseParser', 'extract', 'nguoi(?! lon)', 'C', 'internal', 'DET+FP', 'keep', '-', 'generic "N người" → ask adults/children/rooms'),
 ('VietnameseParser', 'extract', '=khong (?:co )?tre em', 'C', 'internal', 'DET+FP', 'model', '3c', '"không có trẻ em" → children 0'),
 ('VietnameseParser', 'extract', '(?<!k|tr', 'A', 'internal', 'DET+FP', 'keep', '-', 'negative / fractional quantity → invalid'),
 ('VietnameseParser', 'extract', '(?:khach san ten|khach san) [ OR (?:o|tai|doi sang) [ OR (?iu)', 'A', 'raw', 'DET+FP', 'keep', '-', 'quoted destination / hotel name syntax'),
 ('VietnameseParser', 'extract', '[0-9]{1,2}/[0-9]{1,2}/[0-9]{4} OR ngay ([0-9]{1,2}) thang OR ngay [0-9] OR ngay mai', 'A', 'internal', 'DET+FP', 'keep', '-', 'complete written dates (d/M/yyyy, "ngày d tháng M năm y")'),
 ('VietnameseParser', 'extract', r'vnd\b OR (?:toi da|khong qua|tu|den|(?<!khong )duoi) OR (toi da|khong qua', 'A', 'internal', 'DET+FP', 'keep', '-', 'price with a direction word and a unit'),
 ('VietnameseParser', 'extract', r'\btu\b.*\bden\b', 'A', 'internal', 'DET+FP', 'keep', '-', 'price range shape → ask'),
 ('VietnameseParser', 'extract', ' sao', 'A', 'internal', 'DET+FP', 'keep', '-', '"N sao" star rating'),
 ('VietnameseParser', 'extract', '(?<![0-9.,/-]) OR (?<![0-9/-])(?<![0-9][.,])', 'A', 'internal', 'DET+FP', 'keep', '-', '"N người lớn / trẻ em / phòng"'),
 ('VietnameseParser', 'extract', r'=[\s.,!?;:]+', 'A', 'internal', 'DET+FP', 'keep', '-', 'leftover tokens: fail closed on an unread word'),
 ('VietnameseParser', 'FILLERS', None, 'D', 'sentence', 'DET+FP + VAL', 'data', '3d', 'words carrying no constraint (leftover check and validator)'),
 ('ReadIntentRouting', '.*', '=[.?!]+$', 'A', 'internal', 'DET+FP', 'keep', '-', 'strip trailing punctuation'),
 ('ReadIntentRouting', '.*', None, 'C', 'sentence', 'DET+FP', 'model', '3a', 'fixed sentences about the selected hotel/room (READ routing)'),
 ('ComparisonRouting', '.*', '=[.?!]+$', 'A', 'internal', 'DET+FP', 'keep', '-', 'strip trailing punctuation'),
 ('ComparisonRouting', '.*', None, 'C', 'sentence', 'DET+FP', 'model', '3a', 'fixed comparison sentences'),
 ('VietnameseContextResolver', '.*', '=[.?!]+$ OR (?<=[0-9])', 'A', 'internal', 'DET+FP', 'keep', '-', 'punctuation / dash normalization'),
 ('VietnameseContextResolver', 'SAME_MONTH|CROSS_MONTH|FULL_RANGE', None, 'A', 'span', 'DET+FP', 'keep', '-', 'complete date range shapes'),
 ('VietnameseContextResolver', 'stayChange', None, 'A', 'span', 'DET+FP', 'keep', '-', 'date-led rest that is not one range → ask'),
 ('VietnameseContextResolver', 'resolve', '=[0-9]{1,2} OR =[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}', 'A', 'sentence', 'DET+FP', 'keep', '-', 'bare number / date reply to the pending question'),
 ('VietnameseContextResolver', 'STAY_CHANGE', None, 'C', 'span', 'DET+FP', 'model', '3b', 'stay-change verbs ("đổi ngày sang …")'),
 ('VietnameseContextResolver', 'LOADING_SUFFIX|RETAIN_PREFIX', None, 'C', 'sentence', 'DET+FP', 'model', '3b', 'meta clause / "vẫn phòng này nhưng …"'),
 ('VietnameseContextResolver', 'stayChangeCandidate|resolve', '(?<![0-9]),', 'C', 'internal', 'DET+FP', 'model', '3b', 'clause split on , ; và'),
 ('VietnameseContextResolver', 'resolve', 'khach san (dau tien OR khach san (?:nay OR phong (?:nay', 'C', 'sentence', 'DET+FP', 'model', '3a', 'ordinal / "khách sạn này" references'),
 ('VietnameseContextResolver', 'resolve', 'tim lai tu dau OR dung roi', 'C', 'sentence', 'DET+FP', 'model', '3b', 'reset / bare-agreement sentences'),
 ('VietnameseContextResolver', 'resolve', None, 'C', 'span', 'DET+FP', 'model', '3b', 'relative operations (thêm/bớt N, ở thêm N đêm, dời ngày, tăng/giảm giá)'),
 ('VietnameseExtraction', 'literalUtterance', '=[.?!]+$', 'A', 'internal', 'DET+FP', 'keep', '-', 'strip trailing punctuation'),
 ('VietnameseExtraction', 'literalUtterance', '(?:đến|den)', 'A', 'raw', 'DET+FP', 'keep', '-', '"d đến d/M/yyyy" → two dates'),
 ('VietnameseExtraction', 'literalUtterance', None, 'C', 'raw', 'DET+FP', 'model', '3a', 'fixed rewrites of known sentences'),
 ('VietnameseExtraction', 'corroborate|missingSlots', None, 'C', 'sentence', 'OFF', 'delete', '3c', 'legacy offline extraction corroboration (not on the public path)'),
 ('VietnameseNumbers', 'normalizeGrammar', None, 'A', 'internal', 'ALL', 'keep', '-', 'written numbers / dates / money → digits'),
 ('VietnameseNumbers', '.*', None, 'A', 'span', 'ALL', 'keep', '-', 'number-word arithmetic'),
 ('PriceExpressions', 'APPROXIMATE_PRICE|mentionsApproximate|HEDGE', None, 'A', 'raw', 'DET+FP + VAL', 'keep', '-', 'approximate price "tầm X" (business decision 07/12) — word list to data'),
 ('PriceExpressions', 'NUMBER_WORDS|MONEY|amounts', None, 'A', 'span', 'ALL', 'keep', '-', 'money amounts and units'),
 ('PriceExpressions', 'MAX_WORD|MIN_WORD|RANGE_LINK|BELOW_WORD|SUFFIX|negatedBelow|PREFIXES', None, 'A', 'span', 'VAL + DET+FP', 'keep', '-', 'price direction words (business decisions 07-08/12)'),
 ('RelativeDateResolver', 'WRITTEN|SHORT_RANGE|DATE$|phrase', None, 'A', 'span', 'VAL', 'keep', '-', 'written dates in a model span'),
 ('RelativeDateResolver', 'TODAY|TOMORROW|DAY_AFTER|THIS_WEEKEND|NEXT_WEEKEND|IN_DAYS|NIGHTS$', None, 'A', 'span', 'VAL', 'keep', '-', 'relative day words checked against the model span'),
 # Validator merge: one constructor compiles the today / tomorrow / day-after phrases, one method every "number + unit".
 ('RelativeDateResolver', 'Day', None, 'A', 'span', 'VAL + DET+FP', 'keep', '-', 'today / tomorrow / the day after, checked against the model span'),
 ('VietnameseNumbers', 'counted', None, 'A', 'span', 'VAL', 'keep', '-', '"number + unit" read back from a span (adults, children, rooms, people, nights, days)'),
 ('RelativeDateResolver', 'dayInside|mentionsDate|dayRightAfter|NAMES_A_DAY|BARE_TOMORROW', None, 'E', 'span', 'VAL + DET+FP', 'invariant', 'final', 'v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai")'),
 ('RelativeDateResolver', 'NIGHTS_REPLY', None, 'C', 'sentence', 'HYBRID', 'model', '3b', 'bare "ở 2 đêm" reply completes a held check-in'),
 ('ExtractionValidator', 'ADULTS|CHILDREN|NO_CHILDREN|ROOMS|STARS|DIGITS|GENERIC_PEOPLE', None, 'E', 'span', 'VAL', 'invariant', 'final', 'model number re-read in the span / unreported number'),
 ('ExtractionValidator', 'PEOPLE|ALONE', None, 'D', 'span', 'VAL', 'data', '3d', 'group words (vợ chồng, một mình) → adults proposal'),
 ('ExtractionValidator', 'KNOWN_UNSUPPORTED|DISTANCE_RELATION', None, 'E', 'span', 'VAL', 'invariant', 'final', 'v4-v5 patches: constraint words the model must report'),
 ('ExtractionValidator', 'PER_NIGHT', None, 'A', 'sentence', 'VAL', 'keep', '-', '"/đêm" scope of a price (business decision: no scope → ask)'),
 ('ExtractionValidator', 'LEADING_ACCOMMODATION|NO_FILTER_CONTENT|hotelNamePosition|noFilterContent|withoutGenericTypes|onlyFillers|maskedPiiOnly|PII_WORDS', None, 'E', 'span', 'VAL', 'invariant', 'final', 'per-case span checks (hotel name position, empty filter phrase, PII-only span)'),
 ('ExtractionValidator', 'normalize', None, 'A', 'span', 'VAL', 'keep', '-', 'span normalization'),
 ('HybridExtraction', '.*', None, 'A', 'span', 'VAL', 'keep', '-', 'YYYY-MM-DD shape of a model date'),
 # Outside nlu: identifiers, keys, configuration and provider text. All B (input/output checks) or A (formats).
 ('GeminiHttpTransport', 'sanitizeResponse', None, 'B', 'nonuser', 'HYBRID', 'keep', '-', 'scrub keys / tokens from provider text'),
 ('GeminiHttpTransport|GatewayReadClient|GatewayPersonalBookings|GeminiDebugSession|GeminiRuntimeBudget', '.*', None, 'A', 'nonuser', 'ALL', 'keep', '-', 'content-type / ledger line split'),
 ('.*', '.*', None, 'B', 'nonuser', 'ALL', 'keep', '-', 'identifier / key / config / date shape check'),
]
for r in rows:
    for cls, member, needle, group, inp, modes, proposal, batch, purpose in RULES:
        if not re.fullmatch(cls, r['class']): continue
        if not re.fullmatch(member, r['member'].rstrip('()') or '-'): continue
        if needle is not None:
            text = r['regex'] if r['regex'] is not None else r['source']
            if not any(text == alt[1:] if alt.startswith('=') else alt in text for alt in needle.split(' OR ')): continue
        r.update(group=group, input=inp, modes=modes, proposal=proposal, batch=batch, purpose=purpose); break

for i, r in enumerate(rows, 1): r['id'] = 'R%03d' % i
COLUMNS = ['id', 'file', 'line', 'member', 'kind', 'group', 'input', 'modes', 'proposal', 'batch', 'purpose', 'regex']
with open(OUT, 'w', encoding='utf-8', newline='\n') as out:
    out.write('\t'.join(COLUMNS) + '\n')
    for r in rows:
        r = dict(r); r['regex'] = json.dumps(r['regex'], ensure_ascii=False) if r['regex'] is not None else 'DYNAMIC: ' + r['source']
        out.write('\t'.join(str(r[c]).replace('\t', ' ') for c in COLUMNS) + '\n')
print(len(rows), 'rows;', sum(1 for r in rows if r['regex'] is None), 'without a resolved regex')
