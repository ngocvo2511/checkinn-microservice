"""Results of Docs/itinerary/CONFIRMATION_PROTOCOL.md: planned tests, sensitivity and data quality."""
import collections
import functools
import hashlib
import json
import random
import statistics as st

import verify
from reporting import *

PROTOCOL_SHA256 = '9423f837a0e015ad63f4c3f46f2eed847e287cc83f41a9e8fffbd984d25addd4'
GREEDY, SCORED, RANDOM, LOCAL, GA_RANDOM, GA = 'GREEDY', 'GREEDY_SCORED', 'RANDOM_SEARCH', 'LOCAL_SEARCH', 'GA_RANDOM_START', 'GA_GREEDY_START'
NAMES = {GREEDY: 'Greedy', SCORED: 'Greedy có tính điểm', RANDOM: 'Tìm ngẫu nhiên', LOCAL: 'Tìm kiếm cục bộ', GA_RANDOM: 'GA, khởi tạo ngẫu nhiên', GA: 'GA, có nghiệm Greedy'}
SETTINGS = {'SERVICE': 'Dịch vụ', 'EQUAL': 'Giá trị như nhau'}
FIELDS = {'fitness': 'Mục tiêu', 'per_sight': 'Di chuyển/điểm', 'visited': 'Số điểm'}
HYPOTHESES = [('H1', 'SERVICE', GREEDY, GA_RANDOM, 'fitness'), ('H2', 'SERVICE', SCORED, GA, 'fitness'), ('H3', 'EQUAL', GREEDY, GA, 'per_sight'), ('H4', 'EQUAL', GREEDY, GA, 'visited'),
              ('H5', 'SERVICE', RANDOM, GA_RANDOM, 'fitness'), ('H6', 'SERVICE', LOCAL, GA, 'fitness'), ('H7', 'EQUAL', LOCAL, GA, 'fitness')]
SCENARIOS = {
    'BASE': 'Không đổi', 'PACE_3': 'Nhịp 3 điểm/ngày', 'PACE_6': 'Nhịp 6 điểm/ngày', 'NO_INTERESTS': 'Không có sở thích', 'OTHER_INTERESTS': 'Sở thích bảo tàng và tôn giáo',
    'SATURDAY': 'Bắt đầu thứ Bảy', 'VISITS_SHORTER': 'Thời lượng tham quan ×0,75', 'VISITS_LONGER': 'Thời lượng tham quan ×1,25', 'SLOW_TRAFFIC': 'Thời gian di chuyển ×1,5',
    'NARROW_HOURS': 'Giờ giả định hẹp lại 1 giờ mỗi đầu', 'NO_MEALS': 'Không xếp bữa ăn', 'TIME_WEIGHT_HALF': 'Trọng số di chuyển và chờ 0,5', 'TIME_WEIGHT_DOUBLE': 'Trọng số di chuyển và chờ 2',
    'NO_PRIORITY': 'Trọng số độ nổi bật 0', 'DOUBLE_PRIORITY': 'Trọng số độ nổi bật 10'}


class Runs:

    def __init__(self, name, later=None):
        """`later` names runs made after the study; they only count towards the best known plans."""
        self.rows = rows(name)
        self.known = self.rows + (rows(later) if later else [])
        self.runs = collections.defaultdict(list)
        for r in self.rows:
            r['per_sight'] = int(r['travel_minutes']) / int(r['visited'])
            self.runs[r['setting'], r['instance'], r['method']].append(r)
        self.instances = list(dict.fromkeys(r['instance'] for r in self.rows))

    def label(self, instance):
        r = self.runs[self.rows[0]['setting'], instance, GREEDY][0]
        return f"{r['area']}, {r['sights']} điểm/{r['days']} ngày"

    @functools.cache
    def mean(self, setting, instance, method, field='fitness'):
        return st.mean(float(r[field]) for r in self.runs[setting, instance, method])

    def pairs(self, setting, base, method, field='fitness'):
        return [(self.mean(setting, i, base, field), self.mean(setting, i, method, field)) for i in self.instances]

    @functools.cache
    def best(self, setting, instance):
        return max(float(r['fitness']) for r in self.known if r['setting'] == setting and r['instance'] == instance)


def holm(ps):
    adjusted, worst = {}, 0
    for rank, (name, p) in enumerate(sorted(ps.items(), key=lambda e: e[1])):
        worst = max(worst, min(1, (len(ps) - rank) * p))
        adjusted[name] = worst
    return adjusted


def interval(differences):
    """95% percentile bootstrap over areas, with a fixed seed."""
    source = random.Random(2027)
    means = sorted(st.mean(source.choices(differences, k=len(differences))) for _ in range(10_000))
    return means[249], means[9749]


def rank_biserial(pairs):
    differences = [round(b - a, 6) for a, b in pairs if abs(b - a) > 1e-6]
    ordered = sorted(map(abs, differences))
    ranks = [(d, 2 * ordered.index(abs(d)) + ordered.count(abs(d)) + 1) for d in differences]
    return sum(r if d > 0 else -r for d, r in ranks) / sum(r for _, r in ranks) if ranks else 0


def small(p):
    return '<0,001' if p < 0.001 else num(p, 3)


def tests(data):
    ps = {h[0]: wilcoxon(data.pairs(*h[1:]))[1] for h in HYPOTHESES}
    adjusted, body = holm(ps), []
    for name, setting, base, method, field in HYPOTHESES:
        pairs = data.pairs(setting, base, method, field)
        differences = [b - a for a, b in pairs]
        low, high = interval(differences)
        body.append([name, SETTINGS[setting], f'{NAMES[method]} so với {NAMES[base]}', FIELDS[field], num(st.mean(differences), 2), f'{num(low, 2)} đến {num(high, 2)}', *direction(pairs),
                     num(rank_biserial(pairs), 2), small(ps[name]), small(adjusted[name]), 'có' if adjusted[name] < 0.05 else '**không**'])
    header = ['Mã', 'Cấu hình', 'So sánh', 'Chỉ số', 'Chênh lệch trung bình', 'KTC 95%', 'Cao hơn', 'Thấp hơn', 'Bằng', 'Tương quan hạng', 'p', 'p Holm', 'Khác biệt ở mức 5%']
    return adjusted, table(header, body)


def gap_table(data):
    body = []
    for setting, title in SETTINGS.items():
        for i in data.instances:
            best = data.best(setting, i)
            body.append([title if i == data.instances[0] else '', data.label(i), num(best, 0)] + [num(best - data.mean(setting, i, m), 1) for m in NAMES])
    return table(['Cấu hình', 'Khu vực', 'Tốt nhất từng biết'] + [f'{n}: kém' for n in NAMES.values()], body)


def gap_chart():
    data = Runs('confirmation.csv', 'hybrid-evaluation.csv')
    return chart(data.instances, data.label, 'Kém nghiệm tốt nhất từng biết bao nhiêu', 'Cấu hình của dịch vụ, đơn vị mục tiêu, trung bình 30 hạt giống; càng gần 0 càng tốt',
                 [('Greedy', ORANGE), ('Tìm kiếm cục bộ', GREEN), ('GA có nghiệm Greedy', BLUE)], 'đơn vị mục tiêu',
                 lambda i: [data.best('SERVICE', i) - data.mean('SERVICE', i, m) for m in (GREEDY, LOCAL, GA)], 120, range(0, 121, 20))


def outcome(pairs):
    higher, lower, _ = direction(pairs)
    return f'{num(st.mean(b - a for a, b in pairs))} ({higher}/{lower})'


def sensitivity_table(data):
    body = []
    for key, title in SCENARIOS.items():
        travel = [100 * (b - a) / a for a, b in data.pairs(key, GREEDY, GA, 'travel_minutes')]
        body.append([title] + [outcome(data.pairs(key, base, method)) for base, method in ((GREEDY, GA), (SCORED, GA), (RANDOM, GA_RANDOM), (LOCAL, GA))] + [num(st.mean(travel)) + '%'])
    return table(['Thay đổi', 'GA so với Greedy', 'GA so với Greedy có tính điểm', 'GA ngẫu nhiên so với tìm ngẫu nhiên', 'GA so với tìm kiếm cục bộ', 'Di chuyển, GA so với Greedy'], body)


def quality_rows():
    base = ROOT / 'ai-agent-eval/itinerary'
    old = [json.loads((base / 'instances' / f'{city}-40-5d.json').read_text(encoding='utf8')) for city in ('ha-noi', 'da-nang', 'hue', 'ho-chi-minh', 'da-lat')]
    return old, list(verify.load().values())


def quality_table(groups):
    body = []
    for title, group in zip(('Bộ đầu', 'Kiểm chứng'), groups):
        for i in group:
            n, m = len(i['sights']), i['matrix']['minutes']
            legs = [m[a][b] for a in range(1, n + 1) for b in range(1, n + 1) if a != b]
            body.append([title if i is group[0] else '', i['city'], n, f"{sum(p['hoursRecorded'] for p in i['sights'])}/{n}", f"{sum(p['hoursRecorded'] for p in i['dining'])}/{len(i['dining'])}",
                         num(100 * sum(p['theme'] in i['interests'] for p in i['sights']) / n, 0) + '%', num(st.median(legs), 0), max(legs), sum(map(sum, i['matrix']['estimated']))])
    return table(['Nhóm', 'Khu vực', 'Số điểm', 'Điểm có giờ ghi nhận', 'Quán ăn có giờ ghi nhận', 'Điểm hợp sở thích', 'Di chuyển giữa hai điểm, trung vị (phút)', 'Lâu nhất (phút)', 'Cặp ước tính'], body)


def values():
    if hashlib.sha256((OUT / 'CONFIRMATION_PROTOCOL.md').read_bytes()).hexdigest() != PROTOCOL_SHA256:
        raise SystemExit('The protocol was edited after the runs')
    data, sensitivity = Runs('confirmation.csv', 'hybrid-evaluation.csv'), Runs('sensitivity.csv')
    adjusted, test_table = tests(data)
    groups = quality_rows()
    ids = [[p['id'] for i in g for p in i['sights']] for g in groups]
    ga_lost, scored_lost = ([direction(sensitivity.pairs(s, base, GA))[1] for s in SCENARIOS] for base in (GREEDY, SCORED))
    wins = [direction(sensitivity.pairs(s, GREEDY, GA))[0] for s in SCENARIOS]
    local = [direction(sensitivity.pairs(s, LOCAL, GA)) for s in SCENARIOS]
    large = max(data.instances, key=lambda i: int(data.runs['SERVICE', i, GREEDY][0]['sights']))
    claims = {
        'H1, H2, H3 and H5 hold, H4, H6 and H7 do not': {h for h, p in adjusted.items() if p < 0.05} == {'H1', 'H2', 'H3', 'H5'},
        'the supported differences favour GA': all((st.mean(b - a for a, b in data.pairs(*h[1:])) > 0) == (h[0] != 'H3') for h in HYPOTHESES if h[0] in ('H1', 'H2', 'H3', 'H5')),
        'no sight is shared': len(set(ids[1])) == len(ids[1]) and not set(ids[0]) & set(ids[1]),
        'every schedule is valid': all(r['valid'] == 'true' for r in data.rows + sensitivity.rows),
        'GA never loses to Greedy in the sensitivity runs': not any(ga_lost),
        'GA beats both Greedy baselines on average in every scenario': all(st.mean(b - a for a, b in sensitivity.pairs(s, base, GA)) > 0 for s in SCENARIOS for base in (GREEDY, SCORED)),
        'local search wins more often than GA in every scenario': all(lower > higher for higher, lower, _ in local),
        'local search is better in the two largest areas': all(data.mean(s, i, LOCAL) > data.mean(s, i, GA) for s in SETTINGS for i in data.instances[:2]),
    }
    if not all(claims.values()):
        raise SystemExit(f'The data disagrees with the template: {[c for c, holds in claims.items() if not holds]}')
    percent = lambda base, method: num(st.mean(100 * (b - a) / a for a, b in data.pairs('SERVICE', base, method)))
    recorded = [(sum(p['hoursRecorded'] for i in g for p in i['sights']), sum(len(i['sights']) for i in g)) for g in groups]
    p = lambda h: 'p < 0,001' if adjusted[h] < 0.001 else 'p = ' + num(adjusted[h], 3)
    share = lambda s, m: num(100 * (1 - data.mean(s, large, m) / data.best(s, large)), 1)
    return {
        'confirm_tests': test_table, 'confirm_gaps': gap_table(data), 'sensitivity': sensitivity_table(sensitivity), 'data_quality': quality_table(groups),
        'areas': str(len(data.instances)), 'verified': str(verify.verify('confirmation.csv')), 'sensitivity_runs': str(len(sensitivity.rows)), 'sensitivity_units': str(len(sensitivity.instances)), 'scenarios': str(len(SCENARIOS)),
        'h1_percent': percent(GREEDY, GA_RANDOM), 'h2_percent': percent(SCORED, GA), 'h3_percent': num(-st.mean(100 * (b - a) / a for a, b in data.pairs('EQUAL', GREEDY, GA, 'per_sight'))),
        **{f'h{n}_p': p(f'H{n}') for n in range(1, 8)},
        'local_higher': str(direction(data.pairs('SERVICE', LOCAL, GA))[0]), 'local_lower': str(direction(data.pairs('SERVICE', LOCAL, GA))[1]), 'local_same': str(direction(data.pairs('SERVICE', LOCAL, GA))[2]),
        'large_area': data.label(large), 'large_ga': share('SERVICE', GA), 'large_local': share('SERVICE', LOCAL), 'large_ga_equal': share('EQUAL', GA), 'large_local_equal': share('EQUAL', LOCAL),
        'sensitivity_wins': str(min(wins)), 'scored_losses': str(max(scored_lost)),
        'recorded_old': f'{recorded[0][0]}/{recorded[0][1]}', 'recorded_new': f'{recorded[1][0]}/{recorded[1][1]}',
        'protocol_sha': PROTOCOL_SHA256[:12],
        'ga_millis': num(st.mean(float(r['millis']) for r in data.rows if r['method'] == GA), 0),
    }
