"""SQLite persistence and deterministic three-way synchronization; standard library only."""
import copy
import json
import sqlite3
import threading
import time
from contextlib import contextmanager
from pathlib import Path

MISSING = object()
ENTITY_LISTS = {'bands', 'songs', 'sets', 'events', 'rehearsals', 'practiceTasks', 'contacts', 'checklist', 'stagePlot', 'inputs'}

def validate_db(db):
    if not isinstance(db, dict) or not isinstance(db.get('bands'), list) or not db['bands']:
        raise ValueError('Il file deve contenere almeno un gruppo.')
    def ids(records):
        if not isinstance(records, list) or any(not isinstance(x, dict) or not isinstance(x.get('id'), str) or not x['id'] for x in records):
            raise ValueError('Record o identificativo non valido.')
        keys = [x['id'] for x in records]
        if len(keys) != len(set(keys)): raise ValueError('Identificativi duplicati.')
    ids(db['bands'])
    for band in db['bands']:
        for name in ('songs', 'sets', 'events', 'rehearsals', 'practiceTasks'): ids(band.get(name, []))
        have = {s['id'] for s in band.get('songs', [])}
        for gig in band.get('events', []):
            for name in ('contacts','checklist','stagePlot','inputs'): ids(gig.get(name, []))
            for position in gig.get('stagePlot', []):
                if any(type(position.get(k)) not in (int,float) or not 0 <= position[k] <= 100 for k in ('x','y')): raise ValueError('Posizione sul palco non valida.')
            for name in ('address','arrival','soundcheck','doors','end'):
                if not isinstance(gig.get(name,''),str): raise ValueError('Informazioni del concerto non valide.')
        for task in band.get('practiceTasks', []):
            if task.get('songId') not in have or not isinstance(task.get('goal'), str) or not task['goal'].strip(): raise ValueError('Passaggio di prova non valido.')
        for song in band.get('songs', []):
            if not isinstance(song.get('title', ''), str) or not isinstance(song.get('body', ''), str): raise ValueError('Titolo o testo non valido.')
            if song.get('bpm') not in (None, '') and (type(song['bpm']) is not int or not 20 <= song['bpm'] <= 400): raise ValueError('BPM fuori intervallo (20–400).')
            if song.get('status', 'study') not in ('study', 'rehearse', 'ready'): raise ValueError('Stato del brano non valido.')
            if 'cues' in song:
                cues = song['cues']
                if not isinstance(cues, list) or any(
                    not isinstance(c, dict) or type(c.get('line')) is not int or c['line'] < 0
                    or type(c.get('sec')) not in (int, float) or c['sec'] < 0
                    or not isinstance(c.get('label', ''), str)
                    for c in cues
                ):
                    raise ValueError('Ancore a tempo non valide.')
        for st in band.get('sets', []):
            if not isinstance(st.get('items', []), list): raise ValueError('Scaletta non valida.')
            for item in st.get('items', []):
                if not isinstance(item, dict) or item.get('type') not in ('song', 'mark'): raise ValueError('Voce di scaletta non valida.')
                if item['type'] == 'song' and item.get('id') not in have: raise ValueError('La scaletta contiene un brano inesistente.')
    return db

def shared_view(db):
    result = copy.deepcopy(db)
    result.pop('opt', None)
    result.pop('curBand', None)
    for band in result.get('bands', []):
        band.setdefault('practiceTasks', [])
        band.pop('me', None)
        band.pop('cur', None)
        for gig in band.get('events', []):
            for name in ('address','arrival','soundcheck','doors','end'): gig.setdefault(name, '')
            for name in ('contacts','checklist','stagePlot','inputs'): gig.setdefault(name, [])
        for s in band.get('songs', []):
            for k in ('tr', 'scroll'): s.pop(k, None)
    return result

def personal_view(shared, personal):
    db = copy.deepcopy(shared)
    db['opt'] = copy.deepcopy(personal.get('opt', {}))
    bands = {b['id']: b for b in personal.get('bands', [])}
    ids = {b['id'] for b in db.get('bands', [])}
    cur = personal.get('curBand', '')
    db['curBand'] = cur if cur in ids else next(iter(ids), '')
    for b in db.get('bands', []):
        prev = bands.get(b['id'], {})
        b['me'] = prev.get('me', 'Tutti')
        sets = b.get('sets', [])
        b['cur'] = prev.get('cur') if any(s['id'] == prev.get('cur') for s in sets) else (sets[0]['id'] if sets else '')
        songs = {s['id']: s for s in prev.get('songs', [])}
        for s in b.get('songs', []):
            old = songs.get(s['id'], {})
            s['tr'], s['scroll'] = old.get('tr', 0), old.get('scroll', 1)
    return db

def merge_libraries(base, device, pc, policy=None, delivery=False):
    """Independent fields merge. Same-field changes and delete/edit conflicts need an explicit choice."""
    conflicts = []
    def merge(b, l, r, path):
        if delivery and l is MISSING and isinstance(r, dict) and b is not MISSING and path.rsplit('/',2)[-2] in ENTITY_LISTS:
            if policy is None: conflicts.append(path)
            return MISSING if policy == 'device' else copy.deepcopy(r)
        # "Invia al tablet" must not silently apply a tablet-only deletion or
        # reorder back to the PC. An explicit choice is needed for set order.
        if delivery and path.endswith('/items') and isinstance(l, list) and isinstance(r, list) and l != r and l != b:
            if policy is None: conflicts.append(path)
            return copy.deepcopy(l if policy == 'device' else r)
        if l == r: return copy.deepcopy(l) if l is not MISSING else MISSING
        inspect_sets = delivery and ((isinstance(l, dict) and isinstance(r, dict)) or (isinstance(l, list) and isinstance(r, list) and path.split('/')[-1] in ENTITY_LISTS))
        if not inspect_sets and l == b: return copy.deepcopy(r) if r is not MISSING else MISSING
        if not inspect_sets and r == b: return copy.deepcopy(l) if l is not MISSING else MISSING
        if isinstance(l, dict) and isinstance(r, dict) and (isinstance(b, dict) or b is MISSING):
            old = b if isinstance(b, dict) else {}
            out = {}
            for k in sorted(set(old) | set(l) | set(r)):
                value = merge(old.get(k, MISSING), l.get(k, MISSING), r.get(k, MISSING), path + '/' + k)
                if value is not MISSING: out[k] = value
            return out
        if isinstance(l, list) and isinstance(r, list) and path.split('/')[-1] in ENTITY_LISTS:
            old = {x['id']: x for x in b} if isinstance(b, list) else {}
            left, right = {x['id']: x for x in l}, {x['id']: x for x in r}
            out = []
            for key in dict.fromkeys([x['id'] for x in r] + [x['id'] for x in l] + list(old)):
                value = merge(old.get(key, MISSING), left.get(key, MISSING), right.get(key, MISSING), path + '/' + key)
                if value is not MISSING: out.append(value)
            return out
        conflicts.append(path)
        chosen = l if policy == 'device' else r
        return copy.deepcopy(chosen) if chosen is not MISSING else MISSING
    shared = merge(shared_view(base) if base else MISSING, shared_view(device), shared_view(pc), '')
    # A deletion wins over dangling references, independently of arrival order.
    for band in shared.get('bands', []):
        have = {s['id'] for s in band.get('songs', [])}
        if 'practiceTasks' in band: band['practiceTasks'] = [t for t in band['practiceTasks'] if t.get('songId') in have]
        for st in band.get('sets', []): st['items'] = [i for i in st.get('items', []) if i.get('type') == 'mark' or i.get('id') in have]
    return personal_view(shared, device), personal_view(shared, pc), conflicts

class Library:
    def __init__(self, path, seed):
        self.seed = copy.deepcopy(seed)
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.lock = threading.RLock()
        with self.connection() as c:
            c.execute('PRAGMA journal_mode=WAL')
            c.execute('CREATE TABLE IF NOT EXISTS state (id INTEGER PRIMARY KEY CHECK(id=1), revision INTEGER NOT NULL, data TEXT NOT NULL)')
            c.execute('CREATE TABLE IF NOT EXISTS history (revision INTEGER PRIMARY KEY, saved_at INTEGER NOT NULL, data TEXT NOT NULL)')
            c.execute('CREATE TABLE IF NOT EXISTS config (key TEXT PRIMARY KEY, value TEXT NOT NULL)')
            c.execute('INSERT OR IGNORE INTO state VALUES(1,1,?)', (json.dumps(validate_db(seed), ensure_ascii=False),))
    @contextmanager
    def connection(self):
        c = sqlite3.connect(self.path, timeout=15)
        try:
            c.execute('PRAGMA foreign_keys=ON')
            with c: yield c
        finally: c.close()
    def get(self):
        with self.lock, self.connection() as c:
            revision, raw = c.execute('SELECT revision,data FROM state WHERE id=1').fetchone()
            return {'revision': revision, 'db': json.loads(raw)}
    def save(self, db, expected):
        validate_db(db)
        with self.lock, self.connection() as c:
            c.execute('BEGIN IMMEDIATE')
            rev, raw = c.execute('SELECT revision,data FROM state WHERE id=1').fetchone()
            if rev != expected: raise ValueError('La libreria è cambiata. Ricarica prima di salvare.')
            if json.loads(raw) == db: return {'revision': rev, 'db': db}
            c.execute('INSERT INTO history VALUES(?,?,?)', (rev, int(time.time()*1000), raw))
            c.execute('UPDATE state SET revision=?,data=? WHERE id=1', (rev+1, json.dumps(db, ensure_ascii=False)))
            c.execute('DELETE FROM history WHERE revision NOT IN (SELECT revision FROM history ORDER BY revision DESC LIMIT 40)')
            return {'revision': rev+1, 'db': db}
    def sync(self, base, device, policy=None, expected_revision=None, delivery=False):
        validate_db(device)
        if base is not None: validate_db(base)
        if policy not in (None, 'device', 'pc', 'pc_replace'): raise ValueError('Scelta del conflitto non valida.')
        if type(delivery) is not bool: raise ValueError('Tipo di trasferimento non valido.')
        with self.lock:
            current = self.get()
            if policy == 'pc_replace':
                # Il PC ha precedenza totale: il tablet diventa una copia esatta della libreria PC,
                # conservando solo le proprie preferenze personali di lettura (opt).
                pc_db = copy.deepcopy(current['db'])
                if isinstance(device, dict) and isinstance(device.get('opt'), dict):
                    pc_db['opt'] = copy.deepcopy(device['opt'])
                return {'db': pc_db, 'revision': current['revision'], 'conflicts': []}, 200
            if policy is not None and expected_revision != current['revision']:
                return {'error': 'Il PC è cambiato dopo la conferma. Sincronizza di nuovo.'}, 409
            # Only a verified, untouched initial database may be treated as the
            # first pairing baseline. A populated PC library still needs choices.
            baseline = current['db'] if base is None and current['revision'] == 1 and current['db'] == self.seed else base
            merged, canonical, conflicts = merge_libraries(baseline, device, current['db'], policy, delivery)
            if conflicts and policy is None: return {'conflicts': conflicts, 'revision': current['revision']}, 409
            saved = self.save(canonical, current['revision'])
            return {'db': merged, 'revision': saved['revision'], 'conflicts': []}, 200
    def undo(self, expected):
        with self.lock, self.connection() as c:
            row = c.execute('SELECT data FROM history ORDER BY revision DESC LIMIT 1').fetchone()
            if row is None: raise ValueError('Non ci sono modifiche da annullare.')
            return self.save(json.loads(row[0]), expected)
