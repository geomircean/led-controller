"""Extract effect IDs and names from the decompiled official apps (jadx output).

Usage: python3 -I tools/extract_effects.py <lotus>/resources/res <ledlamp>/resources/res > effects.json
Then:  python3 -I tools/gen_effects.py effects.json protocol/src/main/kotlin/dev/ledcontroller/protocol
"""
import re, sys, json
import xml.etree.ElementTree as ET

def load(res):
    arrays = {a.get('name'): [i.text or '' for i in a] for a in ET.parse(res + '/values/arrays.xml').getroot() if a.tag in ('array', 'string-array', 'integer-array')}
    strings = {s.get('name'): ''.join(s.itertext()) for s in ET.parse(res + '/values/strings.xml').getroot() if s.tag == 'string'}
    return arrays, strings

def resolve(v, strings):
    v = (v or '').strip()
    return strings.get(v[len('@string/'):], v) if v.startswith('@string/') else v

out = {}
lotus_res, dmx_res = sys.argv[1], sys.argv[2]
arrays, strings = load(lotus_res)
groups = ['basic', 'transition', 'tailing', 'running_water', 'opening_and_closing', 'running', 'running_back', 'flow']
lotus = []
for g in groups:
    cmds, names = arrays.get('sy_mode_cmd_%s_array' % g), arrays.get('sy_mode_name_%s_array' % g)
    if cmds is None or names is None:
        print('missing', g, cmds is None, names is None, file=sys.stderr); continue
    if len(cmds) != len(names):
        print('length mismatch', g, len(cmds), len(names), file=sys.stderr)
    for c, n in zip(cmds, names):
        lotus.append((int(c), resolve(n, strings), g))
out['lotus'] = lotus
arrays, strings = load(dmx_res)
def dmx_list(name):
    rows = []
    for item in arrays[name]:
        label, num = item.rsplit(',', 1)
        rows.append((int(num), re.sub(r'^\d+:', '', label).strip()))
    return rows
out['dmx'] = dmx_list('dmx_model')
# LEDDMX-03 (and -05) get their own list from effect 73 on.
out['dmx03'] = dmx_list('dmx03_model')
json.dump(out, sys.stdout)
