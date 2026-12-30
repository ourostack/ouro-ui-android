// Decides Ouro UI for Android's next release, for .github/workflows/next-release.yml. The rules are ouro-ui-apple's
// scripts/next-release.py's.
//
//   node scripts/next-release.mjs decide              prints the decision as JSON (needs gh, and a clone with tags)
//   node scripts/next-release.mjs notes <tag> <sha>   prints what changed in <sha> since <tag>, for the release notes
//   node scripts/next-release.mjs readme <version>    moves the README's install lines to <version>
//
// It releases the newest commit on main whose own CI run passed, whatever merged since. A change to the README, a test, the
// sample or the vendored specs alone releases nothing. Public API that is new or different since the last release makes a minor
// version, and so does a pull request titled `Breaking:` while the kit is 0.x (from 1.0 it makes a major one). Anything else
// is a patch.
import { execFileSync } from "node:child_process";
import { readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

/** What an app gets from a release: the libraries' sources, and the build files their Maven files are made from. */
const SOURCES = ["ouro-actions/src/main", "ouro-hx/src/main", "ouro-app/src/main", "ouro-feel/src/main"];
const SHIPPED = [...SOURCES, "ouro-actions/build.gradle.kts", "ouro-hx/build.gradle.kts", "ouro-app/build.gradle.kts", "ouro-feel/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts", "gradle/libs.versions.toml"];
/** How long merged work may wait before an issue says so. A judgment: CI takes about 12 minutes and a release about 20. */
const OVERDUE_HOURS = 3;

const run = (command, args) => execFileSync(command, args, { encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
export const git = (...args) => run("git", args);
const lines = (text) => text.split("\n").filter(Boolean);

/** The files apps get that differ between two commits. */
const shipped = (since, until) => lines(git("diff", "--no-renames", "--name-only", since, until, "--", ...SHIPPED));

/** The commits of main in `until` and not in `since`, newest first, whose own change reaches apps. */
const commits = (since, until) => lines(git("rev-list", "--first-parent", `${since}..${until}`)).filter((sha) => shipped(`${sha}^`, sha).length > 0);

const titles = (since, until) => commits(since, until).map((sha) => git("show", "-s", "--format=%s", sha).trim());

export const notes = (since, until) => titles(since, until).map((title) => `- ${title}\n`).join("");

const number = (tag) => tag.slice(1).split(".").map(Number);
const newer = (a, b) => {
  const [x, y] = [number(a), number(b)];
  const at = x.findIndex((part, index) => part !== y[index]);
  return at >= 0 && x[at] > y[at];
};

/** The newest version tag above the newest release: it is being released, or its release failed. */
const unpublished = (newest, tags) => tags.filter((tag) => /^v\d+\.\d+\.\d+$/.test(tag) && newer(tag, newest)).reduce((a, b) => (a && newer(a, b) ? a : b), undefined);

const STRINGS_AND_COMMENTS = /"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])+'|\/\/[^\n]*|\/\*[\s\S]*?\*\//g;
const ANNOTATIONS = /@[\w.:]+(?:\([^()]*\))?/g;
const KINDS = "class|interface|object|fun|val|var|typealias|constructor|init";
const MODIFIERS = "public|private|internal|protected|open|abstract|final|sealed|data|enum|annotation|value|inline|suspend|operator|infix|const|lateinit|override|companion|tailrec|external|vararg|expect|actual";
/** The first line of a declaration, and the words before its name: its modifiers and its kind. */
const STARTS = new RegExp(`^\\s*(?:@|(?:${MODIFIERS}|${KINDS})\\b)`);
const LEAD = new RegExp(`^(?:(?:${MODIFIERS})\\s+)*(?:fun\\s+interface|${KINDS})\\b`);
const LEAD_ONLY = new RegExp(`^(?:(?:${MODIFIERS})\\s*)*$`);

const squeeze = (text) => text.replace(/\s+/g, " ").trim();
const unannotated = (text) => squeeze(text.replace(ANNOTATIONS, " "));

/** Each declaration directly in `text` as `{ head, body }`: its words up to its value, and what its first block holds. */
function declarations(text) {
  const found = [];
  let head = "";
  let body = "";
  let valued = false;
  let depth = 0;
  let block = 0;
  let at = 0;
  const end = () => {
    found.push({ head, body });
    head = body = "";
    valued = false;
  };
  for (const line of text.split(/(?<=\n)/)) {
    if (depth === 0 && STARTS.test(line) && !LEAD_ONLY.test(unannotated(head))) end();
    for (let index = 0; index < line.length; index += 1) {
      const char = line[index];
      if (depth === 0 && char === "{") block = at + index + 1;
      if ("([{".includes(char)) depth += 1;
      if (block === 0 && !valued) {
        if (depth === 0 && char === "=") valued = true;
        else head += char;
      }
      if (")]}".includes(char)) depth -= 1;
      if (depth === 0 && block > 0) {
        if (!valued && body === "") body = text.slice(block, at + index);
        block = 0;
      }
    }
    at += line.length;
  }
  end();
  return found;
}

/**
 * What a Kotlin file declares that apps can use, each as its words with what holds it, so a private or moved line changes
 * nothing. A parameter's default value counts, since a changed one changes what a call without it does.
 */
export function api(source) {
  const text = source.replace(STRINGS_AND_COMMENTS, (match) => (match.startsWith("/") ? " " : match.replace(/[()[\]{}]/g, "")));
  return within(text, `${/^\s*package\s+([\w.]+)/m.exec(text)?.[1] ?? ""}: `, false);
}

function within(text, holder, entries) {
  return declarations(text).flatMap(({ head, body }) => {
    const words = unannotated(head.replace(/\n\s*(?:private |internal )?[gs]et\b[\s\S]*/, ""));
    const lead = LEAD.exec(words)?.[0];
    // What comes before the first declaration: an enum's entries, or a file's imports, which aren't API.
    if (!lead) return entries ? words.split(";")[0].split(/,(?![^(]*\))/).map(squeeze).filter(Boolean).map((entry) => holder + entry) : [];
    if (/\b(?:private|internal|init)\b/.test(lead)) return [];
    const type = /\b(?:class|interface|object)$/.test(lead);
    return [holder + squeeze(head), ...(type ? within(body, `${holder}${words} > `, /\benum\b/.test(lead)) : [])];
  });
}

/** Whether apps can use something in one commit that isn't there, or isn't the same, in the other. */
function apiChanged(since, until) {
  const at = (commit, side) => {
    const paths = lines(git("diff", "--no-renames", "--name-only", `--diff-filter=M${side}`, since, until, "--", ...SOURCES));
    return new Set(paths.filter((path) => path.endsWith(".kt")).flatMap((path) => api(git("show", `${commit}:${path}`))));
  };
  const [before, after] = [at(since, "D"), at(until, "A")];
  return before.size !== after.size || [...after].some((declaration) => !before.has(declaration));
}

/** The tag that releases `sha` after `newest`. */
export function nextTag(newest, sha) {
  const [major, minor, patch] = number(newest);
  const breaking = titles(newest, sha).some((title) => title.startsWith("Breaking:"));
  if (breaking && major > 0) return `v${major + 1}.0.0`;
  return breaking || apiChanged(newest, sha) ? `v${major}.${minor + 1}.0` : `v${major}.${minor}.${patch + 1}`;
}

/**
 * What to do now. `green` is the commits whose CI run on main passed, and `releaseRun` gives how the newest Release run on a
 * tag stands: "" when there is none, "running" or "ended". `release` names a tag to put on `sha` and release; `none` has
 * nothing to do, and once work has waited too long `why` says what it waits for.
 */
export function decide({ newest, main, green, now, tags = [], releaseRun = () => "" }) {
  const ready = lines(git("rev-list", "--first-parent", `${newest}..${main}`)).find((sha) => green.has(sha));
  const tag = unpublished(newest, tags);
  const running = tag ? releaseRun(tag) : "";
  // A tag whose Release run never started: start it now.
  if (tag && running === "") return { action: "release", tag, sha: git("rev-list", "-n", "1", tag).trim(), overdue: 0, why: "" };
  let why = "";
  if (tag) why = `the Release run on ${tag} ended without a release. Delete the tag with \`git push origin :${tag}\` and the next check releases again`;
  // A commit with nothing new for apps may still be the newest proof of one that has.
  else if (ready && shipped(newest, ready).length > 0) return { action: "release", tag: nextTag(newest, ready), sha: ready, overdue: 0, why: "" };
  else why = "no commit with it has passed CI on main. A failure is a bug to fix. If somebody cancelled a run, start it again with `gh run rerun <run id>`";
  const waiting = running !== "running" && shipped(newest, main).length > 0 ? commits(newest, main) : [];
  const hours = waiting.length > 0 ? Math.floor((now - Number(git("show", "-s", "--format=%ct", waiting.at(-1)))) / 3600) : 0;
  return hours >= OVERDUE_HOURS ? { action: "none", tag: "", sha: "", overdue: hours, why } : { action: "none", tag: "", sha: "", overdue: 0, why: "" };
}

/** The README with every version it installs or verifies moved. Text with none fails, so a reworded README can't go stale unseen. */
export function installLines(text, version) {
  let count = 0;
  const moved = text.replace(/(bot\.ouro\.ui:ouro-(?:hx|app):|ouro-hx-)\d+\.\d+\.\d+(?="|\.aar)/g, (_, before) => {
    count += 1;
    return `${before}${version}`;
  });
  if (count === 0) throw new Error("the README has no line that installs bot.ouro.ui:ouro-hx:X.Y.Z. Fix: scripts/next-release.mjs, installLines.");
  return moved;
}

function main([command, ...args]) {
  const gh = (path, query) => run("gh", ["api", `repos/${process.env.GITHUB_REPOSITORY}/${path}`, "--jq", query]).trim();
  if (command === "decide" && args.length === 0) {
    const releaseRun = (tag) => gh(`actions/workflows/release.yml/runs?branch=${tag}&per_page=1`, '.workflow_runs[0] // empty | if .status == "completed" then "ended" else "running" end');
    const green = new Set(lines(gh("actions/workflows/ci.yml/runs?branch=main&event=push&status=success&per_page=100", ".workflow_runs[].head_sha")));
    const newest = gh("releases/latest", ".tag_name");
    console.log(JSON.stringify(decide({ newest, main: "origin/main", green, now: Date.now() / 1000, tags: lines(git("tag", "--list")), releaseRun })));
  } else if (command === "notes" && args.length === 2) {
    process.stdout.write(notes(args[0], args[1]));
  } else if (command === "readme" && args.length === 1) {
    writeFileSync("README.md", installLines(readFileSync("README.md", "utf8"), args[0]));
  } else {
    throw new Error("usage: node scripts/next-release.mjs decide | notes <tag> <sha> | readme <version>");
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) main(process.argv.slice(2));
