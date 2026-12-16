'use strict';
const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const workflow=fs.readFileSync(path.resolve(__dirname,'../workflows/ultra-sentinel-core-check.yml'),'utf8');
const matrix=fs.readFileSync(path.resolve(__dirname,'ultra_sentinel_150k_unique_matrix.test.cjs'),'utf8');
const shards=require('./ultra_sentinel_core_shards.cjs');
test('Core gate requires 150k executed checks across exactly 15 independent shards',()=>{
 assert.match(workflow,/CORE_MIN_TESTS:\s*['"]?500000/);
 assert.match(workflow,/fail-fast:\s*false/);
 assert.match(workflow,/max-parallel:\s*4/);
 for(let i=0;i<13;i++)assert.match(workflow,new RegExp('m'+String(i).padStart(2,'0')));
 assert.match(workflow,/\bb0\b/);
 assert.match(workflow,/\bb1\b/);
 assert.match(workflow,/ultra_sentinel_core_shards\.cjs run-env/);
 assert.match(workflow,/ultra_sentinel_core_shards\.cjs aggregate/);
 assert.match(workflow,/needs:\s*\[core-shard\]/);
 assert.match(workflow,/download-artifact@[a-f0-9]{40}/);
 assert.equal(shards.SHARD_COUNT,15);
 assert.equal(shards.MATRIX_CASES,500500);
 assert.equal(shards.MINIMUM,500000);
 assert.equal(shards.BASELINE_B0_TESTS,10242);
 // 11 newly registered Post-CI state tests are executed in the b1 baseline.
 const postCiStateTests=fs.readFileSync(path.resolve(__dirname,'ultra_sentinel_post_ci_state.test.cjs'),'utf8');
 assert.equal((postCiStateTests.match(/^test\(/gm)||[]).length,11);
 // All eight CAR-29 PR247 authorization regressions remain registered:
 // a stale SHA or self-review may never disappear behind a lower test count.
 const pr247AuthTests=fs.readFileSync(path.resolve(__dirname,
  'ultra_sentinel_pr247_auth.test.cjs'),'utf8');
 assert.equal((pr247AuthTests.match(/^test\(/gm)||[]).length,8);
 const ownerConsentTests=fs.readFileSync(path.resolve(__dirname,
  'ultra_sentinel_pr247_owner_consent.test.cjs'),'utf8');
 assert.equal((ownerConsentTests.match(/^test\(/gm)||[]).length,7);
 // CAR-58 adds one independent workflow-source review regression to b1.
 assert.equal(shards.BASELINE_B1_TESTS,11802+11+8+7+1);
 assert.match(workflow,/\.github\/sentinel-fixtures\/\*\*/);
 const selfReview=fs.readFileSync(path.resolve(__dirname,'../workflows/ultra-sentinel-self-review.yml'),'utf8');
 assert.equal(selfReview.split(".github/sentinel-fixtures/**").length-1,2);

});
test('Each matrix shard selects only its own 10k cases and shard zero verifies all unique SHA inputs',()=>{
 assert.match(matrix,/SENTINEL_MATRIX_SHARD/);
 assert.match(matrix,/shardStart\s*=\s*sharded/);
 assert.match(matrix,/index=shardStart;index<shardEnd/);
 assert.match(matrix,/shardIndex===0/);
 assert.match(matrix,/hashes\.has\(fingerprint\)/);
 assert.equal(shards.EXTRA_CASES_PER_SHARD,28500);
 const extra=fs.readFileSync(path.resolve(__dirname,'ultra_sentinel_500k_advanced_matrix.test.cjs'),'utf8');
 assert.match(extra,/seen\.has\(fingerprint\)/);
});
test('Core gate never hides skipped, failed or incomplete reports',()=>{
 assert.match(workflow,/if:\s*always\(\)/);
 assert.match(workflow,/sentinel-core-report-/);
 assert.match(workflow,/merge-multiple:\s*true/);
 assert.match(workflow,/SENTINEL_MATRIX_RESULT:/);
 assert.match(workflow,/SENTINEL_SHARD_ID:/);
 assert.doesNotMatch(workflow,/run[^\n]*\$\{\{ matrix\.id \}\}/);
 const code=fs.readFileSync(path.resolve(__dirname,'ultra_sentinel_core_shards.cjs'),'utf8');
 assert.match(code,/c\.fail!==0/);
 assert.match(code,/c\.skipped!==0/);
 assert.match(code,/c\.todo!==0/);
 assert.match(code,/report\.sha!==sha/);
 assert.match(code,/tests<MINIMUM/);
});
