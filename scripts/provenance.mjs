// What comes from ouro-ui-core is vendored from a release, by SHA-256, and never edited (AGENTS.md).
// core-provenance.json names the core tag, the commit it points at and, for each file here, the path it came from and
// its hash. A path under dist/ comes from the release's dist zip; any other path is a file in core's source tree at the
// tag's commit (the composed tree's conformance cases and the app catalog they use, which the dist doesn't carry).
//
//   node scripts/provenance.mjs check            every vendored file matches its recorded hash; every dist hash matches
//                                                the release's dist-manifest.json, every source file the tag's commit,
//                                                and the tag still points at the recorded commit (fetched from GitHub)
//   node scripts/provenance.mjs update vX.Y.Z    take every file from that core release and record it
//
// update downloads the release's dist zip; check needs only the network and git. Both read core's source
// files from one git fetch of the tag.
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync, mkdirSync, copyFileSync, readdirSync, rmSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";

const root = new URL("..", import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1");
const file = join(root, "core-provenance.json");
const sha = (bytes) => createHash("sha256").update(bytes).digest("hex");
const [cmd, tag] = process.argv.slice(2);
const CORE = "ourostack/ouro-ui-core";

/** Where each file here comes from in a core release: dist/ paths from its dist zip, others from its source tree. A key
 * ending in / is a folder: every file in it at the tag. */
const MAP = {
  "vendor/core/ouro-actions.mts": "dist/actions/ouro-actions.mts",
  "vendor/core/ouro-actions-android.mts": "dist/actions/ouro-actions-android.mts",
  "vendor/core/ouro-composed.mts": "dist/composed/ouro-composed.mts",
  "vendor/core/ouro-screen.mts": "src/screen.mts",
  "vendor/core/screens.cases.json": "standard/hx/composed/screens/screens.cases.json",
  "vendor/core/ouro-mcp-app.mts": "dist/composed/ouro-mcp-app.mts",
  "vendor/core/ouro-a2ui.mts": "dist/a2ui/ouro-a2ui.mts",
  "vendor/core/ouro-a2ui-catalog.mts": "dist/a2ui/ouro-a2ui-catalog.mts",
  "vendor/core/components.claims.json": "dist/hx/components.claims.json",
  "vendor/core/ouro-accessible-name.mts": "dist/hx/ouro-accessible-name.mts",
  "vendor/core/accessible-names.cases.json": "dist/hx/accessible-names.cases.json",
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
  "vendor/core/components/sidebar.spec.json": "dist/hx/components/sidebar.spec.json",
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

if (cmd === "update" && /^v\d+\.\d+\.\d+$/.test(tag ?? "")) {
  const core = await coreAt(tag);
  const { commit } = core;
  const dir = mkdtempSync(join(tmpdir(), "ouro-core-"));
  const zip = `ouro-ui-core-${tag}-dist.zip`;
  const response = await get(`https://github.com/${CORE}/releases/download/${tag}/${zip}`);
  if (!response.ok) throw new Error(`release download failed: ${response.status}`);
  writeFileSync(join(dir, zip), Buffer.from(await response.arrayBuffer()));
  execFileSync("unzip", ["-q", join(dir, `ouro-ui-core-${tag}-dist.zip`), "-d", join(dir, "dist")], { stdio: "inherit" });
  const files = {};
  const take = (here, from) => {
    mkdirSync(dirname(join(root, here)), { recursive: true });
    if (fromDist(from)) copyFileSync(join(dir, from), join(root, here));
    else writeFileSync(join(root, here), core.bytes(from));
    files[here] = { from, sha256: sha(readFileSync(join(root, here))) };
  };
  for (const [here, from] of Object.entries(MAP)) {
    if (!here.endsWith("/")) { take(here, from); continue; }
    // A folder: what the tag holds now, and nothing it no longer holds.
    if (existsSync(join(root, here))) for (const f of readdirSync(join(root, here))) rmSync(join(root, here, f));
    for (const name of core.list(from).sort()) take(here + name, from + name);
  }
  rmSync(dir, { recursive: true, force: true });
  writeFileSync(file, `${JSON.stringify({ coreTag: tag, coreCommit: commit, files }, null, 2)}\n`);
  console.log(`provenance: vendored ${Object.keys(files).length} files from ouro-ui-core ${tag} (${commit}). Run the generators (README) and commit.`);
} else if (cmd === "check") {
  const recorded = JSON.parse(readFileSync(file, "utf8"));
  const fix = `Fix: node scripts/provenance.mjs update ${recorded.coreTag}`;
  const problems = [];
  const core = await coreAt(recorded.coreTag);
  const folders = Object.keys(MAP).filter((k) => k.endsWith("/"));
  for (const [here, from] of Object.entries(MAP)) {
    if (!here.endsWith("/")) {
      if (!recorded.files[here]) problems.push(`${here}: not recorded. ${fix}`);
      else if (recorded.files[here].from !== from) problems.push(`${here}: recorded from ${recorded.files[here].from}, not ${from}. ${fix}`);
      continue;
    }
    // A folder holds exactly what the tag holds there: no file dropped, none added.
    const recordedHere = Object.keys(recorded.files).filter((k) => k.startsWith(here)).sort();
    for (const k of recordedHere) if (recorded.files[k].from !== from + k.slice(here.length)) problems.push(`${k}: recorded from ${recorded.files[k].from}, not ${from + k.slice(here.length)}. ${fix}`);
    const present = existsSync(join(root, here)) ? readdirSync(join(root, here)).map((f) => here + f) : [];
    for (const f of present) if (!recorded.files[f]) problems.push(`${f}: not from ${recorded.coreTag}. Vendored folders hold only core's files. ${fix}`);
    const atTag = core.list(from).map((name) => here + name).sort();
    if (JSON.stringify(atTag) !== JSON.stringify(recordedHere)) problems.push(`${here}: ${recorded.coreTag}'s ${from} holds ${atTag.length} files, ${recordedHere.length} recorded. ${fix}`);
  }
  for (const here of Object.keys(recorded.files)) if (!MAP[here] && !folders.some((f) => here.startsWith(f))) problems.push(`${here}: recorded but not vendored by this script. ${fix}`);
  for (const [here, { from, sha256 }] of Object.entries(recorded.files)) {
    let bytes;
    try { bytes = readFileSync(join(root, here)); } catch { problems.push(`${here}: missing. ${fix}`); continue; }
    if (sha(bytes) !== sha256) problems.push(`${here}: differs from ${recorded.coreTag}'s ${from}. Vendored files are never edited. Fix: change core, release it, then update.`);
  }
  const url = `https://github.com/${CORE}/releases/download/${recorded.coreTag}/dist-manifest.json`;
  const response = await get(url);
  if (!response.ok) problems.push(`${url}: ${response.status}. Fix: is ${recorded.coreTag} released?`);
  else {
    const manifest = await response.json();
    for (const [here, { from, sha256 }] of Object.entries(recorded.files)) if (fromDist(from) && manifest.files[from] !== sha256) problems.push(`${here}: recorded hash isn't ${recorded.coreTag}'s ${from}. ${fix}`);
  }
  const source = Object.entries(recorded.files).filter(([, { from }]) => !fromDist(from));
  if (core.commit !== recorded.coreCommit) problems.push(`${recorded.coreTag} points at ${core.commit}, not the recorded ${recorded.coreCommit}. ${fix}`);
  else for (const [here, { from, sha256 }] of source) {
    let bytes;
    try { bytes = core.bytes(from); } catch { problems.push(`${here}: ${recorded.coreTag} has no ${from}. ${fix}`); continue; }
    if (sha(bytes) !== sha256) problems.push(`${here}: recorded hash isn't ${recorded.coreTag}'s ${from}. ${fix}`);
  }
  for (const p of problems) console.error(`provenance: ${p}`);
  if (problems.length) process.exit(1);
  console.log(`provenance: ${Object.keys(recorded.files).length} files match ouro-ui-core ${recorded.coreTag}.`);
} else {
  console.error("usage: node scripts/provenance.mjs check | update vX.Y.Z");
  process.exit(2);
}
