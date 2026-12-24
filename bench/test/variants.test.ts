import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { BENCH_DIR } from "../src/config.ts";
import { installVariant, parseVariant, variantDir, VARIANTS } from "../src/variants.ts";

const all = Object.values(VARIANTS);

test("cada artefacto fija su hash", () => {
  for (const { jar, plugins } of all) {
    for (const artifact of [jar, ...plugins.map((p) => p.artifact)]) {
      if ("sha1" in artifact) assert.match(artifact.sha1, /^[0-9a-f]{40}$/, artifact.file);
      else assert.match(artifact.sha256, /^[0-9a-f]{64}$/, artifact.file);
      assert.ok(artifact.url.startsWith("https://"), artifact.url);
    }
  }
});

test("solo vanilla queda sin bench-probe y solo cartridge-orey lleva plugins", () => {
  assert.deepEqual(all.filter((v) => !v.probe).map((v) => v.id), ["vanilla"]);
  assert.deepEqual(all.filter((v) => v.plugins.length > 0).map((v) => v.id), ["cartridge-orey"]);
  assert.deepEqual(VARIANTS["cartridge-orey"].plugins.map((p) => p.name), ["idofront.jar", "geary.jar", "orey.jar"]);
});

test("cada variante tiene su carpeta y paper conserva la actual", () => {
  const dirs = all.map((v) => variantDir(v, "server"));
  assert.equal(new Set(dirs).size, all.length);
  assert.equal(variantDir(VARIANTS.paper, "server"), "server");
});

test("rechaza nombres desconocidos y versiones no admitidas", () => {
  assert.equal(parseVariant("cartridge", "26.3").id, "cartridge");
  assert.equal(parseVariant("paper", "1.21.11").id, "paper");
  assert.throws(() => parseVariant("toString", "26.3"), /desconocida/);
  assert.throws(() => parseVariant("vanilla", "1.21.11"), /solo admite/);
});

test("instala plugins y configuración sin borrar archivos ajenos", async (t) => {
  const dir = await mkdtemp(join(tmpdir(), "variants-"));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const fake = join(dir, "fake.jar");
  await writeFile(fake, "jar");
  await mkdir(join(dir, "plugins", "Orey"), { recursive: true });
  await writeFile(join(dir, "plugins", "ajeno.jar"), "ajeno");

  await installVariant(VARIANTS["cartridge-orey"], dir, async () => fake);

  assert.equal(await readFile(join(dir, "plugins", "ajeno.jar"), "utf8"), "ajeno");
  assert.equal(await readFile(join(dir, "plugins", "orey.jar"), "utf8"), "jar");
  assert.equal(
    await readFile(join(dir, "plugins", "Orey", "config.yml"), "utf8"),
    await readFile(join(BENCH_DIR, "config", "orey.yml"), "utf8"),
  );
});
