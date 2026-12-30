import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test } from "node:test";
import { api, decide, installLines, nextTag, notes } from "../scripts/next-release.mjs";

const README = readFileSync(new URL("../README.md", import.meta.url), "utf8");
const KIT = "ouro-hx/src/main/kotlin/Button.kt";
const BUTTON = 'package kit\n\nfun Button(label: String) {\n    val color = "red"\n}\n';
const START = 1_800_000_000;
const HOUR = 3600;

const git = (...args: string[]) =>
  execFileSync("git", ["-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null", ...args], { encoding: "utf8" }).trim();

/** A repository of its own, released once as v0.13.1, with a commit an hour from `commit`. */
function repository() {
  process.chdir(mkdtempSync(join(tmpdir(), "next-release-")));
  git("init", "-q", "-b", "main");
  let hour = 0;
  const commit = (title: string, path: string, text: string) => {
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, text);
    git("add", "-A");
    const date = `${START + hour * HOUR} +0000`;
    hour += 1;
    process.env.GIT_COMMITTER_DATE = date;
    git("commit", "-q", "-m", title, `--date=${date}`);
    return git("rev-parse", "HEAD");
  };
  commit("Start", KIT, BUTTON);
  git("tag", "v0.13.1");
  return commit;
}

const at = (green: string[], more = {}) => decide({ newest: "v0.13.1", main: "main", green: new Set(green), now: START + 2 * HOUR, tags: ["v0.13.1"], ...more });

test("merged work whose CI passed is released, and a newer commit that hasn't passed doesn't hold it", () => {
  const commit = repository();
  const blue = commit("Button is blue (#1)", KIT, BUTTON.replace("red", "blue"));
  commit("Button is green (#2)", KIT, BUTTON.replace("red", "green"));
  assert.deepEqual(at([blue]), { action: "release", tag: "v0.13.2", sha: blue, overdue: 0, why: "" });
});

test("a change apps don't get releases nothing, and its passed run is proof of the change before it", () => {
  const commit = repository();
  const docs = commit("Words (#1)", "README.md", "Words");
  assert.equal(at([docs], { now: START + 90 * HOUR }).action, "none");
  assert.equal(at([docs], { now: START + 90 * HOUR }).overdue, 0);
  commit("Button is blue (#2)", KIT, BUTTON.replace("red", "blue"));
  const later = commit("More words (#3)", "README.md", "More words");
  assert.equal(at([docs]).action, "none");
  assert.equal(at([docs, later]).sha, later);
  assert.equal(notes("v0.13.1", later), "- Button is blue (#2)\n");
});

test("Ouro Feel changes are released, but its tests alone are not", () => {
  const commit = repository();
  const tests = commit("Tests", "ouro-feel/src/test/kotlin/FeelTest.kt", "test");
  assert.equal(at([tests]).action, "none");
  const feel = commit("Picture check", "ouro-feel/src/main/kotlin/Feel.kt", "package feel\n\nfun picturesMoveOn() {}\n");
  assert.equal(at([feel]).tag, "v0.14.0");
  assert.equal(notes("v0.13.1", feel), "- Picture check\n");
  const build = commit("Publish Feel", "ouro-feel/build.gradle.kts", "plugins {}\n");
  assert.equal(notes("v0.13.1", build), "- Publish Feel\n- Picture check\n");
});

test("work that waits too long is said, once it isn't being released", () => {
  const commit = repository();
  const blue = commit("Button is blue (#1)", KIT, BUTTON.replace("red", "blue"));
  assert.equal(at([], { now: START + 3 * HOUR }).overdue, 0);
  assert.equal(at([], { now: START + 5 * HOUR }).overdue, 4);
  git("tag", "v0.13.2", blue);
  const tagged = { tags: ["v0.9.0", "v0.13.1", "v0.13.2"], now: START + 5 * HOUR };
  assert.deepEqual(at([blue], { ...tagged, releaseRun: () => "running" }), { action: "none", tag: "", sha: "", overdue: 0, why: "" });
  assert.match(at([blue], { ...tagged, releaseRun: () => "ended" }).why, /v0\.13\.2 ended without a release/);
  // The tag was pushed and its Release run never started.
  assert.deepEqual(at([], tagged), { action: "release", tag: "v0.13.2", sha: blue, overdue: 0, why: "" });
});

test("new, changed or removed public API makes a minor version, and so does Breaking: until 1.0", () => {
  const after = (title: string, text: string, newest = "v0.13.1") => {
    const commit = repository();
    if (newest !== "v0.13.1") git("tag", newest);
    return nextTag(newest, commit(title, KIT, text));
  };
  assert.equal(after("Add a size", BUTTON.replace("label: String", "label: String, size: Int = 1")), "v0.14.0");
  assert.equal(after("Drop Button", "package kit\n"), "v0.14.0");
  assert.equal(after("Tidy", `${BUTTON}\nprivate fun helper(a: Int) = a\n`), "v0.13.2");
  assert.equal(after("Breaking: Button is blue", BUTTON.replace("red", "blue")), "v0.14.0");
  assert.equal(after("Breaking: Button is blue", BUTTON.replace("red", "blue"), "v1.2.3"), "v2.0.0");
});

test("a Kotlin file's API is what apps can use: no locals, private names, comments or values", () => {
  const source = `package kit
import kit.other.Thing

/** fun commented() {} */
@Composable
fun Card(
    title: String,
    content: @Composable () -> Unit = {},
) {
    val local = "} fun quoted() {"
}

internal class Hidden { val inside = 1 }

enum class Tone(val id: String) {
    Quiet("quiet"),
    Loud("loud");

    val isLoud: Boolean get() = this == Loud
    private val secret = 2
}

class Box<T : Any>(val item: T) {
    init { println("made") }
    var open: Boolean = false
        private set
    companion object { fun of(id: String) = id }
}
`;
  assert.deepEqual(api(source), [
    "kit: @Composable fun Card( title: String, content: @Composable () -> Unit = {}, )",
    "kit: enum class Tone(val id: String)",
    'kit: enum class Tone(val id: String) > Quiet("quiet")',
    'kit: enum class Tone(val id: String) > Loud("loud")',
    "kit: enum class Tone(val id: String) > val isLoud: Boolean get()",
    "kit: class Box<T : Any>(val item: T)",
    "kit: class Box<T : Any>(val item: T) > var open: Boolean",
    "kit: class Box<T : Any>(val item: T) > companion object",
    "kit: class Box<T : Any>(val item: T) > companion object > fun of(id: String)",
  ]);
});

test("the README's install line and its attestation example move together, and a README with neither fails", () => {
  const moved = installLines(README, "9.8.7");
  assert.match(moved, /implementation\("bot\.ouro\.ui:ouro-hx:9\.8\.7"\)/);
  assert.match(moved, /gh attestation verify ouro-hx-9\.8\.7\.aar/);
  assert.match(moved, /from v0\.12\.1 on/);
  assert.throws(() => installLines("No version here.", "9.8.7"), /installLines/);
});
