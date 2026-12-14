"""Launch an offline Fabric profile regression using this checkout's Loom classpath."""
from pathlib import Path
import argparse
import json
import os
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--log-name', default='profiles.log')
args = parser.parse_args()
if Path(args.log_name).name != args.log_name or not args.log_name.endswith('.log'):
    parser.error('Use a plain .log filename')
out = root / '.tools/magic-teststop-regression'
out.mkdir(parents=True, exist_ok=True)
eula = next((p for p in (root / '.tools' / name / 'fabric-server/eula.txt'
                         for name in ('smoke-26.4', 'archive-e2e'))
             if p.is_file() and 'eula=true' in p.read_text(encoding='utf-8').splitlines()), None)
if eula is None:
    raise SystemExit('Requires an existing Fabric test fixture with an accepted eula.txt.')
env = dict(os.environ)
jdk = root / '.tools/jdk26-extract/jdk-26.0.2.1+1'
if jdk.is_dir():
    env['JAVA_HOME'] = str(jdk)
if (root / '.tools/gradle-upgrade-home').is_dir():
    env['GRADLE_USER_HOME'] = str(root / '.tools/gradle-upgrade-home')
gradle = root / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
log = out / args.log_name
with tempfile.TemporaryDirectory(prefix='run-', dir=out) as tmp:
    fixture = Path(tmp).resolve()
    fixture.relative_to(out.resolve())
    server = fixture / 'fabric-server'
    config = server / 'config/teamlifebind'
    config.mkdir(parents=True)
    shutil.copyfile(eula, server / 'eula.txt')
    (config / 'settings.properties').write_text('play-mode=PVP\nscoreboard-enabled=false\n', encoding='ascii')
    (server / 'server.properties').write_text("""server-ip=127.0.0.1
server-port=0
online-mode=false
enable-rcon=false
enable-query=false
management-server-enabled=false
level-name=magic-profile-fixture
level-type=minecraft:flat
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:stone","height":3}],"features":false}
difficulty=peaceful
view-distance=2
simulation-distance=2
""", encoding='ascii')
    (fixture / 'fabric.mod.json').write_text(json.dumps({
        'schemaVersion': 1, 'id': 'tlb_magic_teststop_regression', 'version': '1.0', 'environment': 'server',
        'entrypoints': {'main': ['com.teamlifebind.probe.MagicTestStopProbe']},
        'depends': {'fabricloader': '>=0.20.1', 'minecraft': '26.4', 'teamlifebind': '*'}
    }), encoding='utf-8')
    cmd = [str(gradle), '--offline', '--console=plain', '--max-workers=2', '-Pplatforms=fabric',
           '-Dorg.gradle.jvmargs=-Xms256m -Xmx2g -XX:ActiveProcessorCount=3',
           '-I', str(root / 'scripts/fixtures/magic-teststop.gradle'),
           '-Pdev_run_root=' + fixture.relative_to(root).as_posix(), ':fabric:runServer']
    with log.open('wb') as stream:
        result = subprocess.run(cmd, cwd=root, env=env, stdout=stream, stderr=subprocess.STDOUT, timeout=210)
    text = log.read_text(encoding='utf-8', errors='replace')
    for line in text.splitlines():
        if 'MANA_RESTART_' in line or 'TLB_MAGIC_' in line or 'MANA_ROUND_' in line:
            print(line)
    if result.returncode or 'TLB_MAGIC_TESTSTOP_PROBE PASS' not in text or 'TLB_MAGIC_CHANNEL_PASS' not in text:
        print(text[-2400:])
        raise SystemExit(f'Fabric regression failed. See {log}')
