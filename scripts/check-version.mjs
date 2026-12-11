#!/usr/bin/env node
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const props = readFileSync(resolve(root, "gradle.properties"), "utf8");
const modVersion = props.match(/^\s*mod\.version\s*=\s*([^\r\n#]+)/m)?.[1]?.trim();

if (!modVersion) {
  console.error("ERROR: Could not read mod.version from gradle.properties");
  process.exit(1);
}

const tagArg = process.argv[2];
if (tagArg !== undefined) {
  const expectedTag = `v${modVersion}`;
  if (tagArg !== expectedTag) {
    console.error(
      `ERROR: Tag ${tagArg} does not match expected ${expectedTag} (from gradle.properties mod.version)`,
    );
    process.exit(1);
  }
}

console.log(`OK: mc-replay-bridge mod.version ${modVersion}${tagArg ? ` matches tag ${tagArg}` : ""}`);
