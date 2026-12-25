import { readFile, readdir } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const [external, sources, javaTiles, referenceTiles] = process.argv.slice(2);
const require = createRequire(path.join(external, 'package.json'));
const { PNG } = require('pngjs');
const { MapTileRenderer } = await import(pathToFileURL(path.join(external, 'service/map-tile-renderer.js')));
const { SatelliteTileRenderer } = await import(pathToFileURL(path.join(external, 'service/satellite-tile-renderer.js')));
const terrain = new MapTileRenderer(referenceTiles);
const satellite = new SatelliteTileRenderer(referenceTiles);

for (const stage of ['initial', 'update']) {
  const dir = path.join(sources, stage);
  const files = await readdir(dir);
  const terrainChunks = [];
  const satelliteChunks = [];
  for (const file of files) {
    if (file.endsWith('.heights')) {
      const prefix = file.slice(0, -'.heights'.length);
      const [chunkX, chunkZ] = prefix.split('_').map(Number);
      terrainChunks.push({
        chunkX, chunkZ,
        heights: await readFile(path.join(dir, file)),
        textures: await readFile(path.join(dir, `${prefix}.textures`)),
      });
    } else if (file.endsWith('.png')) {
      const [x, z, res] = file.slice(0, -'.png'.length).split('_').map(Number);
      satelliteChunks.push({ change: { x, z, res }, png: await readFile(path.join(dir, file)) });
    }
  }
  await terrain.render('world', 'Fixture', terrainChunks, { preserveMissingChunks: true, writeMetadata: false });
  await satellite.render('world', satelliteChunks);
}

const referenceWorld = path.join(referenceTiles, 'world');
async function pngPaths(root) {
  return (await readdir(root, { recursive: true, withFileTypes: true }))
    .filter((entry) => entry.isFile() && entry.name.endsWith('.png'))
    .map((entry) => path.relative(root, path.join(entry.parentPath, entry.name)))
    .sort();
}
const expectedPaths = await pngPaths(referenceWorld);
const actualPaths = await pngPaths(javaTiles);
if (expectedPaths.join('\n') !== actualPaths.join('\n')) {
  throw new Error('Java and external renderer produced different paths');
}
for (const file of expectedPaths) {
  const expected = PNG.sync.read(await readFile(path.join(referenceWorld, file)));
  const actual = PNG.sync.read(await readFile(path.join(javaTiles, file)));
  if (actual.width !== expected.width || actual.height !== expected.height || !actual.data.equals(expected.data)) {
    throw new Error(`RGBA mismatch in ${file}`);
  }
}
console.log(`Verified ${expectedPaths.length} PNG paths and images against the external renderer`);
