// What comes from ouro-ui-core is vendored from a release, by SHA-256, and never edited (AGENTS.md).
// core-provenance.json names the default core tag, the commit it points at and, for each file here, the path it came from,
// its hash and optionally its own coreTag. A path under dist/ comes from the release's dist zip; any other path is in the
// tag's commit (the composed tree's conformance cases and the app catalog they use, which the dist doesn't carry).
//
//   node scripts/provenance.mjs check            every vendored file matches its recorded hash; every dist hash matches
//                                                the release's dist-manifest.json, every source file the tag's commit,
//                                                and the tag still points at the recorded commit (fetched from GitHub)
//   node scripts/provenance.mjs update vX.Y.Z    take every file from that core release and record it
//     --keep-cases                             leave each file with its own coreTag at that release
//
// update downloads the release's dist zip; check needs only the network and git. Both read core's source
// files from one git fetch per tag.
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync, mkdirSync, copyFileSync, readdirSync, rmSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("..", import.meta.url));
const sha = (bytes) => createHash("sha256").update(bytes).digest("hex");
const CORE = "ourostack/ouro-ui-core";

/** Where each file here comes from in a core release: dist/ paths from its dist zip, others from its source tree. A key
 * ending in / is a folder: every file in it at the tag. */
const MAP = {
  "vendor/core/ouro-actions.mts": "dist/actions/ouro-actions.mts",
  "vendor/core/ouro-actions-android.mts": "dist/actions/ouro-actions-android.mts",
  "vendor/core/ouro-composed.mts": "dist/composed/ouro-composed.mts",
  "vendor/core/ouro-screen.mts": "src/screen.mts",
  "vendor/core/screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/reaction-ring.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/page.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/tab-view.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/centered.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/picture.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/confirm-dialog.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/fill.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/text-field.screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/ouro-mcp-app.mts": "dist/composed/ouro-mcp-app.mts",
  "vendor/core/ouro-a2ui.mts": "dist/a2ui/ouro-a2ui.mts",
  "vendor/core/ouro-a2ui-catalog.mts": "dist/a2ui/ouro-a2ui-catalog.mts",
  "vendor/core/components.claims.json": "dist/hx/components.claims.json",
  "vendor/core/ouro-accessible-name.mts": "dist/hx/ouro-accessible-name.mts",
  "vendor/core/accessible-names.cases.json": "dist/hx/accessible-names.cases.json",
  "vendor/core/action-reports.cases.json": "dist/hx/action-reports.cases.json",
  "vendor/core/ideas.cases.json": "dist/hx/ideas.cases.json",
  "vendor/core/ouro-same-tree.mts": "dist/hx/ouro-same-tree.mts",
  "vendor/core/same-tree.cases.json": "dist/hx/same-tree.cases.json",
  "vendor/core/ouro-replay.mts": "dist/hx/ouro-replay.mts",
  "vendor/core/replay.cases.json": "dist/hx/replay.cases.json",
  "vendor/core/ouro-app-host.mts": "dist/hx/ouro-app-host.mts",
  "vendor/core/app-host.cases.json": "dist/hx/app-host.cases.json",
  "vendor/core/ouro-same-screen.mts": "dist/hx/ouro-same-screen.mts",
  "vendor/core/ouro-turn.mts": "dist/hx/ouro-turn.mts",
  "vendor/core/turn.cases.json": "dist/hx/turn.cases.json",
  "vendor/core/journeys/": "standard/hx/journeys/",
  "vendor/core/components/component.schema.json": "dist/hx/components/component.schema.json",
  "vendor/core/components/button.spec.json": "dist/hx/components/button.spec.json",
  "vendor/core/components/badge.spec.json": "dist/hx/components/badge.spec.json",
  "vendor/core/components/card.spec.json": "dist/hx/components/card.spec.json",
  "vendor/core/components/item.spec.json": "dist/hx/components/item.spec.json",
  "vendor/core/components/checkbox.spec.json": "dist/hx/components/checkbox.spec.json",
  "vendor/core/components/text-field.spec.json": "dist/hx/components/text-field.spec.json",
  "vendor/core/components/select.spec.json": "dist/hx/components/select.spec.json",
  "vendor/core/components/switch.spec.json": "dist/hx/components/switch.spec.json",
  "vendor/core/components/field.spec.json": "dist/hx/components/field.spec.json",
  "vendor/core/components/separator.spec.json": "dist/hx/components/separator.spec.json",
  "vendor/core/components/description-list.spec.json": "dist/hx/components/description-list.spec.json",
  "vendor/core/components/tabs.spec.json": "dist/hx/components/tabs.spec.json",
  "vendor/core/components/tab-bar.spec.json": "dist/hx/components/tab-bar.spec.json",
  "vendor/core/components/tab-view.spec.json": "standard/hx/components/tab-view.spec.json",
  "vendor/core/components/tab.spec.json": "standard/hx/components/tab.spec.json",
  "vendor/core/components/sidebar.spec.json": "dist/hx/components/sidebar.spec.json",
  "vendor/core/components/page.spec.json": "dist/hx/components/page.spec.json",
  "vendor/core/components/centered.spec.json": "dist/hx/components/centered.spec.json",
  "vendor/core/components/page-header.spec.json": "dist/hx/components/page-header.spec.json",
  "vendor/core/components/dialog.spec.json": "dist/hx/components/dialog.spec.json",
  "vendor/core/components/sheet.spec.json": "dist/hx/components/sheet.spec.json",
  "vendor/core/components/confirm-dialog.spec.json": "dist/hx/components/confirm-dialog.spec.json",
  "vendor/core/components/item-group.spec.json": "dist/hx/components/item-group.spec.json",
  "vendor/core/components/swipe-actions.spec.json": "dist/hx/components/swipe-actions.spec.json",
  "vendor/core/components/reorderable.spec.json": "dist/hx/components/reorderable.spec.json",
  "vendor/core/components/conversation-list.spec.json": "dist/hx/components/conversation-list.spec.json",
  "vendor/core/components/message.spec.json": "dist/hx/components/message.spec.json",
  "vendor/core/components/reaction-bar.spec.json": "dist/hx/components/reaction-bar.spec.json",
  "vendor/core/components/reaction-ring.spec.json": "dist/hx/components/reaction-ring.spec.json",
  "vendor/core/components/reaction.spec.json": "dist/hx/components/reaction.spec.json",
  "vendor/core/components/picture.spec.json": "dist/hx/components/picture.spec.json",
  "vendor/core/components/message-list.spec.json": "dist/hx/components/message-list.spec.json",
  "vendor/core/components/composer.spec.json": "dist/hx/components/composer.spec.json",
  "vendor/core/components/table.spec.json": "dist/hx/components/table.spec.json",
  "vendor/core/composed/catalog.json": "dist/hx/a2ui/catalog.json",
  "vendor/core/composed/recipe.catalog.json": "standard/hx/a2ui/conformance/recipe.catalog.json",
  "vendor/core/composed/cases/": "standard/hx/a2ui/conformance/cases/",
  "vendor/core/composed/updates/": "standard/hx/composed/updates/",
  "ouro-hx/src/main/kotlin/bot/ouro/ui/hx/tokens/OuroTokens.kt": "dist/android/OuroTokens.kt",
};

const fromDist = (from) => from.startsWith("dist/");
const wait = (tries) => new Promise((done) => setTimeout(done, 2000 * 2 ** (4 - tries)));

/** Core at a release tag, in one git fetch, so a source file never needs a request of its own: the commit the tag points
 * at, the names in a folder and a file's bytes. */
async function coreAt(t) {
  const dir = mkdtempSync(join(tmpdir(), "ouro-core-git-"));
  process.on("exit", () => rmSync(dir, { recursive: true, force: true }));
  const git = (...args) => execFileSync("git", ["--git-dir", dir, ...args], { maxBuffer: 1 << 28 });
  git("init", "-q", "--bare");
  for (let tries = 4; ; tries--) {
    try { git("fetch", "-q", "--depth=1", "--no-tags", `https://github.com/${CORE}`, `refs/tags/${t}`); break; }
    catch (error) { if (tries === 1) throw error; }
    await wait(tries);
  }
  const commit = git("rev-parse", "FETCH_HEAD^{commit}").toString().trim();
  return {
    commit,
    list: (folder) => git("ls-tree", commit, folder).toString().split("\n").filter((l) => l.split(" ")[1] === "blob").map((l) => l.split("\t")[1].slice(folder.length)),
    bytes: (path) => git("cat-file", "blob", `${commit}:${path}`),
  };
}

/** Fetches, asking again a few seconds later when GitHub is busy or down (429, 5xx or no answer), so its bad minute isn't our red check. */
async function get(url, tries = 4) {
  const response = await fetch(url).catch((error) => { if (tries === 1) throw error; });
  if (tries === 1 || (response && response.status !== 429 && response.status < 500)) return response;
  await wait(tries);
  return get(url, tries - 1);
}

export async function main(args, {
  root = ROOT,
  loadCore = coreAt,
  request = get,
  extract = (zip, dir) => execFileSync("unzip", ["-q", zip, "-d", dir], { stdio: "inherit" }),
  log = console.log,
  error = console.error,
} = {}) {
  const [cmd, tag, ...options] = args;
  const keepCases = options.length === 1 && options[0] === "--keep-cases";
  if (!(cmd === "check" && args.length === 1) &&
      !(cmd === "update" && /^v\d+\.\d+\.\d+$/.test(tag ?? "") && (options.length === 0 || keepCases))) {
    error("usage: node scripts/provenance.mjs check | update vX.Y.Z [--keep-cases]");
    return 2;
  }
  const file = join(root, "core-provenance.json");
  const recorded = JSON.parse(readFileSync(file, "utf8"));
  const cores = new Map();
  const at = async (tag) => {
    if (!cores.has(tag)) {
      try { cores.set(tag, await loadCore(tag)); }
      catch (cause) { throw new Error(`provenance: cannot read core tag ${tag}. Fix: check the connection and release tag, then rerun node scripts/provenance.mjs ${args.join(" ")}.`, { cause }); }
    }
    return cores.get(tag);
  };
  const isCases = (here) => here.endsWith(".cases.json");
  /** Where MAP says a file comes from, on its own line or in a folder. */
  const source = (here) => MAP[here] ?? Object.entries(MAP).filter(([folder]) => folder.endsWith("/") && here.startsWith(folder)).map(([folder, from]) => from + here.slice(folder.length))[0];
  // Once a file is held at an older release, a plain update would move it, so no printed fix may suggest one.
  const held = Object.values(recorded.files).some((entry) => entry.coreTag && entry.coreTag !== recorded.coreTag);
  const command = (tag) => `node scripts/provenance.mjs update ${tag}${held ? " --keep-cases" : ""}`;
  /** What to do about a file that is wrong. `update --keep-cases` leaves a file with its own tag alone, so that one is put back by hand. */
  const fixFor = (here) => {
    const own = recorded.files[here]?.coreTag;
    return held && own && source(here) ? `Fix: put back ${source(here)} and its hash from ouro-ui-core ${own}` : `Fix: ${command(recorded.coreTag)}`;
  };
  const edited = (here, tag, from) => `${here}: differs from ${tag}'s ${from}. Vendored files are never edited. ${held && recorded.files[here].coreTag ? fixFor(here) : "Fix: change core, release it, then update."}`;
  /** A case file with no record: `--keep-cases` stops on it, since a new record must never bless edited cases. */
  const unrecorded = (here, tag) => `${here}: not recorded, so its release isn't known. Fix: record the release it came from, or move every file, those with a tag of their own included, with node scripts/provenance.mjs update ${tag}`;
  /** What is wrong with the recorded hashes of [entries], which are all from the release at [tag]. */
  const atRelease = async (tag, entries) => {
    const problems = [];
    if (entries.some(([, { from }]) => fromDist(from))) {
      const url = `https://github.com/${CORE}/releases/download/${tag}/dist-manifest.json`;
      const response = await request(url);
      if (!response.ok) problems.push(`${url}: ${response.status}. Fix: is ${tag} released? ${tag === recorded.coreTag ? `Run ${command("<released core tag>")}` : `Correct the coreTag of ${entries.map(([here]) => here).join(", ")}`}.`);
      else {
        const manifest = await response.json();
        for (const [here, { from, sha256 }] of entries) if (fromDist(from) && manifest.files[from] !== sha256) problems.push(`${here}: recorded hash isn't ${tag}'s ${from}. ${fixFor(here)}`);
      }
    }
    const inTree = entries.filter(([, { from }]) => !fromDist(from));
    if (inTree.length) {
      const tree = await at(tag);
      for (const [here, { from, sha256 }] of inTree) {
        let bytes;
        try { bytes = tree.bytes(from); } catch { problems.push(`${here}: ${tag} has no ${from}. ${fixFor(here)}`); continue; }
        if (sha(bytes) !== sha256) problems.push(`${here}: recorded hash isn't ${tag}'s ${from}. ${fixFor(here)}`);
      }
    }
    return problems;
  };
  if (cmd === "update") {
    const kept = keepCases ? Object.fromEntries(Object.entries(recorded.files).filter(([here, entry]) => entry.coreTag && source(here))) : {};
    if (keepCases) {
      // Only the files that stay must be right, so this can repair any other.
      const problems = [];
      for (const here of Object.keys(MAP).filter(isCases)) if (!recorded.files[here]) problems.push(unrecorded(here, tag));
      for (const [here, { from, sha256, coreTag }] of Object.entries(kept)) {
        if (from !== source(here)) { problems.push(`${here}: recorded from ${from}, not ${source(here)}. ${fixFor(here)}`); continue; }
        let bytes;
        try { bytes = readFileSync(join(root, here)); } catch { problems.push(`${here}: missing. ${fixFor(here)}`); continue; }
        if (sha(bytes) !== sha256) problems.push(edited(here, coreTag, from));
      }
      for (const release of new Set(Object.values(kept).map((entry) => entry.coreTag))) problems.push(...await atRelease(release, Object.entries(kept).filter(([, entry]) => entry.coreTag === release)));
      for (const p of problems) error(`provenance: ${p}`);
      if (problems.length) return 1;
    }
    const core = await at(tag);
    const { commit } = core;
    const dir = mkdtempSync(join(tmpdir(), "ouro-core-"));
    const zip = `ouro-ui-core-${tag}-dist.zip`;
    try {
      const response = await request(`https://github.com/${CORE}/releases/download/${tag}/${zip}`);
      if (!response.ok) throw new Error(`release download failed for ${tag}: ${response.status}. Fix: check that ${tag} is released, then rerun node scripts/provenance.mjs update ${tag}${keepCases ? " --keep-cases" : ""}.`);
      writeFileSync(join(dir, zip), Buffer.from(await response.arrayBuffer()));
      extract(join(dir, zip), join(dir, "dist"));
      const files = {};
      const take = (here, from) => {
        if (kept[here]) { files[here] = kept[here]; return; }
        mkdirSync(dirname(join(root, here)), { recursive: true });
        if (fromDist(from)) copyFileSync(join(dir, from), join(root, here));
        else writeFileSync(join(root, here), core.bytes(from));
        files[here] = { from, sha256: sha(readFileSync(join(root, here))) };
        if (Object.hasOwn(recorded.files[here] ?? {}, "coreTag")) files[here].coreTag = tag;
      };
      for (const [here, from] of Object.entries(MAP)) {
        if (!here.endsWith("/")) { take(here, from); continue; }
        // A folder: what the tag holds now, what is kept, and nothing else.
        if (existsSync(join(root, here))) for (const f of readdirSync(join(root, here))) if (!kept[here + f]) rmSync(join(root, here, f));
        const stay = Object.keys(kept).filter((path) => path.startsWith(here)).map((path) => path.slice(here.length));
        for (const name of [...new Set([...core.list(from), ...stay])].sort()) take(here + name, from + name);
      }
      writeFileSync(file, `${JSON.stringify({ coreTag: tag, coreCommit: commit, files }, null, 2)}\n`);
      log(`provenance: vendored ${Object.keys(files).length - Object.keys(kept).length} files from ouro-ui-core ${tag} (${commit}).${Object.entries(kept).map(([here, { coreTag }]) => ` Kept ${here} at ${coreTag}; move it once the Kotlin passes its cases.`).join("")} Run the generators (README) and commit.`);
      return 0;
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  } else {
    const fix = `Fix: ${command(recorded.coreTag)}`;
    const problems = [];
    const core = await at(recorded.coreTag);
    const folders = Object.keys(MAP).filter((k) => k.endsWith("/"));
    for (const [here, from] of Object.entries(MAP)) {
      if (!here.endsWith("/")) {
        if (!recorded.files[here]) problems.push(held && isCases(here) ? unrecorded(here, recorded.coreTag) : `${here}: not recorded. ${fix}`);
        else if (recorded.files[here].from !== from) problems.push(`${here}: recorded from ${recorded.files[here].from}, not ${from}. ${fixFor(here)}`);
        continue;
      }
      // Unpinned folder entries follow the default tag; pinned entries are checked against their own release below.
      const recordedHere = Object.keys(recorded.files).filter((k) => k.startsWith(here)).sort();
      for (const k of recordedHere) if (recorded.files[k].from !== from + k.slice(here.length)) problems.push(`${k}: recorded from ${recorded.files[k].from}, not ${from + k.slice(here.length)}. ${fixFor(k)}`);
      const present = existsSync(join(root, here)) ? readdirSync(join(root, here)).map((f) => here + f) : [];
      for (const f of present) if (!recorded.files[f]) problems.push(`${f}: not from ${recorded.coreTag}. Vendored folders hold only core's files. ${fix}`);
      // Individually pinned files may have been added or removed since their own release.
      const pinned = (name) => recorded.files[name]?.coreTag && recorded.files[name].coreTag !== recorded.coreTag;
      const atTag = core.list(from).map((name) => here + name).filter((name) => !pinned(name)).sort();
      const following = recordedHere.filter((name) => !pinned(name));
      if (JSON.stringify(atTag) !== JSON.stringify(following)) problems.push(`${here}: ${recorded.coreTag}'s ${from} holds ${atTag.length} unpinned files, ${following.length} recorded. ${fix}`);
    }
    for (const here of Object.keys(recorded.files)) if (!MAP[here] && !folders.some((f) => here.startsWith(f))) problems.push(`${here}: recorded but not vendored by this script. ${fix}`);
    for (const [here, { from, sha256, coreTag = recorded.coreTag }] of Object.entries(recorded.files)) {
      let bytes;
      try { bytes = readFileSync(join(root, here)); } catch { problems.push(`${here}: missing. ${fixFor(here)}`); continue; }
      if (sha(bytes) !== sha256) problems.push(edited(here, coreTag, from));
    }
    if (core.commit !== recorded.coreCommit) problems.push(`${recorded.coreTag} points at ${core.commit}, not the recorded ${recorded.coreCommit}. ${fix}`);
    const tags = new Set([recorded.coreTag, ...Object.values(recorded.files).map((entry) => entry.coreTag ?? recorded.coreTag)]);
    for (const tag of tags) {
      const entries = Object.entries(recorded.files).filter(([, entry]) => (entry.coreTag ?? recorded.coreTag) === tag);
      problems.push(...await atRelease(tag, entries));
    }
    for (const p of problems) error(`provenance: ${p}`);
    if (problems.length) return 1;
    const counts = [...tags].map((tag) => `${Object.values(recorded.files).filter((entry) => (entry.coreTag ?? recorded.coreTag) === tag).length} at ${tag}`);
    log(`provenance: ${Object.keys(recorded.files).length} files match ouro-ui-core (${counts.join(", ")}).`);
    return 0;
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === resolve(process.argv[1])) {
  process.exitCode = await main(process.argv.slice(2));
}
