#!/usr/bin/env python3
"""Re-checks every recorded schedule of the confirmation areas from the frozen data, sharing no code with the Java planner.

Usage: python3 ai-agent-eval/itinerary/verify.py
"""
import csv
import datetime
import hashlib
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
INSTANCES = ROOT / 'ai-agent-eval/itinerary/confirmation-instances'
RESULTS = ROOT / 'Docs/itinerary/results'
MEALS = {'LUNCH': (660, 810), 'DINNER': (1050, 1200)}
CAP = {'RELAXED': 3, 'BALANCED': 4, 'PACKED': 6}


def load():
    found = {}
    for line in (INSTANCES / 'SHA256SUMS').read_text().splitlines():
        digest, name = line.split('  ')
        content = (INSTANCES / name).read_bytes()
        if hashlib.sha256(content).hexdigest() != digest:
            raise SystemExit(f'Checksum mismatch: {name}')
        instance = json.loads(content)
        found[instance['name']] = instance
    return found


def check(instance, setting, text):
    """Problems found, and the objective, sights, travel and waiting recomputed from the frozen data."""
    sights, dining, minutes = instance['sights'], instance['dining'], instance['matrix']['minutes']
    cap = CAP[instance['pace']] if setting == 'SERVICE' else len(sights)
    problems, seen, value, travel, wait, visited = [], set(), 0, 0, 0, 0
    days = text.split('|')
    if len(days) != len(instance['days']):
        problems.append('number of days')
    for day, stops in zip(instance['days'], days):
        weekday = datetime.date.fromisoformat(day['date']).weekday()
        position, clock, today, meals = 0, day['start'], 0, set()
        for stop in stops.split():
            node, times = stop.split('@')
            node, (start, end) = int(node), map(int, times.split('-'))
            place = sights[node - 1] if node <= len(sights) else dining[node - 1 - len(sights)]
            arrival = clock + minutes[position][node]
            travel += minutes[position][node]
            if node in seen:
                problems.append('repeated place')
            seen.add(node)
            if start < arrival:
                problems.append('starts before arrival')
            if not any(w['open'] <= start and end <= w['close'] for w in place['hours'][weekday]):
                problems.append('closed')
            if node <= len(sights):
                today += 1
                wait += start - arrival
                if start - arrival > 60:
                    problems.append('waits too long')
                if end - start != place['visitMinutes']:
                    problems.append('visit duration')
                value += 30 if setting == 'EQUAL' else 30 + 5 * place['priority'] + 20 * (place['theme'] in instance['interests'])
            else:
                meal = next((m for m, (first, last) in MEALS.items() if first <= start <= last), None)
                if meal is None or meal in meals or end - start != 60:
                    problems.append('meal')
                meals.add(meal)
            position, clock = node, end
        if position:
            travel += minutes[position][0]
            clock += minutes[position][0]
        if clock > day['end']:
            problems.append('returns late')
        if today > cap:
            problems.append('pace')
        visited += today
    return problems, (value - travel - wait, visited, travel, wait)


def differences(row, instances):
    problems, (fitness, visited, travel, wait) = check(instances[row['instance']], row['setting'], row['schedule'])
    recorded = float(row['fitness']), int(row['visited']), int(row['travel_minutes']), int(row['wait_minutes'])
    if any(abs(a - b) > 1e-6 for a, b in zip(recorded, (fitness, visited, travel, wait))):
        problems.append('recorded numbers differ')
    return problems


def self_test(row, instances):
    """Damages one valid schedule in several ways; each must be caught."""
    day = row['schedule'].split('|')[0].split()
    node, times = day[0].split('@')
    start, end = map(int, times.split('-'))
    damaged = {
        'earlier start': [f'{node}@{start - 30}-{end - 30}'] + day[1:], 'longer visit': [f'{node}@{start}-{end + 5}'] + day[1:],
        'dropped stop': day[1:], 'repeated stop': day + [day[0]],
    }
    rest = row['schedule'].split('|')[1:]
    missed = [name for name, stops in damaged.items() if not differences({**row, 'schedule': '|'.join([' '.join(stops)] + rest)}, instances)]
    missed += ['wrong objective'] * (not differences({**row, 'fitness': str(float(row['fitness']) + 1)}, instances))
    if missed:
        raise SystemExit(f'Damage not caught: {missed}')


def verify(name):
    """Number of schedules checked; stops at the first run whose schedule or numbers are wrong."""
    instances = load()
    with open(RESULTS / name, encoding='utf8') as f:
        data = list(csv.DictReader(f))
    for row in data:
        problems = differences(row, instances)
        if problems:
            raise SystemExit(f"{row['setting']} {row['instance']} {row['method']} seed {row['seed']}: {problems}")
    for row in data[::97]:
        self_test(row, instances)
    return len(data)


if __name__ == '__main__':
    for name in ('confirmation.csv', 'hybrid-evaluation.csv'):
        print(name, verify(name), 'schedules agree with the frozen data')
