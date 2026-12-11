import { readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const propsPath = join(root, 'gradle.properties');
const versionsDir = join(root, 'versions');

const EXPECTED_JARS = 12;
const FORBIDDEN_PREFIXES = ['com/moulberry/', 'com/replaymod/', 'META-INF/jars/'];
const ALLOWED_CLASS_PREFIX = 'dev/mcreplay/bridge/';

function readModVersion() {
  const props = readFileSync(propsPath, 'utf8');
  const match = props.match(/^\s*mod\.version\s*=\s*([^\s#]+)/m);
  if (!match) {
    throw new Error('Could not find mod.version in gradle.properties');
  }
  return match[1].trim();
}

function readZipEntries(filePath) {
  const buf = readFileSync(filePath);
  const minEocd = Math.max(0, buf.length - 22 - 65535);
  let eocd = -1;
  for (let i = buf.length - 22; i >= minEocd; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) {
      const commentLen = buf.readUInt16LE(i + 20);
      if (i + 22 + commentLen === buf.length) {
        eocd = i;
        break;
      }
    }
  }
  if (eocd === -1) {
    throw new Error(`Invalid zip (EOCD not found): ${filePath}`);
  }

  const totalEntries = buf.readUInt16LE(eocd + 10);
  const cdOffset = buf.readUInt32LE(eocd + 16);
  if (totalEntries === 0xffff || cdOffset === 0xffffffff) {
    throw new Error(`ZIP64 not supported for jar inspection: ${filePath}`);
  }

  const entries = [];
  let pos = cdOffset;
  for (let i = 0; i < totalEntries; i++) {
    if (pos + 46 > buf.length || buf.readUInt32LE(pos) !== 0x02014b50) {
      throw new Error(`Corrupt zip central directory at entry ${i} in ${filePath}`);
    }
    const nameLen = buf.readUInt16LE(pos + 28);
    const extraLen = buf.readUInt16LE(pos + 30);
    const commentLen = buf.readUInt16LE(pos + 32);
    const name = buf.subarray(pos + 46, pos + 46 + nameLen).toString('utf8');
    entries.push(name);
    pos += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}

function listBuiltJars() {
  const all = [];
  const versionDirs = readdirSync(versionsDir).sort((a, b) => a.localeCompare(b, undefined, { numeric: true }));
  for (const ver of versionDirs) {
    const libsDir = join(versionsDir, ver, 'build', 'libs');
    let files;
    try {
      if (!statSync(libsDir).isDirectory()) continue;
      files = readdirSync(libsDir).sort();
    } catch {
      continue;
    }
    for (const file of files) {
      if (!file.endsWith('.jar')) continue;
      if (file.endsWith('-sources.jar') || file.endsWith('-dev.jar')) continue;
      all.push({ ver, file, fullPath: join(libsDir, file) });
    }
  }
  return all;
}

function main() {
  const modVersion = readModVersion();
  const discovered = listBuiltJars();
  const expectedPrefix = `mc-replay-client-bridge-${modVersion}+`;

  const current = [];
  const other = [];
  for (const jar of discovered) {
    if (jar.file.startsWith(expectedPrefix)) {
      current.push(jar);
    } else {
      other.push(jar);
    }
  }

  if (process.env.CI && other.length > 0) {
    console.error(`ERROR: Unexpected non-${modVersion} jar(s) in versions/*/build/libs/:`);
    for (const jar of other) {
      console.error(`  - ${relative(root, jar.fullPath).replaceAll('\\', '/')}`);
    }
    process.exit(1);
  }

  if (other.length > 0) {
    console.log(`Note: ignoring ${other.length} jar(s) not matching mod.version=${modVersion} (stale local build output)`);
  }

  if (current.length !== EXPECTED_JARS) {
    console.error(`ERROR: Expected exactly ${EXPECTED_JARS} built jars for version ${modVersion}, found ${current.length}`);
    for (const jar of current) {
      console.error(`  - ${relative(root, jar.fullPath).replaceAll('\\', '/')}`);
    }
    process.exit(1);
  }

  let failed = false;
  for (const jar of current) {
    const rel = relative(root, jar.fullPath).replaceAll('\\', '/');
    const entries = readZipEntries(jar.fullPath);
    const forbidden = entries.filter((name) =>
      FORBIDDEN_PREFIXES.some((prefix) => name.startsWith(prefix)) || name === 'META-INF/jars',
    );
    const classes = entries.filter((name) => name.endsWith('.class'));
    const badClasses = classes.filter((name) => !name.startsWith(ALLOWED_CLASS_PREFIX));

    if (forbidden.length > 0 || badClasses.length > 0) {
      failed = true;
      console.error(`FAIL ${rel} (${classes.length} classes, ${entries.length} entries)`);
      if (forbidden.length > 0) {
        console.error(`  forbidden entries (${forbidden.length}): ${forbidden.slice(0, 5).join(', ')}`);
      }
      if (badClasses.length > 0) {
        console.error(`  classes outside ${ALLOWED_CLASS_PREFIX} (${badClasses.length}): ${badClasses.slice(0, 5).join(', ')}`);
      }
    } else {
      console.log(`OK   ${rel} (${classes.length} classes, ${entries.length} entries)`);
    }
  }

  if (failed) {
    process.exit(1);
  }
  console.log(`Verified ${current.length}/${EXPECTED_JARS} jars for v${modVersion}: no third-party or nested jars bundled.`);
}

main();
