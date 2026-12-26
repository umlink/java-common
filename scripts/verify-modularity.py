"""Build isolated distributions from a temporary copy. No deployment YAML or existing targets."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile
from xml.etree import ElementTree as ET
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
NS = {'': 'http://maven.apache.org/POM/4.0.0'}
CLIENTS = {
    'mysql': ('mysql-connector-j-', 'flyway-core-', 'flyway-mysql-'),
    'redis': ('lettuce-core-', 'spring-data-redis-'),
    'elasticsearch': ('elasticsearch-java-', 'spring-data-elasticsearch-'),
    'storage': ('platform-storage-', 's3-'),
}


def demo_profiles(base):
    # A partially removed example must fail verification instead of losing its tests.
    poms = [ET.parse(base / path) for path in ('pom.xml', 'applications/platform-admin/pom.xml')]
    profiles = []
    for name in ('product-demo', 'transaction-demo'):
        installed = (base / 'examples' / ('platform-' + name) / 'pom.xml').is_file()
        profile = f"profiles/profile[id='{name}']"
        if any((pom.find(profile, NS) is not None) != installed for pom in poms):
            raise RuntimeError(f'{name}: check the example POM and its backend and Admin profiles')
        if installed:
            profiles.append(name)
    return ','.join(profiles)


def build(base, app, *args):
    subprocess.run(['sh', './mvnw', '-B', '-ntp', '-pl', 'applications/platform-' + app,
                    '-am', *args], cwd=base, check=True)


def copy_sources(base, name):
    shutil.copytree(ROOT / 'backend' / name, base / name,
                    ignore=shutil.ignore_patterns('target', 'target-*', '.env*', 'application-local.yml'))


def check_jar(directory, selected):
    jar, = directory.glob('*.jar')
    with ZipFile(jar) as archive:
        libs = tuple(Path(n).name for n in archive.namelist() if n.startswith('BOOT-INF/lib/'))
    for name, prefixes in CLIENTS.items():
        for prefix in prefixes:
            if any(lib.startswith(prefix) for lib in libs) != (name in selected):
                raise RuntimeError(f'{jar.name}: unexpected dependency selection for {prefix}')
    for lib in libs:
        if lib.startswith(('platform-product-demo-', 'platform-transaction-demo-')):
            raise RuntimeError(f'{jar.name}: unexpected business dependency {lib}')
        if lib.startswith('platform-agent-'):
            # Only a direct H5 dependency may retain Agent. Its @Import is checked by the architecture tests.
            app = directory.parent
            dependency = ".//dependencies/dependency[artifactId='platform-agent']"
            if app.name != 'platform-h5' or ET.parse(app / 'pom.xml').find(dependency, NS) is None:
                raise RuntimeError(f'{jar.name}: unexpected business dependency {lib}')


def remove_registration(pom, parent, entry):
    tree = ET.parse(pom)
    container = tree.find(parent, NS)
    element, = container.findall(entry, NS)
    container.remove(element)
    ET.register_namespace('', NS[''])
    tree.write(pom, encoding='utf-8')


def verify(base, demos):
    # Verify H5 against its own dependencies before removing Agent from the isolated Admin build.
    for selected in [[name] for name in CLIENTS] + [['mysql', 'redis']]:
        build(base, 'h5', '-P' + ','.join('h5-' + name for name in selected), 'verify')
        check_jar(base / 'applications/platform-h5' / ('target-' + '-'.join(selected)), selected)

    admin = base / 'applications/platform-admin'
    if (base / 'modules/platform-agent').is_dir():
        shutil.rmtree(base / 'modules/platform-agent')
        for scope in ('main', 'test'):
            shutil.rmtree(admin / 'src' / scope / 'java/com/example/platform/admin/agent')
        (admin / 'src/main/resources/application-agent.yml').unlink()
        config = admin / 'src/main/resources/application.yml'
        config.write_text(config.read_text().replace('      agent: admin-business\n', ''))
        remove_registration(base / 'pom.xml', 'modules', "module[.='modules/platform-agent']")
        remove_registration(admin / 'pom.xml', 'dependencies', "dependency[artifactId='platform-agent']")
    # Always exercise the standalone build with no examples directory.
    build(base, 'admin', '-Dadmin.mysql-only', 'verify')
    check_jar(admin / 'target-mysql', ['mysql'])
    if demos:
        copy_sources(base, 'examples')
        build(base, 'admin', '-Dadmin.mysql-only', '-P' + demos, 'test')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--demo-profiles', action='store_true', help='print installed Maven demo profiles and exit')
    args = parser.parse_args()
    demos = demo_profiles(ROOT / 'backend')
    if args.demo_profiles:
        print(demos)
        raise SystemExit

    temp = ROOT / 'docs/temp'
    temp.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=temp) as work:
        base = Path(work)
        for name in ('applications', 'modules', 'shared', '.mvn'):
            if name == 'modules' and not (ROOT / 'backend' / name).exists():
                continue
            copy_sources(base, name)
        for name in ('pom.xml', 'mvnw'):
            shutil.copy(ROOT / 'backend' / name, base)
        verify(base, demos)
