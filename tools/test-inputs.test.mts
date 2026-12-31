import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "node:test";

const ROOT = fileURLToPath(new URL("..", import.meta.url));

// Gradle's build cache reuses a pass while a test task's declared inputs are the same, so a file it isn't told about can
// change without the tests running (#248).
test("each file outside its module that a unit test reads is an input of that module's tests", () => {
  const read = [];
  for (const build of globSync("*/build.gradle.kts", { cwd: ROOT })) {
    const module = dirname(build);
    const script = readFileSync(join(ROOT, build), "utf8");
    const task = script.match(/tasks\.withType<Test>\(\)\.configureEach \{([\s\S]*?)\}/)?.[1] ?? "";
    const declared = [...task.matchAll(/"(\.\.\/[^"]+)"/g)].map((m) => m[1]);
    for (const source of globSync("src/test/**/*.kt", { cwd: join(ROOT, module) })) {
      for (const [, path] of readFileSync(join(ROOT, module, source), "utf8").matchAll(/\bFile\("(\.\.\/[^"]+)"/g)) {
        read.push(path);
        assert.ok(declared.some((d) => path === d || path.startsWith(`${d}/`)), `${module}/${source} reads ${path}, which isn't an input of its tests, so the build cache can skip them when it changes. Fix: add it to tasks.withType<Test> in ${build}.`);
      }
    }
  }
  assert.ok(read.length > 0, "found no test that reads outside its module. Fix: check the paths this test looks for.");
});
