"""Exploratory trial of GA with local search: settings chosen on the first cities, scored on areas they were not chosen on."""
import collections
import statistics as st

import verify
from confirmation import GA, LOCAL, SETTINGS, holm, small
from reporting import *

HYBRID, MUTATION_ONLY = 'HYBRID', 'NO_CROSSOVER'
NAMES = {GA: 'GA hiện tại', LOCAL: 'Tìm kiếm cục bộ', HYBRID: 'GA lai', MUTATION_ONLY: 'GA lai bỏ lai ghép'}
LARGE = 35


class Trial:

    def __init__(self):
        self.grid, self.evaluation = rows('hybrid-grid.csv'), rows('hybrid-evaluation.csv')
        self.runs, self.best, self.area, self.sights = collections.defaultdict(list), {}, {}, {}
        for r in self.grid + self.evaluation + rows('confirmation.csv'):
            key = r['setting'], r['instance']
            self.best[key] = max(self.best.get(key, float('-inf')), float(r['fitness']))
        for r in self.grid + self.evaluation:
            self.runs[r['setting'], r['instance'], r['method']].append(float(r['fitness']))
            self.area[r['instance']], self.sights[r['instance']] = r['area'], int(r['sights'])
        self.means = {k: st.mean(v) for k, v in self.runs.items()}
        self.first = sorted({r['area'] for r in self.grid})
        self.settings = {f: sorted({r['method'] for r in self.grid if r['method'].startswith(f + '_')}) for f in (HYBRID, MUTATION_ONLY)}
        self.chosen = {f: self.choose(f, self.first) for f in self.settings}
        self.held_out = {(f, a): self.choose(f, [x for x in self.first if x != a]) for f in self.settings for a in self.first}

    def gap(self, setting, instance, method):
        best = self.best[setting, instance]
        return 100 * (best - self.means[setting, instance, method]) / best

    def choose(self, family, areas):
        """The setting with the smallest mean gap, each area counting once."""
        def score(method):
            return st.mean(st.mean(self.gap(s, i, method) for i in self.area if self.area[i] == a for s in SETTINGS) for a in areas)
        return min(self.settings[family], key=score)

    def method(self, name, instance):
        """A setting is never scored on the city it was chosen on."""
        return name if name in (GA, LOCAL) else self.held_out.get((name, self.area[instance]), self.chosen[name])

    def pairs(self, setting, base, keep=lambda sights: True):
        by_area = collections.defaultdict(list)
        for i, a in self.area.items():
            if keep(self.sights[i]):
                by_area[a].append(tuple(self.means[setting, i, self.method(m, i)] for m in (base, HYBRID)))
        return [tuple(map(st.mean, zip(*p))) for p in by_area.values()]


def tests_table(trial, ps):
    body = []
    for (setting, base), adjusted in holm(ps).items():
        pairs = trial.pairs(setting, base)
        body.append([SETTINGS[setting], NAMES[base], num(st.mean(b - a for a, b in pairs), 2), *direction(pairs), small(ps[setting, base]), small(adjusted)])
    body.sort(key=lambda r: (list(SETTINGS.values()).index(r[0]), list(NAMES.values()).index(r[1])))
    return table(['Cấu hình', 'GA lai so với', 'Chênh lệch trung bình', 'Hơn', 'Kém', 'Bằng', 'p', 'p Holm'], body)


def large_instances(trial):
    return sorted((i for i in trial.area if trial.sights[i] >= LARGE), key=lambda i: (-trial.sights[i], trial.area[i]))


def large_table(trial):
    chosen = large_instances(trial)
    body = [[SETTINGS[s] if i == chosen[0] else '', f'{trial.area[i]}, {trial.sights[i]} điểm'] + [num(trial.gap(s, i, trial.method(m, i))) + '%' for m in NAMES] for s in SETTINGS for i in chosen]
    return table(['Cấu hình', 'Khu vực'] + list(NAMES.values()), body)


def reproduces(trial_rows, name, setting_of):
    """The trial reran GA and local search; both must match the earlier files wherever the seeds overlap."""
    key = lambda r: (setting_of(r), r['instance'], r['method'], r['seed'])
    earlier = {key(r): r['fitness'] for r in rows(name)}
    shared = [(r['fitness'], earlier[k]) for r in trial_rows if (k := (r['setting'], r['instance'], r['method'], r['seed'])) in earlier]
    return bool(shared) and all(a == b for a, b in shared)


def values():
    trial = Trial()
    ps = {(s, b): wilcoxon(trial.pairs(s, b))[1] for s in SETTINGS for b in (GA, LOCAL, MUTATION_ONLY)}
    adjusted = holm(ps)
    small_areas, large_areas = (lambda n: n < LARGE), (lambda n: n >= LARGE)
    full = {s: direction([(trial.means[s, i, LOCAL + '_FULL'], trial.means[s, i, trial.chosen[HYBRID] + '_FULL']) for i in trial.area if trial.area[i] not in trial.first]) for s in SETTINGS}
    millis = {m: st.mean(float(r['millis']) for r in trial.evaluation if r['method'] == m) for m in (GA, trial.chosen[HYBRID])}
    evaluated = {r['method'] for r in trial.evaluation}
    old = rows('confirmation.csv')
    improved = [k for k in trial.best if any(r['setting'] == k[0] and r['instance'] == k[1] for r in old)
                and trial.best[k] > max(float(r['fitness']) for r in old if (r['setting'], r['instance']) == k) + 1e-6]
    claims = {
        'the evaluated settings are the ones the grid chooses': set(trial.chosen.values()) <= evaluated,
        'every fold chooses the same hybrid': {trial.held_out[HYBRID, a] for a in trial.first} == {trial.chosen[HYBRID]},
        'every schedule is valid': all(r['valid'] == 'true' for r in trial.grid + trial.evaluation),
        'earlier results are reproduced': reproduces(trial.evaluation, 'confirmation.csv', lambda r: r['setting']) and reproduces(trial.grid, 'comparison.csv', lambda r: 'SERVICE')
                                          and reproduces(trial.grid, 'equal-value.csv', lambda r: 'EQUAL'),
        'the hybrid beats GA and is never worse': all(adjusted[s, GA] < 0.05 and not direction(trial.pairs(s, GA))[1] for s in SETTINGS),
        'nothing else is significant after correction': all(p >= 0.05 for (_, base), p in adjusted.items() if base != GA),
        'local search wins in every large area': all(direction(trial.pairs(s, LOCAL, large_areas))[::2] == (0, 0) for s in SETTINGS),
        'the hybrid beats GA in every large area': all(direction(trial.pairs(s, GA, large_areas))[1:] == (0, 0) for s in SETTINGS),
        'the hybrid is never worse than local search on smaller sets': all(direction(trial.pairs(s, LOCAL, small_areas))[1] == 0 for s in SETTINGS),
        'the hybrid takes no longer than GA': millis[trial.chosen[HYBRID]] <= millis[GA] * 1.05,
        'only equal-value plans improved': {s for s, _ in improved} == {'EQUAL'},
    }
    if not all(claims.values()):
        raise SystemExit(f'The data disagrees with the hybrid section: {[c for c, holds in claims.items() if not holds]}')
    population, refined, steps = trial.chosen[HYBRID].split('_')[1:]
    text = lambda p: 'p < 0,001' if p < 0.001 else 'p = ' + num(p, 3)
    counts = lambda d: '/'.join(map(str, d))
    return {
        'hybrid_tests': tests_table(trial, ps), 'hybrid_large': large_table(trial), 'hybrid_areas': str(len(set(trial.area.values()))), 'hybrid_first': str(len(trial.first)),
        'hybrid_population': population, 'hybrid_refined': refined, 'hybrid_steps': steps, 'hybrid_grid': str(len(trial.settings[HYBRID])),
        'hybrid_large_count': str(len(large_instances(trial))), 'hybrid_large_from': str(LARGE), 'hybrid_verified': str(verify.verify('hybrid-evaluation.csv')),
        'hybrid_ga_p': text(max(adjusted[s, GA] for s in SETTINGS)),
        'hybrid_local_p': text(adjusted['SERVICE', LOCAL]), 'hybrid_local_equal_p': text(adjusted['EQUAL', LOCAL]), 'hybrid_local_equal_raw': text(ps['EQUAL', LOCAL]),
        'hybrid_full_budget': max((r for r in trial.evaluation if r['method'] == LOCAL + '_FULL'), key=lambda r: int(r['evaluations']))['evaluations'],
        'hybrid_full_service': counts(full['SERVICE']), 'hybrid_full_equal': counts(full['EQUAL']),
        'hybrid_millis': num(millis[trial.chosen[HYBRID]], 0), 'hybrid_ga_millis': num(millis[GA], 0), 'hybrid_improved': str(len(improved)),
    }
