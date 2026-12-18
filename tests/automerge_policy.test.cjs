"use strict";
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const yaml = require("js-yaml");

const policySource = fs.readFileSync(path.resolve(".mergify.yml"), "utf8");
const config = yaml.load(policySource);
const agentInstructions = fs.readFileSync(
  path.resolve(".github/agents/gamehub-car-engineer.agent.md"), "utf8"
);
const workflowSource = fs.readFileSync(
  path.resolve(".github/workflows/mergify-policy-regression.yml"), "utf8"
);
const requiredGates = [
  "-draft", "-conflict", "-from-fork", "#commits-behind = 0",
  "#review-threads-unresolved = 0", "#changes-requested-reviews-by = 0",
  "#check-failure = 0", "#check-stale = 0", "#check-cancelled = 0",
  "#check-timed-out = 0",
  "check-success = @github-actions/build",
  "check-success = @github-actions/coverage",
  "check-success = @github-actions/quality",
];
const allowedExamples = [
  "app/src/main/java/com/cardenaspiero255/gamehubultra/feature/Feature.kt",
  "app/src/test/java/com/cardenaspiero255/gamehubultra/FeatureTest.kt",
];
const protectedExamples = [
  ".mergify.yml", "tests/automerge_policy.test.cjs", ".github/workflows/android.yml", ".github/agents/gamehub-car-engineer.agent.md",
  ".githooks/pre-commit", "supabase/functions/car-autopilot/index.ts",
  "control-center/api/github.js", "scripts/release.sh", "tools/release.py",
  "gradlew", "gradlew.bat", "gradle/libs.versions.toml",
  "build.gradle.kts", "app/build.gradle.kts", "settings.gradle.kts",
  "gradle/wrapper/gradle-wrapper.properties", "baseline-profile/build.gradle.kts",
  "package.json", "package-lock.json", "app/src/main/AndroidManifest.xml",
  "app/src/main/res/xml/network_security_config.xml",
  "app/src/main/java/com/cardenaspiero255/gamehubultra/store/EpicAuthSecurity.kt",
  "app/src/main/java/com/cardenaspiero255/gamehubultra/data/ConnectedGameAccountsStore.kt",
  "app/src/main/java/com/cardenaspiero255/gamehubultra/data/SteamAccountVisibilityPolicy.kt",
  "app/src/main/java/com/cardenaspiero255/gamehubultra/data/StoreLibraryStore.kt",
  "docs/SECURITY.md", "README.md",
];
function isObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
function orBranches(conditions) {
  const node = Array.isArray(conditions) ? conditions.find(x => isObject(x) && Array.isArray(x.or)) : null;
  return node?.or ?? [];
}
function branchConditions(branch) {
  return isObject(branch) && Array.isArray(branch.and) ? branch.and : [];
}
function allowsFile(branch, file) {
  const exclusions = branchConditions(branch).filter(x => typeof x === "string" && x.startsWith("-files ~= "));
  return !exclusions.some(x => {
    try { return new RegExp(x.slice("-files ~= ".length)).test(file); }
    catch { return false; }
  });
}
function hasEvery(actual, required) {
  return required.every(item => actual.includes(item));
}
function violations(candidate) {
  const errors = [];
  if (!isObject(candidate)) return ["invalid root"];
  if (Object.hasOwn(candidate, "extends")) errors.push("extends is forbidden");
  if (Object.hasOwn(candidate, "queue_rules")) errors.push("queue rules are not used");
  if (Object.hasOwn(candidate, "pull_request_rules")) errors.push("deprecated pull_request_rules are forbidden");
  if (Object.hasOwn(candidate, "merge_protection_settings")) errors.push("singular merge_protection_settings is invalid");
  const protections = Array.isArray(candidate.merge_protections) ? candidate.merge_protections : [];
  if (protections.length !== 2) errors.push("exactly two merge protection rules required");
  const main = protections.find(x => x.name === "GameHub Ultra main merge gate");
  const policy = protections.find(x => x.name === "Mergify policy regression");
  if (!main || !policy) errors.push("required merge protection rule missing");
  if (main) {
    if (!Array.isArray(main.if) || !main.if.includes("base = main")) errors.push("main gate must apply to every PR targeting main");
    if (!Array.isArray(main.success_conditions) || !hasEvery(main.success_conditions, requiredGates)) {
      errors.push("main gate is missing a required native condition");
    }
  }
  if (policy) {
    if (!Array.isArray(policy.if) || !policy.if.includes("base = main")) errors.push("policy regression gate must target main");
    if (!policy.if.some(x => isObject(x) && Array.isArray(x.or) &&
      x.or.includes("files ~= ^\\.mergify\\.yml$") &&
      x.or.includes("files ~= ^tests/automerge_policy\\.test\\.cjs$"))) {
      errors.push("policy regression gate must select policy and regression-test changes");
    }
    if (!Array.isArray(policy.success_conditions) ||
        !policy.success_conditions.includes("check-success = @github-actions/Mergify Policy Regression")) {
      errors.push("policy regression check is required");
    }
  }
  const settings = candidate.merge_protections_settings;
  if (!isObject(settings) || settings.auto_merge_conditions === undefined ||
      !Array.isArray(settings.auto_merge_conditions)) errors.push("auto_merge_conditions list is required");
  if (settings?.post_comment !== false) errors.push("policy status comments must remain disabled");
  const auto = orBranches(settings?.auto_merge_conditions);
  if (auto.length !== 2) errors.push("auto-merge must have exactly ordinary and active-CAR branches");
  const ordinary = auto.find(b => branchConditions(b).includes("-title ~= CAR-"));
  const car = auto.find(b => branchConditions(b).includes("title ~= ^CAR-"));
  if (!ordinary) errors.push("ordinary auto-merge branch missing");
  if (!car) errors.push("active CAR auto-merge branch missing");
  for (const branch of auto) {
    const conditions = branchConditions(branch);
    if (!hasEvery(settings.auto_merge_conditions, [
      "base = main", "-draft", "-conflict", "-from-fork", "#commits-behind = 0"
    ])) errors.push("auto-merge scope must require main, ready, conflict-free, same-repo, current branch");
    for (const condition of conditions) {
      if (typeof condition !== "string") errors.push("nested auto condition must be a string");
      else if (condition.startsWith("files ~= ")) errors.push("positive file selector forbidden");
      else if (/^(?:-?author\b|author-email\b)/.test(condition)) errors.push("author identity forbidden");
    }
    for (const file of protectedExamples) if (allowsFile(branch, file)) errors.push("protected path auto-merge allowed: " + file);
    for (const file of allowedExamples) if (!allowsFile(branch, file)) errors.push("ordinary source blocked: " + file);
  }
  if (ordinary) {
    const c = branchConditions(ordinary);
    if (!hasEvery(c, [
      "-title ~= CAR-", "-title ~= ^JAR-",
      "-head ~= ^(?:feature/jarvis|feature/evo-|docs/evo-|test/evo-|research/|roadmap/|block-)"
    ])) errors.push("ordinary rule must exclude CAR, JARVIS, and legacy roadmap branches");
  }
  if (car && !hasEvery(branchConditions(car), [
    "title ~= ^CAR-", "label = car:active", "-label = car:blocked"
  ])) errors.push("CAR rule must require active queue label and reject blocked CARs");
  if (settings?.auto_merge_conditions?.some(x => typeof x === "string" && /manual-reviewed|automerge:approved/.test(x))) {
    errors.push("manual-only labels must never enable auto-merge");
  }
  if (policySourceHasLegacy(candidate)) errors.push("legacy pull_request_rules or Sentinel references forbidden");
  return errors;
}
function policySourceHasLegacy(candidate) {
  return /pull_request_rules|Ultra Sentinel/i.test(policySource);
}

test("Mergify uses modern Merge Protections and Auto-Merge, not deprecated workflow merge rules", () => {
  assert.deepEqual(violations(config), []);
});
test("every main PR must satisfy current-head, review and native CI gates", () => {
  const main = config.merge_protections.find(x => x.name === "GameHub Ultra main merge gate");
  assert.ok(hasEvery(main.success_conditions, requiredGates));
});
test("policy changes require their dedicated regression check", () => {
  const policy = config.merge_protections.find(x => x.name === "Mergify policy regression");
  assert.ok(policy.if.includes("base = main"));
  assert.ok(policy.success_conditions.includes("check-success = @github-actions/Mergify Policy Regression"));
});
test("auto-merge is limited to ordinary non-CAR and active CAR PRs", () => {
  const branches = orBranches(config.merge_protections_settings.auto_merge_conditions);
  assert.equal(branches.length, 2);
  assert.ok(branches.some(b => branchConditions(b).includes("-title ~= CAR-")));
  assert.ok(branches.some(b => branchConditions(b).includes("title ~= ^CAR-") &&
    branchConditions(b).includes("label = car:active") &&
    branchConditions(b).includes("-label = car:blocked")));
});
test("protected files and mixed changes remain manual-only", () => {
  const branches = orBranches(config.merge_protections_settings.auto_merge_conditions);
  for (const branch of branches) {
    for (const file of protectedExamples) assert.equal(allowsFile(branch, file), false, file);
    for (const file of allowedExamples) assert.equal(allowsFile(branch, file), true, file);
  }
});
test("missing gates fail closed", () => {
  const main = config.merge_protections.find(x => x.name === "GameHub Ultra main merge gate");
  for (const gate of requiredGates) {
    const candidate = structuredClone(config);
    candidate.merge_protections.find(x => x.name === main.name).success_conditions =
      candidate.merge_protections.find(x => x.name === main.name).success_conditions.filter(x => x !== gate);
    assert.notDeepEqual(violations(candidate), [], "accepted missing gate: " + gate);
  }
});
test("the CAR agent carries the active label and never self-authorizes", () => {
  assert.match(agentInstructions, /car:active/);
  assert.match(agentInstructions, /car:blocked/);
  assert.match(agentInstructions, /Fixes #N/);
  assert.match(agentInstructions, /coverage.*90/);
  assert.match(agentInstructions, /No tienes autoridad para fusionar/i);
  assert.match(agentInstructions, /No invoques Codex directamente/i);
  assert.match(agentInstructions, /workflows de revisión ya configurados/i);
  assert.match(agentInstructions, /Nunca uses `automerge:approved`/);
  assert.doesNotMatch(agentInstructions, /Ultra Sentinel/i);
  assert.doesNotMatch(policySource, /pull_request_rules|Ultra Sentinel/i);
});
test("the policy regression workflow publishes a unique named check", () => {
  assert.match(workflowSource, /policy-regression:/);
  assert.match(workflowSource, /name: Mergify Policy Regression/);
});
