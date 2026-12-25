#!/usr/bin/env python3
"""Regenerates every number and chart of Docs/itinerary/EXPERIMENT_REPORT.md from the CSV files.

Usage: python3 ai-agent-eval/itinerary/report.py [--check]
The prose lives in report.template.md; {{name}} is replaced by a value or table computed here.
"""
import collections
import pathlib
import re
import statistics as st
import sys

import confirmation
import hybrid
from reporting import *

METHODS = [('GREEDY', 'Greedy'), ('GREEDY_SCORED', 'Greedy có tính điểm'), ('GA_RANDOM_START', 'GA, khởi tạo ngẫu nhiên'), ('GA_GREEDY_START', 'GA, có nghiệm Greedy')]
NAMES = dict(METHODS)


class Results:
    """The runs of one experimental setting; `main` are the compared instances, `exact` the enumerated ones."""

    def __init__(self, *files):
        self.rows = [r for name in files for r in rows(name)]
        self.runs = collections.defaultdict(list)
        for r in self.rows:
            r['score'] = float(r['fitness']) + float(r['travel_weight']) * (int(r['travel_minutes']) + int(r['wait_minutes']))
            r['per_sight'] = int(r['travel_minutes']) / int(r['visited'])
            self.runs[r['instance'], r['method']].append(r)
        self.exact = [r['instance'] for r in self.rows if r['method'] == 'EXACT']
        self.main = [i for i in dict.fromkeys(r['instance'] for r in self.rows) if i not in self.exact]

    def values(self, instance, method, field):
        return [float(r[field]) for r in self.runs[instance, method]]

    def mean(self, instance, method, field):
        return st.mean(self.values(instance, method, field))

    def label(self, instance):
        r = self.runs[instance, 'GREEDY'][0]
        return f"{r['city']}, {r['sights']} điểm/{r['days']} ngày"

    def pairs(self, base, method, field):
        return [(self.mean(i, base, field), self.mean(i, method, field)) for i in self.main]

    def gains(self, base, method, field='fitness'):
        return [100 * (b - a) / a for a, b in self.pairs(base, method, field)]

    def gap(self, method):
        return st.mean(100 * (1 - self.mean(i, method, 'fitness') / self.mean(i, 'EXACT', 'fitness')) for i in self.exact)

    def shortfall(self, method):
        return st.mean(self.mean(i, 'EXACT', 'fitness') - self.mean(i, method, 'fitness') for i in self.exact)


FIELDS = {'fitness': 'Mục tiêu', 'score': 'Điểm tham quan quy đổi', 'visited': 'Số điểm', 'travel_minutes': 'Di chuyển', 'per_sight': 'Di chuyển/điểm', 'wait_minutes': 'Chờ'}


def quality_table(data, with_score=True):
    body = []
    for i in data.main:
        for m, name in METHODS:
            valid = 100 * sum(r['valid'] == 'true' for r in data.runs[i, m]) / len(data.runs[i, m])
            visited = data.values(i, m, 'visited')
            body.append([data.label(i) if m == 'GREEDY' else '', name, spread(data.values(i, m, 'fitness'))] + [spread(data.values(i, m, 'score'))] * with_score
                        + [spread(visited, 0 if len(set(visited)) == 1 else 1)] + [spread(data.values(i, m, f)) for f in ('travel_minutes', 'per_sight', 'wait_minutes')]
                        + [num(valid, 0) + '%', spread(data.values(i, m, 'millis'))])
    return table(['Bộ dữ liệu', 'Phương pháp', 'Mục tiêu'] + ['Điểm tham quan quy đổi'] * with_score + ['Số điểm', 'Di chuyển (phút)', 'Di chuyển/điểm', 'Chờ (phút)', 'Hợp lệ', 'Thời gian chạy (ms)'], body)


def tests_table(data, comparisons):
    body = []
    for base, method, fields in comparisons:
        for field in fields:
            pairs = data.pairs(base, method, field)
            body.append([f'{NAMES[method]} so với {NAMES[base]}', FIELDS[field], num(st.mean(b - a for a, b in pairs), 2), *direction(pairs), p_value(pairs), 'có' if wilcoxon(pairs)[1] < 0.05 else 'không'])
    return table(['So sánh', 'Chỉ số', 'Chênh lệch trung bình', 'Cao hơn', 'Thấp hơn', 'Bằng', 'p', 'Khác biệt ở mức 5%'], body)


def city_table(service, equal):
    """The three sizes of a city share sights, so the city is the independent unit."""
    body = []
    for name, data, base, field in (('GA có nghiệm Greedy so với Greedy, mục tiêu', service, 'GREEDY', 'fitness'), ('GA có nghiệm Greedy so với Greedy có tính điểm, mục tiêu', service, 'GREEDY_SCORED', 'fitness'),
                                    ('GA có nghiệm Greedy so với Greedy, di chuyển/điểm, giá trị như nhau', equal, 'GREEDY', 'per_sight')):
        cities = collections.defaultdict(list)
        for i in data.main:
            cities[i.rsplit('-', 2)[0]].append((data.mean(i, base, field), data.mean(i, 'GA_GREEDY_START', field)))
        pairs = [tuple(map(st.mean, zip(*c))) for c in cities.values()]
        higher, lower, _ = direction(pairs)
        body.append([name, len(pairs), higher, lower, p_value(pairs)])
    return table(['So sánh', 'Số thành phố', 'Cao hơn', 'Thấp hơn', 'p'], body)


def exact_table(data, percent=True):
    """Points instead of percent where an optimum can be near or below zero."""
    body = []
    for i in data.exact:
        best = data.mean(i, 'EXACT', 'fitness')
        row = [data.label(i), num(best, 0)]
        for m, _ in METHODS:
            short = best - data.mean(i, m, 'fitness')
            row += [num(100 * short / best, 2) + '%' if percent else num(short), num(100 * sum(v >= best - 1e-6 for v in data.values(i, m, 'fitness')) / len(data.runs[i, m]), 0) + '%']
        body.append(row)
    return table(['Bộ dữ liệu', 'Tối ưu'] + [f'{name}: {what}' for _, name in METHODS for what in ('khoảng cách' if percent else 'kém tối ưu', 'số lần đạt')], body)


def tuning_table():
    grid, best = collections.defaultdict(list), {}
    data = rows('tuning.csv')
    for r in data:
        best[r['instance']] = max(best.get(r['instance'], float('-inf')), float(r['fitness']))
    for r in data:
        grid[int(r['population']), int(r['generations']), float(r['mutation'])].append((100 * (1 - float(r['fitness']) / best[r['instance']]), float(r['millis'])))
    ranked = sorted(grid.items(), key=lambda e: (round(st.mean(g for g, _ in e[1]), 6), e[0]))
    chosen = tuple(CHOSEN[k] for k in ('population', 'generations', 'mutation'))
    body = [[f'**{v}**' if k == chosen else v for v in (k[0], k[1], num(k[2], 2), num(st.mean(g for g, _ in c), 3) + '%', num(st.mean(t for _, t in c), 0))] for k, c in ranked]
    VALUES['chosen_gap'] = num(st.mean(g for g, _ in grid[chosen]), 2)
    VALUES['best_gap'] = num(st.mean(g for g, _ in ranked[0][1]), 2)
    VALUES['time_ratio'] = num(st.mean(t for _, t in ranked[0][1]) / st.mean(t for _, t in grid[chosen]), 1)
    return table(['Quần thể', 'Số thế hệ', 'Đột biến', 'Khoảng cách tới nghiệm tốt nhất', 'Thời gian (ms)'], body)


def weights_table():
    grid = collections.defaultdict(list)
    for r in rows('weights.csv'):
        grid[float(r['travel_weight'])].append(r)
    return table(['Trọng số phút di chuyển và chờ', 'Số điểm trung bình', 'Di chuyển (phút)', 'Chờ (phút)'],
                 [[num(w, 2), num(st.mean(int(r['visited']) for r in c), 2), num(st.mean(int(r['travel_minutes']) for r in c)), num(st.mean(int(r['wait_minutes']) for r in c))] for w, c in sorted(grid.items())])


CHOSEN = {'population': 100, 'generations': 200, 'mutation': 0.2}
VALUES = {}
service, equal = Results('comparison.csv', 'scored-greedy.csv'), Results('equal-value.csv')
for r in service.rows + equal.rows:
    if r['method'].startswith('GA') and (int(r['population']), int(r['generations']), float(r['mutation'])) != tuple(CHOSEN.values()):
        raise SystemExit('The comparison was not run with the chosen parameters')
GA, GA_RANDOM = 'GA_GREEDY_START', 'GA_RANDOM_START'
ALL = list(FIELDS)
OUTLINE = [f for f in ALL if f != 'score']


def significant(data, base, method, field, sign):
    pairs = data.pairs(base, method, field)
    return wilcoxon(pairs)[1] < 0.05 and sign * st.mean(b - a for a, b in pairs) > 0


# Sentences of the template that state a fact without a number.
CLAIMS = {
    'all methods visit equally many sights': all(len({service.mean(i, m, 'visited') for m, _ in METHODS}) == 1 for i in service.main),
    'GA never waits': not any(d.mean(i, m, 'wait_minutes') for d in (service, equal) for i in d.main for m in (GA, GA_RANDOM)),
    'GA beats both baselines on the objective': all(significant(d, b, GA, 'fitness', 1) for d in (service, equal) for b in ('GREEDY', 'GREEDY_SCORED')),
    'GA travels less than the scored baseline': significant(service, 'GREEDY_SCORED', GA, 'travel_minutes', -1),
    'with equal values GA travels less per sight than both baselines': all(significant(equal, b, GA, 'per_sight', -1) for b in ('GREEDY', 'GREEDY_SCORED')),
    'with equal values the number of sights does not differ significantly': all(wilcoxon(equal.pairs(b, GA, 'visited'))[1] >= 0.05 for b in ('GREEDY', 'GREEDY_SCORED')),
    'with equal values GA travels longer only where it visits more': all(equal.mean(i, GA, 'visited') > equal.mean(i, 'GREEDY', 'visited') for i in equal.main if equal.mean(i, GA, 'travel_minutes') > equal.mean(i, 'GREEDY', 'travel_minutes') + 1e-6),
    'with equal values GA visits fewer sights in one instance only': sum(equal.mean(i, GA, 'visited') < equal.mean(i, 'GREEDY', 'visited') - 1e-6 for i in equal.main) == 1,
    'with equal values the Greedy start matters': significant(equal, GA_RANDOM, GA, 'fitness', 1),
}
if not all(CLAIMS.values()):
    raise SystemExit(f'The data disagrees with the template: {[c for c, holds in CLAIMS.items() if not holds]}')


def names(data, instances):
    return '; '.join(data.label(i) for i in instances)


gains, scored_gains = service.gains('GREEDY', GA), service.gains('GREEDY_SCORED', GA)
travel_more, travel_less, _ = direction(service.pairs('GREEDY', GA, 'travel_minutes'))
equal_travel = equal.gains('GREEDY', GA, 'travel_minutes')
equal_more, _, equal_same = direction(equal.pairs('GREEDY', GA, 'visited'))
fewer = [i for i in equal.main if equal.mean(i, GA, 'visited') < equal.mean(i, 'GREEDY', 'visited') - 1e-6]
VALUES.update({
    'tuning': tuning_table(), 'weights': weights_table(), 'quality': quality_table(service), 'exact': exact_table(service),
    'tests': tests_table(service, [('GREEDY', GA_RANDOM, ALL), ('GREEDY', GA, ALL), ('GREEDY_SCORED', GA, ALL), ('GREEDY', 'GREEDY_SCORED', ALL), (GA_RANDOM, GA, ['fitness'])]),
    'equal_quality': quality_table(equal, with_score=False), 'equal_exact': exact_table(equal, percent=False),
    'equal_tests': tests_table(equal, [('GREEDY', GA_RANDOM, OUTLINE), ('GREEDY', GA, OUTLINE), ('GREEDY_SCORED', GA, OUTLINE), (GA_RANDOM, GA, ['fitness'])]),
    'runs': str(len(service.rows) + len(equal.rows)), 'instances': str(len(service.main)), 'exact_instances': str(len(service.exact)),
    'invalid': str(sum(r['valid'] != 'true' for r in service.rows + equal.rows)), 'limited': str(sum(r['time_limited'] == 'true' for r in service.rows + equal.rows)),
    'city_tests': city_table(service, equal), 'gain_mean': num(st.mean(gains)), 'gain_min': num(min(gains)), 'gain_max': num(max(gains)), 'gain_none': str(sum(g < 0.05 for g in gains)),
    'scored_mean': num(st.mean(scored_gains)), 'scored_min': num(min(scored_gains)), 'scored_max': num(max(scored_gains)),
    'scored_worse': str(direction(service.pairs('GREEDY', 'GREEDY_SCORED', 'fitness'))[1]), 'scored_p': p_value(service.pairs('GREEDY', 'GREEDY_SCORED', 'fitness')),
    'scored_travel': num(-st.mean(service.gains('GREEDY_SCORED', GA, 'travel_minutes'))),
    'travel_less': str(travel_less), 'travel_more': str(travel_more), 'travel_p': p_value(service.pairs('GREEDY', GA, 'travel_minutes')),
    'greedy_wait': names(service, [i for i in service.main if service.mean(i, 'GREEDY', 'wait_minutes') > 0]),
    'gap_greedy': num(service.gap('GREEDY'), 2), 'gap_scored': num(service.gap('GREEDY_SCORED'), 2), 'gap_random': num(service.gap(GA_RANDOM), 2), 'gap_seeded': num(service.gap(GA), 2),
    'equal_travel_mean': num(-st.mean(equal_travel)), 'equal_travel_p': p_value(equal.pairs('GREEDY', GA, 'travel_minutes')),
    'equal_travel_less': str(sum(t < -1e-6 for t in equal_travel)), 'equal_travel_more': names(equal, [i for i, t in zip(equal.main, equal_travel) if t > 1e-6]),
    'equal_per_sight': num(-st.mean(equal.gains('GREEDY', GA, 'per_sight'))), 'equal_per_sight_p': p_text(equal.pairs('GREEDY', GA, 'per_sight')),
    'equal_more': str(equal_more), 'equal_fewer': names(equal, fewer),
    'equal_fewer_sights': num(sum(equal.mean(i, 'GREEDY', 'visited') - equal.mean(i, GA, 'visited') for i in fewer)),
    'equal_fewer_travel': num(sum(equal.mean(i, 'GREEDY', 'travel_minutes') - equal.mean(i, GA, 'travel_minutes') for i in fewer), 0), 'equal_same': str(equal_same), 'equal_visited_p': p_value(equal.pairs('GREEDY', GA, 'visited')),
    'equal_random_lost': names(equal, [i for i in equal.main if equal.mean(i, GA_RANDOM, 'fitness') < equal.mean(i, 'GREEDY', 'fitness') - 1e-6]),
    'equal_gap_greedy': num(equal.shortfall('GREEDY')), 'equal_gap_seeded': num(equal.shortfall(GA)),
    'slowest': num(max(float(r['millis']) for r in service.rows + equal.rows if r['method'].startswith('GA')), 0),
})


def travel_chart(data, subtitle, scale_max):
    return chart(data.main, data.label, 'Phút di chuyển trên mỗi điểm tham quan', subtitle, [('Greedy', ORANGE), ('GA có nghiệm Greedy', BLUE)], 'phút/điểm',
                 lambda i: (data.mean(i, 'GREEDY', 'per_sight'), data.mean(i, GA, 'per_sight')), scale_max, range(0, scale_max + 1, 5))


by_instance = {i: pair for i, pair in zip(service.main, zip(gains, scored_gains))}
files = {
    OUT / 'gain.svg': chart(service.main, service.label, 'GA tăng giá trị mục tiêu bao nhiêu so với hai loại Greedy', 'GA có nghiệm Greedy, trung bình 30 hạt giống', [('So với Greedy', ORANGE), ('So với Greedy có tính điểm', BLUE)],
                            '% tăng', by_instance.get, 30, range(0, 31, 5)),
    OUT / 'travel.svg': travel_chart(service, 'Thấp hơn là đi ít hơn; GA không phải lúc nào cũng thấp hơn', 20),
    OUT / 'travel-equal.svg': travel_chart(equal, 'Mọi điểm có giá trị như nhau, không giới hạn số điểm mỗi ngày; thấp hơn là đi ít hơn', 25),
}
VALUES.update(confirmation.values())
VALUES.update(hybrid.values())
files[OUT / 'confirmation.svg'] = confirmation.gap_chart()
used = set()
template = (pathlib.Path(__file__).parent / 'report.template.md').read_text(encoding='utf8')
files[OUT / 'EXPERIMENT_REPORT.md'] = re.sub(r'\{\{(\w+)}}', lambda m: used.add(m[1]) or VALUES[m[1]], template)
if set(VALUES) - used:
    raise SystemExit(f'Unused values: {sorted(set(VALUES) - used)}')
if '--check' in sys.argv:
    stale = [str(p) for p, text in files.items() if not p.exists() or p.read_text(encoding='utf8') != text]
    raise SystemExit(f'Out of date: {stale}' if stale else 0)
for path, text in files.items():
    path.write_text(text, encoding='utf8')
    print(path.relative_to(ROOT))
