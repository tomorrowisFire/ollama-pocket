import ast,re
from pathlib import Path
subset={'trace_classify','timing'}
a=ast.parse(Path('inventory_ui.py').read_text())
new=ast.fix_missing_locations(ast.Module(body=[n for n in a.body if isinstance(n,ast.FunctionDef) and n.name in subset],type_ignores=[]))
env={'re':re};exec(compile(new,'trace', 'exec'),env)
ph=['QA_PULL_FIXTURE 11434',*[f'QA_PULL_PHASE {i}' for i in range(1,6)]]
shots=env['trace_classify'];ok=env['timing'];want=[(1,'present'),(2,'unavailable')]
lines=['QA_INVENTORY_AFTER 1 present','QA_INVENTORY_AFTER 2 unavailable']
assert ok(shots('\n'.join(ph+lines)),want)
assert not ok(shots('\n'.join(ph+lines[:1])),want)
assert not ok(shots('\n'.join(ph+lines[:1]+lines)),want)
assert not ok(shots('\n'.join(ph+lines[::-1])),want)
assert not ok(shots('\n'.join(ph[:-1]+lines)),want)
assert ok(shots('\n'.join(ph+lines+['QA_INVENTORY_AFTER 3 unavailable'])),want)
assert not ok(shots('a'*512001),want)
assert shots('\n'.join(ph+lines+['raw test text hidden'])).get('recent_reads')==want
print('PASS eight exact typed-trace classifier cases')
