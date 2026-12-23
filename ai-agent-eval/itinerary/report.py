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
METHODS = [('GREEDY', 'Greedy'), ('GA_RANDOM_START', 'GA, khởi tạo ngẫu nhiên'), ('GA_GREEDY_START', 'GA, có nghiệm Greedy')]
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


comparison = rows('comparison.csv')
for r in comparison:
    r['score'] = float(r['fitness']) + float(r['travel_weight']) * (int(r['travel_minutes']) + int(r['wait_minutes']))
    r['per_sight'] = int(r['travel_minutes']) / int(r['visited'])
runs = collections.defaultdict(list)
for r in comparison:
    runs[r['instance'], r['method']].append(r)
exact = [r['instance'] for r in comparison if r['method'] == 'EXACT']
main = [i for i in dict.fromkeys(r['instance'] for r in comparison) if i not in exact]


def values(instance, method, field):
    return [float(r[field]) for r in runs[instance, method]]


def mean(instance, method, field):
    return st.mean(values(instance, method, field))


def label(instance):
    r = runs[instance, 'GREEDY'][0]
    return f"{r['city']}, {r['sights']} điểm/{r['days']} ngày"


def gain(instance, method):
    base = mean(instance, 'GREEDY', 'fitness')
    return 100 * (mean(instance, method, 'fitness') - base) / base


def quality_table(instances):
    body = []
    for i in instances:
        for m, name in METHODS:
            valid = 100 * sum(r['valid'] == 'true' for r in runs[i, m]) / len(runs[i, m])
            body.append([label(i) if m == 'GREEDY' else '', name, spread(values(i, m, 'fitness')), spread(values(i, m, 'score')), spread(values(i, m, 'visited'), 0 if len(set(values(i, m, 'visited'))) == 1 else 1),
                         spread(values(i, m, 'travel_minutes')), spread(values(i, m, 'per_sight')), spread(values(i, m, 'wait_minutes')), num(valid, 0) + '%', spread(values(i, m, 'millis'))])
    return table(['Bộ dữ liệu', 'Phương pháp', 'Mục tiêu', 'Điểm tham quan quy đổi', 'Số điểm', 'Di chuyển (phút)', 'Di chuyển/điểm', 'Chờ (phút)', 'Hợp lệ', 'Thời gian chạy (ms)'], body)


def tests_table():
    body = []
    for m, name in METHODS[1:]:
        for field, title in [('fitness', 'Mục tiêu'), ('score', 'Điểm tham quan quy đổi'), ('visited', 'Số điểm'), ('travel_minutes', 'Di chuyển'), ('per_sight', 'Di chuyển/điểm'), ('wait_minutes', 'Chờ')]:
            pairs = [(mean(i, 'GREEDY', field), mean(i, m, field)) for i in main]
            n, p = wilcoxon(pairs)
            higher, lower = sum(b > a + 1e-6 for a, b in pairs), sum(b < a - 1e-6 for a, b in pairs)
            body.append([f'{name} so với Greedy', title, num(st.mean(b - a for a, b in pairs), 2), higher, lower, len(pairs) - higher - lower, '<0,001' if p < 0.001 else num(p, 3), 'có' if p < 0.05 else 'không'])
    pairs = [(mean(i, 'GA_RANDOM_START', 'fitness'), mean(i, 'GA_GREEDY_START', 'fitness')) for i in main]
    n, p = wilcoxon(pairs)
    higher, lower = sum(b > a + 1e-6 for a, b in pairs), sum(b < a - 1e-6 for a, b in pairs)
    body.append(['GA có nghiệm Greedy so với GA ngẫu nhiên', 'Mục tiêu', num(st.mean(b - a for a, b in pairs), 2), higher, lower, len(pairs) - higher - lower, num(p, 3), 'có' if p < 0.05 else 'không'])
    return table(['So sánh', 'Chỉ số', 'Chênh lệch trung bình', 'Cao hơn', 'Thấp hơn', 'Bằng', 'p', 'Khác biệt ở mức 5%'], body)


def exact_table():
    body = []
    for i in exact:
        best = mean(i, 'EXACT', 'fitness')
        row = [label(i), num(best, 0)]
        for m, _ in METHODS:
            row += [num(100 * (best - mean(i, m, 'fitness')) / best, 2) + '%', num(100 * sum(v >= best - 1e-6 for v in values(i, m, 'fitness')) / len(runs[i, m]), 0) + '%']
        body.append(row)
    return table(['Bộ dữ liệu', 'Tối ưu'] + [f'{name}: {what}' for _, name in METHODS for what in ('khoảng cách', 'số lần đạt')], body)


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


def chart(title, subtitle, legend, unit, draw_row, scale_max, ticks):
    left, width, top, step = 250, 460, 84, 26
    height = top + step * len(main) + 40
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
    for n, i in enumerate(main):
        y = top + step * n + step / 2
        svg.append(f'<text x="{left - 10}" y="{y + 4:.1f}" font-size="12" text-anchor="end" fill="{INK}">{label(i)}</text>')
        svg += draw_row(i, x, y)
    return '\n'.join(svg + ['</svg>', ''])


def gain_row(i, x, y):
    v = gain(i, 'GA_GREEDY_START')
    end = max(x(v), x(0) + 1)
    return [f'<rect x="{x(0):.1f}" y="{y - 7:.1f}" width="{end - x(0):.1f}" height="14" rx="4" fill="{BLUE}"/><rect x="{x(0):.1f}" y="{y - 7:.1f}" width="{min(4, end - x(0)):.1f}" height="14" fill="{BLUE}"/>',
            f'<text x="{end + 6:.1f}" y="{y + 4:.1f}" font-size="11" fill="{INK}">{num(v)}%</text>']


def travel_row(i, x, y):
    a, b = mean(i, 'GREEDY', 'per_sight'), mean(i, 'GA_GREEDY_START', 'per_sight')
    return [f'<line x1="{x(a):.1f}" y1="{y:.1f}" x2="{x(b):.1f}" y2="{y:.1f}" stroke="{MUTED}" stroke-width="2"/>'] + [
        f'<circle cx="{x(v):.1f}" cy="{y:.1f}" r="5" fill="{color}" stroke="#ffffff" stroke-width="2"/>' for v, color in ((a, ORANGE), (b, BLUE))]


CHOSEN = {'population': 100, 'generations': 200, 'mutation': 0.2}
VALUES = {}
for r in comparison:
    if r['method'].startswith('GA') and (int(r['population']), int(r['generations']), float(r['mutation'])) != tuple(CHOSEN.values()):
        raise SystemExit('comparison.csv was not run with the chosen parameters')
# Sentences of the template that state a fact without a number.
if any(len({mean(i, m, 'visited') for m, _ in METHODS}) > 1 for i in main) or any(mean(i, m, 'wait_minutes') for i in main for m, _ in METHODS[1:]):
    raise SystemExit('The template says that all methods visit equally many sights and that GA never waits; the data disagrees')
gains = [gain(i, 'GA_GREEDY_START') for i in main]
travel = [(mean(i, 'GREEDY', 'travel_minutes'), mean(i, 'GA_GREEDY_START', 'travel_minutes')) for i in main]
gaps = {m: [100 * (1 - mean(i, m, 'fitness') / mean(i, 'EXACT', 'fitness')) for i in exact] for m, _ in METHODS}
VALUES.update({
    'tuning': tuning_table(), 'weights': weights_table(), 'quality': quality_table(main), 'tests': tests_table(), 'exact': exact_table(),
    'runs': str(len(comparison)), 'instances': str(len(main)), 'exact_instances': str(len(exact)),
    'invalid': str(sum(r['valid'] != 'true' for r in comparison)), 'limited': str(sum(r['time_limited'] == 'true' for r in comparison)),
    'gain_mean': num(st.mean(gains)), 'gain_min': num(min(gains)), 'gain_max': num(max(gains)), 'gain_none': str(sum(g < 0.05 for g in gains)),
    'travel_less': str(sum(b < a - 1e-6 for a, b in travel)), 'travel_more': str(sum(b > a + 1e-6 for a, b in travel)),
    'greedy_wait': ', '.join(label(i) for i in main if mean(i, 'GREEDY', 'wait_minutes') > 0),
    'gap_greedy': num(st.mean(gaps['GREEDY']), 2), 'gap_random': num(st.mean(gaps['GA_RANDOM_START']), 2), 'gap_seeded': num(st.mean(gaps['GA_GREEDY_START']), 2),
    'slowest': num(max(float(r['millis']) for r in comparison if r['method'].startswith('GA')), 0),
})
files = {
    OUT / 'gain.svg': chart('GA tăng giá trị mục tiêu bao nhiêu so với Greedy', 'GA có nghiệm Greedy, trung bình 30 hạt giống', [], '% so với Greedy', gain_row, 30, range(0, 31, 5)),
    OUT / 'travel.svg': chart('Phút di chuyển trên mỗi điểm tham quan', 'Thấp hơn là đi ít hơn; GA không phải lúc nào cũng thấp hơn', [('Greedy', ORANGE), ('GA có nghiệm Greedy', BLUE)], 'phút/điểm', travel_row, 20, range(0, 21, 5)),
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
