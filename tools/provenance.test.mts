import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test, type TestContext } from "node:test";
import { main } from "../scripts/provenance.mjs";

const OLD = "v1.0.0";
const NEXT = "v1.1.0";
const CASES = "vendor/core/app-host.cases.json";
const HOST = "vendor/core/ouro-app-host.mts";
const SOURCE = "vendor/core/composed/cases/inputs.json";
const hash = (bytes: string | Buffer) => createHash("sha256").update(bytes).digest("hex");
const template = JSON.parse(readFileSync(new URL("../core-provenance.json", import.meta.url), "utf8"));

function fixture(t: TestContext) {
  const root = mkdtempSync(join(tmpdir(), "provenance-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const put = (path: string, text: string) => {
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), text);
  };
  const releases: Record<string, Record<string, string>> = {};
  for (const tag of [OLD, NEXT]) {
    releases[tag] = {};
    for (const entry of Object.values(template.files) as { from: string }[]) {
      releases[tag][entry.from] = `${tag}: ${entry.from}\n`;
    }
  }
  const record = JSON.parse(JSON.stringify(template));
  record.coreTag = OLD;
  record.coreCommit = "a".repeat(40);
  for (const [here, entry] of Object.entries(record.files) as [string, { from: string; sha256: string; coreTag?: string }][]) {
    entry.sha256 = hash(releases[OLD][entry.from]);
    // As recorded, each case file has its own tag and nothing else does. A test that needs other pins sets them.
    if (here.endsWith(".cases.json")) entry.coreTag = OLD;
    else delete entry.coreTag;
    put(here, releases[OLD][entry.from]);
  }
  const save = () => put("core-provenance.json", JSON.stringify(record));
  save();
  const logs: string[] = [];
  const errors: string[] = [];
  const fetched: string[] = [];
  const manifests: string[] = [];
  const deps = {
    root,
    loadCore: async (tag: string) => {
      fetched.push(tag);
      assert.ok(releases[tag], `unknown tag ${tag}`);
      return {
        commit: (tag === OLD ? "a" : "b").repeat(40),
        list: (folder: string) => Object.keys(releases[tag]).filter((path) => path.startsWith(folder) && !path.slice(folder.length).includes("/")).map((path) => path.slice(folder.length)),
        bytes: (path: string) => {
          assert.ok(Object.hasOwn(releases[tag], path), `${tag} has no ${path}`);
          return Buffer.from(releases[tag][path]);
        },
      };
    },
    request: async (url: string) => {
      const tag = url.split("/download/")[1].split("/")[0];
      if (url.endsWith("dist-manifest.json")) {
        manifests.push(tag);
        const files = Object.fromEntries(Object.entries(releases[tag]).filter(([from]) => from.startsWith("dist/")).map(([from, bytes]) => [from, hash(bytes)]));
        return Response.json({ files });
      }
      return new Response(tag);
    },
    extract: (zip: string, dir: string) => {
      const tag = readFileSync(zip, "utf8");
      for (const [from, bytes] of Object.entries(releases[tag])) if (from.startsWith("dist/")) {
        const path = join(dir, from.slice("dist/".length));
        mkdirSync(dirname(path), { recursive: true });
        writeFileSync(path, bytes);
      }
    },
    log: (text: string) => logs.push(text),
    error: (text: string) => errors.push(text),
  };
  const read = () => JSON.parse(readFileSync(join(root, "core-provenance.json"), "utf8"));
  const run = (...args: string[]) => main(args, deps);
  const pin = (here: string, tag: string) => {
    const entry = record.files[here];
    entry.coreTag = tag;
    entry.sha256 = hash(releases[tag][entry.from]);
    put(here, releases[tag][entry.from]);
    save();
  };
  return { root, record, releases, save, put, read, run, pin, logs, errors, fetched, manifests };
}

test("check accepts a single-tag record without per-file tags and still verifies its commit", async (t) => {
  const f = fixture(t);
  delete f.record.files[CASES].coreTag;
  f.save();
  assert.equal(await f.run("check"), 0);
  f.record.coreCommit = "c".repeat(40);
  f.save();
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /not the recorded/);
});

test("check uses each dist manifest and source tree once, including individually pinned folder entries", async (t) => {
  const f = fixture(t);
  f.pin(CASES, NEXT);
  f.pin(HOST, NEXT);
  f.pin(SOURCE, NEXT);
  // An individually pinned file need not exist in the default release's source folder.
  delete f.releases[OLD][f.record.files[SOURCE].from];
  assert.equal(await f.run("check"), 0);
  assert.deepEqual(f.fetched, [OLD, NEXT]);
  assert.deepEqual(f.manifests, [OLD, NEXT]);
  assert.match(f.logs.join("\n"), /3 at v1\.1\.0/);
});

test("check rejects an edited pinned file, even when its recorded hash is edited too", async (t) => {
  const f = fixture(t);
  f.pin(CASES, NEXT);
  f.put(CASES, "edited");
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /app-host\.cases\.json: differs from v1\.1\.0/);
  f.record.files[CASES].sha256 = hash("edited");
  f.save();
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /app-host\.cases\.json: recorded hash isn't v1\.1\.0/);
});

test("a dist entry must exist in its own manifest, not just the default manifest", async (t) => {
  const f = fixture(t);
  f.record.files[CASES].coreTag = NEXT;
  f.save();
  delete f.releases[NEXT][f.record.files[CASES].from];
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /app-host\.cases\.json: recorded hash isn't v1\.1\.0/);
});

test("check rejects pinned source bytes or a source path missing at its own tag", async (t) => {
  const f = fixture(t);
  f.pin(SOURCE, NEXT);
  f.put(SOURCE, "edited");
  f.record.files[SOURCE].sha256 = hash("edited");
  f.save();
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /inputs\.json: recorded hash isn't v1\.1\.0/);
  delete f.releases[NEXT][f.record.files[SOURCE].from];
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /inputs\.json: v1\.1\.0 has no/);
});

test("per-file pins do not permit missing or extra unpinned folder entries", async (t) => {
  const f = fixture(t);
  f.pin(SOURCE, NEXT);
  delete f.record.files["vendor/core/composed/cases/bindings.json"];
  f.save();
  assert.equal(await f.run("check"), 1);
  assert.match(f.errors.join("\n"), /bindings\.json: not from v1\.0\.0/);
  assert.match(f.errors.join("\n"), /unpinned files, .* recorded/);
});

test("update keeps the case files with their own tag at that release, then a plain update moves them", async (t) => {
  const f = fixture(t);
  const waits = Object.keys(f.record.files).filter((here) => here.endsWith(".cases.json"));
  assert.deepEqual(waits.map((here) => here.split("/").pop()).sort(), ["accessible-names", "action-reports", "app-host", "centered.screens", "confirm-dialog.screens", "fill.screens", "ideas", "page.screens", "picture.screens", "reaction-ring.screens", "replay", "same-tree", "screens", "tab-view.screens", "text-field.screens", "turn"].map((n) => `${n}.cases.json`));
  const before = f.read().files;
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
  for (const here of waits) {
    assert.deepEqual(f.read().files[here], { ...before[here], coreTag: OLD });
    assert.equal(readFileSync(join(f.root, here), "utf8"), f.releases[OLD][before[here].from]);
  }
  assert.equal(f.read().coreTag, NEXT);
  assert.equal(readFileSync(join(f.root, HOST), "utf8"), f.releases[NEXT][f.record.files[HOST].from]);
  assert.match(f.logs.join("\n"), /Kept vendor\/core\/app-host\.cases\.json at v1\.0\.0/);
  assert.equal(await f.run("check"), 0);
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
  assert.equal(f.read().files[CASES].coreTag, OLD);
  assert.equal(await f.run("update", NEXT), 0);
  assert.equal(f.read().files[CASES].coreTag, NEXT);
  assert.equal(readFileSync(join(f.root, CASES), "utf8"), f.releases[NEXT][f.record.files[CASES].from]);
  assert.equal(await f.run("check"), 0);
});

test("update keeps any other file with its own tag too, in a folder as well, and moves the files beside it", async (t) => {
  const SPEC = "vendor/core/components/item.spec.json";
  const BESIDE = "vendor/core/components/button.spec.json";
  const f = fixture(t);
  f.pin(SPEC, OLD);
  f.pin(SOURCE, OLD);
  delete f.releases[NEXT][f.record.files[SOURCE].from];
  const before = f.read().files;
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
  for (const here of [SPEC, SOURCE]) {
    assert.deepEqual(f.read().files[here], before[here]);
    assert.equal(readFileSync(join(f.root, here), "utf8"), f.releases[OLD][before[here].from]);
    assert.ok(f.logs.join("\n").includes(`Kept ${here} at ${OLD}`));
  }
  assert.equal(readFileSync(join(f.root, BESIDE), "utf8"), f.releases[NEXT][before[BESIDE].from]);
  assert.equal(await f.run("check"), 0);

  const record = f.read();
  for (const here of [SPEC, SOURCE]) {
    f.put("core-provenance.json", JSON.stringify({ ...record, files: { ...record.files, [here]: { ...record.files[here], sha256: hash("wrong") } } }));
    f.errors.length = 0;
    assert.equal(await f.run("check"), 1);
    assert.ok(f.errors.join("\n").includes(`Fix: put back ${record.files[here].from} and its hash from ouro-ui-core ${OLD}`));
    assert.doesNotMatch(f.errors.join("\n"), /provenance\.mjs update/);
    f.put("core-provenance.json", JSON.stringify(record));
    f.put(here, "edited");
    assert.equal(await f.run("update", NEXT, "--keep-cases"), 1);
    assert.deepEqual(f.read(), record);
    f.put(here, f.releases[OLD][record.files[here].from]);
  }

  assert.equal(await f.run("update", NEXT), 0);
  assert.equal(f.read().files[SPEC].coreTag, NEXT);
  assert.equal(readFileSync(join(f.root, SPEC), "utf8"), f.releases[NEXT][before[SPEC].from]);
  assert.equal(f.read().files[SOURCE], undefined);
});

test("each printed fix clears its problem and leaves the held files at their release", async (t) => {
  const SPEC = "vendor/core/components/item.spec.json";
  const RETIRED = "vendor/core/components/retired.spec.json";
  const held = [SPEC, SOURCE, CASES];
  const f = fixture(t);
  held.forEach((here) => f.pin(here, OLD));
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
  const record = f.read();
  const from = "dist/hx/components/retired.spec.json";
  for (const tag of [OLD, NEXT]) f.releases[tag][from] = `${tag}: ${from}\n`;
  const write = (files: object) => {
    f.put("core-provenance.json", JSON.stringify({ ...record, files }));
    f.errors.length = 0;
  };

  // No longer vendored by the script: the printed update drops it, even when its hash is wrong or its file is gone.
  for (const bytes of [f.releases[OLD][from], "edited", undefined]) {
    if (bytes) f.put(RETIRED, bytes);
    else rmSync(join(f.root, RETIRED));
    write({ ...record.files, [RETIRED]: { from, sha256: hash(f.releases[OLD][from]), coreTag: OLD } });
    assert.equal(await f.run("check"), 1);
    assert.match(f.errors.join("\n"), new RegExp(`Fix: node scripts/provenance.mjs update ${NEXT} --keep-cases`));
    assert.doesNotMatch(f.errors.join("\n"), /undefined|put back/);
    assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
    assert.deepEqual(f.read(), record);
    assert.equal(await f.run("check"), 0);
  }

  // Recorded from the wrong place, or edited: the only fix is to put back that release's file.
  for (const here of held) {
    write({ ...record.files, [here]: { ...record.files[here], from: "standard/elsewhere.json" } });
    assert.equal(await f.run("check"), 1);
    assert.ok(f.errors.every((line) => line.includes(`Fix: put back ${record.files[here].from} and its hash from ouro-ui-core ${OLD}`)), f.errors.join("\n"));
    write(record.files);
    f.put(here, "edited");
    assert.equal(await f.run("check"), 1);
    assert.ok(f.errors.every((line) => line.includes(`Fix: put back ${record.files[here].from} and its hash from ouro-ui-core ${OLD}`)), f.errors.join("\n"));
    f.put(here, f.releases[OLD][record.files[here].from]);
  }

  // A case file with no record: a plain update is offered only with word that it moves the held files too.
  const { [CASES]: _, ...rest } = record.files;
  for (const args of [["check"], ["update", NEXT, "--keep-cases"]]) {
    write(rest);
    assert.equal(await f.run(...args), 1);
    assert.match(f.errors.join("\n"), /record the release it came from, or move every file, those with a tag of their own included, with node/);
    assert.deepEqual(f.read().files, rest);
  }
});

test("update preserves explicit dist and source tag fields and refreshes directory membership", async (t) => {
  const f = fixture(t);
  f.pin(CASES, OLD);
  f.pin(SOURCE, OLD);
  f.pin("vendor/core/screens.cases.json", OLD);
  const from = f.record.files[SOURCE].from;
  delete f.releases[NEXT][from];
  f.releases[NEXT]["standard/hx/a2ui/conformance/cases/new.json"] = "new case";
  assert.equal(await f.run("update", NEXT), 0);
  assert.equal(f.read().files[CASES].coreTag, NEXT);
  assert.equal(f.read().files["vendor/core/screens.cases.json"].coreTag, NEXT);
  assert.equal(f.read().files[SOURCE], undefined);
  assert.ok(f.read().files["vendor/core/composed/cases/new.json"]);
  assert.equal(await f.run("check"), 0);
});

test("keeping unrecorded or edited cases fails before changing the checkout", async (t) => {
  const f = fixture(t);
  f.put(CASES, "edited");
  const before = readFileSync(join(f.root, "core-provenance.json"), "utf8");
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 1);
  assert.equal(readFileSync(join(f.root, "core-provenance.json"), "utf8"), before);
  assert.equal(readFileSync(join(f.root, HOST), "utf8"), f.releases[OLD][f.record.files[HOST].from]);
  f.errors.length = 0;
  delete f.record.files[CASES];
  f.save();
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 1);
  assert.match(f.errors.join("\n"), /app-host\.cases\.json: not recorded, so its release isn't known/);
});

test("while a case file is held, every fix check prints keeps it there, and running it repairs the rest", async (t) => {
  const f = fixture(t);
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
  const record = f.read();
  record.files[HOST].sha256 = hash("wrong");
  f.put(HOST, "wrong");
  rmSync(join(f.root, SOURCE));
  delete record.files["vendor/core/ouro-turn.mts"];
  f.put("core-provenance.json", JSON.stringify(record));
  assert.equal(await f.run("check"), 1);
  const updates = f.errors.join("\n").match(/provenance\.mjs update .*/g)!;
  assert.ok(updates.length >= 3);
  for (const line of updates) assert.match(line, /^provenance\.mjs update v1\.1\.0 --keep-cases$/);
  assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
  assert.equal(await f.run("check"), 0);
  assert.equal(f.read().files[CASES].coreTag, OLD);
});

test("a held case file that is itself wrong is never kept, and its fix doesn't move the others", async (t) => {
  for (const break_ of [
    (f: ReturnType<typeof fixture>, record: any) => f.put(CASES, "edited"),
    (f: ReturnType<typeof fixture>, record: any) => { f.put(CASES, "edited"); record.files[CASES].sha256 = hash("edited"); },
    (f: ReturnType<typeof fixture>, record: any) => { record.files[CASES].from = "dist/hx/turn.cases.json"; },
    (f: ReturnType<typeof fixture>) => rmSync(join(f.root, CASES)),
  ]) {
    const f = fixture(t);
    assert.equal(await f.run("update", NEXT, "--keep-cases"), 0);
    const record = f.read();
    break_(f, record);
    f.put("core-provenance.json", JSON.stringify(record));
    for (const args of [["check"], ["update", NEXT, "--keep-cases"]]) {
      f.errors.length = 0;
      assert.equal(await f.run(...args), 1);
      assert.match(f.errors.join("\n"), /app-host\.cases\.json/);
      assert.doesNotMatch(f.errors.join("\n"), /provenance\.mjs update/);
    }
    assert.deepEqual(f.read(), record);
  }
});

test("invalid arguments fail with the existing command and its supported option", async (t) => {
  const f = fixture(t);
  for (const args of [[], ["check", NEXT], ["update"], ["update", "--keep-cases"], ["update", NEXT, "--unknown"], ["update", NEXT, "--keep-cases", "--unknown"]]) {
    assert.equal(await f.run(...args), 2);
  }
  assert.equal(f.fetched.length, 0);
  assert.ok(f.errors.every((line) => line.includes("usage: node scripts/provenance.mjs check | update vX.Y.Z [--keep-cases]")));
});
