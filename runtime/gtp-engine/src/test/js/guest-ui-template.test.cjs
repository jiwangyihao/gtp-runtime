'use strict';

const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {resolve} = require('node:path');
const test = require('node:test');
const {Script} = require('node:vm');

const BUFFER_LIMIT = 4 * 1024 * 1024;
const WORK_LIMIT = 4 * 1024 * 1024;
const assetPath = resolve(__dirname, '../../main/assets/translation/guest-ui.js');
const asset = readFileSync(assetPath, 'utf8');
const first = asset.indexOf('  let dictionary;');
const last = asset.indexOf('  function text(node) {', first);
assert.ok(first >= 0 && last > first, 'the asset must contain its pure template helpers');

// Execute the actual asset helpers, without a replacement matcher, DOM simulation,
// or a production-only test export. The byte accounting wraps real typed arrays.
const helpers = new Script(`(function () {
${asset.slice(first, last)}
return {
  compile: compileTemplate,
  match: matchTemplate,
  translate: translation,
  configure(rows, exact = Object.create(null)) {
    dictionary = exact;
    templates = rows.map(compileTemplate);
  }
};
})()`, {filename: assetPath});

function harness() {
  const allocations = {bytes: 0, count: 0};
  class AccountedBytes extends Uint8Array {
    constructor(length) {
      assert.ok(Number.isSafeInteger(length) && length >= 0, 'invalid buffer length');
      assert.ok(length <= BUFFER_LIMIT - allocations.bytes,
          'matcher allocated beyond the shared buffer budget');
      super(length);
      allocations.bytes += length;
      allocations.count++;
    }
  }
  const api = helpers.runInNewContext({Uint8Array: AccountedBytes});
  return {...api, allocations};
}

function adjacentSlots(count) {
  const source = Array.from({length: count}, (_, index) => `{n${index}}`).join('');
  return {source, target: source};
}

const wideTemplate = adjacentSlots(5000);
const wideInput = '7'.repeat(100000);

test('ASCII captures retain zeros, greedy adjacent slots and target reordering', () => {
  const h = harness();
  h.configure([{source: '{left}{right}', target: '{right}/{left}'}]);
  assert.equal(h.translate('00123'), '3/0012');
  assert.equal(h.translate('１２'), null);
  assert.equal(h.translate('١٢'), null);
  h.configure([{source: 'x{a}1{b}!', target: '{b}/{a}'}]);
  assert.equal(h.translate('x12134!'), '34/12');
});

test('equal-priority conflicts remain suppressed and higher priority resolves them', () => {
  const h = harness();
  const rows = [
    {source: '{first}', target: 'first {first}', priority: 0},
    {source: '{second}', target: 'second {second}', priority: 0}
  ];
  h.configure(rows);
  assert.equal(h.translate('07'), null);
  h.configure([...rows, {source: '{number}', target: 'higher {number}', priority: 1}]);
  assert.equal(h.translate('07'), 'higher 07');
});

test('exact work and allocation boundaries allow a complete match', () => {
  const h = harness();
  const budget = {bytes: 24, work: 40};
  const result = h.match(h.compile({source: '{a}{b}', target: '{b}/{a}'}), '123', budget);
  assert.deepEqual(Array.from(result), ['123', '12', '3']);
  assert.equal(budget.bytes, 0);
  assert.equal(budget.work, 0);
  assert.equal(h.allocations.bytes, 24);
  assert.equal(h.allocations.count, 6);
});

test('one byte below the required allocation rejects before allocating', () => {
  const h = harness();
  const result = h.match(h.compile({source: '{a}{b}', target: '{a}{b}'}),
      '123', {bytes: 23, work: 40});
  assert.equal(result, undefined);
  assert.equal(h.allocations.count, 0);
});

test('one work unit below the required scan rejects before allocating', () => {
  const h = harness();
  const result = h.match(h.compile({source: '{a}{b}', target: '{a}{b}'}),
      '123', {bytes: 24, work: 39});
  assert.equal(result, undefined);
  assert.equal(h.allocations.count, 0);
});

test('the 4 MiB buffer boundary is enforced independently of the work budget', () => {
  const h = harness();
  const input = '7'.repeat(BUFFER_LIMIT / 4 - 1);
  const result = h.match(h.compile({source: '{n}', target: '{n}'}), input,
      {bytes: BUFFER_LIMIT, work: Number.MAX_SAFE_INTEGER});
  assert.equal(result[1], input);
  assert.equal(h.allocations.bytes, BUFFER_LIMIT);
});

test('one input unit above the 4 MiB allocation boundary allocates nothing', () => {
  const h = harness();
  const input = '7'.repeat(BUFFER_LIMIT / 4);
  assert.equal(h.match(h.compile({source: '{n}', target: '{n}'}), input,
      {bytes: BUFFER_LIMIT, work: Number.MAX_SAFE_INTEGER}), undefined);
  assert.equal(h.allocations.count, 0);
});

test('5000 legal adjacent slots and 100000 digits allocate no matcher buffers', () => {
  const h = harness();
  h.configure([wideTemplate]);
  assert.equal(h.translate(wideInput), undefined);
  assert.equal(h.allocations.bytes, 0);
  assert.equal(h.allocations.count, 0);
});

test('all candidate templates share the same work and allocation budgets', () => {
  const h = harness();
  h.configure(Array.from({length: 12}, () => ({source: '{n}', target: 'value {n}'})));
  assert.equal(h.translate(wideInput), undefined);
  const completed = Math.floor(WORK_LIMIT / (6 * (wideInput.length + 1)));
  assert.equal(h.allocations.count, completed * 4);
  assert.equal(h.allocations.bytes, completed * 4 * (wideInput.length + 1));
  assert.ok(h.allocations.bytes <= BUFFER_LIMIT);
});

test('literal comparison work is charged in addition to position scans', () => {
  const h = harness();
  const template = h.compile({source: '{a}' + '7'.repeat(1000) + '{b}', target: '{a}/{b}'});
  const budget = {bytes: BUFFER_LIMIT, work: 200000};
  assert.equal(h.match(template, '7'.repeat(10000), budget), undefined);
  assert.ok(h.allocations.count > 0, 'this case must enter matching before exhausting work');
  assert.ok(budget.work < 1000);
  assert.ok(h.allocations.bytes <= BUFFER_LIMIT);
});

for (const priority of [1, 2]) {
  test(`an unchecked priority-${priority} candidate cannot expose an earlier priority-1 result`, () => {
    const h = harness();
    h.configure([
      {source: '{n}', target: 'selected {n}', priority: 1},
      {...wideTemplate, priority}
    ]);
    assert.equal(h.translate(wideInput), undefined);
    assert.ok(h.allocations.count > 0);
    assert.ok(h.allocations.bytes <= BUFFER_LIMIT);
  });
}

test('a lower-priority candidate need not consume budget after a winner', () => {
  const h = harness();
  h.configure([
    {source: '{n}', target: 'selected {n}', priority: 1},
    {...wideTemplate, priority: 0}
  ]);
  assert.equal(h.translate(wideInput), 'selected ' + wideInput);
  assert.equal(h.allocations.count, 4);
});

test('exact dictionary matches do not enter template matching', () => {
  const h = harness();
  h.configure([wideTemplate], {[wideInput]: 'exact'});
  assert.equal(h.translate(wideInput), 'exact');
  assert.equal(h.allocations.count, 0);
});
