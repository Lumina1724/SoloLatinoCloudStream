#!/usr/bin/env python3
"""Ensambla enlace HTTPS de repositorio sólo después de construir .cs3."""
import os, json, shutil, zipfile, hashlib
from pathlib import Path

root=Path(__file__).resolve().parent
repo=os.environ.get('GITHUB_REPOSITORY','').strip()
if not repo or repo.count('/') != 1:
    raise SystemExit('GITHUB_REPOSITORY no disponible: no es seguro fabricar enlaces')

output=root/'publicacion'
output.mkdir(exist_ok=True)
cs3s=[p for p in root.rglob('*.cs3') if output not in p.parents]
if not cs3s: raise SystemExit('No se genero ningun .cs3; no se publica un repositorio vacio.')
if len(cs3s)!=1: raise SystemExit(f'Se esperaban 1 .cs3, encontrados {len(cs3s)}; revisar.')
cs3=cs3s[0]
if not zipfile.is_zipfile(cs3): raise SystemExit('El .cs3 no es un ZIP valido.')
with zipfile.ZipFile(cs3) as z:
    if 'classes.dex' not in z.namelist() or not z.read('classes.dex').startswith(b'dex\n'):
        raise SystemExit('El .cs3 no contiene un DEX valido')
    manifest = json.loads(z.read('manifest.json'))
    if manifest.get('pluginClassName') != 'com.edinson.sololatino.SoloLatinoPlugin':
        raise SystemExit('Clase de entrada del plugin inesperada')
shutil.copy2(cs3,output/cs3.name)

candidate_files=[p for p in root.rglob('plugins.json') if output not in p.parents]
if not candidate_files:
    raise SystemExit('El compilador no genero plugins.json. No se publica.')
# Prefer root plugins.json; otherwise pick exact emitted file which has one entry.
def score(p): return (p.parent != root, len(p.parts))
plugins_path=sorted(candidate_files,key=score)[0]
plugins=json.loads(plugins_path.read_text(encoding='utf-8'))
if not isinstance(plugins,list) or len(plugins)!=1:
    raise SystemExit('plugins.json invalido o inesperado; revisar esquema.')
expected_hash = 'sha256-' + hashlib.sha256(cs3.read_bytes()).hexdigest()
if plugins[0].get('fileHash') != expected_hash or plugins[0].get('fileSize') != cs3.stat().st_size:
    raise SystemExit('El indice no corresponde al .cs3: regenerar con makePluginsJson')
plugins[0]['url'] = f'https://raw.githubusercontent.com/{repo}/builds/{cs3.name}'
(output/'plugins.json').write_text(json.dumps(plugins,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
index={
    'name':'SoloLatino CloudStream (experimental)',
    'description':'Prueba comunitaria no verificada de proveedor para CloudStream',
    'manifestVersion':1,
    'pluginLists':[f'https://raw.githubusercontent.com/{repo}/builds/plugins.json']
}
(output/'repo.json').write_text(json.dumps(index,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
(output/'README.md').write_text(
    '# Repositorio CloudStream experimental\n\n'
    'El codigo compilo pero NO se ha validado la reproduccion ni reproducción.\n'
    'Usar exclusivamente con fuentes y contenido autorizados.\n'
    ,encoding='utf-8')
print(f'Ficheros de publicación creados: {cs3.name}, plugins.json, repo.json')
print(f'Enlace despues de publicar: https://raw.githubusercontent.com/{repo}/builds/repo.json')


