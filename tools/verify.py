"""Build and run real server regressions using only disposable worlds (Python 3.10+)."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import uuid
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
LOGS = ROOT / 'build' / 'verification'
PLATFORMS = {'forge': (17, '1.20.1'), 'neoforge': (21, '1.21.1'), 'fabric': (25, '26.1.2')}


def run(command, cwd, env, log, timeout=600):
    print(f'Running {log.stem} (log: {log})', flush=True)
    with log.open('wb') as output:
        result = subprocess.run(command, cwd=cwd, env=env, stdout=output,
                                stderr=subprocess.STDOUT, timeout=timeout)
    text = log.read_text(encoding='utf-8', errors='replace')
    if result.returncode:
        raise RuntimeError(f'{log}: exit {result.returncode}')
    return text


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def verify_production(jar):
    with ZipFile(jar) as archive:
        names = archive.namelist()
        require(archive.testzip() is None and 'META-INF/LICENSE' in names, f'Bad release: {jar}')
        require(not any('GameTest' in n or n.endswith('game_test.nbt') or n.startswith(('vaultsmoke/', 'vaultprobe/'))
                        for n in names), f'Test code in {jar}')


def stage_forge(server, work):
    # Create 6.0.8 embeds SRG dependencies. Forge's gametest userdev launcher
    # expects one combined classes jar and a separate resources jar. Construct
    # these locally from an installed matching server, never from its world.
    version = '1.20.1-47.4.32'
    mappings = '1.20.1-20230612.114412'
    libs = server.resolve() / 'libraries'
    # Java 17 reads argument files using a platform-specific encoding. Keep
    # common parent paths (including non-ASCII workspace names) out of them.
    try:
        library_path = Path(os.path.relpath(libs, work)).as_posix()
    except ValueError:  # different Windows drives
        library_path = libs.as_posix()
    forge = libs / 'net/minecraftforge/forge' / version
    mc = libs / 'net/minecraft/server' / mappings
    classes = f'forge-{version}_mapped_official_1.20.1.jar'
    resources = f'client-{mappings}-client-extra.jar'
    seen = set()
    with ZipFile(work / classes, 'w') as merged:
        for path in (forge / f'forge-{version}-universal.jar', forge / f'forge-{version}-server.jar',
                     mc / f'server-{mappings}-srg.jar'):
            with ZipFile(path) as src:
                for entry in src.infolist():
                    if not entry.is_dir() and entry.filename not in seen:
                        merged.writestr(entry.filename, src.read(entry))
                        seen.add(entry.filename)
    shutil.copyfile(mc / f'server-{mappings}-extra.jar', work / resources)
    languages = ['fmlcore', 'javafmllanguage', 'mclanguage', 'lowcodelanguage']
    args = ['-Dforge.gameTestServer=true', '-Dforge.enabledGameTestNamespaces=cart_vault']
    argfile = forge / ('win_args.txt' if os.name == 'nt' else 'unix_args.txt')
    for line in argfile.read_text(encoding='utf-8').splitlines():
        if line.startswith('-DignoreList='):
            line += ',' + ','.join([*languages, classes, resources])
        elif line.startswith('-DlegacyClassPath='):
            classpath = [p for p in line.split('=', 1)[1].split(os.pathsep) if not p.endswith('-extra.jar')]
            classpath.extend(f'libraries/net/minecraftforge/{n}/{version}/{n}-{version}.jar' for n in languages)
            line = '-DlegacyClassPath=' + os.pathsep.join([*classpath, classes, resources])
        elif line == '--launchTarget forgeserver':
            line = '--launchTarget forgegametestserveruserdev'
        if line.startswith('-D'):
            name, value = line.split('=', 1)
            value = library_path if name == '-DlibraryDirectory' else value.replace('libraries/', library_path + '/')
            args.append(f'{name}="{value}"')
        elif line.startswith('-p '):
            args.append('-p "' + line[3:].replace('libraries/', library_path + '/') + '"')
        elif line:
            args.append(line)
    require('--launchTarget forgegametestserveruserdev' in args, 'Unexpected Forge server arguments')
    (work / 'forge.args').write_text('\n'.join(args) + '\n', encoding='utf-8')
    (work / 'server.properties').write_text('server-ip=127.0.0.1\nserver-port=0\n', encoding='ascii')


def stage_fabric(server, work):
    # Only the game distribution, loader, libraries and existing EULA file.
    for name in ('server.jar', 'fabric-server-launch.jar', 'eula.txt'):
        shutil.copyfile(server / name, work / name)
    for name in ('libraries', 'versions', '.fabric/server'):
        if (server / name).is_dir():
            shutil.copytree(server / name, work / name)
    (work / 'server.properties').write_text('server-ip=127.0.0.1\nserver-port=0\nlevel-type=minecraft:flat\n'
                                            'generator-settings={"layers":[{"block":"minecraft:stone","height":4}],"biome":"minecraft:plains"}\n'
                                            'view-distance=3\nsimulation-distance=3\n', encoding='ascii')


def verify(platform, work, options):
    project = ROOT / platform
    jdk, mc = PLATFORMS[platform]
    env = os.environ.copy()
    home = env.get(f'JAVA{jdk}_HOME', env.get('JAVA_HOME'))
    require(home, f'Set JAVA{jdk}_HOME to a JDK {jdk} directory')
    env['JAVA_HOME'] = home
    java = Path(home) / 'bin' / ('java.exe' if os.name == 'nt' else 'java')
    if custom := env.get(platform.upper() + '_GRADLE_USER_HOME'):
        env['GRADLE_USER_HOME'] = custom
    wrapper = 'gradlew.bat' if os.name == 'nt' else 'gradlew'
    command = [env.get('CART_VAULT_GRADLE', str(project / wrapper)), '--no-daemon', '--no-watch-fs',
               '--max-workers=3', '--console=plain', 'build', 'reportReleaseJar']
    if options.offline:
        command.append('--offline')
    if platform == 'forge':
        command.extend(['-PverifyCartVault', 'renameGameTestJar'])
    elif platform == 'fabric':
        command.append('verificationJar')
    else:
        command.extend(['-PverifyCartVault', 'runGameTestServer', f'-PtestGameDirectory={work}'])
        if options.neo_create:
            command.append(f'-PcreateJar={options.neo_create.resolve()}')
    build_log = LOGS / f'{platform}-build.log'
    text = run(command, project, env, build_log, timeout=1200)
    require('Passed: persistence,' in text and 'BUILD SUCCESSFUL' in text, f'Storage tests or build did not pass: {build_log}')
    libs = project / 'build/libs'
    prefix = f'create-nbt-no-db-yes-{platform}-{mc}-'
    names = re.findall(r'^CART_VAULT_RELEASE=([\w.-]+\.jar)\s*$', text, re.M)
    require(len(names) == 1 and names[0].startswith(prefix), f'No matching release name: {build_log}')
    jar = libs / names[0]
    verify_production(jar)
    log = build_log
    if platform != 'neoforge':
        mods = work / 'mods'
        mods.mkdir()
        log = LOGS / f'{platform}-server.log'
        if platform == 'fabric':
            stage_fabric(options.fabric_server, work)
            shutil.copyfile(options.fabric_create, mods / 'create-fly.jar')
            shutil.copyfile(jar, mods / jar.name)
            smoke = libs / jar.name.replace('-26.1.2-', '-smoke-')
            shutil.copyfile(smoke, mods / smoke.name)
            launch = ['-jar', 'fabric-server-launch.jar', 'nogui']
        else:
            stage_forge(options.forge_server, work)
            shutil.copyfile(options.forge_create, mods / 'create.jar')
            # The remapper only attaches the refmap to the release archive. Add
            # just the remapped fixtures to a byte-for-byte copy of that archive.
            fixtures = libs / (jar.stem + '-gametest.jar')
            tested = mods / jar.name
            shutil.copyfile(jar, tested)
            with ZipFile(fixtures) as tests, ZipFile(tested, 'a') as target:
                for name in tests.namelist():
                    if (name.startswith('io/github/cartvault/forge/CartVaultGameTest') and name.endswith('.class')
                            or name == 'data/cart_vault/structures/game_test.nbt'):
                        target.writestr(name, tests.read(name))
            with ZipFile(tested) as tests, ZipFile(jar) as production:
                require(all(tests.read(n) == production.read(n) for n in production.namelist() if not n.endswith('/')),
                        'Forge verification and production entries differ')
                require('cart_vault.forge.refmap.json' in tests.namelist(), 'Missing Forge refmap')
            launch = ['@forge.args']
        text = run([java, '-Xmx2g', '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8',
                    '-Dstderr.encoding=UTF-8', *launch], work, env, log)
    if platform == 'fabric':
        require(text.count('CART_VAULT_SMOKE_PASS') == 1 and 'CART_VAULT_SMOKE_FAILED' not in text
                and text.count('CART_VAULT_SMOKE_OK ') >= 85 and 'Exception stopping the server' not in text,
                f'Missing or failed Fabric assertions: {log}')
    else:
        passes = re.findall(r'All (\d+) required tests passed', text)
        require(len(passes) == 1 and int(passes[0]) >= 25, f'Missing or failed GameTests: {log}')
    print(f'PASS {platform}: {jar.name}', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('platform', choices=['all', *PLATFORMS])
    parser.add_argument('--offline', action='store_true', help='use cached Gradle dependencies')
    for name in ('forge-server', 'forge-create', 'fabric-server', 'fabric-create', 'neo-create'):
        parser.add_argument('--' + name, type=Path)
    options = parser.parse_args()
    selected = PLATFORMS if options.platform == 'all' else [options.platform]
    for name in ('forge', 'fabric'):
        if name in selected and not (getattr(options, name + '_server') and getattr(options, name + '_create')):
            parser.error(f'{name} requires --{name}-server and --{name}-create')
    LOGS.mkdir(parents=True, exist_ok=True)
    for name in selected:
        # Keep the build directory's inherited permissions for the Java child
        # processes (Python 3.13's private Windows temp ACL can exclude them).
        work = LOGS / f'{name}-{uuid.uuid4().hex}'
        work.mkdir()
        try:
            verify(name, work, options)
        finally:
            require(work.resolve().parent == LOGS.resolve() and not work.is_symlink(), 'Unexpected test location')
            shutil.rmtree(work)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, OSError, subprocess.TimeoutExpired) as error:
        sys.exit(str(error))
