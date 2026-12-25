// The voice comparison gives the same numbers as the published CAM++ model. recorded/voiceprint.json holds what that
// model said about the made-up sounds below, calculated with ONNX Runtime from the original weights.
import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync, spawnSync} from 'node:child_process';
import {mkdtempSync, readFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {sounds} from './voiceprint-sounds.mjs';

const here = path => new URL(path, import.meta.url).pathname;
const compiler = ['cc','gcc','clang'].find(name => spawnSync(name, ['--version']).status === 0);
const skip = compiler ? false : 'no C compiler here';
const program = join(mkdtempSync(join(tmpdir(), 'voiceprint-')), 'check');
if (compiler) execFileSync(compiler, ['-O3','-ffast-math','-Wall','-Wextra','-Werror','-o',program,here('./voiceprint-check.c'),'-lm']);
const describe = pcm => execFileSync(program, [here('../app/src/main/assets/voice/voiceprint.bin')], {input:[...pcm].join('\n'), encoding:'utf8'}).trim();

test('the comparison agrees with the published model', {skip}, () => {
  const recorded = JSON.parse(readFileSync(here('./recorded/voiceprint.json'), 'utf8'));
  for (const [name, pcm] of Object.entries(sounds)) {
    const mine = describe(pcm).split('\n').map(Number);
    assert.equal(mine.length, 192);
    assert.ok(Math.abs(mine.reduce((sum, x) => sum + x * x, 0) - 1) < 1e-3);
    const alike = mine.reduce((sum, x, i) => sum + x * recorded[name][i], 0);
    assert.ok(alike > .98, `${name}: ${alike}`);
  }
});

test('a sound that is too short says nothing', {skip}, () => {
  assert.equal(describe(sounds.low.slice(0, 3000)), 'short');
  assert.equal(describe([]), 'short');
});
