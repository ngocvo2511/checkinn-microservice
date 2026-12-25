"""Number formats, tables, tests and charts shared by the parts of the experiment report."""
import collections
import csv
import pathlib
import statistics as st

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / 'Docs/itinerary'
RESULTS = OUT / 'results'
BLUE, ORANGE, GREEN, INK, MUTED, GRID = '#257de0', '#f47230', '#2a9d6e', '#191919', '#666666', '#e7e7e7'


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


def direction(pairs):
    higher, lower = sum(b > a + 1e-6 for a, b in pairs), sum(b < a - 1e-6 for a, b in pairs)
    return higher, lower, len(pairs) - higher - lower


def p_value(pairs):
    p = wilcoxon(pairs)[1]
    return '<0,001' if p < 0.001 else num(p, 3)


def p_text(pairs):
    p = p_value(pairs)
    return 'p ' + (p.replace('<', '< ') if p.startswith('<') else '= ' + p)


def chart(instances, label, title, subtitle, legend, unit, points, scale_max, ticks):
    """One row per instance; `points` gives its values in the order of the legend."""
    left, width, top, step = 250, 460, 84, 26
    height = top + step * len(instances) + 40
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
    for n, i in enumerate(instances):
        y = top + step * n + step / 2
        svg.append(f'<text x="{left - 10}" y="{y + 4:.1f}" font-size="12" text-anchor="end" fill="{INK}">{label(i)}</text>')
        found = [(v, color) for v, (_, color) in zip(points(i), legend)]
        svg.append(f'<line x1="{x(min(found)[0]):.1f}" y1="{y:.1f}" x2="{x(max(found)[0]):.1f}" y2="{y:.1f}" stroke="{MUTED}" stroke-width="2"/>')
        svg += [f'<circle cx="{x(v):.1f}" cy="{y:.1f}" r="5" fill="{color}" stroke="#ffffff" stroke-width="2"/>' for v, color in found]
    return '\n'.join(svg + ['</svg>', ''])
