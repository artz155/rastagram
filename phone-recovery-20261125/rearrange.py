import io
import json
import pathlib
import re
import sqlite3
import subprocess
import sys
import tarfile

sys.stdout.reconfigure(encoding='utf-8')
P = pathlib.Path(__file__).parent
ADB = r'C:\Users\артемка\.gemini\antigravity\tools\platform-tools\adb.exe'
BASE = [ADB, '-s', '79YHXG5XJZUO69SS']
DB = '/data/user_de/0/com.miui.home/databases/drawer/launcher4x7.db'

def adb(*args):
    return subprocess.run(BASE + list(args), capture_output=True, check=True).stdout

def root(cmd):
    return adb('shell', 'su', '-c', "'" + cmd + "'")

usage = {}
lines = (P / 'usagestats.txt').read_text(encoding='utf-8').splitlines()
for line in lines[6102:6712]:
    m = re.search(r'package=(\S+) totalTimeUsed="([^"]+)".*appLaunchCount=(\d+)', line)
    if m:
        usage[m[1]] = int(m[3])

# Stop only the launcher so its database cannot change while it is copied.
root('am force-stop com.miui.home')
try:
    archive = adb('exec-out', 'su', '-c', 'tar -cf - -C / data/user_de/0/com.miui.home')
    tar = tarfile.open(fileobj=io.BytesIO(archive))
    members = tar.getmembers()
    (P / 'before-apply-stopped.tar').write_bytes(archive)
    member = next(m for m in members if m.name == DB.lstrip('/'))
    original = tar.extractfile(member).read()
    (P / 'before-apply-stopped.db').write_bytes(original)
    target = P / 'organized.db'
    target.write_bytes(original)
    c = sqlite3.connect(target)
    c.row_factory = sqlite3.Row
    assert c.execute('pragma integrity_check').fetchone()[0] == 'ok'
    rows = {r['_id']: dict(r) for r in c.execute('select * from favorites')}
    original_rows = dict(rows)

    # Preserve the dock and add the requested AyuGram shortcut to the main page.
    ayu = dict(rows[70])
    ayu['_id'] = max(rows) + 1
    columns = list(ayu)
    c.execute('insert into favorites (' + ','.join(columns) + ') values (' + ','.join('?' for _ in columns) + ')', [ayu[k] for k in columns])
    rows[ayu['_id']] = ayu
    first = {2:(0,0),46:(0,2),28:(1,2),1:(2,2),190:(0,3),103:(1,3),
             3:(0,4),211:(1,4),4:(2,4),157:(3,4),48:(0,5),33:(1,5),
             ayu['_id']:(2,5),5:(3,5),62:(0,6),35:(1,6),59:(2,6),198:(3,6)}
    for ident,(x,y) in first.items():
        c.execute('update favorites set container=-100,screen=1,cellX=?,cellY=? where _id=?',(x,y,ident))

    def score(row):
        match = re.search(r'component=([^/;]+)', row['intent'] or '')
        recent = usage.get(match[1], 0) if match else 0
        launches = sum(int(v) for v in (row['launchCount'] or '0').split(','))
        if row['itemType'] in (2,21):
            children = [r for r in rows.values() if r['container'] == row['_id']]
            recent = max((score(r)[0] for r in children), default=0)
        return recent, launches

    rest = sorted((r for r in rows.values() if r['container']==-100 and r['_id'] not in first),key=score,reverse=True)
    assert all(r['spanX']==1 and r['spanY']==1 for r in rest)
    for n,row in enumerate(rest):
        c.execute('update favorites set screen=?,cellX=?,cellY=? where _id=?',(2+n//28,n%4,(n%28)//4,row['_id']))
    count = 1 + (len(rest)+27)//28
    c.execute('delete from screens')
    c.executemany('insert into screens (_id,title,screenOrder,screenType) values (?,NULL,?,0)',[(i,i-1) for i in range(1,count+1)])

    result = {r['_id']:dict(r) for r in c.execute('select * from favorites')}
    assert set(original_rows) <= set(result)
    occupied = set()
    for row in result.values():
        if row['container'] != -100:
            assert row == original_rows[row['_id']]
            continue
        for x in range(row['cellX'],row['cellX']+row['spanX']):
            for y in range(row['cellY'],row['cellY']+row['spanY']):
                assert 0 <= x < 4 and 0 <= y < 7
                cell=(row['screen'],x,y)
                assert cell not in occupied
                occupied.add(cell)
    c.commit()
    assert c.execute('pragma integrity_check').fetchone()[0] == 'ok'
    c.close()
    (P/'organized-layout.json').write_text(json.dumps([{k:r[k] for k in ('_id','title','container','screen','cellX','cellY','spanX','spanY')} for r in result.values()],ensure_ascii=False,indent=2),encoding='utf-8')
    adb('push',str(target),'/data/local/tmp/codex-organized-launcher.db')
    root('cp -p '+DB+' '+DB+'.codex-before-rearrange && cp /data/local/tmp/codex-organized-launcher.db '+DB+'.codex-new && chown u0_a124:u0_a124 '+DB+'.codex-new && chmod 660 '+DB+'.codex-new && restorecon '+DB+'.codex-new && mv '+DB+'.codex-new '+DB)
    print('Applied:',count,'screens;',len(result),'items. All existing items, folders and dock preserved.')
finally:
    print(adb('shell','am','start','-a','android.intent.action.MAIN','-c','android.intent.category.HOME').decode('utf-8','replace'))
