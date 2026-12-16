"use strict";
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const yaml = require("js-yaml");

const config = yaml.load(fs.readFileSync(path.resolve(".mergify.yml"), "utf8"));

// Política aprobada por el propietario único: autofusión habilitada SOLO
// mediante una regla fail-closed. Estas pruebas no dependen de que el archivo
// actual tenga una forma concreta: también rechazan configuraciones
// adversariales (claves null/false, extends, colas, etiquetas persistentes,
// archivos privilegiados, condiciones faltantes, acciones de review que simulan
// aprobación y acciones de merge inseguras).
const required = ["build", "coverage", "Ultra Sentinel Core — own reviewer", "read-only-review"];
const requiredConditions = [
  "base = main",
  "-draft",
  "-conflict",
  "-from-fork",
  "#review-threads-unresolved = 0",
  "#changes-requested-reviews-by = 0",
  "#check-failure = 0",
  "#check-pending = 0",
  "#check-stale = 0",
  "#check-cancelled = 0",
  "#check-timed-out = 0",
  ...required.map(name => "check-success = @github-actions/" + name),
];
const permitted = [
  "app/src/main/java/com/gamehub/Feature.kt",
  "app/src/test/java/com/gamehub/FeatureTest.kt",
  "app/src/androidTest/java/com/gamehub/FeatureTest.kt",
];
const forbidden = [
  ".mergify.yml", ".github/workflows/ci.yml", ".github/workflows/android.yml",
  ".github/workflows/coverage.yml", ".github/agents/carl.agent.md",
  ".github/ISSUE_TEMPLATE/car-agent.yml", ".github/scripts/ultra_sentinel_policy.cjs",
  ".githooks/pre-commit", "supabase/config.toml",
  "supabase/functions/car-autopilot/handler.mjs",
  "supabase/migrations/20261201_claim.sql", "package.json", "package-lock.json",
  "app/src/main/AndroidManifest.xml", "app/src/main/res/xml/network_security_config.xml",
  "app/src/main/java/com/gamehubultra/store/EpicAuthSecurity.kt",
  "app/src/main/java/com/cardenaspiero255/gamehubultra/store/EpicAuthSecurity.kt",
  "app/src/main/java/com/cardenaspiero255/gamehubultra/store/EpicAuthorizationRequestFactory.kt",
  "app/src/main/java/com/gamehubultra/store/EpicAuthorizationRequestFactory.kt",
  "app/src/main/java/com/gamehubultra/store/EpicIntegrationPolicy.kt",
  "app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
  "gradle/wrapper/gradle-wrapper.properties", "gradlew", "gradlew.bat",
  "baseline-profile/build.gradle.kts", "docs/SECURITY.md",
  "control-center/api/github.js", "README.md", "scripts/run.cjs", "tools/helper.py",
];

function isPlainObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function allowsFile(rule, file) {
  const excludes = (Array.isArray(rule?.conditions) ? rule.conditions : [])
    .filter(x => typeof x === "string" && x.startsWith("-files ~= "));
  return !excludes.some(x => new RegExp(x.slice("-files ~= ".length)).test(file));
}

function mergeRulesOf(candidate) {
  const rules = candidate?.pull_request_rules;
  if (!Array.isArray(rules)) return [];
  return rules.filter(rule => isPlainObject(rule?.actions) && Object.hasOwn(rule.actions, "merge"));
}

// Devuelve motivos de violación para una regla que contiene actions.merge.
// Cualquier motivo implica que la regla no puede fusionar automáticamente.
function mergeRuleViolations(rule) {
  const found = [];
  if (!isPlainObject(rule)) return ["invalid rule"];
  if (!Array.isArray(rule.conditions)) return ["conditions must be an array"];
  if (rule.conditions.some(condition => typeof condition !== "string")) {
    found.push("every condition must be a string");
  }
  const conditions = rule.conditions.filter(condition => typeof condition === "string");
  for (const requiredCondition of requiredConditions) {
    if (!conditions.includes(requiredCondition)) found.push("missing condition: " + requiredCondition);
  }
  for (const condition of conditions) {
    if (condition.startsWith("-files ~= ")) {
      try {
        new RegExp(condition.slice("-files ~= ".length));
      } catch {
        found.push("invalid files regex: " + condition);
      }
    }
    if (condition.startsWith("files ~= ")) {
      // Una inclusión positiva de archivos no debe sustituir a las exclusiones.
      found.push("positive files condition is not allowed: " + condition);
    }
  }
  // La autorización nunca puede depender de una etiqueta persistente ni de la
  // identidad del autor: solo de checks verdes y del alcance de archivos.
  for (const condition of conditions) {
    if (/^(?:-?author\b|author-email\b)/.test(condition)) {
      found.push("author-identity condition is not allowed: " + condition);
    }
    if (/automerge|aprobado|approved/i.test(condition) && /^-?label\b/.test(condition)) {
      found.push("persistent approval label is not allowed: " + condition);
    }
  }
  for (const file of forbidden) {
    if (allowsFile(rule, file)) found.push("forbidden file allowed: " + file);
    if (permitted.every(p => allowsFile(rule, p)) && allowsFile(rule, file)) {
      found.push("mixed change with forbidden file allowed: " + file);
    }
  }
  const actions = rule.actions;
  if (Object.hasOwn(actions, "queue")) found.push("queue action is not allowed");
  if (Object.hasOwn(actions, "review")) found.push("review action is not allowed");
  const merge = actions.merge;
  if (!isPlainObject(merge)) {
    found.push("merge action must be an object");
  } else {
    if (merge.method !== "squash") found.push("merge method must be squash");
    for (const key of Object.keys(merge)) {
      if (key !== "method") found.push("unexpected merge option: " + key);
    }
  }
  return found;
}

// Valida la configuración completa. No exige que exista una regla de merge
// (las pruebas de la configuración real sí lo exigen); solo certifica que
// cualquier vía de autofusión presente es segura y que no hay atajos externos.
function policyViolations(candidate) {
  const found = [];
  if (!isPlainObject(candidate)) return ["invalid root configuration"];
  if (Object.hasOwn(candidate, "extends")) {
    found.push("extends: imported policy not verified");
  }
  for (const name of ["merge_protections_settings", "merge_protection_settings"]) {
    if (Object.hasOwn(candidate, name)) found.push(name + ": automatic merge protections setting not allowed");
  }
  if (Object.hasOwn(candidate, "queue_rules")) {
    const queueRules = candidate.queue_rules;
    if (!Array.isArray(queueRules)) {
      found.push("queue_rules: invalid");
    } else {
      for (const [i, queue] of queueRules.entries()) {
        if (!isPlainObject(queue)) found.push("queue_rules[" + i + "]: invalid");
        else if (Object.hasOwn(queue, "autoqueue")) found.push("queue_rules[" + i + "].autoqueue");
      }
    }
  }
  const pullRules = candidate.pull_request_rules ?? [];
  if (!Array.isArray(pullRules)) {
    found.push("invalid pull_request_rules");
    return found;
  }
  for (const [i, rule] of pullRules.entries()) {
    if (!isPlainObject(rule)) {
      found.push("pull_request_rules[" + i + "]: invalid rule");
      continue;
    }
    if (rule.actions === undefined) continue;
    if (!isPlainObject(rule.actions)) {
      found.push("pull_request_rules[" + i + "].actions: invalid");
      continue;
    }
    if (Object.hasOwn(rule.actions, "queue")) {
      found.push("pull_request_rules[" + i + "].actions.queue");
    }
    if (Object.hasOwn(rule.actions, "review")) {
      found.push("pull_request_rules[" + i + "].actions.review");
    }
    if (Object.hasOwn(rule.actions, "merge")) {
      for (const reason of mergeRuleViolations(rule)) {
        found.push("pull_request_rules[" + i + "]: " + reason);
      }
    }
  }
  return found;
}

test("detects merge actions including null and empty options", () => {
  const hasMerge = rule => rule.actions != null && Object.hasOwn(rule.actions, "merge");
  assert.equal(hasMerge({ actions: { merge: null } }), true);
  assert.equal(hasMerge({ actions: { merge: {} } }), true);
  assert.equal(hasMerge({ actions: { merge: { method: "squash" } } }), true);
  assert.equal(hasMerge({ actions: { comment: { message: "ok" } } }), false);
  assert.equal(hasMerge({ actions: {} }), false);
  assert.equal(hasMerge({}), false);
});

test("real policy has exactly one merge rule and passes every fail-closed safeguard", () => {
  const mergeRules = mergeRulesOf(config);
  assert.equal(mergeRules.length, 1, "the real policy must define exactly one merge rule");
  assert.deepEqual(policyViolations(config), []);
  assert.deepEqual(mergeRuleViolations(mergeRules[0]), []);
});

test("auto-merge requires every current-HEAD required check and zero pending or failed checks", () => {
  for (const rule of mergeRulesOf(config)) {
    for (const name of required) {
      assert.ok(rule.conditions.includes("check-success = @github-actions/" + name));
    }
  }
  for (const condition of requiredConditions) {
    const candidate = JSON.parse(JSON.stringify(config));
    candidate.pull_request_rules[0].conditions = candidate.pull_request_rules[0].conditions
      .filter(item => item !== condition);
    assert.notDeepEqual(policyViolations(candidate), [], "missing safeguard was accepted: " + condition);
  }
});

test("auto-merge only permits pure ordinary Android source and regression tests", () => {
  for (const rule of mergeRulesOf(config)) {
    for (const file of permitted) {
      assert.equal(allowsFile(rule, file), true, "ordinary source was blocked: " + file);
    }
    for (const file of forbidden) {
      assert.equal(allowsFile(rule, file), false, "privileged file was allowed: " + file);
      assert.equal(
        permitted.every(p => allowsFile(rule, p)) && allowsFile(rule, file),
        false,
        "mixed change with privileged file was allowed: " + file,
      );
    }
    assert.equal(allowsFile(rule, "app/src/main/java/com/gamehub/Feature.kt"), true);
    assert.equal(allowsFile(rule, ".github/workflows/ci.yml"), false);
  }
});

test("auto-merge never depends on author identity or a persistent approval label", () => {
  for (const rule of mergeRulesOf(config)) {
    for (const condition of rule.conditions) {
      assert.doesNotMatch(condition, /^(?:-?author\b|author-email\b)/);
      assert.doesNotMatch(condition, /^-?label\b/);
    }
  }
});

test("adversarial unsafe merge configurations are rejected", () => {
  const safeRule = JSON.parse(JSON.stringify(config.pull_request_rules[0]));
  const cloneRule = () => JSON.parse(JSON.stringify(safeRule));
  const dangers = [
    ["extends:external", { extends: "other-project", pull_request_rules: [] }],
    ["extends:null", { extends: null, pull_request_rules: [] }],
    ["merge:null", { pull_request_rules: [{ name: "x", conditions: [], actions: { merge: null } }] }],
    ["merge:{}", { pull_request_rules: [{ name: "x", conditions: [], actions: { merge: {} } }] }],
    ["merge:merge method", { pull_request_rules: [{ name: "x", conditions: requiredConditions, actions: { merge: { method: "merge" } } }] }],
    ["queue:null", { pull_request_rules: [{ name: "x", conditions: [], actions: { queue: null } }] }],
    ["queue:{}", { pull_request_rules: [{ name: "x", conditions: [], actions: { queue: {} } }] }],
    ["mixed actions", { pull_request_rules: [{ name: "x", conditions: [], actions: { comment: { message: "hi" }, queue: null, merge: null } }] }],
    ["queue in disabled rule", { pull_request_rules: [{ name: "x", disabled: { reason: "paused" }, conditions: [], actions: { queue: null } }] }],
    ["auto_merge_conditions:true", { merge_protections_settings: { auto_merge_conditions: true } }],
    ["auto_merge_conditions:null", { merge_protections_settings: { auto_merge_conditions: null } }],
    ["auto_merge:legacy", { merge_protections_settings: { auto_merge: true } }],
    ["auto_merge:singular settings", { merge_protection_settings: { auto_merge: true } }],
    ["merge_protections_settings:null", { merge_protections_settings: null }],
    ["queue_rules.autoqueue:true", { queue_rules: [{ name: "q", queue_conditions: [], autoqueue: true }] }],
    ["queue_rules.autoqueue:null", { queue_rules: [{ name: "q", queue_conditions: [], autoqueue: null }] }],
    ["queue_rules.autoqueue:false", { queue_rules: [{ name: "q", queue_conditions: [], autoqueue: false }] }],
    ["merge rule with label-only authorization", { pull_request_rules: [{ name: "x", conditions: ["label = automerge:approved"], actions: { merge: { method: "squash" } } }] }],
    ["merge rule without file exclusions", { pull_request_rules: [{ ...cloneRule(), conditions: cloneRule().conditions.filter(c => !c.startsWith("-files ~= ")) }] }],
    ["merge rule with mixed allowed files", { pull_request_rules: [{ ...cloneRule(), conditions: cloneRule().conditions.map(c => c === "-files ~= ^\\.github/" ? "-files ~= ^never-matches$" : c) }] }],
    ["merge rule with positive files condition", { pull_request_rules: [{ ...cloneRule(), conditions: [...cloneRule().conditions, "files ~= ^app/"] }] }],
    ["merge rule with author condition", { pull_request_rules: [{ ...cloneRule(), conditions: [...cloneRule().conditions, "author = cardenaspiero255-lang"] }] }],
    ["review:APPROVE", { pull_request_rules: [{ name: "x", conditions: [], actions: { review: { type: "APPROVE" } } }] }],
    ["merge plus review:APPROVE", { pull_request_rules: [{ name: "x", conditions: requiredConditions, actions: { merge: { method: "squash" }, review: { type: "APPROVE" } } }] }],
    ["invalid roots", null], ["array root", []],
    ["invalid rules", { pull_request_rules: "invalid" }],
    ["invalid queue rules", { queue_rules: {} }],
    ["invalid actions", { pull_request_rules: [{ name: "x", actions: null }] }],
  ];
  for (const [name, candidate] of dangers) {
    assert.notDeepEqual(policyViolations(candidate), [], name + " escaped the guard");
  }
});

test("benign comment and manual-only queue configurations are not flagged", () => {
  const safe = yaml.load(yaml.dump({
    pull_request_rules: [{ name: "comment", conditions: ["base = main"], actions: { comment: { message: "ok" } } }],
    queue_rules: [{ name: "manual", queue_conditions: ["label = manual"] }],
  }));
  assert.deepEqual(policyViolations(safe), []);
});


test("Mergify review actions that can fake approval are rejected", () => {
  const reviewed = JSON.parse(JSON.stringify(config));
  reviewed.pull_request_rules[0].actions.review = { type: "APPROVE" };
  assert.notDeepEqual(policyViolations(reviewed), []);
  assert.ok(
    mergeRuleViolations(mergeRulesOf(reviewed)[0]).some(reason => reason.includes("review action")),
  );
});

test("Ultra Sentinel own reviewer has a trusted pull_request fallback",()=>{
  const source=fs.readFileSync(path.resolve(".github/workflows/ultra-sentinel-auto-review.yml"),"utf8");
  assert.match(source,/^  pull_request:\s*$/m);
  assert.match(source,/ref:\s*\$\{\{\s*github\.event\.repository\.default_branch\s*\}\}/);
  assert.match(source,/permissions:[\s\S]*?contents:\s*read[\s\S]*?pull-requests:\s*read[\s\S]*?actions:\s*read/);
  assert.doesNotMatch(source,/contents:\s*write|pull-requests:\s*write|actions:\s*write/);
  assert.doesNotMatch(source,/ref:\s*\$\{\{\s*github\.event\.pull_request\.head\.sha\s*\}\}/);
});
