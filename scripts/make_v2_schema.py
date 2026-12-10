import json
from pathlib import Path

src = Path(r'app-v2/archive/schemas/com.openpin.archive.OpenPinDatabase/3.json')
data = json.loads(src.read_text(encoding='utf-8'))
new_tables = {
    'meeting_cards', 'tasks', 'memories', 'daily_digests',
    'chat_messages', 'mcp_calls',
}
db = data['database']
db['version'] = 2
db['identityHash'] = '00000000000000000000000000000000'
db['entities'] = [e for e in db['entities'] if e['tableName'] not in new_tables]
db['setupQueries'] = [
    'CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)',
    "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '00000000000000000000000000000000')",
]
out = src.parent / '2.json'
out.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding='utf-8')
print(out)
