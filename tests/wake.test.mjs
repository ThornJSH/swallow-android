// Being called by name: what counts as the name, and that nothing happens before it was heard.
import {test, mock} from 'node:test';
import assert from 'node:assert/strict';
import {CALLED_LATE, NOT_CALLED, isCall, nameListener} from '../kernel/runtime/skydive/wake.mjs';
import {geminiSession, setupMessage} from '../kernel/runtime/skydive/gemini.mjs';
import {systemPrompt} from '../kernel/runtime/skydive/prompt.mjs';

const settle = async () => { for (let i = 0; i < 12; i++) await new Promise(resolve => setImmediate(resolve)); };

// A phone whose clock only moves with `pass`.
async function phone(t, {config = {}, task = '', direct = () => ({code:'ok'})} = {}) {
  mock.timers.enable({apis:['setTimeout','Date'], now:1_800_000_000_000});
  const p = {sent:[], voice:[], awake:[], cues:[], logged:[], directs:[], commands:[], busy:[], shown:[], chirps:0, speaking:false, voiced:false, linked:0};
  const session = p.session = geminiSession({
    config:{model:'gemini-3.8-live', byName:true, ...config}, task, send:e => p.sent.push(e), ready() {}, close:e => p.closed = [e],
    commands:async batch => { p.commands.push(batch); return {results:batch.updates.map(() => ({status:'succeeded'}))}; },
    redirect() {}, announce:async text => p.shown.push(text), reconnect:() => p.linked++,
    requestFrame:delay => setTimeout(() => session.frame({stamp:Date.now(), width:640, height:1408}), delay + 5),
    direct:async (name, args) => { p.directs.push([name, args]); return direct(name, args); }, log:(...entry) => p.logged.push(entry),
    voice:state => p.voice.push(state), cue:kind => p.cues.push(kind), busy:value => p.busy.push(value), showAwake:value => p.awake.push(value),
    chirp:() => p.chirps++, speaking:() => p.speaking, voiced:() => p.voiced});
  t.after(() => { session.stop(); mock.timers.reset(); });
  p.pass = async ms => { for (; ms > 0; ms -= 250) { mock.timers.tick(Math.min(250, ms)); await settle(); } };
  p.server = async (serverContent, more) => { await session.receive({serverContent, ...more}); await settle(); };
  p.hear = text => p.server({inputTranscription:{text}});
  p.say = async text => { await p.server({outputTranscription:{text}}); await p.server({turnComplete:true}); };
  p.call = async (...functionCalls) => { await session.receive({toolCall:{functionCalls}}); await settle(); };
  p.answers = () => p.sent.flatMap(e => e.toolResponse?.functionResponses ?? []);
  // The model decides that there is nothing to do or say.
  p.silence = async () => { await p.call({id:'d' + p.sent.length, name:'task_done'}); await p.server({turnComplete:true}); };
  session.open();
  await session.receive({setupComplete:{}});
  session.frame({stamp:Date.now(), width:640, height:1408});
  await p.pass(1000);
  /** Until it stopped listening. */
  p.rest = async () => { await p.pass(20_000); assert.equal(p.awake.at(-1), false, 'it should rest now'); p.voice.length = p.cues.length = 0; };
  return p;
}

test('the name is found the way it sounds, and only as a word of its own', () => {
  for (const text of ['제비야', '제비야, 카톡 열어 줘', '저기 제비야 불 좀 켜 줘', '재비야', '제 비야', '제비 야!', '젭이야', '제비아, 뒤로 가', '제비야카톡 열어', 'Jebiya', 'jebi ya open KakaoTalk'])
    assert.ok(isCall(text), text);
  for (const text of ['', '제비', '제비가 왔네', '제비뽑기 하자', '수제비야', '족제비야', '언제 비야?', '이제 비 안 와', '제비아빠', '야 이거 봐', '네비야', 'jebi', '제비 한 마리'])
    assert.ok(!isCall(text), text);
});

test('the name can arrive in pieces, counts once, and is not hidden by the talk before it', () => {
  let clock = 0;
  const name = nameListener(() => clock);
  assert.deepEqual(['제', '비', '야', ' 카톡 열어 줘'].map(piece => { clock += 100; return name.add(piece); }), [false, false, true, false]);
  // A pause begins a new word. Without it, the end of the talk before would hide the call.
  assert.equal(name.add(' 우리 밥 먹었어'), false);
  clock += 2000;
  assert.equal(name.add('제비야'), true);
  assert.equal(name.add(' 그랬다니까'), false);
  clock += 100;
  assert.equal(name.add('제비야'), true, 'talk of somebody else, without a space');
  assert.equal(name.add(' 이건 수제비'), false);
  clock += 100;
  assert.equal(name.add('야'), false);
  assert.equal(name.end(), 'near');
  name.add('<noise>');
  assert.equal(name.end(), '');
  name.add('밥 먹었어?');
  assert.equal(name.end(), 'other');
  assert.equal(name.end(), '');
});

test('it begins awake, rests after 15 seconds and says so', async t => {
  const p = await phone(t);
  assert.deepEqual(p.awake, [true]);
  await p.hear('카톡 열어 줘');
  await p.call({id:'1', name:'go_home'});
  await p.pass(1500);
  assert.equal(p.answers()[0].response.result, 'ok');
  await p.silence();
  await p.pass(13_000);
  assert.deepEqual(p.awake, [true]);
  await p.pass(4000);
  assert.deepEqual(p.awake, [true, false]);
  assert.deepEqual(p.voice.slice(-1), ['sleep']);
  assert.deepEqual(p.logged.at(-1), ['rest', 'ok', 0]);
});

test('while it rests, what other people cause is neither done nor heard nor shown', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('이따가 카톡 열어서 보내 줘');
  await p.call({id:'1', name:'open_app', args:{app_name:'카카오톡'}}, {id:'2', name:'tap_text', args:{text:'전송'}});
  assert.equal(p.answers().length, 0);
  await p.pass(1750);
  assert.deepEqual(p.answers().map(r => [r.id, r.response.error]), [['1', NOT_CALLED], ['2', NOT_CALLED]]);
  await p.say('누구에게 보낼까요?');
  await p.pass(2000);
  assert.deepEqual([p.directs, p.commands, p.shown, p.cues, p.chirps], [[], [], [], [], 0]);
  assert.deepEqual(p.voice, ['forget']);
  assert.ok(!p.busy.slice(1).includes(true));
  // Refused calls stand in the log of the phone, without what they were about.
  assert.deepEqual(p.logged.slice(-2), [['open_app', 'uncalled', 0], ['tap_text', 'uncalled', 0]]);
  // Talk never wakes it, and its own silence is answered at once.
  await p.call({id:'3', name:'task_done'});
  assert.deepEqual(p.answers().at(-1), {id:'3', name:'task_done', response:{result:'ok', scheduling:'SILENT'}});
  assert.equal(p.awake.at(-1), false);
});

test('the name and the request in one breath are answered with one chirp and done', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('제비야,');
  await p.hear(' 카톡 열어 줘');
  assert.equal(p.chirps, 1);
  assert.equal(p.awake.at(-1), true);
  await p.call({id:'1', name:'go_home'});
  await p.pass(1500);
  assert.equal(p.answers().at(-1).response.result, 'ok');
  assert.equal(p.commands.length, 1);
  await p.say('열었어요.');
  assert.deepEqual(p.shown, ['열었어요.', '열었어요.']);
  assert.deepEqual(p.logged.filter(e => e[0] === 'called'), [['called', 'name', 0]]);
});

test('a call in the same message as the name counts, one that came before it never does', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('카톡 열어 봐');
  await p.call({id:'old', name:'go_home'});
  await p.pass(500);
  await p.hear('제비야 몇 시야?');
  assert.deepEqual(p.answers().map(r => [r.id, r.response.error]), [['old', CALLED_LATE]]);
  assert.equal(p.commands.length, 0);
  // The model hears that it was called, and asks again when it was meant.
  assert.equal(p.busy.at(-1), true);
  await p.server({inputTranscription:{text:' 홈으로 가 줘'}}, {toolCall:{functionCalls:[{id:'new', name:'go_home'}]}});
  await p.pass(1500);
  assert.equal(p.answers().at(-1).response.result, 'ok');
  assert.equal(p.commands.length, 1);
});

test('an answer that is quicker than the words of the user is not lost', async t => {
  const p = await phone(t);
  await p.rest();
  await p.server({outputTranscription:{text:'두 시예요.'}});
  await p.server({turnComplete:true});
  assert.deepEqual(p.shown, []);
  await p.pass(500);
  await p.hear('제비야 몇 시야?');
  assert.ok(p.voice.includes('wake') && !p.voice.includes('forget'));
  assert.equal(p.shown.at(-1), '두 시예요.');
});

test('an answer to other people is gone when somebody calls right after it', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('우리 뭐 먹을까');
  await p.server({outputTranscription:{text:'무엇을 드시고 싶으세요?'}});
  await p.server({turnComplete:true});
  await p.pass(250);
  await p.hear('제비야');
  assert.deepEqual([p.shown, p.voice], [[], ['forget', 'wake']]);
});

test('talking over an answer, or a cancelled call, leaves nothing behind for the next call', async t => {
  const p = await phone(t);
  await p.rest();
  await p.server({outputTranscription:{text:'누구에게 보낼까요?'}});
  await p.call({id:'1', name:'go_home'});
  await p.server({interrupted:true}, {toolCallCancellation:{ids:['1']}});
  await p.hear('제비야');
  assert.deepEqual([p.shown, p.answers()], [[], []]);
});

test('talk alone does not keep it awake, but what it does and says does', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('제비야');
  await p.silence();
  for (let i = 0; i < 3; i++) { await p.pass(4000); await p.hear('그래서 내가 그랬지'); await p.silence(); }
  assert.equal(p.awake.at(-1), true);
  await p.pass(4000);
  assert.equal(p.awake.at(-1), false);
  await p.hear('제비야 오늘 며칠이야');
  await p.pass(10_000);
  await p.say('26일이에요.');
  await p.pass(13_000);
  assert.equal(p.awake.at(-1), true);
  await p.pass(4000);
  assert.equal(p.awake.at(-1), false);
});

test('a request that the model still thinks about is not cut off, and not waited for without an end', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('제비야');
  await p.silence();
  await p.pass(13_000);
  await p.hear('카톡에서 사진 보내 줘');
  await p.pass(6000);
  assert.equal(p.awake.at(-1), true);
  await p.pass(17_000);
  assert.equal(p.awake.at(-1), false);
});

test('a sentence that began in time is heard to its end, but endless talk is not', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('제비야');
  await p.silence();
  await p.pass(13_000);
  p.voiced = true;
  await p.pass(5000);
  // Some models send the words only when the sentence is over.
  await p.hear('손전등 좀 켜 줄래');
  p.voiced = false;
  await p.call({id:'1', name:'set_flashlight', args:{on:true}});
  assert.equal(p.answers().at(-1).response.result, 'ok');
  await p.silence();
  p.voiced = true;
  await p.pass(24_000);
  assert.equal(p.awake.at(-1), true);
  await p.pass(3000);
  assert.equal(p.awake.at(-1), false);
});

test('a model that refuses the hints about the name is asked again without them, and loses nothing else', async t => {
  const p = await phone(t);
  assert.deepEqual(p.sent[0].setup.inputAudioTranscription, {languageCodes:['ko-KR','en-US'], customVocabulary:['제비야']});
  const one = fallback => setupMessage({model:'gemini-3.8-live', byName:true}, {fallback}).setup;
  const shape = setup => [Object.keys(setup.inputAudioTranscription).length, setup.tools[0].functionDeclarations.at(-1).behavior, setup.generationConfig.mediaResolution];
  assert.deepEqual([0, 1, 2, 3].map(n => shape(one(n))), [[2, 'NON_BLOCKING', 'MEDIA_RESOLUTION_HIGH'], [0, 'NON_BLOCKING', 'MEDIA_RESOLUTION_HIGH'],
    [0, 'BLOCKING', 'MEDIA_RESOLUTION_HIGH'], [0, 'BLOCKING', undefined]]);
  assert.deepEqual(setupMessage({model:'gemini-3.8-live'}).setup.inputAudioTranscription, {});
});

test('people who talk on without an answer do not keep it awake either', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('제비야');
  await p.silence();
  // Here the model neither answers nor says that it stays silent.
  for (let i = 0; i < 9; i++) { await p.hear('그래서 내가 그랬지'); await p.pass(4000); }
  await p.pass(2000);
  assert.equal(p.awake.at(-1), false);
});

test('after a question it waits for the answer, however long that takes', async t => {
  const p = await phone(t);
  await p.hear('전화해 줘');
  await p.say('누구에게 전화할까요?');
  await p.pass(60_000);
  assert.deepEqual(p.awake, [true]);
  await p.hear('엄마');
  await p.say('네, 준비했어요.');
  await p.pass(17_000);
  assert.deepEqual(p.awake, [true, false]);
});

test('it does not fall asleep in the middle of a task, while it speaks, or while the menu is open', async t => {
  const long = Promise.withResolvers();
  const p = await phone(t, {direct:() => long.promise});
  await p.hear('손전등 켜 줘');
  await p.call({id:'1', name:'set_flashlight', args:{on:true}});
  await p.pass(30_000);
  long.resolve({code:'ok'});
  await settle();
  await p.silence();
  p.speaking = true;
  await p.pass(30_000);
  p.speaking = false;
  p.session.hold({on:true, pause:false});
  await p.pass(30_000);
  p.session.hold({on:false, pause:false});
  await p.pass(13_000);
  assert.deepEqual(p.awake, [true]);
  await p.pass(4000);
  assert.deepEqual(p.awake, [true, false]);
});

test('pressing the bird wakes it without a sound and forgets what other people caused', async t => {
  const p = await phone(t);
  await p.rest();
  await p.hear('문자 보내');
  await p.server({outputTranscription:{text:'누구에게요?'}});
  await p.call({id:'1', name:'go_home'});
  p.session.wake();
  await settle();
  assert.deepEqual(p.answers().map(r => r.response.error), [NOT_CALLED]);
  assert.deepEqual([p.voice, p.shown, p.chirps, p.commands], [['forget', 'wake'], [], 0, []]);
  assert.deepEqual(p.logged.find(e => e[0] === 'called'), ['called', 'press', 0]);
  await p.hear('뒤로 가 줘');
  await p.call({id:'2', name:'go_back'});
  await p.pass(1500);
  assert.equal(p.answers().at(-1).response.result, 'ok');
});

test('going on after a pause and a change of the mode count as a call by hand', async t => {
  const p = await phone(t);
  await p.rest();
  p.session.hold({on:true, pause:true});
  await p.pass(3000);
  assert.equal(p.awake.at(-1), false);
  p.session.hold({on:false, pause:false});
  assert.equal(p.awake.at(-1), true);
  await p.rest();
  p.session.learn(true);
  assert.equal(p.awake.at(-1), true);
  assert.match(p.sent.at(-1).realtimeInput.text, /배우기 모드를 켰습니다/);
});

test('in a lesson it stays awake while a place is marked, and a touch goes on without the name', async t => {
  const p = await phone(t, {config:{teach:true}});
  await p.hear('사진 보내는 법 알려 줘');
  await p.call({id:'1', name:'point_to', args:{instruction:'여기를 눌러 보세요', text:'사진'}});
  await p.say('사진을 눌러 보세요.');
  await p.pass(20_000);
  assert.deepEqual(p.awake, [true]);
  void p.session.did('pressed');
  await p.pass(2000);
  assert.match(p.sent.at(-1).realtimeInput.text, /짚어 준 곳을 눌렀습니다/);
  assert.deepEqual(p.awake, [true]);
});

test('its own voice does not count as an answered call, and a stop is heard as before', async t => {
  let stop;
  const p = await phone(t, {direct:name => name === 'stop_steps' ? {code:'ok'} : new Promise(resolve => { stop = resolve; })});
  p.speaking = true;
  await p.hear('제비야');
  assert.equal(p.chirps, 0);
  p.speaking = false;
  await p.call({id:'1', name:'do_steps', args:{steps:[{action:'wait_for', text:'없는 글자'}, {action:'back'}]}});
  await p.hear('그만');
  assert.ok(p.directs.some(d => d[0] === 'stop_steps'));
  stop({code:'stopped'});
  await p.pass(1000);
  assert.match(p.answers()[0].response.error, /Stopped by the user/);
});

test('a private page stays closed, whoever calls', async t => {
  const p = await phone(t);
  await p.rest();
  p.session.shut(true);
  await p.hear('제비야 눌러 줘');
  await p.call({id:'1', name:'go_home'});
  await p.pass(500);
  assert.match(p.answers().at(-1).response.error, /stays away from that/);
  assert.equal(p.commands.length, 0);
});

test('a connection that hands over while it rests keeps it resting and repeats nothing', async t => {
  const p = await phone(t);
  await p.session.receive({sessionResumptionUpdate:{resumable:true, newHandle:'h1'}});
  await p.rest();
  await p.hear('카톡 열어');
  await p.call({id:'1', name:'go_home'});
  await p.session.receive({goAway:{timeLeft:'9s'}});
  assert.equal(p.linked, 0);
  p.session.closed({category:''});
  assert.equal(p.linked, 1);
  p.session.open();
  await p.session.receive({setupComplete:{}});
  await p.pass(3000);
  // The old call belongs to the old connection.
  assert.deepEqual([p.answers(), p.commands, p.awake.at(-1)], [[], [], false]);
  assert.ok(!p.sent.some(e => e.realtimeInput));
});

test('switched off, or for a task without a voice, everything is as before', async t => {
  for (const options of [{config:{byName:false}}, {task:'설정 열기'}]) {
    const p = await phone(t, options);
    await p.pass(40_000);
    await p.hear('홈으로 가 줘');
    await p.call({id:'1', name:'go_home'});
    await p.pass(1500);
    assert.equal(p.answers().at(-1).response.result, 'ok');
    assert.deepEqual([p.awake, p.chirps], [[], 0]);
    assert.ok(!p.voice.includes('sleep'));
    assert.doesNotMatch(p.sent[0].setup.systemInstruction.parts[0].text, /누구의 말인지/);
    p.session.stop();
    mock.timers.reset();
  }
});

test('the model is told whom to listen to, in both modes, and the rest of the instructions stays', () => {
  for (const teach of [false, true]) {
    const plain = systemPrompt('needed', teach), called = systemPrompt('needed', teach, true);
    assert.match(called, /\[누구의 말인지\]\n.*제비야/);
    assert.equal(called.replace(/\n\[누구의 말인지\]\n(?:- .*\n)+/, ''), plain);
  }
});
