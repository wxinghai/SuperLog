/** Copy only the MIT MuscleMap geometry; no openGym code or exercise media is imported. */
import { readFile, writeFile, mkdir } from 'node:fs/promises';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const sourceRoot = resolve(process.argv[2] || resolve(root, '../openGym'));
const source = await readFile(resolve(sourceRoot, 'frontend/src/lib/body-paths.js'), 'utf8');
const match = source.match(/export default\s+(\{[\s\S]*\})\s*;?\s*$/);
if (!match) throw new Error('Expected literal JSON export; never execute upstream JavaScript.');
const geometry = JSON.parse(match[1]);
for (const body of ['male', 'female']) for (const side of ['front', 'back']) {
  const view = geometry[body]?.[side];
  if (!view || view.vb.split(/\s+/).length !== 4 || !Object.values(view.p).every(paths => Array.isArray(paths) && paths.every(p => typeof p === 'string'))) throw new Error('Invalid geometry');
}
const notice = await readFile(resolve(sourceRoot, 'NOTICE.md'), 'utf8');
const section = notice.split('## Body diagram geometry')[1]?.split('## Exercise media')[0];
const license = section?.match(/```\s*\n([\s\S]*?)\n```/)?.[1];
if (!license?.includes('Copyright (c) 2026 Melih Colpan')) throw new Error('Missing expected upstream MIT notice; review before importing.');
const output = resolve(root, 'app/src/main/assets');
await mkdir(output, {recursive: true});
await writeFile(resolve(output, 'muscle-map.json'), JSON.stringify(geometry) + '\n');
const attribution = `MuscleMap body geometry\nOriginal project: https://github.com/melihcolpan/MuscleMap\nObtained from: openGym/frontend/src/lib/body-paths.js\nSource SHA-256: ${createHash('sha256').update(source).digest('hex')}\n\n${license}\n`;
await writeFile(resolve(output, 'muscle-map-LICENSE.txt'), attribution);
await writeFile(resolve(root, 'THIRD_PARTY_NOTICES.md'), '# Third-party notices\n\n' + attribution);
console.log('Imported 4 static body views, with original MIT attribution. No exercise photos or videos copied.');
for (const side of ['front','back']) console.log(side, Object.keys(geometry.male[side].p).join(', '));
