"use strict";
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const yaml = require("js-yaml");

const config = yaml.load(fs.readFileSync(path.resolve(".mergify.yml"), "utf8"));
const requiredChecks = ["build", "coverage", "quality"];
const requiredConditions = [
  "base = main", "-draft", "-conflict", "-from-fork",
  "#review-threads-unresolved = 0",
  "#changes-requested-reviews-by = 0",
  "#check-failure = 0", "#check-pending = 0", "#check-stale = 0",
  "#check-cancelled = 0", "#check-timed-out = 0",
  ...requiredChecks.map(name => "check-success = @github-actions/" + name),
];
const allowedExamples = [
  "app/src/main/java/com/cardenaspiero255/gamehubultra/feature/Feature.kt",
  "app/src/test/java/com/cardenaspiero255/gamehubultra/FeatureTest.kt",
];
const protectedExamples = [
  ".mergify.yml", ".github/workflows/android.yml", ".github/agents/carl.agent.md",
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
function mergeRules(candidate) {
  if (!Array.isArray(candidate?.pull_request_rules)) return [];
  return candidate.pull_request_rules.filter(rule =>
    isObject(rule?.actions) && Object.hasOwn(rule.actions, "merge"));
}
function allowsFile(rule, file) {
  const conditions = Array.isArray(rule?.conditions) ? rule.conditions : [];
  const exclusions = conditions.filter(item =>
    typeof item === "string" && item.startsWith("-files ~= "));
  return !exclusions.some(item => {
    try { return new RegExp(item.slice("-files ~= ".length)).test(file); }
    catch { return false; }
  });
}
function violations(candidate) {
  const errors = [];
  if (!isObject(candidate)) return ["invalid root"];
  if (Object.hasOwn(candidate, "extends")) errors.push("extends is forbidden");
  if (Object.hasOwn(candidate, "queue_rules")) errors.push("queue rules are forbidden");
  if (Object.hasOwn(candidate, "merge_protections_settings") ||
      Object.hasOwn(candidate, "merge_protection_settings")) errors.push("implicit auto-merge settings forbidden");
  const rules = mergeRules(candidate);
  if (rules.length !== 1) errors.push("exactly one merge rule required");
  for (const rule of rules) {
    if (!Array.isArray(rule.conditions)) { errors.push("conditions missing"); continue; }
    for (const condition of requiredConditions) {
      if (!rule.conditions.includes(condition)) errors.push("missing condition: " + condition);
    }
    if (!isObject(rule.actions.merge) || rule.actions.merge.method !== "squash" ||
        Object.keys(rule.actions.merge).some(key => key !== "method")) errors.push("merge must be squash only");
    if (Object.hasOwn(rule.actions, "queue") || Object.hasOwn(rule.actions, "review")) {
      errors.push("queue/review actions forbidden");
    }
    for (const condition of rule.conditions) {
      if (typeof condition !== "string") errors.push("non-string condition");
      else if (condition.startsWith("files ~= ")) errors.push("positive file selector forbidden");
      else if (/^(?:-?author\b|author-email\b)/.test(condition)) errors.push("author identity forbidden");
      else if (/^label\b/i.test(condition)) errors.push("label-based authorization forbidden");
    }
    for (const file of protectedExamples) {
      if (allowsFile(rule, file)) errors.push("protected path allowed: " + file);
    }
    for (const file of allowedExamples) {
      if (!allowsFile(rule, file)) errors.push("ordinary source blocked: " + file);
    }
  }
  return errors;
}

test("the live Mergify policy has one fail-closed squash rule", () => {
  assert.deepEqual(violations(config), []);
});
test("all native GameHub gates are required on the current SHA", () => {
  const rule = mergeRules(config)[0];
  for (const check of requiredChecks) {
    assert.ok(rule.conditions.includes("check-success = @github-actions/" + check));
  }
});
test("missing checks, pending checks, unresolved threads and requested changes fail closed", () => {
  for (const condition of requiredConditions) {
    const candidate = structuredClone(config);
    candidate.pull_request_rules[0].conditions =
      candidate.pull_request_rules[0].conditions.filter(item => item !== condition);
    assert.notDeepEqual(violations(candidate), [], "accepted missing safeguard: " + condition);
  }
});
test("privileged paths, account-isolation code and mixed changes are never eligible for Mergify", () => {
  const rule = mergeRules(config)[0];
  for (const file of protectedExamples) assert.equal(allowsFile(rule, file), false, file);
  for (const file of allowedExamples) assert.equal(allowsFile(rule, file), true, file);
});
test("adversarial merge, queue, review, import and identity shortcuts are rejected", () => {
  const candidates = [
    { ...structuredClone(config), extends: null },
    { ...structuredClone(config), queue_rules: [] },
    { ...structuredClone(config), merge_protections_settings: { auto_merge: true } },
    { pull_request_rules: [{ conditions: requiredConditions, actions: { merge: null } }] },
    { pull_request_rules: [{ conditions: requiredConditions, actions: { merge: {} } }] },
    { pull_request_rules: [{ conditions: requiredConditions, actions: { merge: { method: "merge" } } }] },
    { pull_request_rules: [{ conditions: requiredConditions, actions: { merge: { method: "squash" }, review: {} } }] },
    { pull_request_rules: [{ conditions: [...requiredConditions, "author = trusted-bot"], actions: { merge: { method: "squash" } } }] },
    { pull_request_rules: [{ conditions: [...requiredConditions, "label = automerge:approved"], actions: { merge: { method: "squash" } } }] },
  ];
  for (const candidate of candidates) assert.notDeepEqual(violations(candidate), []);
});
