'use strict';
// Run from Node. Exercise the prototype's actual state transitions without a browser.
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../prototype/app.js'), 'utf8');
const entry = '  applyQuery();';
if (!source.includes(entry)) throw Error('Prototype entry changed');
for (const [steps, expected] of [
  ['lamp follow', 'REPAIR/FOLLOWED_UP'],
  ['lamp fixed', ''],
  ['lamp follow fixed', ''],
  ['lamp follow deny', ''],
  ['fall lamp fixed', 'URGENT/OPEN'],
  ['lamp fall deny', 'URGENT/OPEN'],
]) {
  const context = {
    document: { getElementById: () => ({dataset:{}}), querySelectorAll: () => [], addEventListener() {} },
    setTimeout() {}, steps
  };
  vm.runInNewContext(source.replace(entry, `
    state.reminders = [];
    state.listening = true;
    for (const step of steps.split(' ')) {
      if (step === 'follow') followUp(state.reminders[0].id);
      else applySample(step);
    }
    globalThis.result = state.reminders.map(r => r.category + '/' + r.status).join(',');
  `), context);
  const ok = context.result === expected;
  if (!ok) process.exitCode = 1;
  console.log(ok ? 'PASS' : 'FAIL', steps, 'expected', expected || 'empty', 'actual', context.result || 'empty');
}
