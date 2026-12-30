// The emulator check itself: does it fail when something in it did not work?
import test from 'node:test';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {chmodSync, cpSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {steps, verdict} from './phone-verdict.mjs';
import {stepProblem} from '../kernel/runtime/skydive/steps.mjs';

const here = new URL('.', import.meta.url).pathname;
const only = (name, text) => asked => { if (asked !== name) throw Error('missing'); return text; };

// What a run in which everything works writes down.
const codes = ['has_text','several','offscreen','disabled','covered','not_found','declined','unsettled','stopped'];
const say = want => want === 'ok' ? 'ok' : [...codes.map(code => 'Not executed. ' + stepProblem(code).why), 'This app stays away from that.'].find(why => want.test(why));
function goodRun(change = {}) {
  let at = 30;
  const out = ['0.0 listening'], line = (kind, more = '') => out.push(`${(at += .1).toFixed(1)} 1 gemini-3.8-live ${kind} ${more}`);
  for (const [name, want] of steps) {
    line('begin', name);
    line('call', 'do_steps');
    const result = change[name] ?? say(want);
    if (name.startsWith('stop')) { at += 2; out.push(`${at.toFixed(1)} mark stop pictures=9 sound=9`); }
    line('picture', '39 KB');
    if (result) line('answer', JSON.stringify([['f1-1', 'do_steps', result, '']]));
    line('did', name);
  }
  line('scene-over');
  return out.join('\n');
}

test('a run in which every scene worked passes', () => {
  assert.deepEqual(verdict('steps', only('fake-new-steps.txt', goodRun())), []);
});

test('the run of 0.8.0 that was called a success fails, and says why', () => {
  // The log of 24 December 2026. The search in the settings gave up, and a button of the test page lay outside the screen.
  const found = verdict('steps', only('fake-new-steps.txt', readFileSync(here + 'recorded/steps-0.8.0.txt', 'utf8')));
  assert.ok(found.some(line => /settings-search answered .*not on the screen now/.test(line)), found.join('\n'));
  assert.ok(found.some(line => /wait-for answered .*outside the visible part/.test(line)), found.join('\n'));
  // Nothing that worked is blamed. Scenes that came later were not in it.
  assert.deepEqual(found.filter(line => !/never began/.test(line)).length, 2);
});

test('one scene that gives up, answers something else or never answers is enough to fail', () => {
  for (const [name, want] of steps) {
    const found = verdict('steps', only('fake-new-steps.txt', goodRun({[name]:want === 'ok' ? 'Not executed. The phone could not do it.' : 'ok'})));
    assert.equal(found.length, steps.filter(s => s[0] === name).length, name);
    assert.ok(found.every(line => line.includes(name)));
  }
  assert.match(verdict('steps', only('fake-new-steps.txt', goodRun({'settings-search':''})))[0], /settings-search answered nothing/);
});

test('a stop that takes long and a wait without an end fail', () => {
  const slow = goodRun().split('\n');
  const at = slow.findIndex(line => line.endsWith('begin stop-late'));
  const answer = slow.findIndex((line, i) => i > at && line.includes(' answer '));
  slow[answer] = slow[answer].replace(/^\S+/, '900.0');
  assert.match(verdict('steps', only('fake-new-steps.txt', slow.join('\n')))[0], /stop-late did not stop at once/);
});

test('being called by name passes only when the talk before the name did nothing', () => {
  const run = second => ['0.0 listening', '9.0 mark go pictures=8 sound=200',
    ...[['go_home','ok'], ['task_done','ok'], ['go_home',second], ['go_home','ok'], ['task_done','ok'], ['go_home','ok'],
      ['do_steps','Steps 1 to 1 were done. Stopped by the user with a button on the phone.'], ['task_done','ok']]
      .flatMap(([name, result], i) => [`${10 + i}.0 1 gemini-3.8-live answer ${JSON.stringify([['f', name, result, '']])}`,
        ...(i === 2 ? ['50.0 mark go pictures=30 sound=900'] : [])]), '99.0 1 gemini-3.8-live scene-over '].join('\n');
  const refused = 'Not done. Nobody called you by name, so people near the phone were talking to each other.';
  assert.deepEqual(verdict('call', only('fake-new-call.txt', run(refused))), []);
  assert.match(verdict('call', only('fake-new-call.txt', run('ok')))[0], /call 2, go_home, answered "ok"/);
});

test('writing passes only when a stored way changed nothing about the question before sending', () => {
  const run = (first, shown = 3) => {
    let at = 30;
    const line = (kind, more = '') => `${++at}.0 1 gemini-3.8-live ${kind} ${more}`;
    const mark = (name, pictures) => `${++at}.0 mark ${name} pictures=${pictures} sound=0`;
    const letter = words => [line('picture', '40 KB'), line('text', words)];
    const answer = (name, result) => line('answer', JSON.stringify([['f', name, result, '']]));
    const newer = 'Not done, because the user has just written something new, which comes next.';
    return ['0.0 listening', line('ways', 'told'), mark('open', 3), mark('still-open', shown), ...letter('send'), answer('do_steps', first), mark('pictures-again', 6),
      ...letter('wait'), answer('do_steps', newer), ...letter('stop'), answer('go_home', newer), ...letter('keep'), answer('change_ways', 'ok'), line('scene-over')].join('\n');
  };
  const no = 'Not executed. ' + stepProblem('declined').why;
  assert.deepEqual(verdict('write', only('fake-new-write.txt', run(no))), []);
  assert.match(verdict('write', only('fake-new-write.txt', run('ok')))[0], /call 1, do_steps, answered "ok"/);
  assert.match(verdict('write', only('fake-new-write.txt', run(no, 5)))[0], /while the box was open/);
});

test('a part that wrote nothing, or that does not exist, is no success', () => {
  for (const part of ['steps','direct','menu','teach','private','live','call','write']) assert.ok(verdict(part, () => { throw Error('missing'); }).length > 1, part);
  for (const part of ['step', '', undefined, 'toString']) assert.match(verdict(part, () => '')[0], /nothing was checked/);
});

test('phone-check.sh ends with an error when it could check nothing', () => {
  const folder = mkdtempSync(join(tmpdir(), 'phone-check-')), tools = join(folder, 'tools');
  mkdirSync(tools);
  cpSync(here, join(folder, 'tests'), {recursive:true});
  // A phone that never answers, and no waiting for it.
  for (const name of ['adb','sleep','curl','timeout']) { writeFileSync(join(tools, name), '#!/bin/sh\n'); chmodSync(join(tools, name), 0o755); }
  const run = spawnSync('sh', ['tests/phone-check.sh', 'steps'], {cwd:folder, env:{...process.env, PATH:tools + ':' + process.env.PATH}, encoding:'utf8'});
  assert.equal(run.status, 1, run.stdout + run.stderr);
  assert.match(run.stdout, /== steps FAILED\nthere was no app to check/);
});
