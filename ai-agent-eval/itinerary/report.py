#!/usr/bin/env python3
"""Regenerates every number and chart of Docs/itinerary/EXPERIMENT_REPORT.md from the CSV files.

Usage: python3 ai-agent-eval/itinerary/report.py [--check]
The prose lives in report.template.md; {{name}} is replaced by a value or table computed here.
"""
import collections
import csv
import pathlib
import re
import statistics as st
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / 'Docs/itinerary'
RESULTS = OUT / 'results'
METHODS = [('GREEDY', 'Greedy'), ('GREEDY_SCORED', 'Greedy có tính điểm'), ('GA_RANDOM_START', 'GA, khởi tạo ngẫu nhiên'), ('GA_GREEDY_START', 'GA, có nghiệm Greedy')]
NAMES = dict(METHODS)
BLUE, ORANGE, INK, MUTED, GRID = '#257de0', '#f47230', '#191919', '#666666', '#e7e7e7'


def rows(name):
    with open(RESULTS / name, encoding='utf8') as f:
        return list(csv.DictReader(f))


def num(value, digits=1):
    return f'{value:.{digits}f}'.replace('.', ',')


def spread(values, digits=1):
    return num(st.mean(values), digits) + (f' ± {num(st.stdev(values), digits)}' if len(set(values)) > 1 else '')


def table(header, body):
    return '\n'.join(['| ' + ' | '.join(header) + ' |', '|' + '---|' * len(header)] + ['| ' + ' | '.join(map(str, r)) + ' |' for r in body])


def wilcoxon(pairs):
    """Two-sided exact signed-rank test; zero differences are dropped and ties share the mean rank."""
    differences = [round(b - a, 6) for a, b in pairs if abs(b - a) > 1e-6]
    if not differences:
        return 0, 1.0
    ordered = sorted(map(abs, differences))
    # Twice the rank, so that shared ranks stay whole numbers.
    ranks = {v: 2 * ordered.index(v) + ordered.count(v) + 1 for v in ordered}
    positive = sum(ranks[abs(d)] for d in differences if d > 0)
    total = sum(ranks[abs(d)] for d in differences)
    ways = collections.Counter({0: 1})
    for d in differences:
        step = collections.Counter(ways)
        for value, count in ways.items():
            step[value + ranks[abs(d)]] += count
        ways = step
    low = min(positive, total - positive)
    return len(differences), min(1.0, 2 * sum(c for v, c in ways.items() if v <= low) / 2 ** len(differences))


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


def direction(pairs):
    higher, lower = sum(b > a + 1e-6 for a, b in pairs), sum(b < a - 1e-6 for a, b in pairs)
    return higher, lower, len(pairs) - higher - lower


def p_value(pairs):
    p = wilcoxon(pairs)[1]
    return '<0,001' if p < 0.001 else num(p, 3)


def p_text(pairs):
    p = p_value(pairs)
    return 'p ' + (p.replace('<', '< ') if p.startswith('<') else '= ' + p)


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


def chart(data, title, subtitle, legend, unit, points, scale_max, ticks):
    left, width, top, step = 250, 460, 84, 26
    height = top + step * len(data.main) + 40
    x = lambda v: left + width * v / scale_max
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" width="780" height="{height}" viewBox="0 0 780 {height}" font-family="system-ui, sans-serif">',
           f'<rect width="780" height="{height}" fill="#ffffff"/><text x="16" y="26" font-size="16" font-weight="600" fill="{INK}">{title}</text>',
           f'<text x="16" y="46" font-size="12" fill="{MUTED}">{subtitle}</text>']
    at = left
    for name, color in legend:
        svg.append(f'<circle cx="{at + 5}" cy="64" r="5" fill="{color}"/><text x="{at + 15}" y="68" font-size="12" fill="{MUTED}">{name}</text>')
        at += 170
    for t in ticks:
        svg.append(f'<line x1="{x(t):.1f}" y1="{top}" x2="{x(t):.1f}" y2="{height - 34}" stroke="{GRID}"/><text x="{x(t):.1f}" y="{height - 18}" font-size="11" text-anchor="middle" fill="{MUTED}">{t}</text>')
    svg.append(f'<text x="{left + width}" y="{height - 4}" font-size="11" text-anchor="end" fill="{MUTED}">{unit}</text>')
    for n, i in enumerate(data.main):
        y = top + step * n + step / 2
        svg.append(f'<text x="{left - 10}" y="{y + 4:.1f}" font-size="12" text-anchor="end" fill="{INK}">{data.label(i)}</text>')
        a, b = points(i)
        svg.append(f'<line x1="{x(a):.1f}" y1="{y:.1f}" x2="{x(b):.1f}" y2="{y:.1f}" stroke="{MUTED}" stroke-width="2"/>')
        svg += [f'<circle cx="{x(v):.1f}" cy="{y:.1f}" r="5" fill="{color}" stroke="#ffffff" stroke-width="2"/>' for v, color in ((a, ORANGE), (b, BLUE))]
    return '\n'.join(svg + ['</svg>', ''])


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
    'gain_mean': num(st.mean(gains)), 'gain_min': num(min(gains)), 'gain_max': num(max(gains)), 'gain_none': str(sum(g < 0.05 for g in gains)),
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
    return chart(data, 'Phút di chuyển trên mỗi điểm tham quan', subtitle, [('Greedy', ORANGE), ('GA có nghiệm Greedy', BLUE)], 'phút/điểm',
                 lambda i: (data.mean(i, 'GREEDY', 'per_sight'), data.mean(i, GA, 'per_sight')), scale_max, range(0, scale_max + 1, 5))


by_instance = {i: pair for i, pair in zip(service.main, zip(gains, scored_gains))}
files = {
    OUT / 'gain.svg': chart(service, 'GA tăng giá trị mục tiêu bao nhiêu so với hai loại Greedy', 'GA có nghiệm Greedy, trung bình 30 hạt giống', [('So với Greedy', ORANGE), ('So với Greedy có tính điểm', BLUE)],
                            '% tăng', by_instance.get, 30, range(0, 31, 5)),
    OUT / 'travel.svg': travel_chart(service, 'Thấp hơn là đi ít hơn; GA không phải lúc nào cũng thấp hơn', 20),
    OUT / 'travel-equal.svg': travel_chart(equal, 'Mọi điểm có giá trị như nhau, không giới hạn số điểm mỗi ngày; thấp hơn là đi ít hơn', 25),
}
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
