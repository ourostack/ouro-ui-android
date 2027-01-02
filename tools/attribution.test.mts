// Ouro Current may author an update here and Merge Keeper a merge of main, and nobody else may use their names (scripts/attribution.mjs).
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { GITHUB, main, MAINTAINER, MERGE_KEEPER, OURO_CURRENT, problems } from "../scripts/attribution.mjs";

const update = { sha: "a".repeat(40), authorName: "ouro-current[bot]", authorEmail: OURO_CURRENT, committerName: "GitHub", committerEmail: GITHUB, message: "Update to Ouro UI core v1.17.1" };
const fields = (commit: object, prAuthor?: string) => problems([{ ...update, ...commit }], { prAuthor }).map((problem: { field: string }) => problem.field);

test("an update Ouro Current wrote passes only on a pull request it opened, in a commit GitHub made", () => {
  assert.deepEqual(fields({}, "ouro-current[bot]"), []);
  assert.deepEqual(fields({}, "arimendelow"), ["author"]);
  assert.deepEqual(fields({}), ["author"]);
  assert.deepEqual(fields({ authorName: "Claude" }, "ouro-current[bot]"), ["author"]);
  assert.deepEqual(fields({ committerName: MAINTAINER.name, committerEmail: MAINTAINER.email }, "ouro-current[bot]"), ["author"]);
});

test("on Ouro Current's pull request, another bot and a line that credits an AI tool still fail", () => {
  assert.deepEqual(fields({ authorName: "copilot-swe-agent[bot]", authorEmail: "198982749+Copilot@users.noreply.github.com" }, "ouro-current[bot]"), ["author"]);
  assert.deepEqual(fields({ message: "Update\n\nCo-authored-by: Claude <noreply@anthropic.com>" }, "ouro-current[bot]"), ["message line 3"]);
});

test("the command reads who opened the pull request, which the workflow gives it", () => {
  const record = [update.sha, update.authorName, update.authorEmail, update.committerName, update.committerEmail, update.message].join("\x1f") + "\x1e";
  const git = (args: string[]) => (args.includes("log") ? record : "");
  const status = (prAuthor: string) => main(["base", "head"], { git, log: () => {}, prAuthor });
  assert.equal(status("ouro-current[bot]"), 0);
  assert.equal(status("arimendelow"), 1);
  const workflow = readFileSync(new URL("../.github/workflows/ci.yml", import.meta.url), "utf8");
  assert.match(workflow, /PR_AUTHOR: \$\{\{ github\.event\.pull_request\.user\.login \}\}\n\s+run: node scripts\/attribution\.mjs/);
});

test("Merge Keeper may bring main into a branch, and may add nothing of its own", () => {
  const folder = mkdtempSync(join(tmpdir(), "attribution-"));
  const person = { name: "A Person", email: "person@example.com" };
  const keeper = { name: "ouro-merge-keeper[bot]", email: MERGE_KEEPER };
  const github = { name: "GitHub", email: GITHUB };
  const git = (args: string[], author = person, committer = author) =>
    execFileSync("git", args, {
      cwd: folder,
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
      env: { ...process.env, GIT_AUTHOR_NAME: author.name, GIT_AUTHOR_EMAIL: author.email, GIT_COMMITTER_NAME: committer.name, GIT_COMMITTER_EMAIL: committer.email },
    });
  const commit = (file: string, text: string) => {
    writeFileSync(join(folder, file), text);
    git(["add", "."]);
    git(["commit", "-qm", file]);
  };
  const status = () => main(["main", "HEAD"], { git: (args: string[]) => git(args), log: () => {}, prAuthor: "arimendelow" });
  const merge = (from: string, committer = github) => {
    git(["checkout", "-q", "-B", "merged", "work"]);
    git(["merge", "-q", "--no-ff", "-m", `Merge ${from}`, from], keeper, committer);
  };
  try {
    git(["init", "-q", "-b", "main"]);
    commit("start", "1");
    git(["checkout", "-q", "-b", "work"]);
    commit("work", "1");
    git(["checkout", "-q", "-b", "other", "main"]);
    commit("other", "1");
    git(["checkout", "-q", "main"]);
    commit("fix", "1");

    merge("main");
    assert.equal(status(), 0, "a clean merge of main");
    writeFileSync(join(folder, "extra"), "1");
    git(["add", "."]);
    git(["commit", "-q", "--amend", "--no-edit"], keeper, github);
    assert.equal(status(), 1, "a merge that adds a file");
    merge("main", person);
    assert.equal(status(), 1, "a merge GitHub didn't commit");
    merge("other");
    assert.equal(status(), 1, "a merge of another branch");
    git(["checkout", "-q", "-B", "merged", "work"]);
    git(["commit", "-q", "--allow-empty", "-m", "Work"], keeper, github);
    assert.equal(status(), 1, "a commit that isn't a merge");
  } finally {
    rmSync(folder, { recursive: true, force: true });
  }
});
