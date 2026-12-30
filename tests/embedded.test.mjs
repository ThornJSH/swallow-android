// Join the modules exactly like SkydiveCalls.kt does for the engine in the app.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFileSync} from 'node:fs';

const asset = name => readFileSync(new URL('../kernel/runtime/skydive/' + name, import.meta.url), 'utf8');
const order = /listOf\(([^)]*)\)\.joinToString\("\\n"\) \{ name/.exec(readFileSync(
  new URL('../kernel/service/src/inc/fun/joyride/skydive/SkydiveCalls.kt', import.meta.url), 'utf8'))[1]
  .split(',').map(name => name.trim().replaceAll('"', ''));
export const source = 'const timing = ' + asset('timing.json') + ';\n' + order.map(name => asset(name + '.mjs').split('\n')
  .filter(line => !line.startsWith('import ')).map(line => line.replace(/^export /, '')).join('\n')).join('\n') + '\nvoid 0;';

test('the joined program runs a whole session through its native bridge', async () => {
  let message = '', serial = 0;
  const limits = [], logged = [], directs = [], sent = [], ends = [], captures = [], gates = [], cues = [], dispatched = [], timers = new Map();
  let active = 0;
  const context = vm.createContext({
    randomUUID:() => 'id' + ++serial, takeMessage:() => message, activate:() => { active++; },
    endCall:code => ends.push(code), sendMessage:text => sent.push(JSON.parse(text)), reopen() {},
    modelSwitched() {}, limitReached:kind => limits.push(kind), logAction:(...entry) => logged.push(entry),
    runDirect:(id, name, args) => directs.push({id, name, args:JSON.parse(args)}), speechGate:state => gates.push(state), showCue:kind => cues.push(kind), showBusy(value) { assert.equal(typeof value, 'boolean'); },
    showAwake() {}, showAnswer() {}, chirp() {}, isSpeaking:() => false, voiced:() => false,
    captureFrame:ms => captures.push(ms), alarm:(id, ms) => timers.set(id, ms), cancelAlarm:id => timers.delete(id),
    dispatch:(id, method, params) => dispatched.push({id, method, params:JSON.parse(params)}),
  });
  vm.runInContext(source, context);
  const post = async (type, value, id = 0) => {
    message = JSON.stringify({type, value, id});
    vm.runInContext('pump()', context);
    for (let i = 0; i < 20; i++) await new Promise(r => setImmediate(r));
  };
  const reply = () => { const d = dispatched.at(-1); return post('reply', true, d.id); };
  await post('start', {model:'gemini-3.8-live', voice:'Kore', task:''});
  await post('open');
  assert.equal(sent[0].setup.model, 'models/gemini-3.8-live');
  await post('event', {setupComplete:{}});
  assert.equal(active, 1);
  const picture = stamp => post('frame', {input_window:1, frame_id:stamp, input_video_capture_ntp_ms:stamp, width:640, height:1408});
  await picture(Date.now() - 2000);
  await post('event', {toolCall:{functionCalls:[{id:'c1', name:'click', args:{x:500, y:500}}]}});
  assert.equal(dispatched.at(-1).method, 'skydive_cursor');
  await reply();
  assert.equal(dispatched.at(-1).method, 'click');
  await reply();
  assert.deepEqual(captures, [600]);
  await picture(Date.now() + 700);
  assert.equal(sent.at(-1).toolResponse.functionResponses[0].response.result, 'ok');
  // The model chooses silence with task_done. What it says after that is dropped.
  assert.deepEqual(gates, []);
  await post('event', {toolCall:{functionCalls:[{id:'c2', name:'task_done'}]}});
  assert.deepEqual(gates, ['hold']);
  await post('event', {serverContent:{sound:true, outputTranscription:{text:'카메라를 켰습니다.'}}});
  await post('event', {serverContent:{turnComplete:true}});
  assert.deepEqual(gates, ['hold', 'drop', 'play']);
  assert.deepEqual(cues, ['thinking', 'done']);
  assert.notEqual(dispatched.at(-1).method, 'skydive_label');
  await post('closed', {category:'key'});
  assert.deepEqual(ends, ['GEMINI_KEY']);
});

test('the joined program points at a place and goes on when the user pressed it', async () => {
  let message = '', serial = 0;
  const sent = [], ends = [], captures = [], directs = [], logged = [], timers = new Map();
  const context = vm.createContext({
    randomUUID:() => 'id' + ++serial, takeMessage:() => message, activate() {}, endCall:code => ends.push(code), sendMessage:text => sent.push(JSON.parse(text)),
    reopen() {}, modelSwitched() {}, limitReached() {}, logAction(...entry) { assert.deepEqual(entry.map(part => typeof part), ['string', 'string', 'number']); logged.push(entry); }, speechGate() {}, showCue() {}, showBusy() {}, showAwake() {}, showAnswer() {}, chirp() {}, isSpeaking:() => false, voiced:() => false, captureFrame:ms => captures.push(ms),
    runDirect:(id, name, args) => directs.push({id, name, args:JSON.parse(args)}), alarm:(id, ms) => timers.set(id, ms), cancelAlarm:id => timers.delete(id), dispatch() {},
  });
  vm.runInContext(source, context);
  const post = async (type, value, id = 0) => {
    message = JSON.stringify({type, value, id});
    vm.runInContext('pump()', context);
    for (let i = 0; i < 20; i++) await new Promise(r => setImmediate(r));
  };
  const picture = stamp => post('frame', {input_window:1, frame_id:stamp, input_video_capture_ntp_ms:stamp, width:640, height:1408});
  await post('start', {model:'gemini-3.8-live', voice:'Kore', task:'', teach:true});
  await post('open');
  await post('event', {setupComplete:{}});
  await picture(Date.now() - 2000);
  await post('event', {toolCall:{functionCalls:[{id:'p1', name:'point_to', args:{instruction:'여기요', text:'추가', which:1}}]}});
  assert.equal(directs.at(-1).name, 'teach_point');
  await post('reply', {code:'ok', careful:false}, directs.at(-1).id);
  assert.equal(sent.at(-1).toolResponse.functionResponses[0].response.result, 'ok');
  await post('lesson', 'pressed');
  await picture(Date.now() + 5000);
  assert.match(JSON.stringify(sent.at(-1)), /짚어 준 곳을 눌렀습니다/);
  assert.deepEqual(logged.at(-1), ['user_touch', 'pressed', 0]);
  assert.deepEqual(ends, []);
});

test('nothing in the joined program hides a function of the phone', () => {
  const names = [...readFileSync(new URL('../kernel/service/src/inc/fun/joyride/skydive/SkydiveCalls.kt', import.meta.url), 'utf8')
    .matchAll(/engine\.function\("(\w+)"\)/g)].map(found => found[1]);
  assert.ok(names.length > 15);
  const context = vm.createContext(Object.fromEntries(names.map(name => [name, () => {}])));
  vm.runInContext(source, context);
  // All modules share one scope, so a text called like a function of the phone would be called in its place.
  for (const name of names) assert.equal(vm.runInContext(`typeof ${name} === 'function' && ${name} === globalThis.${name}`, context), true, name);
});

test('the joined program rests, stays away from other people and hears its name', async () => {
  let message = '', serial = 0, clock = 1e6, chirps = 0;
  const sent = [], ends = [], awake = [], logged = [], dispatched = [], directs = [], timers = new Map();
  const context = vm.createContext({
    randomUUID:() => 'id' + ++serial, takeMessage:() => message, activate() {}, endCall:code => ends.push(code), sendMessage:text => sent.push(JSON.parse(text)),
    reopen() {}, modelSwitched() {}, limitReached() {}, logAction(...entry) { assert.deepEqual(entry.map(part => typeof part), ['string', 'string', 'number']); logged.push(entry.slice(0, 2).join(' ')); },
    speechGate() {}, showCue() {}, showBusy() {}, showAwake(value) { assert.equal(typeof value, 'boolean'); awake.push(value); }, showAnswer() {}, chirp() { chirps++; }, isSpeaking:() => false, voiced:() => false,
    captureFrame() {}, runDirect:(id, name) => directs.push(name), alarm:(id, ms) => timers.set(id, clock + ms), cancelAlarm:id => timers.delete(id), dispatch:(id, method) => dispatched.push(method),
    clock:() => clock,
  });
  vm.runInContext(source + '\nDate.now = () => clock();', context);
  const post = async (type, value, id = 0) => {
    message = JSON.stringify({type, value, id});
    vm.runInContext('pump()', context);
    for (let i = 0; i < 20; i++) await new Promise(r => setImmediate(r));
  };
  const pass = async ms => {
    for (const end = clock + ms;;) {
      const [id, at] = [...timers].sort((a, b) => a[1] - b[1])[0] ?? [];
      if (!id || at > end) { clock = end; return; }
      clock = Math.max(clock, at); timers.delete(id); await post('alarm', undefined, id);
    }
  };
  await post('start', {model:'gemini-3.8-live', voice:'Kore', task:'', byName:true});
  await post('open');
  await post('event', {setupComplete:{}});
  await post('wake');
  await pass(10_000);
  assert.deepEqual([ends, awake], [[], [true]]);
  await pass(10_000);
  assert.deepEqual([awake.at(-1), logged], [false, ['rest ok']]);
  await post('event', {serverContent:{inputTranscription:{text:'내일 몇 시에 와?'}}});
  await post('event', {toolCall:{functionCalls:[{id:'n1', name:'go_home'}]}});
  await pass(3000);
  assert.deepEqual([directs, dispatched, chirps], [[], [], 0]);
  assert.match(sent.at(-1).toolResponse.functionResponses[0].response.error, /called you by name/);
  await post('event', {serverContent:{inputTranscription:{text:'제비야'}}});
  assert.deepEqual([chirps, awake.at(-1), logged.at(-1)], [1, true, 'called name']);
  assert.deepEqual(ends, []);
});
