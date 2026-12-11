#!/usr/bin/env node
import { createHash } from 'node:crypto';
import { copyFileSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const propsPath = join(root, 'gradle.properties');
const bridgeJavaPath = join(root, 'src', 'main', 'java', 'dev', 'mcreplay', 'bridge', 'Bridge.java');
const versionsDir = join(root, 'versions');
const releaseDir = join(root, 'build', 'release');
const EXPECTED_JARS = 12;

function readProp(filePath, key) {
  const text = readFileSync(filePath, 'utf8');
  const escaped = key.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const match = text.match(new RegExp(`^\\s*${escaped}\\s*=\\s*([^\\r\\n#]+)`, 'm'));
  return match?.[1]?.trim() ?? null;
}

function readApiVersion() {
  const src = readFileSync(bridgeJavaPath, 'utf8');
  const match = src.match(/\bAPI_VERSION\s*=\s*(\d+)\s*;/);
  if (!match) {
    throw new Error(`Could not find API_VERSION constant in ${bridgeJavaPath}`);
  }
  const value = Number.parseInt(match[1], 10);
  if (!Number.isInteger(value) || value < 1) {
    throw new Error(`Invalid API_VERSION value "${match[1]}" in ${bridgeJavaPath}`);
  }
  return value;
}

function main() {
  const modVersion = readProp(propsPath, 'mod.version');
  if (!modVersion) {
    throw new Error('Could not find mod.version in gradle.properties');
  }

  const apiVersion = readApiVersion();

  const versionNames = readdirSync(versionsDir)
    .filter((name) => statSync(join(versionsDir, name)).isDirectory())
    .sort((a, b) => a.localeCompare(b, undefined, { numeric: true }));

  const files = [];
  const toCopy = [];

  for (const minecraft of versionNames) {
    const versionProps = join(versionsDir, minecraft, 'gradle.properties');
    const backend = readProp(versionProps, 'deps.replay');
    if (!backend) {
      throw new Error(`Could not find deps.replay in versions/${minecraft}/gradle.properties`);
    }

    const filename = `mc-replay-client-bridge-${modVersion}+${minecraft}.jar`;
    const jarPath = join(versionsDir, minecraft, 'build', 'libs', filename);
    let buf;
    try {
      buf = readFileSync(jarPath);
    } catch {
      throw new Error(`Missing built jar: versions/${minecraft}/build/libs/${filename}`);
    }

    const sha256 = createHash('sha256').update(buf).digest('hex');
    files.push({
      minecraft,
      backend,
      filename,
      size: buf.length,
      sha256,
    });
    toCopy.push({ src: jarPath, filename });
  }

  if (files.length !== EXPECTED_JARS) {
    throw new Error(`Expected exactly ${EXPECTED_JARS} jars, found ${files.length}`);
  }

  rmSync(releaseDir, { recursive: true, force: true });
  mkdirSync(releaseDir, { recursive: true });

  for (const { src, filename } of toCopy) {
    copyFileSync(src, join(releaseDir, filename));
  }

  const manifest = {
    version: modVersion,
    api_version: apiVersion,
    source: `https://github.com/HexoLauncher/mc-replay-bridge/releases/tag/v${modVersion}`,
    files,
  };

  const manifestPath = join(releaseDir, 'MANIFEST.json');
  writeFileSync(manifestPath, `${JSON.stringify(manifest, null, 2)}\n`, 'utf8');
  console.log(`Wrote ${manifestPath} and copied ${files.length} jars (version=${modVersion}, api_version=${apiVersion})`);
}

main();
